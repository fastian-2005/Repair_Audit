package com.alpha.repairaudit.monitoring.files

import android.net.TestUri
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.monitoring.files.mediastore.MediaCategory
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for [FileMetadataCollector] (B6.3) verifying that filename, provider/location,
 * MIME type, size, and available timestamps are gathered for each discovered file type.
 */
class FileMetadataCollectorTest {

    // ── collectFromEnumeratedFile (SAF) ──────────────────────────────────────

    @Test
    fun collectFromEnumeratedFile_regularFile_allFieldsPresent() {
        val file = EnumeratedFile(
            documentUri = "content://com.android.externalstorage.documents/document/primary%3ADocuments%2Freport.pdf",
            documentId = "primary:Documents/report.pdf",
            displayName = "report.pdf",
            mimeType = "application/pdf",
            sizeBytes = 102_400L,
            lastModifiedEpochMillis = 1_700_000_000_000L,
            isDirectory = false,
            relativePath = "Documents/report.pdf"
        )
        val collector = FileMetadataCollector(parseUri = { TestUri(it) })
        val meta = collector.collectFromEnumeratedFile(file)

        assertEquals(file.documentUri, meta.documentUri)
        assertEquals("primary:Documents/report.pdf", meta.providerItemId)
        assertEquals("report.pdf", meta.displayName)
        assertEquals("application/pdf", meta.mimeType)
        assertEquals(102_400L, meta.sizeBytes)
        assertEquals(1_700_000_000_000L, meta.modifiedAtEpochMillis)
        // SAF does not provide a portable creation timestamp
        assertNull(meta.createdAtEpochMillis)
        assertEquals("Documents/report.pdf", meta.location)
        assertEquals(FileAccessStatus.READABLE, meta.accessStatus)
        assertNull(meta.failureDetails)
    }

    @Test
    fun collectFromEnumeratedFile_directory_isDirectoryFlagSet() {
        val dir = EnumeratedFile(
            documentUri = "content://com.android.externalstorage.documents/document/primary%3APictures",
            documentId = "primary:Pictures",
            displayName = "Pictures",
            mimeType = "vnd.android.document/directory",
            sizeBytes = null,
            lastModifiedEpochMillis = 1_700_000_000_000L,
            isDirectory = true,
            relativePath = "Pictures"
        )
        val collector = FileMetadataCollector(parseUri = { TestUri(it) })
        val meta = collector.collectFromEnumeratedFile(dir)

        assertTrue(meta.isDirectory)
        assertEquals("Pictures", meta.displayName)
        assertNull(meta.sizeBytes)
    }

    @Test
    fun collectFromEnumeratedFile_blankDisplayName_yieldsNull() {
        val file = EnumeratedFile(
            documentUri = "content://test/doc1",
            documentId = "doc1",
            displayName = "",          // blank
            mimeType = "text/plain",
            sizeBytes = 50L,
            lastModifiedEpochMillis = null,
            isDirectory = false,
            relativePath = ""
        )
        val collector = FileMetadataCollector(parseUri = { TestUri(it) })
        val meta = collector.collectFromEnumeratedFile(file)

        assertNull("Blank displayName must yield null", meta.displayName)
    }

    @Test
    fun collectFromEnumeratedFile_negativeSizeFiltered() {
        val file = EnumeratedFile(
            documentUri = "content://test/negsize",
            documentId = "negsize",
            displayName = "neg.txt",
            mimeType = "text/plain",
            sizeBytes = -1L,
            lastModifiedEpochMillis = null,
            isDirectory = false,
            relativePath = "neg.txt"
        )
        val collector = FileMetadataCollector(parseUri = { TestUri(it) })
        val meta = collector.collectFromEnumeratedFile(file)
        assertNull("Negative sizeBytes must be filtered to null", meta.sizeBytes)
    }

    // ── collectFromMediaStoreItem ────────────────────────────────────────────

    @Test
    fun collectFromMediaStoreItem_allFieldsPresent() {
        val item = MediaStoreItem(
            documentUri = "content://media/external/images/media/42",
            mediaId = "42",
            displayName = "photo.jpg",
            mimeType = "image/jpeg",
            sizeBytes = 2_048_000L,
            dateModifiedEpochMillis = 1_700_001_000_000L,
            dateAddedEpochMillis = 1_700_000_000_000L,
            category = MediaCategory.IMAGES,
            relativePath = "DCIM/Camera/"
        )
        val collector = FileMetadataCollector(parseUri = { TestUri(it) })
        val meta = collector.collectFromMediaStoreItem(item)

        assertEquals("content://media/external/images/media/42", meta.documentUri)
        assertEquals("42", meta.providerItemId)
        assertEquals("photo.jpg", meta.displayName)
        assertEquals("image/jpeg", meta.mimeType)
        assertEquals(2_048_000L, meta.sizeBytes)
        assertEquals(1_700_001_000_000L, meta.modifiedAtEpochMillis)
        assertEquals(1_700_000_000_000L, meta.createdAtEpochMillis)
        // location = relativePath trimmed + "/" + displayName
        assertEquals("DCIM/Camera/photo.jpg", meta.location)
        assertEquals(FileAccessStatus.READABLE, meta.accessStatus)
        assertNull(meta.isDirectory.takeIf { it })
    }

    @Test
    fun collectFromMediaStoreItem_noRelativePath_locationFallsBackToUri() {
        val item = MediaStoreItem(
            documentUri = "content://media/external/images/media/99",
            mediaId = "99",
            displayName = null,
            mimeType = "image/png",
            sizeBytes = null,
            dateModifiedEpochMillis = null,
            dateAddedEpochMillis = null,
            category = MediaCategory.IMAGES,
            relativePath = null    // no path
        )
        val collector = FileMetadataCollector(parseUri = { TestUri(it) })
        val meta = collector.collectFromMediaStoreItem(item)

        assertEquals("content://media/external/images/media/99", meta.location)
        assertNull(meta.displayName)
        assertNull(meta.sizeBytes)
        assertNull(meta.createdAtEpochMillis)
    }

    @Test
    fun collectFromMediaStoreItem_permissionDeniedAccessStatus_propagated() {
        val item = MediaStoreItem(
            documentUri = "content://media/external/images/media/77",
            mediaId = "77",
            displayName = "denied.jpg",
            mimeType = "image/jpeg",
            sizeBytes = null,
            dateModifiedEpochMillis = null,
            dateAddedEpochMillis = null,
            category = MediaCategory.IMAGES,
            accessStatus = FileAccessStatus.PERMISSION_DENIED,
            failureDetails = "Permission denied"
        )
        val collector = FileMetadataCollector(parseUri = { TestUri(it) })
        val meta = collector.collectFromMediaStoreItem(item)

        assertEquals(FileAccessStatus.PERMISSION_DENIED, meta.accessStatus)
        assertEquals("Permission denied", meta.failureDetails)
    }

    // ── collectFromUri ───────────────────────────────────────────────────────

    @Test
    fun collectFromUri_resolverReturnsNull_fallsBackToUnknown() {
        val uri = TestUri("content://test/fallback.txt")
        val collector = FileMetadataCollector(
            queryUriMetadata = { null },   // provider returns nothing
            parseUri = { TestUri(it) }
        )
        val meta = collector.collectFromUri(uri, documentIdFallback = "doc-fb")

        assertEquals("content://test/fallback.txt", meta.documentUri)
        assertEquals("doc-fb", meta.providerItemId)
        assertEquals(FileAccessStatus.UNKNOWN, meta.accessStatus)
        assertNull(meta.mimeType)
        assertNull(meta.sizeBytes)
    }

    @Test
    fun collectFromUri_resolverThrowsSecurityException_returnsPermissionDenied() {
        val uri = TestUri("content://test/secure.doc")
        val collector = FileMetadataCollector(
            queryUriMetadata = { throw SecurityException("Read denied") },
            parseUri = { TestUri(it) }
        )
        val meta = collector.collectFromUri(uri)

        assertEquals(FileAccessStatus.PERMISSION_DENIED, meta.accessStatus)
        assertTrue(meta.failureDetails?.contains("Read denied") == true)
    }

    @Test
    fun collectFromUri_resolverThrowsGenericException_returnsProviderUnavailable() {
        val uri = TestUri("content://test/unavailable.doc")
        val collector = FileMetadataCollector(
            queryUriMetadata = { throw RuntimeException("Provider crashed") },
            parseUri = { TestUri(it) }
        )
        val meta = collector.collectFromUri(uri)

        assertEquals(FileAccessStatus.PROVIDER_UNAVAILABLE, meta.accessStatus)
        assertTrue(meta.failureDetails?.contains("Provider crashed") == true)
    }

    @Test
    fun collectFromUri_resolverReturnsFullMetadata_allFieldsMapped() {
        val uri = TestUri("content://test/full.pdf")
        val expected = CollectedFileMetadata(
            documentUri = "content://test/full.pdf",
            providerItemId = "full-id",
            displayName = "full.pdf",
            providerAuthority = "test",
            location = "Documents/full.pdf",
            mimeType = "application/pdf",
            sizeBytes = 55_000L,
            createdAtEpochMillis = 1_000_000L,
            modifiedAtEpochMillis = 2_000_000L,
            isDirectory = false,
            accessStatus = FileAccessStatus.READABLE
        )
        val collector = FileMetadataCollector(
            queryUriMetadata = { expected },
            parseUri = { TestUri(it) }
        )
        val meta = collector.collectFromUri(uri)

        assertEquals(expected.displayName, meta.displayName)
        assertEquals(expected.mimeType, meta.mimeType)
        assertEquals(expected.sizeBytes, meta.sizeBytes)
        assertEquals(expected.createdAtEpochMillis, meta.createdAtEpochMillis)
        assertEquals(expected.modifiedAtEpochMillis, meta.modifiedAtEpochMillis)
        assertEquals(FileAccessStatus.READABLE, meta.accessStatus)
    }

    // ── toFileMetadata bridge ────────────────────────────────────────────────

    @Test
    fun toFileMetadata_mapsAllFieldsToFileMetadata() {
        val collected = CollectedFileMetadata(
            documentUri = "content://test/bridge.txt",
            providerItemId = "bridge-doc-id",
            displayName = "bridge.txt",
            providerAuthority = "test",
            location = "Documents/bridge.txt",
            mimeType = "text/plain",
            sizeBytes = 1_024L,
            createdAtEpochMillis = 500_000L,
            modifiedAtEpochMillis = 600_000L,
            isDirectory = false,
            accessStatus = FileAccessStatus.READABLE
        )
        val fm = collected.toFileMetadata()

        assertEquals("content://test/bridge.txt", fm.documentUri)
        assertEquals("bridge-doc-id", fm.documentId)
        assertEquals("bridge.txt", fm.displayName)
        assertEquals("text/plain", fm.mimeType)
        assertEquals(1_024L, fm.sizeBytes)
        assertEquals(500_000L, fm.createdAtEpochMillis)
        assertEquals(600_000L, fm.modifiedAtEpochMillis)
        assertEquals("test", fm.providerAuthority)
        assertEquals(FileAccessStatus.READABLE, fm.accessStatus)
    }
}
