package com.alpha.repairaudit.monitoring.files

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.repository.FileInventoryRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException
import java.net.URLDecoder
import java.util.UUID

/**
 * Access evaluation status for a monitored SAF folder.
 *
 * Note: [Accessible] indicates that persisted read permission is present and the tree root
 * responds to a provider query. It does not guarantee every descendant subfolder or file is
 * readable; descendant access is verified during recursive enumeration/scanning.
 */
sealed interface FolderAccessStatus {
    val hasPersistedPermission: Boolean
    val isRootAccessible: Boolean

    object Accessible : FolderAccessStatus {
        override val hasPersistedPermission: Boolean = true
        override val isRootAccessible: Boolean = true
    }

    data class PermissionRevoked(
        val reason: String,
        override val hasPersistedPermission: Boolean = false
    ) : FolderAccessStatus {
        override val isRootAccessible: Boolean = false
    }

    data class TargetUnavailable(val reason: String) : FolderAccessStatus {
        override val hasPersistedPermission: Boolean = true
        override val isRootAccessible: Boolean = false
    }

    data class Error(
        val message: String,
        override val hasPersistedPermission: Boolean = false
    ) : FolderAccessStatus {
        override val isRootAccessible: Boolean = false
    }
}

/**
 * Result of probing the underlying DocumentsProvider root for a SAF tree URI.
 */
internal sealed interface ProviderProbeResult {
    object Accessible : ProviderProbeResult
    data class Unavailable(val reason: String) : ProviderProbeResult
    data class PermissionDenied(val reason: String) : ProviderProbeResult
    data class Failure(val message: String) : ProviderProbeResult
}

/**
 * Monitored folder data object combining a [ScanTarget] with its evaluated [FolderAccessStatus].
 */
data class MonitoredFolder(
    val target: ScanTarget,
    val accessStatus: FolderAccessStatus,
    val enumerationSummary: FolderEnumerationResult? = null,
    val hashedFilesCount: Int = 0,
    val failedHashFilesCount: Int = 0
)

/**
 * Result outcomes when adding a folder via Storage Access Framework (SAF).
 */
sealed interface SafFolderResult {
    data class Success(val target: ScanTarget) : SafFolderResult
    data class ReGranted(val target: ScanTarget) : SafFolderResult
    data class Duplicate(val existingTarget: ScanTarget) : SafFolderResult
    object Cancelled : SafFolderResult
    data class Error(val message: String) : SafFolderResult
}

/**
 * Manages Storage Access Framework (SAF) folder selection, persistable read permission persistence,
 * duplicate detection, permission revocation recovery, and folder removal in accordance with Subtask B1.1–B1.3.
 */
class SafFolderManager(
    private val repository: FileInventoryRepository,
    private val takePersistablePermission: (Uri) -> Unit,
    private val releasePersistablePermission: (Uri) -> Unit = {},
    private val checkFolderAccess: (String) -> FolderAccessStatus = { FolderAccessStatus.Accessible },
    private val resolveDisplayName: (Uri) -> String,
    private val enumerator: SafFolderEnumerator = DefaultSafFolderEnumerator(queryChildren = { _, _ -> emptyList() }),
    private val fileHasher: FileAccessAndHasher = FileAccessAndHasher(openInputStream = { null }),
    private val parseUri: (String) -> Uri? = {
        try {
            Uri.parse(it)
        } catch (_: Exception) {
            null
        }
    },
    private val idGenerator: () -> String = { "saf-${UUID.randomUUID()}" },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {

    private val mutationMutex = Mutex()

    /**
     * Adds or re-grants a folder selected via SAF picker.
     *
     * Core SAF Re-Grant & Duplicate Logic:
     * 1. If [uri] is null, returns [SafFolderResult.Cancelled].
     * 2. Checks if a target with the same URI identity is already registered using [isSameFolderUri].
     * 3. Evaluates previous access status BEFORE taking persistable permission.
     * 4. If previously revoked/unavailable/error, takes persistable permission and returns [SafFolderResult.ReGranted] preserving original target identity.
     * 5. If active and accessible, returns [SafFolderResult.Duplicate].
     * 6. Otherwise, takes persistable permission, creates new target, stores in repository, and returns [SafFolderResult.Success].
     */
    suspend fun addFolder(uri: Uri?): SafFolderResult {
        if (uri == null) return SafFolderResult.Cancelled
        return mutationMutex.withLock {
            val uriString = uri.toString()
        val existingTargets = repository.getScanTargets()
        val existing = existingTargets.find { it.type == ScanTargetType.SAF_FOLDER && isSameFolderUri(it.uri, uriString) }

        if (existing != null) {
            val previousStatus = withContext(ioDispatcher) {
                checkFolderAccess(uriString)
            }
            try {
                takePersistablePermission(uri)
            } catch (ce: CancellationException) {
                throw ce
            } catch (secEx: SecurityException) {
                return SafFolderResult.Error("Permission grant could not be persisted: ${secEx.localizedMessage ?: "SecurityException"}")
            } catch (ex: Exception) {
                return SafFolderResult.Error("Failed to persist folder permission: ${ex.localizedMessage ?: ex::class.java.simpleName}")
            }

            return if (previousStatus !is FolderAccessStatus.Accessible) {
                // Permission was revoked or target unavailable previously -> ReGranted flow
                SafFolderResult.ReGranted(existing)
            } else {
                // Active accessible duplicate -> Duplicate flow
                SafFolderResult.Duplicate(existing)
            }
        }

        // Genuinely new folder
        try {
            takePersistablePermission(uri)
        } catch (ce: CancellationException) {
            throw ce
        } catch (secEx: SecurityException) {
            return SafFolderResult.Error("Permission grant could not be persisted: ${secEx.localizedMessage ?: "SecurityException"}")
        } catch (ex: Exception) {
            return SafFolderResult.Error("Failed to persist folder permission: ${ex.localizedMessage ?: ex::class.java.simpleName}")
        }

        val displayName = try {
            withContext(ioDispatcher) {
                resolveDisplayName(uri)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            uri.lastPathSegment ?: "Selected Folder"
        }

        val newTarget = ScanTarget(
            id = idGenerator(),
            type = ScanTargetType.SAF_FOLDER,
            displayName = displayName,
            uri = uriString
        )

        val updatedList = existingTargets + newTarget
        repository.replaceScanTargets(updatedList)

        SafFolderResult.Success(newTarget)
        }
    }

    /**
     * Removes a monitored folder by ID and releases persistable URI permissions
     * only if no remaining scan target depends on the same tree permission.
     */
    suspend fun removeFolder(targetId: String): Boolean = mutationMutex.withLock {
        val targets = repository.getScanTargets()
        val targetToRemove = targets.find { it.id == targetId && it.type == ScanTargetType.SAF_FOLDER }
            ?: return@withLock false

        val updated = targets.filter { it.id != targetId }
        repository.replaceScanTargets(updated)

        targetToRemove.uri?.let { removedUriStr ->
            val isPermissionStillNeeded = updated.any { remainingTarget ->
                remainingTarget.type == ScanTargetType.SAF_FOLDER &&
                        isSameFolderUri(remainingTarget.uri, removedUriStr)
            }

            if (!isPermissionStillNeeded) {
                val parsed = parseUri(removedUriStr)
                try {
                    releasePersistablePermission(parsed ?: Uri.EMPTY)
                } catch (_: Exception) {
                    // Safe ignore if URI parsing or release fails
                }
            }
        }

        true
    }

    /**
     * Evaluates access status for a given [ScanTarget].
     */
    fun checkTargetAccess(target: ScanTarget): FolderAccessStatus {
        val uriStr = target.uri ?: return FolderAccessStatus.Error("Missing target URI")
        return try {
            checkFolderAccess(uriStr)
        } catch (ce: CancellationException) {
            throw ce
        } catch (secEx: SecurityException) {
            FolderAccessStatus.PermissionRevoked(secEx.localizedMessage ?: "Permission denied")
        } catch (ex: Exception) {
            FolderAccessStatus.Error("Failed to verify folder access: ${ex.localizedMessage ?: ex::class.java.simpleName}")
        }
    }

    /**
     * Recursively enumerates folder contents and inspects/hashes files for a given target,
     * optionally consulting [priorHashProvider] for incremental scanning (B7.2) and reporting
     * optional live progress callbacks after enumeration and per-file inspection.
     */
    suspend fun inspectTargetFiles(
        target: ScanTarget,
        priorHashProvider: ((EnumeratedFile, FileMetadata) -> ReusedHashInfo?)? = null,
        onProgress: ((scannedCount: Int, totalDiscovered: Int, inspected: InspectedFile?) -> Unit)? = null,
        pageSize: Int = 250,
        onItemInspected: ((index: Int, inspected: InspectedFile) -> Unit)? = null
    ): Pair<FolderEnumerationResult, List<InspectedFile>> {
        currentCoroutineContext().ensureActive()
        val uriStr = target.uri ?: return Pair(
            FolderEnumerationResult(target.uri ?: "", 0, 0, 0L, emptyList(), emptyList(), false),
            emptyList()
        )
        val uri = parseUri(uriStr) ?: return Pair(
            FolderEnumerationResult(uriStr, 0, 0, 0L, emptyList(), emptyList(), false),
            emptyList()
        )
        val enumResult = enumerator.enumerate(uri)
        val total = enumResult.files.size
        val incrementalMetaCollector = if (priorHashProvider != null) FileMetadataCollector(parseUri = parseUri) else null
        onProgress?.invoke(0, total, null)
        val inspected = ArrayList<InspectedFile>(total)
        val effectivePageSize = pageSize.coerceAtLeast(1)
        var globalIndex = 0
        for (page in enumResult.files.chunked(effectivePageSize)) {
            currentCoroutineContext().ensureActive()
            for (file in page) {
                currentCoroutineContext().ensureActive()
                val reusedInspection = if (priorHashProvider != null && !file.isDirectory && incrementalMetaCollector != null) {
                    val collected = incrementalMetaCollector.collectFromEnumeratedFile(file).toFileMetadata()
                    val reused = priorHashProvider(file, collected)
                    if (reused != null) {
                        InspectedFile(
                            metadata = collected.copy(accessStatus = FileAccessStatus.READABLE),
                            hashResult = FileHashResult(
                                documentUri = file.documentUri,
                                sha256 = reused.sha256,
                                hashStatus = FileHashStatus.SUCCESS,
                                accessStatus = FileAccessStatus.READABLE,
                                bytesRead = file.sizeBytes ?: 0L,
                                details = null
                            )
                        )
                    } else {
                        null
                    }
                } else {
                    null
                }
                val item = reusedInspection ?: fileHasher.inspectFile(file)
                inspected.add(item)
                onItemInspected?.invoke(globalIndex, item)
                onProgress?.invoke(globalIndex + 1, total, item)
                globalIndex++
            }
        }
        return Pair(enumResult, inspected)
    }

    /**
     * Returns all monitored SAF folders combined with their current live [FolderAccessStatus].
     * Executes access verification off the main thread using [ioDispatcher].
     */
    suspend fun getMonitoredFoldersWithStatus(): List<MonitoredFolder> = withContext(ioDispatcher) {
        val targets = repository.getScanTargets().filter { it.type == ScanTargetType.SAF_FOLDER }
        targets.map { target ->
            MonitoredFolder(
                target = target,
                accessStatus = checkTargetAccess(target)
            )
        }
    }

    /**
     * Observes monitored SAF folders from inventory repository.
     */
    fun observeFolders(): Flow<List<ScanTarget>> {
        return repository.observeScanTargets().map { list ->
            list.filter { it.type == ScanTargetType.SAF_FOLDER }
        }
    }

    /**
     * Returns current list of monitored SAF folders.
     */
    suspend fun getFolders(): List<ScanTarget> {
        return repository.getScanTargets().filter { it.type == ScanTargetType.SAF_FOLDER }
    }

    /**
     * Determines whether two SAF URI strings refer to the same folder tree identity,
     * comparing authority, tree document ID (with percent-encoding normalization), and path structure.
     */
    internal fun isSameFolderUri(uriStr1: String?, uriStr2: String?): Boolean {
        if (uriStr1.isNullOrBlank() || uriStr2.isNullOrBlank()) return false
        if (uriStr1 == uriStr2) return true

        return try {
            val uri1 = parseUri(uriStr1)
            val uri2 = parseUri(uriStr2)
            if (uri1 == null || uri2 == null) return false
            areEquivalentFolderUris(uri1, uri2)
        } catch (_: Exception) {
            uriStr1.trimEnd('/') == uriStr2.trimEnd('/')
        }
    }

    internal fun isSameTreePermission(uriStr1: String?, uriStr2: String?): Boolean = isSameFolderUri(uriStr1, uriStr2)

    companion object {
        internal fun areEquivalentFolderUris(uri1: Uri, uri2: Uri): Boolean {
            if (uri1 == uri2) return true

            val auth1 = uri1.authority?.lowercase() ?: ""
            val auth2 = uri2.authority?.lowercase() ?: ""
            if (auth1 != auth2) return false

            val treeId1 = try {
                DocumentsContract.getTreeDocumentId(uri1)
            } catch (_: Exception) {
                extractTreeIdFromPath(uri1.path)
            }
            val treeId2 = try {
                DocumentsContract.getTreeDocumentId(uri2)
            } catch (_: Exception) {
                extractTreeIdFromPath(uri2.path)
            }

            if (!treeId1.isNullOrBlank() && !treeId2.isNullOrBlank()) {
                return treeId1.trim() == treeId2.trim()
            }

            val path1 = uri1.path?.trimEnd('/') ?: ""
            val path2 = uri2.path?.trimEnd('/') ?: ""
            return path1.equals(path2, ignoreCase = true)
        }

        private fun extractTreeIdFromPath(path: String?): String? {
            if (path.isNullOrBlank()) return null
            val segments = path.split('/')
            val treeIdx = segments.indexOf("tree")
            if (treeIdx >= 0 && treeIdx + 1 < segments.size) {
                val rawTreeId = segments[treeIdx + 1]
                return try {
                    URLDecoder.decode(rawTreeId, "UTF-8")
                } catch (_: Exception) {
                    rawTreeId
                }
            }
            return path
        }

        /**
         * Evaluates folder accessibility by checking both persisted URI permission AND live provider availability.
         * Never maps an unexpected exception to [FolderAccessStatus.Accessible].
         */
        internal fun evaluateFolderAccess(
            hasPersistedReadPermission: () -> Boolean,
            probeProviderRoot: () -> ProviderProbeResult
        ): FolderAccessStatus {
            val hasPermission = try {
                hasPersistedReadPermission()
            } catch (ce: CancellationException) {
                throw ce
            } catch (secEx: SecurityException) {
                return FolderAccessStatus.PermissionRevoked(
                    secEx.localizedMessage ?: "Persisted permission check failed with SecurityException"
                )
            } catch (ex: Exception) {
                return FolderAccessStatus.Error(
                    "Unable to verify persisted URI permissions: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }

            if (!hasPermission) {
                return FolderAccessStatus.PermissionRevoked("Persisted read permission is missing or revoked")
            }

            val probeResult = try {
                probeProviderRoot()
            } catch (ce: CancellationException) {
                throw ce
            } catch (secEx: SecurityException) {
                ProviderProbeResult.PermissionDenied(
                    secEx.localizedMessage ?: "Storage provider denied read access"
                )
            } catch (fnfEx: FileNotFoundException) {
                ProviderProbeResult.Unavailable(
                    fnfEx.localizedMessage ?: "Folder no longer exists or storage volume is unavailable"
                )
            } catch (iae: IllegalArgumentException) {
                ProviderProbeResult.Unavailable(
                    iae.localizedMessage ?: "Folder target is unavailable from storage provider"
                )
            } catch (ex: Exception) {
                ProviderProbeResult.Failure(
                    "Failed to probe storage provider: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }

            return when (probeResult) {
                is ProviderProbeResult.Accessible -> FolderAccessStatus.Accessible
                is ProviderProbeResult.Unavailable -> FolderAccessStatus.TargetUnavailable(probeResult.reason)
                is ProviderProbeResult.PermissionDenied -> FolderAccessStatus.PermissionRevoked(
                    reason = probeResult.reason,
                    hasPersistedPermission = true
                )
                is ProviderProbeResult.Failure -> FolderAccessStatus.Error(
                    message = probeResult.message,
                    hasPersistedPermission = true
                )
            }
        }

        /**
         * Queries both persisted URI permissions and the underlying [DocumentsContract] root document
         * via [ContentResolver] so that revoked permissions, deleted/moved folders, unmounted volumes,
         * and provider failures are cleanly distinguished.
         */
        internal fun queryFolderAccessStatus(
            contentResolver: ContentResolver,
            uri: Uri
        ): FolderAccessStatus {
            return evaluateFolderAccess(
                hasPersistedReadPermission = {
                    val permissions = contentResolver.persistedUriPermissions
                    permissions.any { p ->
                        p.isReadPermission && areEquivalentFolderUris(p.uri, uri)
                    }
                },
                probeProviderRoot = {
                    val rootDocUri = try {
                        if (DocumentsContract.isTreeUri(uri)) {
                            DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
                        } else {
                            uri
                        }
                    } catch (ex: Exception) {
                        return@evaluateFolderAccess ProviderProbeResult.Unavailable(
                            "Invalid or unavailable tree URI: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                        )
                    }

                    val projection = arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME
                    )
                    val cursor = contentResolver.query(rootDocUri, projection, null, null, null)
                        ?: return@evaluateFolderAccess ProviderProbeResult.Unavailable(
                            "Storage provider returned null cursor for folder root"
                        )

                    cursor.use { c ->
                        if (c.moveToFirst()) {
                            ProviderProbeResult.Accessible
                        } else {
                            ProviderProbeResult.Unavailable(
                                "Folder no longer exists or storage provider returned no root entry"
                            )
                        }
                    }
                }
            )
        }

        private fun resolveFolderDisplayName(contentResolver: ContentResolver, uri: Uri): String {
            return try {
                val rootDocUri = if (DocumentsContract.isTreeUri(uri)) {
                    DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
                } else {
                    uri
                }
                contentResolver.query(
                    rootDocUri,
                    arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                        if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                            val name = cursor.getString(nameIdx)
                            if (!name.isNullOrBlank()) return name
                        }
                    }
                }
                uri.lastPathSegment ?: "Selected Folder"
            } catch (_: Exception) {
                uri.lastPathSegment ?: "Selected Folder"
            }
        }

        fun create(context: Context, repository: FileInventoryRepository): SafFolderManager {
            val contentResolver = context.contentResolver
            val enumerator = DefaultSafFolderEnumerator.create(context)
            val hasher = FileAccessAndHasher.create(context)
            return SafFolderManager(
                repository = repository,
                takePersistablePermission = { uri ->
                    val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                    contentResolver.takePersistableUriPermission(uri, takeFlags)
                },
                releasePersistablePermission = { uri ->
                    val releaseFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                    try {
                        contentResolver.releasePersistableUriPermission(uri, releaseFlags)
                    } catch (_: Exception) {
                        // Safe ignore if already released
                    }
                },
                checkFolderAccess = { uriStr ->
                    val uri = try {
                        Uri.parse(uriStr)
                    } catch (ex: Exception) {
                        return@SafFolderManager FolderAccessStatus.Error(
                            "Invalid target URI: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                        )
                    }
                    queryFolderAccessStatus(contentResolver, uri)
                },
                resolveDisplayName = { uri ->
                    resolveFolderDisplayName(contentResolver, uri)
                },
                enumerator = enumerator,
                fileHasher = hasher
            )
        }
    }
}
