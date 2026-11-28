package com.alpha.repairaudit.monitoring.files

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
 * and [DocumentsContract] with resilient error handling and cycle/depth prevention.
 */
class DefaultSafFolderEnumerator(
    private val queryChildren: (Uri, String) -> List<EnumeratedFile>,
) : SafFolderEnumerator {

    override suspend fun enumerate(
        treeUri: Uri,
        maxDepth: Int,
        maxItems: Int,
        onProgress: ((itemsDiscovered: Int) -> Unit)?
    ): FolderEnumerationResult {
        currentCoroutineContext().ensureActive()

        val allFiles = mutableListOf<EnumeratedFile>()
        val errors = mutableListOf<EnumerationError>()
        var directoriesCount = 0
        var totalBytes = 0L

        val treeUriString = treeUri.toString()
        if (treeUriString.isBlank()) {
            return FolderEnumerationResult(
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
                null
            }
        } catch (e: Exception) {
            errors.add(EnumerationError(treeUriString, null, "Invalid SAF tree URI: ${e.message}", isFatal = true))
            return FolderEnumerationResult(
                rootUri = treeUriString,
                totalFilesCount = 0,
                totalDirectoriesCount = 0,
                totalSizeBytes = 0L,
                files = emptyList(),
                errors = errors,
                isComplete = false
            )
        }

        if (rootDocId == null) {
            errors.add(EnumerationError(treeUriString, null, "Could not extract root document ID from tree URI", isFatal = true))
            return FolderEnumerationResult(
                rootUri = treeUriString,
                totalFilesCount = 0,
                totalDirectoriesCount = 0,
                totalSizeBytes = 0L,
                files = emptyList(),
                errors = errors,
                isComplete = false
            )
        }

        // Queue holds pairs of (documentId, Pair(currentDepth, relativeFolderPath))
        data class QueueItem(val documentId: String, val depth: Int, val relativePath: String)

        val queue = ArrayDeque<QueueItem>()
        val visitedDocIds = mutableSetOf<String>()

        queue.add(QueueItem(rootDocId, 0, ""))
        visitedDocIds.add(rootDocId)

        while (queue.isNotEmpty()) {
            currentCoroutineContext().ensureActive()

            if (allFiles.size >= maxItems) {
                errors.add(
                    EnumerationError(
                        treeUriString,
                        null,
                        "Maximum item limit ($maxItems) reached during enumeration"
                    )
                )
                break
            }

            val (currentDocId, currentDepth, currentRelativePath) = queue.removeFirst()
            if (currentDepth >= maxDepth) {
                errors.add(
                    EnumerationError(
                        treeUriString,
                        currentRelativePath,
                        "Maximum directory recursion depth ($maxDepth) reached for folder: $currentRelativePath"
                    )
                )
                continue
            }

            val children = try {
                queryChildren(treeUri, currentDocId)
            } catch (ce: CancellationException) {
                throw ce
            } catch (secEx: SecurityException) {
                errors.add(
                    EnumerationError(
                        currentDocId,
                        currentRelativePath,
                        "Access revoked or permission denied: ${secEx.localizedMessage ?: "SecurityException"}"
                    )
                )
                emptyList()
            } catch (ex: Exception) {
                errors.add(
                    EnumerationError(
                        currentDocId,
                        currentRelativePath,
                        "Error listing directory contents: ${ex.localizedMessage ?: "Unknown error"}"
                    )
                )
                emptyList()
            }

            for (child in children) {
                currentCoroutineContext().ensureActive()

                val childRelativePath = if (currentRelativePath.isEmpty()) {
                    child.displayName
                } else {
                    "$currentRelativePath/${child.displayName}"
                }

                val resolvedChild = child.copy(relativePath = childRelativePath)

                if (resolvedChild.isDirectory) {
                    directoriesCount++
                    // Cycle detection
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
                    allFiles.add(resolvedChild)
                    resolvedChild.sizeBytes?.let { if (it > 0) totalBytes += it }
                    onProgress?.invoke(allFiles.size)
                }

                if (allFiles.size >= maxItems) break
            }
        }

        return FolderEnumerationResult(
            rootUri = treeUriString,
            totalFilesCount = allFiles.size,
            totalDirectoriesCount = directoriesCount,
            totalSizeBytes = totalBytes,
            files = allFiles,
            errors = errors,
            isComplete = (errors.none { it.isFatal }) && (allFiles.size < maxItems)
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
                queryChildren = { treeUri, parentDocId ->
                    queryChildrenFromResolver(contentResolver, treeUri, parentDocId)
                }
            )
        }

        /**
         * Queries the immediate children of a parent document within a SAF tree URI using ContentResolver.
         */
        internal fun queryChildrenFromResolver(
            contentResolver: ContentResolver,
            treeUri: Uri,
            parentDocId: String
        ): List<EnumeratedFile> {
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
            val items = mutableListOf<EnumeratedFile>()

            contentResolver.query(
                childrenUri,
                PROJECTION,
                null,
                null,
                null
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

                while (cursor.moveToNext()) {
                    val docId = if (idIdx >= 0) cursor.getString(idIdx) else null
                    if (docId.isNullOrBlank()) continue

                    val displayName = if (nameIdx >= 0) cursor.getString(nameIdx) ?: "Unknown" else "Unknown"
                    val mimeType = if (mimeIdx >= 0) cursor.getString(mimeIdx) ?: "application/octet-stream" else "application/octet-stream"
                    val isDir = mimeType == DocumentsContract.Document.MIME_TYPE_DIR

                    val sizeBytes = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        cursor.getLong(sizeIdx).takeIf { it >= 0 }
                    } else null

                    val lastMod = if (modIdx >= 0 && !cursor.isNull(modIdx)) {
                        cursor.getLong(modIdx).takeIf { it >= 0 }
                    } else null

                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId).toString()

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

            return items
        }
    }
}
