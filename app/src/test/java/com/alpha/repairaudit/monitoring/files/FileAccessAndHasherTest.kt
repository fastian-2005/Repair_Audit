package com.alpha.repairaudit.monitoring.files

import android.net.TestUri
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.Sha256Hex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.security.MessageDigest

class FileAccessAndHasherTest {

    private fun sha256Of(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        return digest.digest(bytes).joinToString("") { "%02x".format(it) }
    }

    @Test
    fun hashFile_emptyStream_returnsSuccessWithKnownStandardEmptySha256Vector() = runBlocking {
        val emptyBytes = ByteArray(0)
        val knownEmptySha256Vector = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"

        val hasher = FileAccessAndHasher(
            openInputStream = { ByteArrayInputStream(emptyBytes) },
            ioDispatcher = Dispatchers.Unconfined
        )

        val uri = TestUri("content://test/empty")
        val result = hasher.hashFile(uri)

        assertEquals(FileHashStatus.SUCCESS, result.hashStatus)
        assertEquals(FileAccessStatus.READABLE, result.accessStatus)
        assertEquals(0L, result.bytesRead)
        assertEquals(knownEmptySha256Vector, result.sha256)
        assertTrue(Sha256Hex.isValid(result.sha256!!))
    }

    @Test
    fun hashFile_validContent_computesExactSha256Incremental() = runBlocking {
        val sampleText = "Repair-Session-Audit-Forensic-Integrity-Test-Payload".toByteArray(Charsets.UTF_8)
        val expectedHash = sha256Of(sampleText)

        val hasher = FileAccessAndHasher(
            openInputStream = { ByteArrayInputStream(sampleText) },
            ioDispatcher = Dispatchers.Unconfined
        )

        val uri = TestUri("content://test/payload.txt")
        var reportedBytes = 0L
        val result = hasher.hashFile(uri, expectedSizeBytes = sampleText.size.toLong()) { bytes ->
            reportedBytes = bytes
        }

        assertEquals(FileHashStatus.SUCCESS, result.hashStatus)
        assertEquals(FileAccessStatus.READABLE, result.accessStatus)
        assertEquals(sampleText.size.toLong(), result.bytesRead)
        assertEquals(sampleText.size.toLong(), reportedBytes)
        assertEquals(expectedHash, result.sha256)
        assertTrue(Sha256Hex.isValid(result.sha256!!))
    }

    @Test
    fun hashFile_nullInputStream_returnsProviderUnavailable() = runBlocking {
        val hasher = FileAccessAndHasher(
            openInputStream = { null },
            ioDispatcher = Dispatchers.Unconfined
        )

        val uri = TestUri("content://test/missing")
        val result = hasher.hashFile(uri)

        assertEquals(FileHashStatus.PROVIDER_UNAVAILABLE, result.hashStatus)
        assertEquals(FileAccessStatus.PROVIDER_UNAVAILABLE, result.accessStatus)
        assertNull(result.sha256)
        assertEquals(0L, result.bytesRead)
    }

    @Test
    fun hashFile_securityException_returnsPermissionDenied() = runBlocking {
        val hasher = FileAccessAndHasher(
            openInputStream = { throw SecurityException("Permission revoked by owner") },
            ioDispatcher = Dispatchers.Unconfined
        )

        val uri = TestUri("content://test/restricted")
        val result = hasher.hashFile(uri)

        assertEquals(FileHashStatus.PERMISSION_DENIED, result.hashStatus)
        assertEquals(FileAccessStatus.PERMISSION_DENIED, result.accessStatus)
        assertNull(result.sha256)
        assertTrue(result.details?.contains("Permission revoked") == true)
    }

    @Test
    fun hashFile_offlineCloudFile_returnsCloudItemOffline() = runBlocking {
        val hasher = FileAccessAndHasher(
            openInputStream = { throw FileNotFoundException("Item is not available offline in cloud storage") },
            ioDispatcher = Dispatchers.Unconfined
        )

        val uri = TestUri("content://com.google.android.apps.docs.storage/cloudDoc")
        val result = hasher.hashFile(uri)

        assertEquals(FileHashStatus.CLOUD_ITEM_OFFLINE, result.hashStatus)
        assertEquals(FileAccessStatus.CLOUD_ITEM_OFFLINE, result.accessStatus)
        assertNull(result.sha256)
    }

    @Test
    fun hashFile_ioErrorDuringRead_returnsReadError() = runBlocking {
        val failingStream = object : ByteArrayInputStream("test".toByteArray()) {
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                throw IOException("Simulated disk read error")
            }
        }

        val hasher = FileAccessAndHasher(
            openInputStream = { failingStream },
            ioDispatcher = Dispatchers.Unconfined
        )

        val uri = TestUri("content://test/corrupt")
        val result = hasher.hashFile(uri)

        assertEquals(FileHashStatus.READ_ERROR, result.hashStatus)
        assertEquals(FileAccessStatus.READ_ERROR, result.accessStatus)
        assertNull(result.sha256)
    }

    @Test
    fun hashFile_sizeChangesDuringHashing_returnsFileChangedDuringHashing() = runBlocking {
        val content = "InitialContent".toByteArray()
        val hasher = FileAccessAndHasher(
            openInputStream = { ByteArrayInputStream(content) },
            ioDispatcher = Dispatchers.Unconfined
        )

        val uri = TestUri("content://test/concurrent")
        val result = hasher.hashFile(uri, expectedSizeBytes = 50L)

        assertEquals(FileHashStatus.FILE_CHANGED_DURING_HASHING, result.hashStatus)
        assertNull(result.sha256)
    }

    @Test
    fun inspectFile_directory_doesNotAttemptHash() = runBlocking {
        val dir = EnumeratedFile(
            documentUri = "content://test/dir",
            documentId = "dir1",
            displayName = "Pictures",
            mimeType = "vnd.android.document/directory",
            sizeBytes = null,
            lastModifiedEpochMillis = 1000L,
            isDirectory = true,
            relativePath = "Pictures"
        )

        var streamOpened = false
        val hasher = FileAccessAndHasher(
            openInputStream = { streamOpened = true; null },
            ioDispatcher = Dispatchers.Unconfined
        )

        val inspected = hasher.inspectFile(dir)

        assertFalse("Stream must not be opened for a directory", streamOpened)
        assertTrue(inspected.metadata.isDirectory)
        assertEquals(FileHashStatus.NOT_ATTEMPTED, inspected.hashResult.hashStatus)
        assertEquals(FileAccessStatus.READABLE, inspected.hashResult.accessStatus)
        assertNull(inspected.hashResult.sha256)
    }

    @Test
    fun inspectFile_regularFile_extractsMetadataAndHashes() = runBlocking {
        val data = "File contents for inspection".toByteArray()
        val expectedHash = sha256Of(data)
        val file = EnumeratedFile(
            documentUri = "content://test/doc.pdf",
            documentId = "doc1",
            displayName = "doc.pdf",
            mimeType = "application/pdf",
            sizeBytes = data.size.toLong(),
            lastModifiedEpochMillis = 5000L,
            isDirectory = false,
            relativePath = "doc.pdf"
        )

        val hasher = FileAccessAndHasher(
            openInputStream = { ByteArrayInputStream(data) },
            parseUri = { TestUri(it) },
            ioDispatcher = Dispatchers.Unconfined
        )

        val inspected = hasher.inspectFile(file)

        assertEquals("doc.pdf", inspected.metadata.displayName)
        assertEquals("application/pdf", inspected.metadata.mimeType)
        assertEquals(data.size.toLong(), inspected.metadata.sizeBytes)
        assertEquals(FileHashStatus.SUCCESS, inspected.hashResult.hashStatus)
        assertEquals(expectedHash, inspected.hashResult.sha256)
        assertTrue(Sha256Hex.isValid(inspected.hashResult.sha256!!))
    }
}
