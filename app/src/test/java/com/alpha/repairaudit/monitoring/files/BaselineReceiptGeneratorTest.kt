package com.alpha.repairaudit.monitoring.files

import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.EvidenceType
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.FileScanItem
import com.alpha.repairaudit.core.model.FileScanResult
import com.alpha.repairaudit.core.model.RecordReference
import com.alpha.repairaudit.core.model.RecordScope
import com.alpha.repairaudit.core.model.ReportCoverage
import com.alpha.repairaudit.core.model.ScanRun
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.model.Sha256Hex
import com.alpha.repairaudit.core.model.SourceRecordType
import com.alpha.repairaudit.core.model.TargetScanOutcome
import com.alpha.repairaudit.core.model.TargetScanStatus
import com.alpha.repairaudit.core.model.TargetAccessCoverage
import com.alpha.repairaudit.fake.FakeEvidenceRepository
import com.alpha.repairaudit.fake.FakeFileInventoryRepository
import com.alpha.repairaudit.fake.FakeSessionRepository
import com.alpha.repairaudit.fake.FakeStore
import com.alpha.repairaudit.fixtures.RepairAuditFixtures
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for [BaselineReceiptGenerator] (B6.8) covering receipt contents (session ID,
 * scan timestamp, selected monitoring scope, file inventory, scan coverage), canonical JSON,
 * SHA-256 digest stability, and integration with Member A's [FakeEvidenceRepository].
 */
class BaselineReceiptGeneratorTest {

    @Test
    fun partialMediaStoreAccess_isNeverMarkedCompleteSelectedScope() {
        val run = ScanRun(
            id = "baseline-partial-media",
            sessionId = "session-partial-media",
            type = ScanType.BASELINE,
            status = ScanStatus.COMPLETED,
            requestedAtEpochMillis = 100,
            startedAtEpochMillis = 101,
            endedAtEpochMillis = 200,
            targetIds = listOf("target-images"),
            targetOutcomes = listOf(
                TargetScanOutcome(
                    targetId = "target-images",
                    status = TargetScanStatus.COMPLETE,
                    enumeratedCount = 1,
                    hashedCount = 1,
                    details = "Enumeration succeeded for user-selected items only",
                    accessCoverage = TargetAccessCoverage.PARTIAL
                )
            ),
            itemCount = 1,
            hashedCount = 1
        )
        val item = FileScanItem(
            id = "item-1",
            scanRunId = run.id,
            sessionId = run.sessionId,
            targetId = "target-images",
            displayName = "selected.jpg",
            documentUri = "content://media/external/images/media/1",
            mimeType = "image/jpeg",
            sizeBytes = 10L,
            createdAtEpochMillis = null,
            modifiedAtEpochMillis = null,
            sha256 = "a".repeat(64),
            hashStatus = FileHashStatus.SUCCESS,
            accessStatus = FileAccessStatus.READABLE,
            scannedAtEpochMillis = 150L,
            classification = EvidenceClassification.OBSERVED,
            relativePath = "DCIM/",
            location = "DCIM/selected.jpg"
        )

        val coverage = BaselineReceiptGenerator.resolveCoverage(run, listOf(item))
        assertEquals(ReportCoverage.PARTIAL, coverage)
    }

    @Test
    fun legacyUnknownCoverage_isNeverMarkedCompleteSelectedScope() {
        val run = ScanRun(
            id = "baseline-legacy-unknown",
            sessionId = "session-legacy-unknown",
            type = ScanType.BASELINE,
            status = ScanStatus.COMPLETED,
            requestedAtEpochMillis = 100,
            startedAtEpochMillis = 101,
            endedAtEpochMillis = 200,
            targetIds = listOf("target-images"),
            targetOutcomes = listOf(
                TargetScanOutcome(
                    "target-images", TargetScanStatus.COMPLETE, 1, 1,
                    accessCoverage = TargetAccessCoverage.UNKNOWN
                )
            ),
            itemCount = 1,
            hashedCount = 1
        )
        val item = FileScanItem(
            id = "legacy-item", scanRunId = run.id, sessionId = run.sessionId,
            targetId = "target-images", displayName = "old.jpg",
            documentUri = "content://media/external/images/media/1", mimeType = "image/jpeg",
            sizeBytes = 10L, createdAtEpochMillis = null, modifiedAtEpochMillis = null,
            sha256 = "a".repeat(64), hashStatus = FileHashStatus.SUCCESS,
            accessStatus = FileAccessStatus.READABLE, scannedAtEpochMillis = 150L,
            classification = EvidenceClassification.OBSERVED
        )
        assertEquals(ReportCoverage.PARTIAL, BaselineReceiptGenerator.resolveCoverage(run, listOf(item)))
    }

    @Test
    fun receiptAggregateCountsDeduplicateStrongProviderIdentityButRetainDistinctSameHashFiles() {
        val parent = ScanTarget(
            "saf-parent", ScanTargetType.SAF_FOLDER, "Parent",
            "content://com.android.externalstorage.documents/tree/primary%3ADocuments"
        )
        val child = ScanTarget(
            "saf-child", ScanTargetType.SAF_FOLDER, "Child",
            "content://com.android.externalstorage.documents/tree/primary%3ADocuments%2FWork"
        )
        val digest = "d".repeat(64)
        val run = ScanRun(
            id = "baseline-overlap",
            sessionId = "session-overlap",
            type = ScanType.BASELINE,
            status = ScanStatus.COMPLETED,
            requestedAtEpochMillis = 100L,
            startedAtEpochMillis = 110L,
            endedAtEpochMillis = 200L,
            targetIds = listOf(parent.id, child.id),
            targetOutcomes = listOf(
                TargetScanOutcome(parent.id, TargetScanStatus.COMPLETE, 1, 1, accessCoverage = TargetAccessCoverage.COMPLETE),
                TargetScanOutcome(child.id, TargetScanStatus.COMPLETE, 2, 2, accessCoverage = TargetAccessCoverage.COMPLETE)
            ),
            itemCount = 3,
            hashedCount = 3
        )
        val sharedParentRepresentation = FileScanItem(
            id = "parent-entry", scanRunId = run.id, sessionId = run.sessionId, targetId = parent.id,
            displayName = "same.txt", documentUri = "content://com.android.externalstorage.documents/document/primary%3ADocuments%2FWork%2Fsame.txt",
            mimeType = "text/plain", sizeBytes = 10L, createdAtEpochMillis = null, modifiedAtEpochMillis = null,
            sha256 = digest, hashStatus = FileHashStatus.SUCCESS, accessStatus = FileAccessStatus.READABLE,
            scannedAtEpochMillis = 150L, classification = EvidenceClassification.OBSERVED,
            providerItemId = "same-provider-document"
        )
        val sharedChildRepresentation = sharedParentRepresentation.copy(
            id = "child-entry",
            targetId = child.id
        )
        val distinctCopy = sharedParentRepresentation.copy(
            id = "distinct-copy",
            targetId = child.id,
            displayName = "copy.txt",
            providerItemId = "different-provider-document"
        )

        val receipt = BaselineReceiptGenerator.buildReceipt(
            sessionTargets = listOf(parent, child),
            baselineRun = run,
            items = listOf(sharedParentRepresentation, sharedChildRepresentation, distinctCopy),
            generatedAtEpochMillis = 300L
        )

        assertEquals(2, receipt.totalDiscoveredCount)
        assertEquals(2, receipt.totalHashedCount)
        assertEquals(3, receipt.fileInventory.size)
        assertTrue(receipt.coverageLimitations.any { it.contains("deduplicated in aggregate counts") })
    }

    @Test
    fun generate_completeBaseline_buildsReceiptWithScopeInventoryCoverageAndPersistsEvidence() = runBlocking {
        val store = FakeStore()
        val sessions = FakeSessionRepository(store)
        val inventory = FakeFileInventoryRepository(store)
        val evidence = FakeEvidenceRepository(store)

        val safTarget = ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "Documents",
            "content://com.android.externalstorage.documents/tree/primary%3ADocuments")
        val mediaTarget = ScanTarget("target-images", ScanTargetType.MEDIASTORE_IMAGES, "Images")
        val targets = listOf(safTarget, mediaTarget)

        val session = RepairAuditFixtures.session(SessionStatus.PREPARING, "s-receipt-1").let {
            it.copy(configuration = it.configuration.copy(scanTargets = targets))
        }
        sessions.createSession(session)

        val scanId = "baseline-s-receipt-1"
        val items = listOf(
            FileScanItem(
                id = "$scanId:saf-1:0",
                scanRunId = scanId,
                sessionId = session.id,
                targetId = "saf-1",
                displayName = "contract.pdf",
                documentUri = "${safTarget.uri}/document/contract.pdf",
                mimeType = "application/pdf",
                sizeBytes = 12_000L,
                createdAtEpochMillis = null,
                modifiedAtEpochMillis = 1_735_689_500_000L,
                sha256 = "a".repeat(64),
                hashStatus = FileHashStatus.SUCCESS,
                accessStatus = FileAccessStatus.READABLE,
                scannedAtEpochMillis = 1_735_689_650_000L,
                classification = EvidenceClassification.OBSERVED
            ),
            FileScanItem(
                id = "$scanId:target-images:0",
                scanRunId = scanId,
                sessionId = session.id,
                targetId = "target-images",
                displayName = "id.jpg",
                documentUri = "content://media/external/images/media/7",
                mimeType = "image/jpeg",
                sizeBytes = 4_500L,
                createdAtEpochMillis = 1_735_689_400_000L,
                modifiedAtEpochMillis = 1_735_689_450_000L,
                sha256 = "b".repeat(64),
                hashStatus = FileHashStatus.SUCCESS,
                accessStatus = FileAccessStatus.READABLE,
                scannedAtEpochMillis = 1_735_689_655_000L,
                classification = EvidenceClassification.OBSERVED
            )
        )
        val run = ScanRun(
            id = scanId,
            sessionId = session.id,
            type = ScanType.BASELINE,
            status = ScanStatus.COMPLETED,
            requestedAtEpochMillis = 1_735_689_600_000L,
            startedAtEpochMillis = 1_735_689_610_000L,
            endedAtEpochMillis = 1_735_689_660_000L,
            targetIds = targets.map { it.id },
            targetOutcomes = listOf(
                TargetScanOutcome("saf-1", TargetScanStatus.COMPLETE, 1, 1),
                TargetScanOutcome("target-images", TargetScanStatus.COMPLETE, 1, 1)
            ),
            itemCount = 2,
            hashedCount = 2
        )
        inventory.saveScanResult(FileScanResult(run, items))

        val generator = BaselineReceiptGenerator(
            sessionRepository = sessions,
            inventoryRepository = inventory,
            evidenceRepository = evidence,
            clock = { 1_735_689_700_000L }
        )

        val receipt = generator.generate(session.id, persistEvidence = true)
        assertNotNull(receipt)
        receipt!!

        assertEquals(session.id, receipt.sessionId)
        assertEquals(scanId, receipt.scanRunId)
        assertEquals(1_735_689_660_000L, receipt.scanEndedAtEpochMillis)
        assertEquals(2, receipt.selectedMonitoringScope.size)
        assertEquals(2, receipt.fileInventory.size)
        assertEquals(2, receipt.totalDiscoveredCount)
        assertEquals(2, receipt.totalHashedCount)
        assertEquals(0, receipt.failedOrUnavailableCount)
        assertEquals(ReportCoverage.COMPLETE_SELECTED_SCOPE, receipt.scanCoverage)
        assertFalse(receipt.partialBaselineConfirmedByOwner)
        assertTrue(Sha256Hex.isValid(receipt.receiptDigestSha256))
        assertNotNull(receipt.evidenceRecordId)

        // Verify JSON contains key fields (sessionId, coverage, inventory)
        val json = receipt.toCanonicalJson()
        assertTrue(json.contains(session.id))
        assertTrue(json.contains("COMPLETE_SELECTED_SCOPE"))
        assertTrue(json.contains("contract.pdf"))
        assertTrue(json.contains("id.jpg"))

        // Verify EvidenceRecord persisted cleanly in Member A's EvidenceRepository
        val savedEvidence = evidence.getEvidence(RecordScope.Session(session.id))
        assertEquals(1, savedEvidence.size)
        val ev = savedEvidence.single()
        assertEquals(EvidenceType.FILE_SCAN, ev.type)
        assertEquals(RecordReference(SourceRecordType.SCAN_RUN, scanId), ev.sourceReference)
        assertEquals(receipt.receiptDigestSha256, ev.details["receiptSha256"])

        // Idempotent second call succeeds without throwing
        val receipt2 = generator.generate(session.id, persistEvidence = true)
        assertEquals(receipt.receiptDigestSha256, receipt2?.receiptDigestSha256)
        assertEquals(1, evidence.getEvidence(RecordScope.Session(session.id)).size)
    }

    @Test
    fun generate_partialOrHashFailureBaseline_marksCoveragePartialAndRecordsConfirmation() = runBlocking {
        val store = FakeStore()
        val sessions = FakeSessionRepository(store)
        val inventory = FakeFileInventoryRepository(store)
        val evidence = FakeEvidenceRepository(store)

        val mediaTarget = ScanTarget("target-images", ScanTargetType.MEDIASTORE_IMAGES, "Images")
        val session = RepairAuditFixtures.session(SessionStatus.PREPARING, "s-receipt-partial").let {
            it.copy(configuration = it.configuration.copy(scanTargets = listOf(mediaTarget)))
        }
        sessions.createSession(session)

        val scanId = "baseline-s-receipt-partial"
        val items = listOf(
            FileScanItem(
                id = "$scanId:0",
                scanRunId = scanId,
                sessionId = session.id,
                targetId = "target-images",
                displayName = "cloud_offline.jpg",
                documentUri = "content://media/external/images/media/9",
                mimeType = "image/jpeg",
                sizeBytes = 1_000L,
                createdAtEpochMillis = null,
                modifiedAtEpochMillis = null,
                sha256 = null,
                hashStatus = FileHashStatus.CLOUD_ITEM_OFFLINE,
                accessStatus = FileAccessStatus.CLOUD_ITEM_OFFLINE,
                scannedAtEpochMillis = 1_735_689_650_000L,
                classification = EvidenceClassification.UNAVAILABLE,
                details = "Offline cloud item"
            )
        )
        val run = ScanRun(
            id = scanId,
            sessionId = session.id,
            type = ScanType.BASELINE,
            status = ScanStatus.PARTIAL,
            requestedAtEpochMillis = 1_735_689_600_000L,
            startedAtEpochMillis = 1_735_689_610_000L,
            endedAtEpochMillis = 1_735_689_660_000L,
            targetIds = listOf("target-images"),
            targetOutcomes = listOf(
                TargetScanOutcome("target-images", TargetScanStatus.PARTIAL, 1, 0, "1 cloud offline")
            ),
            itemCount = 1,
            hashedCount = 0,
            details = "Partial baseline"
        )
        inventory.saveScanResult(FileScanResult(run, items))

        val generator = BaselineReceiptGenerator(sessions, inventory, evidence, clock = { 1_735_689_700_000L })
        val confirmedRecord = generator.recordPartialBaselineConfirmation(
            sessionId = session.id,
            baselineScanRunId = scanId,
            limitations = listOf("Cloud item could not be hashed")
        )
        assertNotNull(confirmedRecord)

        val receipt = generator.generate(session.id, persistEvidence = true)
        assertNotNull(receipt)
        receipt!!
        assertEquals(ReportCoverage.PARTIAL, receipt.scanCoverage)
        assertTrue(receipt.partialBaselineConfirmedByOwner)
        assertEquals(1, receipt.failedOrUnavailableCount)
        assertTrue(receipt.coverageLimitations.isNotEmpty())
    }
}
