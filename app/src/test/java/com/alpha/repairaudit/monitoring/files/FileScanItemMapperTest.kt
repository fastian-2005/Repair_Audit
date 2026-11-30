package com.alpha.repairaudit.monitoring.files

import android.net.TestUri
import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.monitoring.files.mediastore.MediaCategory
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for [FileScanItemMapper] (B6.5): converts collected file metadata + hash results
 * into Member A's shared [com.alpha.repairaudit.core.model.FileScanItem] contract and preserves
 * nullable [MediaStoreItem.isTrashed] hints while documenting shared-model coordination notes.
 */
class FileScanItemMapperTest {

    @Test
    fun map_validSuccess_populatesAllRequiredAndNullableFieldsCleanly() {
        val digest = "b".repeat(64)
        val metadata = CollectedFileMetadata(
            documentUri = "content://media/external/images/media/10",
            providerItemId = "10",
            displayName = "receipt.jpg",
            providerAuthority = "media",
            location = "Pictures/receipt.jpg",
            relativePath = "Pictures/",
            mimeType = "image/jpeg",
            sizeBytes = 4096L,
            createdAtEpochMillis = 1_700_000_000_000L,
            modifiedAtEpochMillis = 1_700_000_500_000L,
            isDirectory = false,
            accessStatus = FileAccessStatus.READABLE
        )
        val hashResult = FileHashResult(
            documentUri = metadata.documentUri,
            sha256 = digest,
            hashStatus = FileHashStatus.SUCCESS,
            accessStatus = FileAccessStatus.READABLE,
            bytesRead = 4096L
        )

        val mapped = FileScanItemMapper.map(
            id = "item-1",
            scanRunId = "scan-1",
            sessionId = "session-1",
            targetId = "target-images",
            metadata = metadata,
            hashResult = hashResult,
            scannedAtEpochMillis = 1_700_001_000_000L,
            isTrashedHint = null
        )

        val item = mapped.item
        assertEquals("item-1", item.id)
        assertEquals("scan-1", item.scanRunId)
        assertEquals("session-1", item.sessionId)
        assertEquals("target-images", item.targetId)
        assertEquals("receipt.jpg", item.displayName)
        assertEquals("content://media/external/images/media/10", item.documentUri)
        assertEquals("image/jpeg", item.mimeType)
        assertEquals(4096L, item.sizeBytes)
        assertEquals(1_700_000_000_000L, item.createdAtEpochMillis)
        assertEquals(1_700_000_500_000L, item.modifiedAtEpochMillis)
        assertEquals(digest, item.sha256)
        assertEquals(FileHashStatus.SUCCESS, item.hashStatus)
        assertEquals(FileAccessStatus.READABLE, item.accessStatus)
        assertEquals(OperatingMode.FULL_REPAIR_SESSION, item.operatingMode)
        assertTrue(item.belongsToRepairSession)
        assertEquals(EvidenceClassification.OBSERVED, item.classification)
        assertEquals("10", item.providerItemId)
        assertEquals("Pictures/", item.relativePath)
        assertEquals("Pictures/receipt.jpg", item.location)
        assertNull(item.details)
    }

    @Test
    fun mapMediaStoreItem_preservesNullableIsTrashedStatesAndDocumentsGap() {
        val digest = "c".repeat(64)
        val trashedItem = MediaStoreItem(
            documentUri = "content://media/external/images/media/55",
            mediaId = "55",
            displayName = "trashed.jpg",
            mimeType = "image/jpeg",
            sizeBytes = 2048L,
            dateModifiedEpochMillis = 1_700_000_200_000L,
            dateAddedEpochMillis = 1_700_000_100_000L,
            category = MediaCategory.IMAGES,
            relativePath = "DCIM/",
            isTrashed = true,
            sha256 = digest,
            hashStatus = FileHashStatus.SUCCESS,
            accessStatus = FileAccessStatus.READABLE
        )

        val collector = FileMetadataCollector(parseUri = { TestUri(it) })
        val mappedTrashed = FileScanItemMapper.mapMediaStoreItem(
            id = "item-trashed",
            scanRunId = "scan-1",
            sessionId = "session-1",
            targetId = "target-images",
            item = trashedItem,
            scannedAtEpochMillis = 1_700_001_000_000L,
            metadataCollector = collector
        )

        assertTrue(mappedTrashed.item.details?.contains("isTrashed=true") == true)
        assertTrue(mappedTrashed.unmappedNotes.any { it.contains("isTrashed=true") })
        assertEquals(1_700_000_100_000L, mappedTrashed.item.createdAtEpochMillis)
        assertEquals("DCIM/", mappedTrashed.item.relativePath)
        assertEquals("DCIM/trashed.jpg", mappedTrashed.item.location)

        val notTrashed = trashedItem.copy(isTrashed = false)
        val mappedNotTrashed = FileScanItemMapper.mapMediaStoreItem(
            id = "item-not-trashed",
            scanRunId = "scan-1",
            sessionId = "session-1",
            targetId = "target-images",
            item = notTrashed,
            scannedAtEpochMillis = 1_700_001_000_000L,
            metadataCollector = collector
        )
        assertTrue(mappedNotTrashed.item.details?.contains("isTrashed=false") == true)
    }

    @Test
    fun map_failedHashOrInvalidDigest_clearsSha256AndMarksUnavailable() {
        val metadata = CollectedFileMetadata(
            documentUri = "content://com.android.externalstorage.documents/document/bad",
            providerItemId = "bad",
            displayName = "corrupt.bin",
            providerAuthority = "com.android.externalstorage.documents",
            location = "bad",
            mimeType = "application/octet-stream",
            sizeBytes = 500L,
            createdAtEpochMillis = null,
            modifiedAtEpochMillis = 1_700_000_000_000L,
            accessStatus = FileAccessStatus.READABLE
        )
        // Simulate corrupted/invalid digest returned alongside SUCCESS status
        val invalidHashResult = FileHashResult(
            documentUri = metadata.documentUri,
            sha256 = "not-valid-hex",
            hashStatus = FileHashStatus.SUCCESS,
            accessStatus = FileAccessStatus.READABLE,
            bytesRead = 500L,
            details = "Invalid hash"
        )

        val mapped = FileScanItemMapper.map(
            id = "item-bad",
            scanRunId = "scan-1",
            sessionId = "session-1",
            targetId = "saf-1",
            metadata = metadata,
            hashResult = invalidHashResult,
            scannedAtEpochMillis = 1_700_001_000_000L
        )

        assertNull(mapped.item.sha256)
        assertEquals(FileHashStatus.READ_ERROR, mapped.item.hashStatus)
        assertEquals(FileAccessStatus.READ_ERROR, mapped.item.accessStatus)
        assertEquals(EvidenceClassification.UNAVAILABLE, mapped.item.classification)
    }

    @Test
    fun mapSafInspectedFile_mapsDirectoryWithoutHash() {
        val inspected = InspectedFile(
            metadata = FileMetadata(
                documentUri = "content://saf/dir",
                documentId = "dir-1",
                displayName = "Subfolder",
                mimeType = "vnd.android.document/directory",
                sizeBytes = null,
                createdAtEpochMillis = null,
                modifiedAtEpochMillis = 1_700_000_000_000L,
                isDirectory = true,
                providerAuthority = "saf",
                accessStatus = FileAccessStatus.READABLE
            ),
            hashResult = FileHashResult(
                documentUri = "content://saf/dir",
                sha256 = null,
                hashStatus = FileHashStatus.NOT_ATTEMPTED,
                accessStatus = FileAccessStatus.READABLE,
                bytesRead = 0L,
                details = "Directory skipped"
            )
        )

        val mapped = FileScanItemMapper.mapSafInspectedFile(
            id = "item-dir",
            scanRunId = "scan-1",
            sessionId = "session-1",
            targetId = "saf-1",
            inspected = inspected,
            scannedAtEpochMillis = 1_700_001_000_000L
        )

        assertNull(mapped.item.sha256)
        assertEquals(FileHashStatus.NOT_ATTEMPTED, mapped.item.hashStatus)
        assertEquals(EvidenceClassification.OBSERVED, mapped.item.classification)
        assertTrue(mapped.unmappedNotes.any { it.contains("providerAuthority") })
    }
}
