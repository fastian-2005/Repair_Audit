package com.alpha.repairaudit.monitoring.files

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreItem

/**
 * Normalized file metadata gathered across SAF providers and MediaStore collections (B6.3).
 */
data class CollectedFileMetadata(
    val documentUri: String,
    val providerItemId: String?,
    val displayName: String?,
    val providerAuthority: String?,
    val location: String?,
    val relativePath: String? = null,
    val mimeType: String?,
    val sizeBytes: Long?,
    val createdAtEpochMillis: Long?,
    val modifiedAtEpochMillis: Long?,
    val isDirectory: Boolean = false,
    val accessStatus: FileAccessStatus = FileAccessStatus.READABLE,
    val failureDetails: String? = null
) {
    fun toFileMetadata(): FileMetadata = FileMetadata(
        documentUri = documentUri,
        documentId = providerItemId ?: "",
        displayName = displayName,
        mimeType = mimeType,
        sizeBytes = sizeBytes,
        createdAtEpochMillis = createdAtEpochMillis,
        modifiedAtEpochMillis = modifiedAtEpochMillis,
        isDirectory = isDirectory,
        providerAuthority = providerAuthority,
        accessStatus = accessStatus,
        failureDetails = failureDetails
    )
}

/**
 * Reusable metadata collector that extracts filename, provider/location, MIME type, size,
 * and available timestamps for discovered SAF and MediaStore files (B6.3).
 */
class FileMetadataCollector(
    private val queryUriMetadata: (Uri) -> CollectedFileMetadata? = { null },
    private val parseUri: (String) -> Uri? = {
        try {
            Uri.parse(it)
        } catch (_: Exception) {
            null
        }
    }
) {

    /**
     * Collects normalized metadata for a discovered SAF [EnumeratedFile].
     */
    fun collectFromEnumeratedFile(file: EnumeratedFile): CollectedFileMetadata {
        val parsed = file.documentUri.takeIf { it.isNotBlank() }?.let(parseUri)
        val authority = parsed?.authority
        val location = file.relativePath.ifBlank { file.documentUri }
        return CollectedFileMetadata(
            documentUri = file.documentUri,
            providerItemId = file.documentId.ifBlank { null },
            displayName = file.displayName.ifBlank { null },
            providerAuthority = authority,
            location = location,
            relativePath = file.relativePath.takeIf { it.isNotBlank() },
            mimeType = file.mimeType.ifBlank { null },
            sizeBytes = file.sizeBytes?.takeIf { it >= 0L },
            createdAtEpochMillis = null, // SAF DocumentsContract does not provide a portable creation timestamp
            modifiedAtEpochMillis = file.lastModifiedEpochMillis?.takeIf { it >= 0L },
            isDirectory = file.isDirectory,
            accessStatus = FileAccessStatus.READABLE
        )
    }

    /**
     * Collects normalized metadata for a discovered [MediaStoreItem].
     */
    fun collectFromMediaStoreItem(item: MediaStoreItem): CollectedFileMetadata {
        val parsed = item.documentUri.takeIf { it.isNotBlank() }?.let(parseUri)
        val authority = parsed?.authority ?: "media"
        val location = when {
            !item.relativePath.isNullOrBlank() && !item.displayName.isNullOrBlank() ->
                "${item.relativePath.trimEnd('/')}/${item.displayName}"
            !item.relativePath.isNullOrBlank() -> item.relativePath
            else -> item.documentUri
        }
        return CollectedFileMetadata(
            documentUri = item.documentUri,
            providerItemId = item.mediaId?.ifBlank { null },
            displayName = item.displayName?.ifBlank { null },
            providerAuthority = authority,
            location = location,
            relativePath = item.relativePath?.takeIf { it.isNotBlank() },
            mimeType = item.mimeType?.ifBlank { null },
            sizeBytes = item.sizeBytes?.takeIf { it >= 0L },
            createdAtEpochMillis = item.dateAddedEpochMillis?.takeIf { it >= 0L },
            modifiedAtEpochMillis = item.dateModifiedEpochMillis?.takeIf { it >= 0L },
            isDirectory = false,
            accessStatus = item.accessStatus,
            failureDetails = item.failureDetails
        )
    }

    /**
     * Collects metadata directly from a content/document [Uri], preserving provider authority
     * and any available fields even if the provider query fails or returns partial columns.
     */
    fun collectFromUri(uri: Uri, documentIdFallback: String = ""): CollectedFileMetadata {
        val queried = try {
            queryUriMetadata(uri)
        } catch (secEx: SecurityException) {
            return CollectedFileMetadata(
                documentUri = uri.toString(),
                providerItemId = documentIdFallback.ifBlank { null },
                displayName = extractNameFallback(uri),
                providerAuthority = uri.authority,
                location = uri.toString(),
                mimeType = null,
                sizeBytes = null,
                createdAtEpochMillis = null,
                modifiedAtEpochMillis = null,
                accessStatus = FileAccessStatus.PERMISSION_DENIED,
                failureDetails = secEx.localizedMessage ?: "Permission denied reading metadata"
            )
        } catch (ex: Exception) {
            return CollectedFileMetadata(
                documentUri = uri.toString(),
                providerItemId = documentIdFallback.ifBlank { null },
                displayName = extractNameFallback(uri),
                providerAuthority = uri.authority,
                location = uri.toString(),
                mimeType = null,
                sizeBytes = null,
                createdAtEpochMillis = null,
                modifiedAtEpochMillis = null,
                accessStatus = FileAccessStatus.PROVIDER_UNAVAILABLE,
                failureDetails = ex.localizedMessage ?: "Metadata provider unavailable"
            )
        }

        if (queried != null) return queried

        val docId = documentIdFallback.ifBlank { uri.lastPathSegment ?: "unknown" }
        return CollectedFileMetadata(
            documentUri = uri.toString(),
            providerItemId = docId,
            displayName = extractNameFallback(uri),
            providerAuthority = uri.authority,
            location = uri.toString(),
            mimeType = null,
            sizeBytes = null,
            createdAtEpochMillis = null,
            modifiedAtEpochMillis = null,
            accessStatus = FileAccessStatus.UNKNOWN
        )
    }

    private fun extractNameFallback(uri: Uri): String? =
        uri.lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/')?.ifBlank { null }

    companion object {
        fun create(context: Context): FileMetadataCollector {
            val contentResolver = context.contentResolver
            return FileMetadataCollector(
                queryUriMetadata = { uri -> queryFromResolver(contentResolver, uri) }
            )
        }

        internal fun queryFromResolver(
            contentResolver: ContentResolver,
            uri: Uri,
            sdkVersion: Int = Build.VERSION.SDK_INT
        ): CollectedFileMetadata? {
            return try {
                contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    if (!cursor.moveToFirst()) return@use null

                    val docId = cursor.getStringOrNull(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                        ?: cursor.getStringOrNull(MediaStore.MediaColumns._ID)
                    val displayName = cursor.getStringOrNull(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                        ?: cursor.getStringOrNull(OpenableColumns.DISPLAY_NAME)
                    val mimeType = cursor.getStringOrNull(DocumentsContract.Document.COLUMN_MIME_TYPE)
                        ?: cursor.getStringOrNull(MediaStore.MediaColumns.MIME_TYPE)
                        ?: try { contentResolver.getType(uri) } catch (_: Exception) { null }
                    val sizeBytes = cursor.getLongOrNull(DocumentsContract.Document.COLUMN_SIZE)
                        ?: cursor.getLongOrNull(OpenableColumns.SIZE)
                    val modifiedMillis = cursor.getLongOrNull(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                        ?: cursor.getLongOrNull(MediaStore.MediaColumns.DATE_MODIFIED)?.let { it * 1000L }
                    val createdMillis = cursor.getLongOrNull(MediaStore.MediaColumns.DATE_ADDED)
                        ?.let { it * 1000L }
                    val relPath = if (sdkVersion >= Build.VERSION_CODES.Q) {
                        cursor.getStringOrNull(MediaStore.MediaColumns.RELATIVE_PATH)
                    } else {
                        null
                    }
                    val location = when {
                        !relPath.isNullOrBlank() && !displayName.isNullOrBlank() ->
                            "${relPath.trimEnd('/')}/$displayName"
                        !relPath.isNullOrBlank() -> relPath
                        else -> uri.toString()
                    }

                    CollectedFileMetadata(
                        documentUri = uri.toString(),
                        providerItemId = docId?.ifBlank { null },
                        displayName = displayName?.ifBlank { null },
                        providerAuthority = uri.authority,
                        location = location,
                        relativePath = relPath?.takeIf { it.isNotBlank() },
                        mimeType = mimeType?.ifBlank { null },
                        sizeBytes = sizeBytes?.takeIf { it >= 0L },
                        createdAtEpochMillis = createdMillis?.takeIf { it >= 0L },
                        modifiedAtEpochMillis = modifiedMillis?.takeIf { it >= 0L },
                        isDirectory = mimeType == DocumentsContract.Document.MIME_TYPE_DIR,
                        accessStatus = FileAccessStatus.READABLE
                    )
                }
            } catch (secEx: SecurityException) {
                CollectedFileMetadata(
                    documentUri = uri.toString(),
                    providerItemId = null,
                    displayName = null,
                    providerAuthority = uri.authority,
                    location = uri.toString(),
                    mimeType = null,
                    sizeBytes = null,
                    createdAtEpochMillis = null,
                    modifiedAtEpochMillis = null,
                    accessStatus = FileAccessStatus.PERMISSION_DENIED,
                    failureDetails = secEx.localizedMessage
                )
            } catch (ex: Exception) {
                CollectedFileMetadata(
                    documentUri = uri.toString(),
                    providerItemId = null,
                    displayName = null,
                    providerAuthority = uri.authority,
                    location = uri.toString(),
                    mimeType = null,
                    sizeBytes = null,
                    createdAtEpochMillis = null,
                    modifiedAtEpochMillis = null,
                    accessStatus = FileAccessStatus.PROVIDER_UNAVAILABLE,
                    failureDetails = ex.localizedMessage
                )
            }
        }

        private fun android.database.Cursor.getStringOrNull(column: String): String? {
            val idx = getColumnIndex(column)
            if (idx < 0 || isNull(idx)) return null
            return getString(idx)
        }

        private fun android.database.Cursor.getLongOrNull(column: String): Long? {
            val idx = getColumnIndex(column)
            if (idx < 0 || isNull(idx)) return null
            return getLong(idx)
        }
    }
}
