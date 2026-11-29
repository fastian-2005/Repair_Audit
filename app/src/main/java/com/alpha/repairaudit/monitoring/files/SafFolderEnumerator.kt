package com.alpha.repairaudit.monitoring.files

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.ArrayDeque

/**
 * Metadata representation of a file or subfolder found during SAF recursive enumeration.
 */
data class EnumeratedFile(
    val documentUri: String,
    val documentId: String,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long?,
    val lastModifiedEpochMillis: Long?,
    val isDirectory: Boolean,
    val relativePath: String,
)

/**
 * An issue or partial failure encountered while enumerating a directory or item.
 */
data class EnumerationError(
    val uri: String,
    val displayName: String?,
    val reason: String,
    val isFatal: Boolean = false,
)

/**
 * Result of querying a single directory's immediate children, preserving any cursor-level
 * or row-level diagnostic errors alongside valid child entries.
 */
data class DirectoryQueryResult(
    val items: List<EnumeratedFile>,
    val errors: List<EnumerationError> = emptyList(),
)

/**
 * Summary result of enumerating a SAF folder tree.
 */
data class FolderEnumerationResult(
    val rootUri: String,
    val totalFilesCount: Int,
    val totalDirectoriesCount: Int,
    val totalSizeBytes: Long,
    val files: List<EnumeratedFile>,
    val errors: List<EnumerationError> = emptyList(),
    val isComplete: Boolean = true,
)

/**
 * Interface for recursive directory tree enumeration under Storage Access Framework.
 */
interface SafFolderEnumerator {
    suspend fun enumerate(
        treeUri: Uri,
        maxDepth: Int = 50,
        maxItems: Int = 100_000,
        onProgress: ((itemsDiscovered: Int) -> Unit)? = null
    ): FolderEnumerationResult
}

/**
 * Default implementation of [SafFolderEnumerator] using Android's [ContentResolver]
 * and [DocumentsContract] with resilient error handling, cursor diagnostics, and cycle/depth prevention.
 * Executes enumeration off the main thread via an injectable [ioDispatcher].
 */
class DefaultSafFolderEnumerator internal constructor(
    private val queryChildrenWithDiagnostics: (Uri, String) -> DirectoryQueryResult,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    @Suppress("UNUSED_PARAMETER") diagnosticMarker: Boolean = true
) : SafFolderEnumerator {

    constructor(
        queryChildren: (Uri, String) -> List<EnumeratedFile>,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ) : this(
        queryChildrenWithDiagnostics = { treeUri, parentDocId ->
            DirectoryQueryResult(items = queryChildren(treeUri, parentDocId))
        },
        ioDispatcher = ioDispatcher,
        diagnosticMarker = true
    )

    override suspend fun enumerate(
        treeUri: Uri,
        maxDepth: Int,
        maxItems: Int,
        onProgress: ((itemsDiscovered: Int) -> Unit)?
    ): FolderEnumerationResult = withContext(ioDispatcher) {
        currentCoroutineContext().ensureActive()

        val allFiles = mutableListOf<EnumeratedFile>()
        val errors = mutableListOf<EnumerationError>()
        var directoriesCount = 0
        var totalBytes = 0L
        var hitMaxItemsLimit = false

        val treeUriString = treeUri.toString()
        if (treeUriString.isBlank()) {
            return@withContext FolderEnumerationResult(
                rootUri = treeUriString,
                totalFilesCount = 0,
                totalDirectoriesCount = 0,
                totalSizeBytes = 0L,
                files = emptyList(),
                errors = listOf(EnumerationError(treeUriString, null, "Tree URI is blank", isFatal = true)),
                isComplete = false
            )
        }

        // Identify root document ID
        val rootDocId = try {
            if (DocumentsContract.isTreeUri(treeUri)) {
                DocumentsContract.getTreeDocumentId(treeUri)
            } else {
                treeUri.lastPathSegment ?: "root"
            }
        } catch (_: Exception) {
            treeUri.lastPathSegment ?: "root"
        }

        if (rootDocId.isBlank()) {
            errors.add(EnumerationError(treeUriString, null, "Could not extract root document ID from tree URI", isFatal = true))
            return@withContext FolderEnumerationResult(
                rootUri = treeUriString,
                totalFilesCount = 0,
                totalDirectoriesCount = 0,
                totalSizeBytes = 0L,
                files = emptyList(),
                errors = errors,
                isComplete = false
            )
        }

        data class QueueItem(val documentId: String, val depth: Int, val relativePath: String)

        val queue = ArrayDeque<QueueItem>()
        val visitedDocIds = mutableSetOf<String>()

        queue.add(QueueItem(rootDocId, 0, ""))
        visitedDocIds.add(rootDocId)

        while (queue.isNotEmpty()) {
            currentCoroutineContext().ensureActive()

            val (currentDocId, currentDepth, currentRelativePath) = queue.removeFirst()
            if (currentDepth >= maxDepth) {
                errors.add(
                    EnumerationError(
                        treeUriString,
                        currentRelativePath,
                        "Maximum directory recursion depth ($maxDepth) reached for folder: $currentRelativePath",
                        isFatal = true
                    )
                )
                continue
            }

            val queryResult = try {
                queryChildrenWithDiagnostics(treeUri, currentDocId)
            } catch (ce: CancellationException) {
                throw ce
            } catch (secEx: SecurityException) {
                DirectoryQueryResult(
                    items = emptyList(),
                    errors = listOf(
                        EnumerationError(
                            currentDocId,
                            currentRelativePath.ifBlank { null },
                            "Access revoked or permission denied: ${secEx.localizedMessage ?: "SecurityException"}",
                            isFatal = true
                        )
                    )
                )
            } catch (ex: Exception) {
                DirectoryQueryResult(
                    items = emptyList(),
                    errors = listOf(
                        EnumerationError(
                            currentDocId,
                            currentRelativePath.ifBlank { null },
                            "Error listing directory contents: ${ex.localizedMessage ?: "Unknown error"}",
                            isFatal = true
                        )
                    )
                )
            }

            if (queryResult.errors.isNotEmpty()) {
                queryResult.errors.forEach { queryErr ->
                    errors.add(
                        if (queryErr.displayName == null && currentRelativePath.isNotBlank()) {
                            queryErr.copy(displayName = currentRelativePath)
                        } else {
                            queryErr
                        }
                    )
                }
            }

            for (child in queryResult.items) {
                currentCoroutineContext().ensureActive()

                val childRelativePath = if (currentRelativePath.isEmpty()) {
                    child.displayName
                } else {
                    "$currentRelativePath/${child.displayName}"
                }

                val resolvedChild = child.copy(relativePath = childRelativePath)

                if (resolvedChild.isDirectory) {
                    directoriesCount++
                    if (!visitedDocIds.contains(resolvedChild.documentId)) {
                        visitedDocIds.add(resolvedChild.documentId)
                        queue.add(QueueItem(resolvedChild.documentId, currentDepth + 1, childRelativePath))
                    } else {
                        errors.add(
                            EnumerationError(
                                resolvedChild.documentUri,
                                resolvedChild.displayName,
                                "Cycle or duplicate directory link detected for docId: ${resolvedChild.documentId}"
                            )
                        )
                    }
                } else {
                    if (allFiles.size >= maxItems) {
                        hitMaxItemsLimit = true
                        errors.add(
                            EnumerationError(
                                treeUriString,
                                null,
                                "Maximum item limit ($maxItems) reached during enumeration",
                                isFatal = true
                            )
                        )
                        break
                    }
                    allFiles.add(resolvedChild)
                    resolvedChild.sizeBytes?.let { if (it > 0) totalBytes += it }
                    onProgress?.invoke(allFiles.size)
                }
            }

            if (hitMaxItemsLimit) break
        }

        FolderEnumerationResult(
            rootUri = treeUriString,
            totalFilesCount = allFiles.size,
            totalDirectoriesCount = directoriesCount,
            totalSizeBytes = totalBytes,
            files = allFiles,
            errors = errors,
            isComplete = errors.isEmpty() && !hitMaxItemsLimit
        )
    }

    companion object {
        private val PROJECTION = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )

        /**
         * Creates a standard instance using Android's Context and ContentResolver.
         */
        fun create(context: Context): DefaultSafFolderEnumerator {
            val contentResolver = context.contentResolver
            return DefaultSafFolderEnumerator(
                queryChildrenWithDiagnostics = { treeUri, parentDocId ->
                    queryChildrenFromResolver(contentResolver, treeUri, parentDocId)
                },
                ioDispatcher = Dispatchers.IO,
                diagnosticMarker = true
            )
        }

        /**
         * Queries the immediate children of a parent document within a SAF tree URI using ContentResolver.
         * Distinguishes null cursors, provider cursor extras (loading/error), and missing document IDs
         * rather than silently treating failures as empty directories.
         */
        internal fun queryChildrenFromResolver(
            contentResolver: ContentResolver,
            treeUri: Uri,
            parentDocId: String
        ): DirectoryQueryResult {
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
            val cursor = contentResolver.query(
                childrenUri,
                PROJECTION,
                null,
                null,
                null
            )
            return extractChildrenFromCursor(
                cursor = cursor,
                childrenUriString = childrenUri.toString(),
                buildDocumentUri = { docId ->
                    DocumentsContract.buildDocumentUriUsingTree(treeUri, docId).toString()
                }
            )
        }

        /**
         * Extracts child entries and diagnostic errors from a provider [Cursor].
         */
        internal fun extractChildrenFromCursor(
            cursor: Cursor?,
            childrenUriString: String,
            buildDocumentUri: (String) -> String
        ): DirectoryQueryResult {
            if (cursor == null) {
                return DirectoryQueryResult(
                    items = emptyList(),
                    errors = listOf(
                        EnumerationError(
                            uri = childrenUriString,
                            displayName = null,
                            reason = "Storage provider returned null cursor for directory query",
                            isFatal = true
                        )
                    )
                )
            }

            val items = mutableListOf<EnumeratedFile>()
            val queryErrors = mutableListOf<EnumerationError>()

            cursor.use { c ->
                // Check provider cursor extras for loading or error indicators where supported
                val extras = try {
                    c.extras
                } catch (_: Exception) {
                    null
                }
                if (extras != null) {
                    val providerError = try {
                        extras.getString(DocumentsContract.EXTRA_ERROR)
                    } catch (_: Exception) {
                        null
                    }
                    if (!providerError.isNullOrBlank()) {
                        queryErrors.add(
                            EnumerationError(
                                uri = childrenUriString,
                                displayName = null,
                                reason = "Storage provider cursor reported error: $providerError",
                                isFatal = true
                            )
                        )
                    }

                    val isLoading = try {
                        extras.getBoolean(DocumentsContract.EXTRA_LOADING, false)
                    } catch (_: Exception) {
                        false
                    }
                    if (isLoading) {
                        queryErrors.add(
                            EnumerationError(
                                uri = childrenUriString,
                                displayName = null,
                                reason = "Storage provider is still loading directory contents (partial results)",
                                isFatal = false
                            )
                        )
                    }
                }

                val idIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val modIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

                while (c.moveToNext()) {
                    val docId = if (idIdx >= 0 && !c.isNull(idIdx)) c.getString(idIdx) else null
                    val rawName = if (nameIdx >= 0 && !c.isNull(nameIdx)) c.getString(nameIdx) else null

                    if (docId.isNullOrBlank()) {
                        queryErrors.add(
                            EnumerationError(
                                uri = childrenUriString,
                                displayName = rawName,
                                reason = "Skipped directory entry with missing or blank document ID (name=${rawName ?: "unknown"})",
                                isFatal = false
                            )
                        )
                        continue
                    }

                    val displayName = rawName ?: "Unknown"
                    val mimeType = if (mimeIdx >= 0 && !c.isNull(mimeIdx)) {
                        c.getString(mimeIdx) ?: "application/octet-stream"
                    } else {
                        "application/octet-stream"
                    }
                    val isDir = mimeType == DocumentsContract.Document.MIME_TYPE_DIR

                    val sizeBytes = if (sizeIdx >= 0 && !c.isNull(sizeIdx)) {
                        c.getLong(sizeIdx).takeIf { it >= 0 }
                    } else null

                    val lastMod = if (modIdx >= 0 && !c.isNull(modIdx)) {
                        c.getLong(modIdx).takeIf { it >= 0 }
                    } else null

                    val docUri = buildDocumentUri(docId)

                    items.add(
                        EnumeratedFile(
                            documentUri = docUri,
                            documentId = docId,
                            displayName = displayName,
                            mimeType = mimeType,
                            sizeBytes = sizeBytes,
                            lastModifiedEpochMillis = lastMod,
                            isDirectory = isDir,
                            relativePath = ""
                        )
                    )
                }
            }

            return DirectoryQueryResult(items = items, errors = queryErrors)
        }
    }
}
