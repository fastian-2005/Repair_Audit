package com.alpha.repairaudit.monitoring.files

import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileChangeType
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.FileScanItem
import com.alpha.repairaudit.core.model.FileScanResult
import com.alpha.repairaudit.core.model.ScanRun
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.TargetScanOutcome
import com.alpha.repairaudit.core.model.TargetScanStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileChangeDetectionEngineTest {

    private val engine = FileChangeDetectionEngine()

    private val safTarget = ScanTarget(
        id = "saf-docs",
        type = ScanTargetType.SAF_FOLDER,
        displayName = "Documents",
        uri = "content://docs/tree"
    )
    private val mediaTarget = ScanTarget(
        id = "media-img",
        type = ScanTargetType.MEDIASTORE_IMAGES,
        displayName = "Images"
    )

    private fun item(
        id: String,
        scanRunId: String,
        targetId: String = safTarget.id,
        displayName: String = "$id.txt",
        documentUri: String? = "content://$targetId/$displayName",
        providerItemId: String? = id,
        mimeType: String? = "text/plain",
        sizeBytes: Long? = 100L,
        modifiedAt: Long? = 1_000L,
        sha256: String? = "a".repeat(64),
        hashStatus: FileHashStatus = FileHashStatus.SUCCESS,
        accessStatus: FileAccessStatus = FileAccessStatus.READABLE,
        details: String? = null
    ): FileScanItem = FileScanItem(
        id = id,
        scanRunId = scanRunId,
        sessionId = "s1",
        targetId = targetId,
        displayName = displayName,
        documentUri = documentUri,
        mimeType = mimeType,
        sizeBytes = sizeBytes,
        createdAtEpochMillis = 500L,
        modifiedAtEpochMillis = modifiedAt,
        sha256 = if (hashStatus == FileHashStatus.SUCCESS) sha256 else null,
        hashStatus = hashStatus,
        accessStatus = accessStatus,
        scannedAtEpochMillis = 2_000L,
        classification = if (hashStatus == FileHashStatus.SUCCESS) {
            EvidenceClassification.OBSERVED
        } else {
            EvidenceClassification.UNAVAILABLE
        },
        details = details,
        providerItemId = providerItemId
    )

    private fun scanResult(
        scanId: String,
        type: ScanType,
        status: ScanStatus = ScanStatus.COMPLETED,
        outcomes: List<TargetScanOutcome>,
        items: List<FileScanItem>,
        endedAt: Long = 10_000L,
        details: String? = if (status == ScanStatus.COMPLETED) null else "Partial scan"
    ): FileScanResult = FileScanResult(
        run = ScanRun(
            id = scanId,
            sessionId = "s1",
            type = type,
            status = status,
            requestedAtEpochMillis = endedAt - 1_000L,
            startedAtEpochMillis = endedAt - 500L,
            endedAtEpochMillis = endedAt,
            targetIds = outcomes.map { it.targetId },
            targetOutcomes = outcomes,
            itemCount = items.size,
            hashedCount = items.count { it.hashStatus == FileHashStatus.SUCCESS },
            details = details
        ),
        items = items
    )

    @Test
    fun detectDuplicates_findsCopiesWithinAndAcrossTargetsWithNamesAndLocations() {
        val dupHash = "b".repeat(64)
        val uniqueHash = "c".repeat(64)

        val items = listOf(
            item(
                id = "i1",
                scanRunId = "base",
                targetId = safTarget.id,
                displayName = "invoice.pdf",
                documentUri = "content://docs/tree/document/primary%3ADocuments%2FWork%2Finvoice.pdf",
                sizeBytes = 2048L,
                sha256 = dupHash
            ),
            item(
                id = "i2",
                scanRunId = "base",
                targetId = mediaTarget.id,
                displayName = "invoice_copy.pdf",
                documentUri = "content://media/external/images/media/55",
                sizeBytes = 2048L,
                sha256 = dupHash,
                details = "relativePath=Download/Copies/"
            ),
            item(
                id = "i3",
                scanRunId = "base",
                targetId = safTarget.id,
                displayName = "unique.txt",
                sha256 = uniqueHash
            )
        )

        val groups = engine.detectDuplicates(
            items = items,
            targetNames = mapOf(safTarget.id to "Documents", mediaTarget.id to "Images")
        )

        assertEquals(1, groups.size)
        val group = groups.single()
        assertEquals(dupHash, group.sha256)
        assertEquals(2, group.entries.size)
        assertTrue(group.entries.any { it.displayName == "invoice.pdf" && it.location.contains("Documents/Work/invoice.pdf") })
        assertTrue(group.entries.any { it.displayName == "invoice_copy.pdf" && it.location == "Images (invoice_copy.pdf)" })
    }

    @Test
    fun analyze_baselineOnlyReturnsDuplicatesWithoutSyntheticChanges() {
        val dupHash = "d".repeat(64)
        val base = scanResult(
            scanId = "base",
            type = ScanType.BASELINE,
            outcomes = listOf(TargetScanOutcome(safTarget.id, TargetScanStatus.COMPLETE, 2, 2)),
            items = listOf(
                item("b1", "base", displayName = "a.txt", sha256 = dupHash),
                item("b2", "base", displayName = "b.txt", sha256 = dupHash)
            )
        )

        val result = engine.analyze(listOf(safTarget), base, base)
        assertTrue(result.additions.isEmpty())
        assertTrue(result.removals.isEmpty())
        assertTrue(result.modifications.isEmpty())
        assertTrue(result.likelyMovesOrRenames.isEmpty())
        assertEquals(1, result.duplicateGroups.size)
    }

    @Test
    fun analyze_detectsAdditionsRemovalsModificationsAndLikelyMoves() {
        val keptUnchangedHash = "1".repeat(64)
        val modifiedBeforeHash = "2".repeat(64)
        val modifiedAfterHash = "3".repeat(64)
        val metadataOnlyHash = "4".repeat(64)
        val removedHash = "5".repeat(64)
        val movedHash = "6".repeat(64)
        val addedHash = "7".repeat(64)

        val baseItems = listOf(
            item("b-keep", "base", displayName = "keep.txt", documentUri = "uri://keep", sha256 = keptUnchangedHash),
            item("b-mod", "base", displayName = "notes.txt", documentUri = "uri://notes", sizeBytes = 100L, modifiedAt = 1000L, sha256 = modifiedBeforeHash),
            item("b-meta", "base", displayName = "photo.jpg", documentUri = "uri://photo", mimeType = "image/jpeg", sizeBytes = 500L, modifiedAt = 1000L, sha256 = metadataOnlyHash),
            item("b-rem", "base", displayName = "deleted.txt", documentUri = "uri://deleted", sha256 = removedHash),
            item("b-mov", "base", targetId = safTarget.id, displayName = "old_name.pdf", documentUri = "uri://old-move", mimeType = "application/pdf", sizeBytes = 300L, sha256 = movedHash)
        )

        val curItems = listOf(
            item("c-keep", "per-1", displayName = "keep.txt", documentUri = "uri://keep", sha256 = keptUnchangedHash),
            item("c-mod", "per-1", displayName = "notes.txt", documentUri = "uri://notes", sizeBytes = 150L, modifiedAt = 2000L, sha256 = modifiedAfterHash),
            item("c-meta", "per-1", displayName = "photo.jpg", documentUri = "uri://photo", mimeType = "image/jpeg", sizeBytes = 500L, modifiedAt = 3000L, sha256 = metadataOnlyHash),
            item("c-mov", "per-1", targetId = mediaTarget.id, displayName = "new_name.pdf", documentUri = "uri://new-move", mimeType = "application/pdf", sizeBytes = 300L, sha256 = movedHash),
            item("c-add", "per-1", targetId = safTarget.id, displayName = "apk_drop.apk", documentUri = "uri://new-apk", sha256 = addedHash)
        )

        val base = scanResult(
            scanId = "base",
            type = ScanType.BASELINE,
            outcomes = listOf(
                TargetScanOutcome(safTarget.id, TargetScanStatus.COMPLETE, 5, 5),
                TargetScanOutcome(mediaTarget.id, TargetScanStatus.COMPLETE, 0, 0)
            ),
            items = baseItems
        )
        val current = scanResult(
            scanId = "per-1",
            type = ScanType.PERIODIC,
            outcomes = listOf(
                TargetScanOutcome(safTarget.id, TargetScanStatus.COMPLETE, 4, 4),
                TargetScanOutcome(mediaTarget.id, TargetScanStatus.COMPLETE, 1, 1)
            ),
            items = curItems,
            endedAt = 20_000L
        )

        val analysis = engine.analyze(listOf(safTarget, mediaTarget), base, current)

        // B7.4 Addition
        assertEquals(1, analysis.additions.size)
        assertEquals("apk_drop.apk", analysis.additions.single().item.displayName)
        assertTrue(analysis.additions.single().appearedSincePreviousScan)

        // B7.5 Removal
        assertEquals(1, analysis.removals.size)
        assertEquals(RemovalClassification.LIKELY_REMOVED, analysis.removals.single().classification)
        assertEquals("deleted.txt", analysis.removals.single().priorItem.displayName)

        // B7.6 Modifications (1 content + 1 metadata-only)
        assertEquals(2, analysis.modifications.size)
        val contentMod = analysis.modifications.first { it.afterItem.displayName == "notes.txt" }
        assertEquals(ModificationKind.CONTENT_CHANGED, contentMod.kind)
        assertTrue(ChangedMetadataField.CONTENT_SHA256 in contentMod.changedFields)
        assertTrue(contentMod.contentVerified)

        val metaMod = analysis.modifications.first { it.afterItem.displayName == "photo.jpg" }
        assertEquals(ModificationKind.METADATA_ONLY_CHANGED, metaMod.kind)
        assertEquals(setOf(ChangedMetadataField.MODIFIED_TIMESTAMP), metaMod.changedFields)

        // B7.7 Likely Move & Rename across targets
        assertEquals(1, analysis.likelyMovesOrRenames.size)
        val move = analysis.likelyMovesOrRenames.single()
        assertEquals(MoveOrRenameKind.LIKELY_MOVED_AND_RENAMED, move.kind)
        assertTrue(move.isCrossTarget)
        assertTrue(move.explanation.contains("not proven"))

        // Repository findings match and include REMOVED since both scans have COMPLETE outcomes
        assertTrue(analysis.repositoryFindings.any { it.type == FileChangeType.ADDED })
        assertTrue(analysis.repositoryFindings.any { it.type == FileChangeType.REMOVED })
        assertTrue(analysis.repositoryFindings.any { it.type == FileChangeType.MODIFIED })
        assertTrue(analysis.repositoryFindings.any { it.type == FileChangeType.LIKELY_MOVED_OR_RENAMED })
    }

    @Test
    fun analyze_distinguishesAccessLossFromRemovalsAndAvoidsUnsafeRemovedFinding() {
        val baseItems = listOf(
            item("b-saf", "base", targetId = safTarget.id, displayName = "secret.txt", documentUri = "uri://secret", sha256 = "1".repeat(64)),
            item("b-med", "base", targetId = mediaTarget.id, displayName = "deleted_img.jpg", documentUri = "uri://img1", sha256 = "2".repeat(64))
        )
        val base = scanResult(
            scanId = "base",
            type = ScanType.BASELINE,
            outcomes = listOf(
                TargetScanOutcome(safTarget.id, TargetScanStatus.COMPLETE, 1, 1),
                TargetScanOutcome(mediaTarget.id, TargetScanStatus.COMPLETE, 1, 1)
            ),
            items = baseItems
        )

        // SAF permission revoked in current scan; mediaTarget is COMPLETE with deleted_img.jpg missing
        val current = scanResult(
            scanId = "per-1",
            type = ScanType.PERIODIC,
            status = ScanStatus.PARTIAL,
            outcomes = listOf(
                TargetScanOutcome(safTarget.id, TargetScanStatus.UNAVAILABLE, 0, 0, "SAF permission revoked"),
                TargetScanOutcome(mediaTarget.id, TargetScanStatus.COMPLETE, 0, 0)
            ),
            items = emptyList(),
            endedAt = 20_000L
        )

        val analysis = engine.analyze(listOf(safTarget, mediaTarget), base, current)

        assertEquals(1, analysis.accessLostNotices.size)
        assertEquals(safTarget.id, analysis.accessLostNotices.single().targetId)
        assertEquals(1, analysis.accessLostCount)
        assertEquals(1, analysis.likelyRemovedCount)

        // Because current.run.isCompleteSelectedScope is false, RoomFileInventoryRepository rejects FileChangeType.REMOVED
        assertFalse(analysis.repositoryFindings.any { it.type == FileChangeType.REMOVED })
        assertTrue(analysis.repositoryFindings.any { it.type == FileChangeType.UNAVAILABLE })
    }

    @Test
    fun analyze_treatsMissingUnreadableBaselineItemAsUnavailableRatherThanRemoved() {
        val unreadableBaseline = item(
            id = "b-offline",
            scanRunId = "base",
            displayName = "cloud.jpg",
            documentUri = "uri://cloud",
            sha256 = null,
            hashStatus = FileHashStatus.CLOUD_ITEM_OFFLINE,
            accessStatus = FileAccessStatus.CLOUD_ITEM_OFFLINE
        )
        val base = scanResult(
            scanId = "base",
            type = ScanType.BASELINE,
            outcomes = listOf(TargetScanOutcome(safTarget.id, TargetScanStatus.COMPLETE, 1, 0)),
            items = listOf(unreadableBaseline)
        )
        val current = scanResult(
            scanId = "per-1",
            type = ScanType.PERIODIC,
            outcomes = listOf(TargetScanOutcome(safTarget.id, TargetScanStatus.COMPLETE, 0, 0)),
            items = emptyList(),
            endedAt = 20_000L
        )

        val analysis = engine.analyze(listOf(safTarget), base, current)
        assertEquals(0, analysis.likelyRemovedCount)
        assertEquals(1, analysis.accessLostCount)
        assertFalse(analysis.repositoryFindings.any { it.type == FileChangeType.REMOVED })
        assertTrue(analysis.repositoryFindings.any { it.type == FileChangeType.UNAVAILABLE })
    }
}
