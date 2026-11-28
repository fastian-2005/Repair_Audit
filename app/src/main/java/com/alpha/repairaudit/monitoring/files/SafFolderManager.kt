package com.alpha.repairaudit.monitoring.files

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.repository.FileInventoryRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID

/**
 * Health and accessibility status of a monitored SAF folder target.
 */
sealed interface FolderAccessStatus {
    /**
     * Persisted read permission is active and the directory root is accessible.
     */
    data object Accessible : FolderAccessStatus

    /**
     * Persisted URI permission is missing, expired, or was revoked by the user or OS.
     */
    data class PermissionRevoked(val reason: String = "Permission revoked by user or system") : FolderAccessStatus

    /**
     * Persisted permission may exist, but the folder or storage volume cannot be reached (e.g. unmounted SD card, deleted folder).
     */
    data class TargetUnavailable(val reason: String = "Target folder or volume is unavailable") : FolderAccessStatus

    /**
     * Unexpected I/O or provider error.
     */
    data class Error(val message: String) : FolderAccessStatus
}

/**
 * Encapsulates a [ScanTarget] with its verified runtime access status, enumeration summary,
 * and hashed file inventory items.
 */
data class MonitoredFolder(
    val target: ScanTarget,
    val accessStatus: FolderAccessStatus = FolderAccessStatus.Accessible,
    val enumerationSummary: FolderEnumerationResult? = null,
    val hashedFilesCount: Int = 0,
    val failedHashFilesCount: Int = 0
)

/**
 * Result of attempting to select, store, or re-grant a SAF folder.
 */
sealed interface SafFolderResult {
    data class Success(val target: ScanTarget) : SafFolderResult
    data class ReGranted(val target: ScanTarget) : SafFolderResult
    data class Duplicate(val existingTarget: ScanTarget) : SafFolderResult
    data object Cancelled : SafFolderResult
    data class Error(val message: String, val cause: Throwable? = null) : SafFolderResult
}

/**
 * Manages Storage Access Framework (SAF) folder selection, persistent URI permissions,
 * access health verification, and recursive directory enumeration in accordance with Subtasks B1.1, B1.2, and B1.3.
 */
class SafFolderManager(
    private val repository: FileInventoryRepository,
    private val takePersistablePermission: (Uri) -> Unit,
    private val releasePersistablePermission: (Uri) -> Unit = {},
    private val checkFolderAccess: (String) -> FolderAccessStatus = { FolderAccessStatus.Accessible },
    private val resolveDisplayName: (Uri) -> String,
    private val enumerator: SafFolderEnumerator = DefaultSafFolderEnumerator(queryChildren = { _, _ -> emptyList() }),
    private val fileHasher: FileAccessAndHasher = FileAccessAndHasher(openInputStream = { null }),
    private val idGenerator: () -> String = { "saf-${UUID.randomUUID()}" }
) {

    /**
     * Observes all registered SAF folders in the inventory repository.
     */
    fun observeFolders(): Flow<List<ScanTarget>> =
        repository.observeScanTargets().map { targets ->
            targets.filter { it.type == ScanTargetType.SAF_FOLDER }
        }

    /**
     * Retrieves the current list of registered SAF folders.
     */
    suspend fun getFolders(): List<ScanTarget> =
        repository.getScanTargets().filter { it.type == ScanTargetType.SAF_FOLDER }

    /**
     * Checks the runtime access status of a specific target.
     */
    fun checkTargetAccess(target: ScanTarget): FolderAccessStatus {
        val uriStr = target.uri
        if (uriStr.isNullOrBlank()) {
            return FolderAccessStatus.TargetUnavailable("Target URI is missing")
        }
        return try {
            checkFolderAccess(uriStr)
        } catch (e: Exception) {
            FolderAccessStatus.Error("Failed to probe folder access: ${e.message ?: "Unknown error"}")
        }
    }

    /**
     * Checks the access status across all registered SAF folders.
     * Returns a map of target ID to its verified [FolderAccessStatus].
     */
    suspend fun checkAllFoldersAccess(): Map<String, FolderAccessStatus> {
        val targets = getFolders()
        return targets.associate { target ->
            target.id to checkTargetAccess(target)
        }
    }

    /**
     * Returns the list of registered SAF folders paired with their verified access status.
     */
    suspend fun getMonitoredFoldersWithStatus(): List<MonitoredFolder> {
        val targets = getFolders()
        return targets.map { target ->
            MonitoredFolder(
                target = target,
                accessStatus = checkTargetAccess(target)
            )
        }
    }

    /**
     * Recursively enumerates files and subdirectories inside a monitored target.
     */
    suspend fun enumerateTarget(
        target: ScanTarget,
        maxDepth: Int = 50,
        maxItems: Int = 100_000,
        onProgress: ((Int) -> Unit)? = null
    ): FolderEnumerationResult {
        val uriStr = target.uri
        if (uriStr.isNullOrBlank()) {
            return FolderEnumerationResult(
                rootUri = "",
                totalFilesCount = 0,
                totalDirectoriesCount = 0,
                totalSizeBytes = 0L,
                files = emptyList(),
                errors = listOf(EnumerationError("", target.displayName, "Target URI is missing", isFatal = true)),
                isComplete = false
            )
        }

        return try {
            val treeUri = Uri.parse(uriStr)
            enumerator.enumerate(treeUri, maxDepth, maxItems, onProgress)
        } catch (e: Exception) {
            FolderEnumerationResult(
                rootUri = uriStr,
                totalFilesCount = 0,
                totalDirectoriesCount = 0,
                totalSizeBytes = 0L,
                files = emptyList(),
                errors = listOf(EnumerationError(uriStr, target.displayName, "Enumeration failed: ${e.message}", isFatal = true)),
                isComplete = false
            )
        }
    }

    /**
     * Recursively enumerates and hashes all files inside a monitored target.
     * Computes incremental SHA-256 hashes without loading files into memory.
     */
    suspend fun inspectTargetFiles(
        target: ScanTarget,
        maxDepth: Int = 50,
        maxItems: Int = 100_000,
        onProgress: ((itemsDiscovered: Int, itemsHashed: Int) -> Unit)? = null
    ): Pair<FolderEnumerationResult, List<InspectedFile>> {
        val enumResult = enumerateTarget(target, maxDepth, maxItems) { discovered ->
            onProgress?.invoke(discovered, 0)
        }

        val inspected = mutableListOf<InspectedFile>()
        for ((index, file) in enumResult.files.withIndex()) {
            val inspectedFile = fileHasher.inspectFile(file)
            inspected.add(inspectedFile)
            onProgress?.invoke(enumResult.files.size, index + 1)
        }

        return Pair(enumResult, inspected)
    }

    /**
     * Processes a selected folder URI from SAF OpenDocumentTree.
     * Takes persistable read permissions, resolves display name, checks for duplicates,
     * supports re-granting revoked permissions, and stores the folder in the inventory repository.
     */
    suspend fun addFolder(uri: Uri?): SafFolderResult {
        if (uri == null) {
            return SafFolderResult.Cancelled
        }

        return try {
            // Attempt to acquire persistable read permission
            var permissionAcquired = true
            try {
                takePersistablePermission(uri)
            } catch (secEx: SecurityException) {
                permissionAcquired = false
            } catch (_: Exception) {
                permissionAcquired = false
            }

            val uriString = uri.toString()
            if (uriString.isBlank()) {
                return SafFolderResult.Error("Selected folder URI is blank")
            }

            val currentTargets = repository.getScanTargets()

            // Check if this exact URI is already being monitored
            val existing = currentTargets.firstOrNull {
                it.type == ScanTargetType.SAF_FOLDER && it.uri == uriString
            }

            if (existing != null) {
                // Folder is already registered. If access was previously revoked, re-probe it.
                val currentStatus = checkTargetAccess(existing)
                return if (currentStatus is FolderAccessStatus.PermissionRevoked ||
                    currentStatus is FolderAccessStatus.TargetUnavailable ||
                    !permissionAcquired
                ) {
                    SafFolderResult.ReGranted(existing)
                } else {
                    SafFolderResult.Duplicate(existing)
                }
            }

            val displayName = resolveDisplayName(uri).ifBlank { "Monitored Folder" }

            val target = ScanTarget(
                id = idGenerator(),
                type = ScanTargetType.SAF_FOLDER,
                displayName = displayName,
                uri = uriString
            )

            // Atomically update scan targets in repository
            repository.replaceScanTargets(currentTargets + target)

            SafFolderResult.Success(target)
        } catch (e: Exception) {
            SafFolderResult.Error("Failed to store folder URI: ${e.message ?: "Unknown error"}", e)
        }
    }

    /**
     * Removes a monitored folder target by its ID and releases the persistable URI permission.
     */
    suspend fun removeFolder(targetId: String): Boolean {
        return try {
            val current = repository.getScanTargets()
            val targetToRemove = current.firstOrNull { it.id == targetId }
            val updated = current.filterNot { it.id == targetId }
            if (updated.size != current.size) {
                // Release the persistable permission if target has a URI
                targetToRemove?.uri?.let { uriStr ->
                    try {
                        val parsed = Uri.parse(uriStr)
                        releasePersistablePermission(parsed)
                    } catch (_: Exception) {
                        // Safe ignore if URI parsing or release fails
                    }
                }
                repository.replaceScanTargets(updated)
                true
            } else {
                false
            }
        } catch (e: Exception) {
            false
        }
    }

    companion object {
        /**
         * Standard factory using Android Context and ContentResolver.
         */
        fun create(
            context: Context,
            repository: FileInventoryRepository,
            idGenerator: () -> String = { "saf-${UUID.randomUUID()}" }
        ): SafFolderManager {
            val contentResolver = context.contentResolver
            val enumerator = DefaultSafFolderEnumerator.create(context)
            val fileHasher = FileAccessAndHasher.create(context)
            return SafFolderManager(
                repository = repository,
                takePersistablePermission = { uri ->
                    contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                },
                releasePersistablePermission = { uri ->
                    try {
                        contentResolver.releasePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    } catch (_: Exception) {
                        // Safe to ignore if permission was already revoked
                    }
                },
                checkFolderAccess = { uriString ->
                    try {
                        val uri = Uri.parse(uriString)
                        queryFolderAccessStatus(contentResolver, uri)
                    } catch (e: Exception) {
                        FolderAccessStatus.Error("Failed to parse URI: ${e.message ?: "Unknown error"}")
                    }
                },
                resolveDisplayName = { uri ->
                    queryDisplayNameFromTreeUri(contentResolver, uri)
                },
                enumerator = enumerator,
                fileHasher = fileHasher,
                idGenerator = idGenerator
            )
        }

        /**
         * Probes the runtime accessibility and persistent permission status of a SAF tree URI.
         * Confirms whether permission is retained across restart/reboot and checks for revocation.
         */
        internal fun queryFolderAccessStatus(
            contentResolver: ContentResolver?,
            uri: Uri
        ): FolderAccessStatus {
            if (contentResolver == null) {
                return FolderAccessStatus.TargetUnavailable("ContentResolver is unavailable")
            }

            // Step 1: Check if persistable URI permission is registered in ContentResolver
            val hasPersistedRead = try {
                contentResolver.persistedUriPermissions.any { perm ->
                    perm.uri == uri && perm.isReadPermission
                }
            } catch (_: Exception) {
                false
            }

            if (!hasPersistedRead) {
                return FolderAccessStatus.PermissionRevoked("Persisted URI read permission is not registered")
            }

            // Step 2: Probe actual accessibility of the tree root document
            return try {
                if (!DocumentsContract.isTreeUri(uri)) {
                    return FolderAccessStatus.TargetUnavailable("URI is not a valid SAF tree URI")
                }

                val treeDocId = DocumentsContract.getTreeDocumentId(uri)
                val docUri = DocumentsContract.buildDocumentUriUsingTree(uri, treeDocId)

                contentResolver.query(
                    docUri,
                    arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME
                    ),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        FolderAccessStatus.Accessible
                    } else {
                        FolderAccessStatus.TargetUnavailable("Folder document not found or cannot be opened")
                    }
                } ?: FolderAccessStatus.TargetUnavailable("Storage provider returned null cursor")
            } catch (secEx: SecurityException) {
                FolderAccessStatus.PermissionRevoked("Access revoked: ${secEx.localizedMessage ?: "Permission denied"}")
            } catch (argEx: IllegalArgumentException) {
                FolderAccessStatus.TargetUnavailable("Document does not exist or volume unmounted: ${argEx.localizedMessage}")
            } catch (ex: Exception) {
                FolderAccessStatus.Error("Failed to probe folder: ${ex.localizedMessage ?: "Unknown error"}")
            }
        }

        /**
         * Resolves the human-readable display name from a tree URI using DocumentsContract,
         * with robust fallbacks for different Android versions and OEM storage providers.
         */
        internal fun queryDisplayNameFromTreeUri(contentResolver: ContentResolver?, uri: Uri): String {
            if (contentResolver != null) {
                try {
                    if (DocumentsContract.isTreeUri(uri)) {
                        val treeDocId = DocumentsContract.getTreeDocumentId(uri)
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(uri, treeDocId)
                        contentResolver.query(
                            docUri,
                            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                            null,
                            null,
                            null
                        )?.use { cursor ->
                            if (cursor.moveToFirst()) {
                                val idx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                                if (idx >= 0) {
                                    val name = cursor.getString(idx)
                                    if (!name.isNullOrBlank()) {
                                        return name
                                    }
                                }
                            }
                        }

                        // Fallback 1: Parse tree document ID (e.g. "primary:Documents" -> "Documents")
                        val colonIndex = treeDocId.lastIndexOf(':')
                        if (colonIndex in 0 until treeDocId.length - 1) {
                            val pathPart = treeDocId.substring(colonIndex + 1).trimEnd('/')
                            val name = pathPart.substringAfterLast('/')
                            if (name.isNotBlank()) {
                                return name
                            }
                        } else if (colonIndex > 0) {
                            val prefix = treeDocId.substring(0, colonIndex)
                            if (prefix.isNotBlank()) {
                                return prefix
                            }
                        }
                    }
                } catch (_: Exception) {
                    // Fall back to URI decoding below
                }
            }

            // Fallback 2: Parse last path segment of the URI
            val lastSegment = uri.lastPathSegment
            if (!lastSegment.isNullOrBlank()) {
                val clean = lastSegment.substringAfterLast(':').substringAfterLast('/').trim()
                if (clean.isNotBlank()) {
                    return clean
                }
            }

            return uri.toString()
        }
    }
}
