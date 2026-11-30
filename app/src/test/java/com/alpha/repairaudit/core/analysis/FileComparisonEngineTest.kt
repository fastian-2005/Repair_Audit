package com.alpha.repairaudit.core.analysis

import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileChangeType
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.FileScanItem
import com.alpha.repairaudit.core.model.FileScanResult
import com.alpha.repairaudit.core.model.ScanRun
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.TargetAccessCoverage
import com.alpha.repairaudit.core.model.TargetScanOutcome
import com.alpha.repairaudit.core.model.TargetScanStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileComparisonEngineTest {
    private val engine = FileComparisonEngine()

    private fun item(
        scanId: String,
        itemId: String,
        providerId: String?,
        uri: String,
        relativePath: String?,
        digest: String
    ) = FileScanItem(
        id = itemId,
        scanRunId = scanId,
        sessionId = "session",
        targetId = "media-target",
        displayName = "photo.jpg",
        documentUri = uri,
        mimeType = "image/jpeg",
        sizeBytes = 10L,
        createdAtEpochMillis = null,
        modifiedAtEpochMillis = 100L,
        sha256 = digest,
        hashStatus = FileHashStatus.SUCCESS,
        accessStatus = FileAccessStatus.READABLE,
        scannedAtEpochMillis = 200L,
        classification = EvidenceClassification.OBSERVED,
        providerItemId = providerId,
        relativePath = relativePath,
        location = relativePath?.plus("photo.jpg")
    )

    private fun scan(
        id: String,
        type: ScanType,
        coverage: TargetAccessCoverage,
        items: List<FileScanItem>
    ) = FileScanResult(
        run = ScanRun(
            id = id,
            sessionId = "session",
            type = type,
            status = ScanStatus.COMPLETED,
            requestedAtEpochMillis = 100L,
            startedAtEpochMillis = 110L,
            endedAtEpochMillis = 200L,
            targetIds = listOf("media-target"),
            targetOutcomes = listOf(
                TargetScanOutcome(
                    targetId = "media-target",
                    status = TargetScanStatus.COMPLETE,
                    enumeratedCount = items.size,
                    hashedCount = items.size,
                    accessCoverage = coverage
                )
            ),
            itemCount = items.size,
            hashedCount = items.size
        ),
        items = items
    )

    @Test
    fun incompleteAccessCoverageNeverProducesConfirmedAddedOrRemovedFindings() {
        val digest = "a".repeat(64)
        val baselineItem = item(
            "baseline", "old-item", "77",
            "content://media/external/images/media/77", "DCIM/", digest
        )
        val comparisonItem = item(
            "comparison", "new-item", "77",
            "content://media/external/images/media/77", "DCIM/", digest
        )
        val baseline = scan("baseline", ScanType.BASELINE, TargetAccessCoverage.UNKNOWN, listOf(baselineItem))
        val comparison = scan("comparison", ScanType.FINAL, TargetAccessCoverage.COMPLETE, listOf(comparisonItem))

        val findings = engine.compare(baseline, comparison, 300L)

        assertTrue(findings.any { it.type == FileChangeType.UNAVAILABLE })
        assertFalse(findings.any { it.type == FileChangeType.ADDED || it.type == FileChangeType.REMOVED })
    }

    @Test
    fun sameProviderIdWithChangedRelativePathIsMoveButHashOnlyMatchIsUnavailable() {
        val digest = "b".repeat(64)
        val before = item(
            "baseline", "old-item", "77",
            "content://media/external/images/media/77", "DCIM/Camera/", digest
        )
        val moved = item(
            "comparison", "new-item", "77",
            "content://media/external/images/media/77", "Pictures/Archive/", digest
        )
        val baseline = scan("baseline", ScanType.BASELINE, TargetAccessCoverage.COMPLETE, listOf(before))
        val comparison = scan("comparison", ScanType.PERIODIC, TargetAccessCoverage.COMPLETE, listOf(moved))

        val moveFindings = engine.compare(baseline, comparison, 300L)

        assertTrue(moveFindings.any { it.type == FileChangeType.LIKELY_MOVED_OR_RENAMED })
        assertFalse(moveFindings.any { it.type == FileChangeType.ADDED || it.type == FileChangeType.REMOVED })

        val oldIdentity = before.copy(providerItemId = "old-provider-id")
        val newIdentity = moved.copy(providerItemId = "new-provider-id")
        val ambiguousFindings = engine.compare(
            scan("baseline", ScanType.BASELINE, TargetAccessCoverage.COMPLETE, listOf(oldIdentity)),
            scan("comparison", ScanType.PERIODIC, TargetAccessCoverage.COMPLETE, listOf(newIdentity)),
            300L
        )
        assertTrue(ambiguousFindings.any { it.type == FileChangeType.UNAVAILABLE })
        assertFalse(ambiguousFindings.any {
            it.type == FileChangeType.LIKELY_MOVED_OR_RENAMED ||
                it.type == FileChangeType.ADDED ||
                it.type == FileChangeType.REMOVED
        })
    }
}
