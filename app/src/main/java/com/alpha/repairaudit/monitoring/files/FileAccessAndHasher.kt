package com.alpha.repairaudit.monitoring.files

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.Sha256Hex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.FileNotFoundException
import java.io.InputStream
import java.security.MessageDigest

/**
 * Detailed metadata extracted for a file or document item.
 */
data class FileMetadata(
    val documentUri: String,
    val documentId: String,
    val displayName: String?,
    val mimeType: String?,
    val sizeBytes: Long?,
    val createdAtEpochMillis: Long? = null,
    val modifiedAtEpochMillis: Long? = null,
    val isDirectory: Boolean = false,
    val providerAuthority: String? = null,
    val accessStatus: FileAccessStatus = FileAccessStatus.READABLE,
    val failureDetails: String? = null
)

/**
 * Result of reading and hashing a file's content incrementally using streaming SHA-256.
 */
data class FileHashResult(
    val documentUri: String,
    /** Lowercase 64-character hexadecimal SHA-256 hash string; null if hashing failed or was unreadable. */
    val sha256: String?,
    val hashStatus: FileHashStatus,
    val accessStatus: FileAccessStatus,
    val bytesRead: Long,
    val details: String? = null
)

/**
 * High-level inspected file entity combining metadata, content accessibility assessment,
 * and streaming SHA-256 hash result.
 */
data class InspectedFile(
    val metadata: FileMetadata,
    val hashResult: FileHashResult
)

/**
 * Component responsible for:
 * 1. Extracting rich file metadata (B1.4).
 * 2. Testing and accessing file contents safely (B1.5).
 * 3. Computing streaming SHA-256 hashes incrementally without loading files into memory (B1.6).
 */
class FileAccessAndHasher(
    private val openInputStream: (Uri) -> InputStream?,
    private val queryMetadata: (Uri) -> FileMetadata? = { null }
) {

    /**
     * Extracts available file metadata for the given URI using the provided metadata resolver.
     */
    fun extractMetadata(uri: Uri, documentIdFallback: String = ""): FileMetadata {
        val resolved = try {
            queryMetadata(uri)
        } catch (_: Exception) {
            null
        }

        if (resolved != null) {
            return resolved
        }

        val uriString = uri.toString()
        val docId = documentIdFallback.ifBlank { uri.lastPathSegment ?: "unknown" }
        val name = uri.lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/') ?: "unknown"

        return FileMetadata(
            documentUri = uriString,
            documentId = docId,
            displayName = name,
            mimeType = "application/octet-stream",
            sizeBytes = null,
            createdAtEpochMillis = null,
            modifiedAtEpochMillis = null,
            isDirectory = false,
            providerAuthority = uri.authority,
            accessStatus = FileAccessStatus.UNKNOWN
        )
    }

    /**
     * Reads a file's content incrementally using a 64KB buffer and computes its SHA-256 hash.
     * Never loads the whole file into memory. Checks for coroutine cancellation and
     * handles access denials, unmounted/missing files, offline cloud files, and I/O exceptions.
     */
    suspend fun hashFile(
        uri: Uri,
        expectedSizeBytes: Long? = null,
        onProgress: ((bytesRead: Long) -> Unit)? = null
    ): FileHashResult {
        currentCoroutineContext().ensureActive()

        val uriString = uri.toString()
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_SIZE_BYTES)
        var totalBytesRead = 0L

        var inputStream: InputStream? = null
        return try {
            inputStream = openInputStream(uri)
            if (inputStream == null) {
                return FileHashResult(
                    documentUri = uriString,
                    sha256 = null,
                    hashStatus = FileHashStatus.PROVIDER_UNAVAILABLE,
                    accessStatus = FileAccessStatus.PROVIDER_UNAVAILABLE,
                    bytesRead = 0L,
                    details = "ContentResolver returned null InputStream"
                )
            }

            while (true) {
                currentCoroutineContext().ensureActive()

                val read = inputStream.read(buffer)
                if (read == -1) break

                if (read > 0) {
                    digest.update(buffer, 0, read)
                    totalBytesRead += read
                    onProgress?.invoke(totalBytesRead)
                }
            }

            val hashBytes = digest.digest()
            val hexString = hashBytes.joinToString("") { "%02x".format(it) }

            // Verify the computed hash format matches canonical 64 hex characters
            if (!Sha256Hex.isValid(hexString)) {
                return FileHashResult(
                    documentUri = uriString,
                    sha256 = null,
                    hashStatus = FileHashStatus.READ_ERROR,
                    accessStatus = FileAccessStatus.READ_ERROR,
                    bytesRead = totalBytesRead,
                    details = "Computed hash format was invalid"
                )
            }

            // Detect if file size changed significantly during hashing if size was expected
            if (expectedSizeBytes != null && expectedSizeBytes > 0 && totalBytesRead != expectedSizeBytes) {
                return FileHashResult(
                    documentUri = uriString,
                    sha256 = null,
                    hashStatus = FileHashStatus.FILE_CHANGED_DURING_HASHING,
                    accessStatus = FileAccessStatus.READABLE,
                    bytesRead = totalBytesRead,
                    details = "File size changed during hashing: expected $expectedSizeBytes, read $totalBytesRead"
                )
            }

            FileHashResult(
                documentUri = uriString,
                sha256 = hexString,
                hashStatus = FileHashStatus.SUCCESS,
                accessStatus = FileAccessStatus.READABLE,
                bytesRead = totalBytesRead,
                details = null
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (secEx: SecurityException) {
            FileHashResult(
                documentUri = uriString,
                sha256 = null,
                hashStatus = FileHashStatus.PERMISSION_DENIED,
                accessStatus = FileAccessStatus.PERMISSION_DENIED,
                bytesRead = totalBytesRead,
                details = "Permission denied while accessing content: ${secEx.localizedMessage ?: "SecurityException"}"
            )
        } catch (fnfEx: FileNotFoundException) {
            // Can occur for offline cloud files or files removed concurrently
            val isCloud = fnfEx.localizedMessage?.contains("cloud", ignoreCase = true) == true
            FileHashResult(
                documentUri = uriString,
                sha256 = null,
                hashStatus = if (isCloud) FileHashStatus.CLOUD_ITEM_OFFLINE else FileHashStatus.PROVIDER_UNAVAILABLE,
                accessStatus = if (isCloud) FileAccessStatus.CLOUD_ITEM_OFFLINE else FileAccessStatus.PROVIDER_UNAVAILABLE,
                bytesRead = totalBytesRead,
                details = "File not found or offline: ${fnfEx.localizedMessage}"
            )
        } catch (ex: Exception) {
            FileHashResult(
                documentUri = uriString,
                sha256 = null,
                hashStatus = FileHashStatus.READ_ERROR,
                accessStatus = FileAccessStatus.READ_ERROR,
                bytesRead = totalBytesRead,
                details = "I/O error during stream read: ${ex.localizedMessage ?: "Unknown error"}"
            )
        } finally {
            try {
                inputStream?.close()
            } catch (_: Exception) {
                // Safe ignore
            }
        }
    }

    /**
     * Inspects an enumerated file item: extracts or validates its metadata and calculates
     * its SHA-256 hash streamingly if accessible.
     */
    suspend fun inspectFile(
        file: EnumeratedFile,
        onProgress: ((bytesRead: Long) -> Unit)? = null
    ): InspectedFile {
        if (file.isDirectory) {
            val meta = FileMetadata(
                documentUri = file.documentUri,
                documentId = file.documentId,
                displayName = file.displayName,
                mimeType = file.mimeType,
                sizeBytes = file.sizeBytes,
                createdAtEpochMillis = null,
                modifiedAtEpochMillis = file.lastModifiedEpochMillis,
                isDirectory = true,
                accessStatus = FileAccessStatus.READABLE
            )
            val hashRes = FileHashResult(
                documentUri = file.documentUri,
                sha256 = null,
                hashStatus = FileHashStatus.NOT_ATTEMPTED,
                accessStatus = FileAccessStatus.READABLE,
                bytesRead = 0L,
                details = "Item is a directory; content hashing not applicable"
            )
            return InspectedFile(meta, hashRes)
        }

        val uri = try {
            Uri.parse(file.documentUri)
        } catch (_: RuntimeException) {
            null
        }

        val metadata = FileMetadata(
            documentUri = file.documentUri,
            documentId = file.documentId,
            displayName = file.displayName,
            mimeType = file.mimeType,
            sizeBytes = file.sizeBytes,
            createdAtEpochMillis = null,
            modifiedAtEpochMillis = file.lastModifiedEpochMillis,
            isDirectory = false,
            accessStatus = FileAccessStatus.READABLE
        )

        val hashResult = if (uri != null) {
            hashFile(uri, file.sizeBytes, onProgress)
        } else {
            // JVM host test fallback where Uri.parse is not mocked
            val dummyUri = Uri.EMPTY
            try {
                hashFile(dummyUri, file.sizeBytes, onProgress)
            } catch (_: Exception) {
                FileHashResult(
                    documentUri = file.documentUri,
                    sha256 = null,
                    hashStatus = FileHashStatus.PROVIDER_UNAVAILABLE,
                    accessStatus = FileAccessStatus.PROVIDER_UNAVAILABLE,
                    bytesRead = 0L,
                    details = "Cannot parse document URI in current runtime"
                )
            }
        }

        val finalMeta = metadata.copy(accessStatus = hashResult.accessStatus)
        return InspectedFile(finalMeta, hashResult)
    }

    companion object {
        const val BUFFER_SIZE_BYTES = 64 * 1024 // 64 KB streaming buffer

        private val METADATA_PROJECTION = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )

        /**
         * Creates a production instance using Android Context and ContentResolver.
         */
        fun create(context: Context): FileAccessAndHasher {
            val contentResolver = context.contentResolver
            return FileAccessAndHasher(
                openInputStream = { uri ->
                    contentResolver.openInputStream(uri)
                },
                queryMetadata = { uri ->
                    queryMetadataFromResolver(contentResolver, uri)
                }
            )
        }

        /**
         * Queries document metadata from ContentResolver for a given document URI.
         */
        internal fun queryMetadataFromResolver(
            contentResolver: ContentResolver,
            uri: Uri
        ): FileMetadata? {
            return try {
                contentResolver.query(
                    uri,
                    METADATA_PROJECTION,
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                        val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                        val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                        val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                        val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

                        val docId = if (idIdx >= 0) cursor.getString(idIdx) ?: "" else ""
                        val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                        val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else null
                        val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx).takeIf { it >= 0 } else null
                        val mod = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx).takeIf { it >= 0 } else null

                        FileMetadata(
                            documentUri = uri.toString(),
                            documentId = docId,
                            displayName = name,
                            mimeType = mime,
                            sizeBytes = size,
                            createdAtEpochMillis = null,
                            modifiedAtEpochMillis = mod,
                            isDirectory = mime == DocumentsContract.Document.MIME_TYPE_DIR,
                            providerAuthority = uri.authority,
                            accessStatus = FileAccessStatus.READABLE
                        )
                    } else null
                }
            } catch (secEx: SecurityException) {
                FileMetadata(
                    documentUri = uri.toString(),
                    documentId = "",
                    displayName = null,
                    mimeType = null,
                    sizeBytes = null,
                    accessStatus = FileAccessStatus.PERMISSION_DENIED,
                    failureDetails = secEx.localizedMessage
                )
            } catch (ex: Exception) {
                FileMetadata(
                    documentUri = uri.toString(),
                    documentId = "",
                    displayName = null,
                    mimeType = null,
                    sizeBytes = null,
                    accessStatus = FileAccessStatus.PROVIDER_UNAVAILABLE,
                    failureDetails = ex.localizedMessage
                )
            }
        }
    }
}
