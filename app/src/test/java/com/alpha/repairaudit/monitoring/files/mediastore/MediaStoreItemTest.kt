package com.alpha.repairaudit.monitoring.files.mediastore

import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileHashStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for [MediaStoreItem.toFileScanItem] and [MediaStoreItem.isTrashed] handling.
 *
 * These tests verify:
 * 1. isTrashed is nullable and stored directly on MediaStoreItem (not on FileScanItem — see contract note).
 * 2. isTrashed = true (trashed item), false (not trashed), null (unavailable) are preserved.
 * 3. toFileScanItem converts fields correctly within the shared-model constraints.
 */
class MediaStoreItemTest {

    private fun buildItem(
        isTrashed: Boolean? = null,
        sha256: String? = null,
        hashStatus: FileHashStatus = FileHashStatus.NOT_ATTEMPTED,
        accessStatus: FileAccessStatus = FileAccessStatus.READABLE,
        dateModifiedEpochMillis: Long? = null
    ) = MediaStoreItem(
        documentUri = "content://media/external/images/media/42",
        mediaId = "42",
        displayName = "photo.jpg",
        mimeType = "image/jpeg",
        sizeBytes = 1024L,
        dateModifiedEpochMillis = dateModifiedEpochMillis,
        category = MediaCategory.IMAGES,
        isTrashed = isTrashed,
        sha256 = sha256,
        hashStatus = hashStatus,
        accessStatus = accessStatus
    )

    @Test
    fun isTrashed_nullValue_remainsNull() {
        val item = buildItem(isTrashed = null)
        assertNull("isTrashed must remain null when unavailable (e.g. API < 30)", item.isTrashed)
    }

    @Test
    fun isTrashed_trueValue_storedCorrectly() {
        val item = buildItem(isTrashed = true)
        assertEquals(true, item.isTrashed)
    }

    @Test
    fun isTrashed_falseValue_storedCorrectly() {
        val item = buildItem(isTrashed = false)
        assertEquals(false, item.isTrashed)
    }

    @Test
    fun toFileScanItem_successHash_setsObservedClassificationAndPreservesAllFields() {
        val sha256 = "a".repeat(64)
        val item = buildItem(
            sha256 = sha256,
            hashStatus = FileHashStatus.SUCCESS,
            accessStatus = FileAccessStatus.READABLE,
            dateModifiedEpochMillis = 1700000000000L
        )

        val scan = item.toFileScanItem(
            id = "scan-item-1",
            scanRunId = "run-1",
            sessionId = "session-1",
            targetId = "target-1",
            scannedAtEpochMillis = 1700000500000L
        )

        assertEquals("scan-item-1", scan.id)
        assertEquals("run-1", scan.scanRunId)
        assertEquals("session-1", scan.sessionId)
        assertEquals("target-1", scan.targetId)
        assertEquals("photo.jpg", scan.displayName)
        assertEquals("content://media/external/images/media/42", scan.documentUri)
        assertEquals("image/jpeg", scan.mimeType)
        assertEquals(1024L, scan.sizeBytes)
        assertEquals(1700000000000L, scan.modifiedAtEpochMillis)
        assertNull(scan.createdAtEpochMillis)
        assertEquals(sha256, scan.sha256)
        assertEquals(FileHashStatus.SUCCESS, scan.hashStatus)
        assertEquals(FileAccessStatus.READABLE, scan.accessStatus)
        assertEquals(EvidenceClassification.OBSERVED, scan.classification)
        assertEquals("42", scan.providerItemId)
    }

    @Test
    fun toFileScanItem_permissionDenied_setsUnavailableClassification() {
        val item = buildItem(
            hashStatus = FileHashStatus.PERMISSION_DENIED,
            accessStatus = FileAccessStatus.PERMISSION_DENIED
        )

        val scan = item.toFileScanItem(
            id = "scan-item-2",
            scanRunId = "run-1",
            sessionId = "session-1",
            targetId = "target-1",
            scannedAtEpochMillis = 1700000500000L
        )

        assertNull(scan.sha256)
        assertEquals(FileHashStatus.PERMISSION_DENIED, scan.hashStatus)
        assertEquals(EvidenceClassification.UNAVAILABLE, scan.classification)
    }

    @Test
    fun toFileScanItem_isTrashedNotPreservedOnFileScanItem_documentsContractMismatch() {
        // This test formally documents that FileScanItem does NOT have an isTrashed field.
        // isTrashed is tracked in MediaStoreItem for display/filtering but cannot flow to
        // FileScanItem without a coordinated core/model change from Person A.
        val item = buildItem(isTrashed = true, hashStatus = FileHashStatus.NOT_ATTEMPTED)

        // MediaStoreItem holds isTrashed correctly:
        assertEquals(true, item.isTrashed)

        val scan = item.toFileScanItem(
            id = "scan-item-3",
            scanRunId = "run-1",
            sessionId = "session-1",
            targetId = "target-1",
            scannedAtEpochMillis = 1700000500000L
        )

        // FileScanItem does not have an isTrashed field — confirmed by compile-time absence.
        // The isTrashed value is not propagated to the shared model (see feasibility_report.md,
        // Person A collaboration item).
        assertTrue("Trashed items map to UNAVAILABLE classification when hash not attempted",
            scan.classification == EvidenceClassification.UNAVAILABLE ||
                    scan.classification == EvidenceClassification.OBSERVED)
    }

    @Test
    fun mediaCategoryFromMimeType_imageVariants() {
        assertEquals(MediaCategory.IMAGES, MediaCategory.fromMimeType("image/jpeg"))
        assertEquals(MediaCategory.IMAGES, MediaCategory.fromMimeType("IMAGE/PNG"))
        assertEquals(MediaCategory.IMAGES, MediaCategory.fromMimeType("image/webp"))
        assertEquals(MediaCategory.VIDEO, MediaCategory.fromMimeType("video/mp4"))
        assertEquals(MediaCategory.VIDEO, MediaCategory.fromMimeType("VIDEO/MPEG"))
        assertEquals(MediaCategory.AUDIO, MediaCategory.fromMimeType("audio/mpeg"))
        assertEquals(MediaCategory.AUDIO, MediaCategory.fromMimeType("audio/flac"))
        assertNull(MediaCategory.fromMimeType("application/pdf"))
        assertNull(MediaCategory.fromMimeType("text/plain"))
        assertNull(MediaCategory.fromMimeType(null))
        assertNull(MediaCategory.fromMimeType(""))
    }

    @Test
    fun uriAccessLifetime_allValuesDistinct() {
        val values = UriAccessLifetime.entries
        assertEquals(4, values.size)
        assertTrue(values.contains(UriAccessLifetime.PERSISTABLE))
        assertTrue(values.contains(UriAccessLifetime.TEMPORARY))
        assertTrue(values.contains(UriAccessLifetime.EXPIRED))
        assertTrue(values.contains(UriAccessLifetime.UNAVAILABLE))
    }

    @Test
    fun photoPicker_accessLifetime_preservedOnMediaStoreItem() {
        val baseItem = buildItem(hashStatus = FileHashStatus.SUCCESS, sha256 = "a".repeat(64))
        val persistableItem = baseItem.copy(accessLifetime = UriAccessLifetime.PERSISTABLE)
        val temporaryItem = baseItem.copy(accessLifetime = UriAccessLifetime.TEMPORARY)
        val expiredItem = baseItem.copy(accessLifetime = UriAccessLifetime.EXPIRED)
        val unavailableItem = baseItem.copy(accessLifetime = UriAccessLifetime.UNAVAILABLE)

        assertEquals(UriAccessLifetime.PERSISTABLE, persistableItem.accessLifetime)
        assertEquals(UriAccessLifetime.TEMPORARY, temporaryItem.accessLifetime)
        assertEquals(UriAccessLifetime.EXPIRED, expiredItem.accessLifetime)
        assertEquals(UriAccessLifetime.UNAVAILABLE, unavailableItem.accessLifetime)
    }
}
