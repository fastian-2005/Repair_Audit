package com.alpha.repairaudit.ui.evidence

import com.alpha.repairaudit.core.model.AppActivityEvent
import com.alpha.repairaudit.core.model.AppActivityType
import com.alpha.repairaudit.core.model.CapabilityStatus
import com.alpha.repairaudit.core.model.CollectorType
import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.EvidenceRecord
import com.alpha.repairaudit.core.model.EvidenceSource
import com.alpha.repairaudit.core.model.EvidenceType
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileChangeFinding
import com.alpha.repairaudit.core.model.FileChangeType
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.FileScanItem
import com.alpha.repairaudit.core.model.FileScanResult
import com.alpha.repairaudit.core.model.GapIntervalKnowledge
import com.alpha.repairaudit.core.model.GapReason
import com.alpha.repairaudit.core.model.GapRecoveryState
import com.alpha.repairaudit.core.model.MonitoringGap
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.RecordReference
import com.alpha.repairaudit.core.model.ScanRun
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.model.SourceRecordType
import com.alpha.repairaudit.core.model.TargetScanOutcome
import com.alpha.repairaudit.core.model.TargetScanStatus
import com.alpha.repairaudit.core.model.UsbConnectionObservation
import com.alpha.repairaudit.core.model.UsbConnectionState
import com.alpha.repairaudit.core.model.UsbModeSource
import com.alpha.repairaudit.fake.FakeAppActivityRepository
import com.alpha.repairaudit.fake.FakeEvidenceRepository
import com.alpha.repairaudit.fake.FakeFileInventoryRepository
import com.alpha.repairaudit.fake.FakeSessionRepository
import com.alpha.repairaudit.fake.FakeStore
import com.alpha.repairaudit.fake.FakeUsbObservationRepository
import com.alpha.repairaudit.fixtures.RepairAuditFixtures
import com.alpha.repairaudit.monitoring.files.FileChangeDetectionEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class EvidenceDetailViewModelTest {

    private var now = RepairAuditFixtures.REFERENCE_TIME
    private lateinit var store: FakeStore
    private lateinit var sessions: FakeSessionRepository
    private lateinit var inventory: FakeFileInventoryRepository
    private lateinit var evidence: FakeEvidenceRepository
    private lateinit var apps: FakeAppActivityRepository
    private lateinit var usb: FakeUsbObservationRepository
    private lateinit var scope: CoroutineScope

    private val target = ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "Documents", "content://tree/docs")

    @Before
    fun setUp() {
        store = FakeStore()
        sessions = FakeSessionRepository(store)
        inventory = FakeFileInventoryRepository(store)
        evidence = FakeEvidenceRepository(store)
        apps = FakeAppActivityRepository(store)
        usb = FakeUsbObservationRepository(store)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun loadDetail_persistedFinding_resolvesSupportingEvidenceScansItemsTimestampsAndActivity() = runBlocking {
        val sessionId = "s-ev-1"
        val baselineId = "base-$sessionId"
        val periodicId = "per-$sessionId"

        val prep = RepairAuditFixtures.session(SessionStatus.PREPARING, sessionId).let {
            it.copy(configuration = it.configuration.copy(scanTargets = listOf(target)))
        }
        sessions.createSession(prep)

        val baseItem = FileScanItem(
            id = "item-base-1",
            scanRunId = baselineId,
            sessionId = sessionId,
            targetId = target.id,
            displayName = "notes.txt",
            documentUri = "content://docs/notes.txt",
            mimeType = "text/plain",
            sizeBytes = 100L,
            createdAtEpochMillis = null,
            modifiedAtEpochMillis = now + 5,
            sha256 = "a".repeat(64),
            hashStatus = FileHashStatus.SUCCESS,
            accessStatus = FileAccessStatus.READABLE,
            scannedAtEpochMillis = now + 10,
            classification = EvidenceClassification.OBSERVED
        )
        inventory.saveScanResult(
            FileScanResult(
                run = ScanRun(
                    id = baselineId,
                    sessionId = sessionId,
                    type = ScanType.BASELINE,
                    status = ScanStatus.COMPLETED,
                    requestedAtEpochMillis = now,
                    startedAtEpochMillis = now + 1,
                    endedAtEpochMillis = now + 15,
                    targetIds = listOf(target.id),
                    targetOutcomes = listOf(TargetScanOutcome(target.id, TargetScanStatus.COMPLETE, 1, 1)),
                    itemCount = 1,
                    hashedCount = 1
                ),
                items = listOf(baseItem)
            )
        )
        sessions.updateSession(
            sessionId,
            SessionStatus.PREPARING,
            prep.copy(status = SessionStatus.READY, startedAtEpochMillis = now, baselineScanId = baselineId)
        )

        val modItem = baseItem.copy(
            id = "item-per-1",
            scanRunId = periodicId,
            modifiedAtEpochMillis = now + 120,
            sha256 = "b".repeat(64),
            scannedAtEpochMillis = now + 150
        )
        inventory.saveScanResult(
            FileScanResult(
                run = ScanRun(
                    id = periodicId,
                    sessionId = sessionId,
                    type = ScanType.PERIODIC,
                    status = ScanStatus.COMPLETED,
                    requestedAtEpochMillis = now + 140,
                    startedAtEpochMillis = now + 145,
                    endedAtEpochMillis = now + 160,
                    targetIds = listOf(target.id),
                    targetOutcomes = listOf(TargetScanOutcome(target.id, TargetScanStatus.COMPLETE, 1, 1)),
                    itemCount = 1,
                    hashedCount = 1
                ),
                items = listOf(modItem)
            )
        )

        val appEvent = AppActivityEvent(
            id = "app-ev-1",
            packageName = "com.example.editor",
            appLabelSnapshot = "Editor",
            eventType = AppActivityType.FOREGROUND,
            platformEventType = 1,
            eventAtEpochMillis = now + 90,
            collectedAtEpochMillis = now + 95,
            operatingMode = OperatingMode.FULL_REPAIR_SESSION,
            sessionId = sessionId,
            belongsToRepairSession = true,
            wasWatched = true
        )
        apps.saveEvents(listOf(appEvent))

        val usbObs = UsbConnectionObservation(
            id = "usb-ev-1",
            sessionId = sessionId,
            operatingMode = OperatingMode.FULL_REPAIR_SESSION,
            belongsToRepairSession = true,
            connectionState = UsbConnectionState.CONNECTION_SIGNAL,
            usbPowerPresent = true,
            configured = null,
            mtpEnabled = null,
            ptpEnabled = null,
            modeSource = UsbModeSource.PUBLIC_SIGNAL,
            source = EvidenceSource.USB_STATE_BROADCAST,
            eventAtEpochMillis = now + 100,
            collectedAtEpochMillis = now + 102,
            connectionCapability = CapabilityStatus.GRANTED,
            modeCapability = CapabilityStatus.UNSUPPORTED,
            classification = EvidenceClassification.OBSERVED
        )
        usb.saveObservations(listOf(usbObs))

        val gap = MonitoringGap(
            id = "gap-ev-1",
            operatingMode = OperatingMode.FULL_REPAIR_SESSION,
            sessionId = sessionId,
            collector = CollectorType.USAGE,
            startedAtEpochMillis = null,
            endedAtEpochMillis = null,
            detectedAtEpochMillis = now + 110,
            reason = GapReason.SYSTEM_DELAYED_WORK,
            source = EvidenceSource.MONITORING_SCHEDULER,
            recoveryState = GapRecoveryState.RECOVERED,
            intervalKnowledge = GapIntervalKnowledge.UNKNOWN
        )
        evidence.saveMonitoringGap(gap)

        val scanEvidence = EvidenceRecord(
            id = "ev-scan-per",
            sessionId = sessionId,
            eventAtEpochMillis = now + 160,
            collectedAtEpochMillis = now + 160,
            source = EvidenceSource.FILE_SCANNER,
            type = EvidenceType.FILE_SCAN,
            operatingMode = OperatingMode.FULL_REPAIR_SESSION,
            belongsToRepairSession = true,
            classification = EvidenceClassification.OBSERVED,
            sourceReference = RecordReference(SourceRecordType.SCAN_RUN, periodicId)
        )
        evidence.saveEvidence(listOf(scanEvidence))

        val finding = FileChangeFinding(
            id = "finding-mod-1",
            sessionId = sessionId,
            type = FileChangeType.MODIFIED,
            baselineScanId = baselineId,
            comparisonScanId = periodicId,
            baselineItemIds = listOf(baseItem.id),
            comparisonItemIds = listOf(modItem.id),
            supportingEvidenceIds = listOf(scanEvidence.id),
            classification = EvidenceClassification.INFERRED,
            explanation = "Content hash changed between baseline and periodic scan.",
            comparedAtEpochMillis = now + 165,
            changeAtEpochMillis = null
        )
        inventory.saveFindings(listOf(finding))

        val primaryEvidence = EvidenceRecord(
            id = "ev-fc-1",
            sessionId = sessionId,
            eventAtEpochMillis = null,
            collectedAtEpochMillis = now + 165,
            source = EvidenceSource.FILE_COMPARISON,
            type = EvidenceType.FILE_CHANGE,
            operatingMode = OperatingMode.FULL_REPAIR_SESSION,
            belongsToRepairSession = true,
            classification = EvidenceClassification.INFERRED,
            sourceReference = RecordReference(SourceRecordType.FILE_CHANGE, finding.id),
            supportingReferences = listOf(
                RecordReference(SourceRecordType.SCAN_RUN, baselineId),
                RecordReference(SourceRecordType.SCAN_RUN, periodicId),
                RecordReference(SourceRecordType.APP_ACTIVITY, appEvent.id),
                RecordReference(SourceRecordType.USB_OBSERVATION, usbObs.id),
                RecordReference(SourceRecordType.MONITORING_GAP, gap.id)
            ),
            details = mapOf("changedField" to "CONTENT_SHA256")
        )
        evidence.saveEvidence(listOf(primaryEvidence))

        val vm = EvidenceDetailViewModel(
            sessionRepository = sessions,
            fileInventoryRepository = inventory,
            evidenceRepository = evidence,
            appActivityRepository = apps,
            usbObservationRepository = usb,
            coroutineScope = scope
        )
        vm.loadDetail(sessionId = sessionId, findingId = finding.id)

        val state = vm.uiState.value
        assertFalse(state.isLoading)
        assertNull(state.errorMessage)
        assertTrue(state.hasContent)
        assertEquals(finding.id, state.finding?.id)
        assertEquals(primaryEvidence.id, state.primaryEvidenceRecord?.id)
        assertEquals(EvidenceClassification.INFERRED, state.classification)
        assertEquals(EvidenceSource.FILE_COMPARISON, state.source)
        assertEquals(OperatingMode.FULL_REPAIR_SESSION, state.operatingMode)
        assertEquals(listOf(baselineId, periodicId), state.relevantScanRuns.map { it.id })
        assertEquals(listOf(baseItem.id), state.baselineFileItems.map { it.id })
        assertEquals(listOf(modItem.id), state.comparisonFileItems.map { it.id })
        assertTrue(state.supportingEvidenceRecords.any { it.id == scanEvidence.id })
        assertEquals(listOf(appEvent.id), state.supportingAppEvents.map { it.id })
        assertEquals(listOf(usbObs.id), state.supportingUsbObservations.map { it.id })
        assertEquals(listOf(gap.id), state.overlappingMonitoringGaps.map { it.id })

        val actualChangeTs = state.timestampDetails.firstOrNull { it.label == "Actual Change Time" }
        assertNotNull(actualChangeTs)
        assertNull(actualChangeTs?.epochMillis)
        assertTrue(actualChangeTs?.fallbackNote?.contains("infers difference") == true)
        assertEquals("Possible change", EvidenceClassification.INFERRED.presentation().shortLabel)
        assertEquals("Possible change", EvidenceClassification.INFERRED.presentation().label)
        assertTrue(EvidenceClassification.INFERRED.presentation().caveatText.contains("does not show who"))
    }

    @Test
    fun loadDetail_unpersistedComputedFinding_reconstructsFindingFromBaselineAndComparisonScans() = runBlocking {
        val sessionId = "s-ev-2"
        val baselineId = "base-$sessionId"
        val periodicId = "per-$sessionId"

        val prep = RepairAuditFixtures.session(SessionStatus.PREPARING, sessionId).let {
            it.copy(configuration = it.configuration.copy(scanTargets = listOf(target)))
        }
        sessions.createSession(prep)

        val baseResult = FileScanResult(
            run = ScanRun(
                id = baselineId,
                sessionId = sessionId,
                type = ScanType.BASELINE,
                status = ScanStatus.COMPLETED,
                requestedAtEpochMillis = now,
                startedAtEpochMillis = now + 1,
                endedAtEpochMillis = now + 5,
                targetIds = listOf(target.id),
                targetOutcomes = listOf(TargetScanOutcome(target.id, TargetScanStatus.COMPLETE, 0, 0)),
                itemCount = 0,
                hashedCount = 0
            ),
            items = emptyList()
        )
        inventory.saveScanResult(baseResult)
        sessions.updateSession(
            sessionId,
            SessionStatus.PREPARING,
            prep.copy(status = SessionStatus.READY, startedAtEpochMillis = now, baselineScanId = baselineId)
        )

        val addedItem = FileScanItem(
            id = "item-new-1",
            scanRunId = periodicId,
            sessionId = sessionId,
            targetId = target.id,
            displayName = "payload.apk",
            documentUri = "content://docs/payload.apk",
            mimeType = "application/vnd.android.package-archive",
            sizeBytes = 2048L,
            createdAtEpochMillis = null,
            modifiedAtEpochMillis = now + 45,
            sha256 = "c".repeat(64),
            hashStatus = FileHashStatus.SUCCESS,
            accessStatus = FileAccessStatus.READABLE,
            scannedAtEpochMillis = now + 50,
            classification = EvidenceClassification.OBSERVED
        )
        val perResult = FileScanResult(
            run = ScanRun(
                id = periodicId,
                sessionId = sessionId,
                type = ScanType.PERIODIC,
                status = ScanStatus.COMPLETED,
                requestedAtEpochMillis = now + 40,
                startedAtEpochMillis = now + 42,
                endedAtEpochMillis = now + 55,
                targetIds = listOf(target.id),
                targetOutcomes = listOf(TargetScanOutcome(target.id, TargetScanStatus.COMPLETE, 1, 1)),
                itemCount = 1,
                hashedCount = 1
            ),
            items = listOf(addedItem)
        )
        inventory.saveScanResult(perResult)

        // Compute analysis without persisting findings to repository
        val computedFinding = FileChangeDetectionEngine()
            .analyze(listOf(target), baseResult, perResult)
            .repositoryFindings
            .first { it.type == FileChangeType.ADDED }

        val vm = EvidenceDetailViewModel(
            sessionRepository = sessions,
            fileInventoryRepository = inventory,
            evidenceRepository = evidence,
            appActivityRepository = apps,
            usbObservationRepository = usb,
            coroutineScope = scope
        )
        vm.loadDetail(
            sessionId = sessionId,
            findingId = computedFinding.id,
            baselineScanId = baselineId,
            comparisonScanId = periodicId
        )

        val state = vm.uiState.value
        assertFalse(state.isLoading)
        assertNull(state.errorMessage)
        assertNotNull(state.finding)
        assertEquals(FileChangeType.ADDED, state.finding?.type)
        assertEquals(EvidenceClassification.INFERRED, state.classification)
        assertEquals(listOf(addedItem.id), state.comparisonFileItems.map { it.id })
        assertEquals(listOf(baselineId, periodicId), state.relevantScanRuns.map { it.id })
    }
}
