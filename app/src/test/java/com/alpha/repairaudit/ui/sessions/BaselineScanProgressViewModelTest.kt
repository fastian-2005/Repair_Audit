package com.alpha.repairaudit.ui.sessions

import com.alpha.repairaudit.core.model.CapabilityId
import com.alpha.repairaudit.core.model.CapabilityStatus
import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.FileScanItem
import com.alpha.repairaudit.core.model.FileScanRequest
import com.alpha.repairaudit.core.model.FileScanResult
import com.alpha.repairaudit.core.model.RecordScope
import com.alpha.repairaudit.core.model.ReportCoverage
import com.alpha.repairaudit.core.model.ScanRun
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.model.TargetScanOutcome
import com.alpha.repairaudit.core.model.TargetScanStatus
import com.alpha.repairaudit.core.repository.FileScanExecutor
import com.alpha.repairaudit.fake.FakeCapabilityChecker
import com.alpha.repairaudit.fake.FakeEvidenceRepository
import com.alpha.repairaudit.fake.FakeFileInventoryRepository
import com.alpha.repairaudit.fake.FakeMonitoringController
import com.alpha.repairaudit.fake.FakeOperatingModeRepository
import com.alpha.repairaudit.fake.FakeSessionRepository
import com.alpha.repairaudit.fake.FakeStore
import com.alpha.repairaudit.fixtures.RepairAuditFixtures
import com.alpha.repairaudit.monitoring.files.BaselineReceiptGenerator
import com.alpha.repairaudit.monitoring.files.BaselineScanProgress
import com.alpha.repairaudit.monitoring.files.ScanProgressError
import com.alpha.repairaudit.monitoring.files.ScanProgressPhase
import com.alpha.repairaudit.monitoring.files.ScanProgressTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Unit tests for [BaselineScanProgressViewModel] (B6.7, B6.8):
 * - Displays discovered, scanned, hashed, failed counts and errors.
 * - Supports live progress from [ScanProgressTracker] and fallback reconstruction from [FileInventoryRepository].
 * - Requires explicit owner confirmation before proceeding with a partial baseline.
 * - Marks report coverage [ReportCoverage.PARTIAL] and persists receipt evidence into [EvidenceRepository].
 */
class BaselineScanProgressViewModelTest {

    private var now = RepairAuditFixtures.REFERENCE_TIME
    private lateinit var store: FakeStore
    private lateinit var inventory: FakeFileInventoryRepository
    private lateinit var sessions: FakeSessionRepository
    private lateinit var modes: FakeOperatingModeRepository
    private lateinit var evidence: FakeEvidenceRepository
    private lateinit var tracker: ScanProgressTracker
    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        store = FakeStore()
        inventory = FakeFileInventoryRepository(store)
        sessions = FakeSessionRepository(store)
        modes = FakeOperatingModeRepository(store)
        evidence = FakeEvidenceRepository(store)
        tracker = ScanProgressTracker()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun buildVm(
        retrySucceeds: Boolean = false
    ): BaselineScanProgressViewModel {
        val capabilities = FakeCapabilityChecker(now = { now++ }).apply {
            setStatus(CapabilityId.USAGE_ACCESS, CapabilityStatus.GRANTED)
            setStatus(CapabilityId.SAF_FOLDER_ACCESS, CapabilityStatus.GRANTED, RepairAuditFixtures.TARGET_ID)
        }
        val executor = object : FileScanExecutor {
            override suspend fun execute(request: FileScanRequest): FileScanResult {
                val target = request.targets.single()
                val status = if (retrySucceeds) ScanStatus.COMPLETED else ScanStatus.PARTIAL
                val outcomeStatus = if (retrySucceeds) TargetScanStatus.COMPLETE else TargetScanStatus.PARTIAL
                val item = FileScanItem(
                    id = "${request.scanRunId}:0",
                    scanRunId = request.scanRunId,
                    sessionId = request.sessionId,
                    targetId = target.id,
                    displayName = "doc.txt",
                    documentUri = "${target.uri}/doc.txt",
                    mimeType = "text/plain",
                    sizeBytes = 100L,
                    createdAtEpochMillis = null,
                    modifiedAtEpochMillis = now,
                    sha256 = if (retrySucceeds) "a".repeat(64) else null,
                    hashStatus = if (retrySucceeds) FileHashStatus.SUCCESS else FileHashStatus.CLOUD_ITEM_OFFLINE,
                    accessStatus = if (retrySucceeds) FileAccessStatus.READABLE else FileAccessStatus.CLOUD_ITEM_OFFLINE,
                    scannedAtEpochMillis = now,
                    classification = if (retrySucceeds) EvidenceClassification.OBSERVED else EvidenceClassification.UNAVAILABLE,
                    details = if (retrySucceeds) null else "Cloud offline"
                )
                val run = ScanRun(
                    id = request.scanRunId,
                    sessionId = request.sessionId,
                    type = request.type,
                    status = status,
                    requestedAtEpochMillis = request.requestedAtEpochMillis,
                    startedAtEpochMillis = request.requestedAtEpochMillis + 10,
                    endedAtEpochMillis = request.requestedAtEpochMillis + 50,
                    targetIds = listOf(target.id),
                    targetOutcomes = listOf(
                        TargetScanOutcome(
                            targetId = target.id,
                            status = outcomeStatus,
                            enumeratedCount = 1,
                            hashedCount = if (retrySucceeds) 1 else 0,
                            details = if (retrySucceeds) null else "Partial baseline"
                        )
                    ),
                    itemCount = 1,
                    hashedCount = if (retrySucceeds) 1 else 0,
                    details = if (retrySucceeds) null else "Partial baseline"
                )
                val res = FileScanResult(run, listOf(item))
                inventory.saveScanResult(res)
                return res
            }
        }
        val controller = FakeMonitoringController(
            store = store,
            modes = modes,
            sessions = sessions,
            inventory = inventory,
            scanExecutor = executor,
            capabilities = capabilities,
            evidence = evidence,
            now = { now++ }
        )
        return BaselineScanProgressViewModel(
            monitoringController = controller,
            sessionRepository = sessions,
            fileInventoryRepository = inventory,
            evidenceRepository = evidence,
            scanProgressTracker = tracker,
            coroutineScope = scope
        )
    }

    @Test
    fun loadSession_observesLiveTrackerProgressAndUpdatesCounts() = runBlocking {
        val target = ScanTarget(
            id = RepairAuditFixtures.TARGET_ID,
            type = ScanTargetType.SAF_FOLDER,
            displayName = "Documents",
            uri = RepairAuditFixtures.TARGET_URI
        )
        val session = RepairAuditFixtures.session(SessionStatus.PREPARING, "s-live").let {
            it.copy(configuration = it.configuration.copy(scanTargets = listOf(target)))
        }
        sessions.createSession(session)
        inventory.saveScanRun(
            ScanRun(
                id = "baseline-s-live",
                sessionId = session.id,
                type = ScanType.BASELINE,
                status = ScanStatus.PENDING,
                requestedAtEpochMillis = now,
                startedAtEpochMillis = null,
                endedAtEpochMillis = null,
                targetIds = listOf(target.id)
            )
        )

        val vm = buildVm()
        vm.loadSession(session.id)

        tracker.publish(
            BaselineScanProgress(
                sessionId = session.id,
                scanRunId = "baseline-s-live",
                phase = ScanProgressPhase.HASHING,
                currentTargetName = "Documents",
                completedTargets = 0,
                totalTargets = 1,
                discoveredFilesCount = 10,
                scannedFilesCount = 4,
                hashedFilesCount = 3,
                failedFilesCount = 1,
                currentFileName = "secret.pdf",
                errors = listOf(
                    ScanProgressError(
                        targetId = target.id,
                        targetName = "Documents",
                        itemName = "locked.bin",
                        hashStatus = FileHashStatus.PERMISSION_DENIED,
                        message = "Permission denied"
                    )
                ),
                reportCoverage = ReportCoverage.PARTIAL,
                updatedAtEpochMillis = now
            )
        )

        val state = vm.uiState.value
        assertFalse(state.isLoading)
        assertNotNull(state.progress)
        assertEquals(10, state.progress?.discoveredFilesCount)
        assertEquals(4, state.progress?.scannedFilesCount)
        assertEquals(3, state.progress?.hashedFilesCount)
        assertEquals(1, state.progress?.failedFilesCount)
        assertEquals("secret.pdf", state.progress?.currentFileName)
        assertEquals(1, state.progress?.errors?.size)
        assertEquals(ReportCoverage.PARTIAL, state.reportCoverage)
    }

    @Test
    fun progressFromDifferentScanIsIgnoredAndCannotEnablePartialConfirmation() = runBlocking {
        val target = ScanTarget(
            id = RepairAuditFixtures.TARGET_ID,
            type = ScanTargetType.SAF_FOLDER,
            displayName = "Documents",
            uri = RepairAuditFixtures.TARGET_URI
        )
        val session = RepairAuditFixtures.session(SessionStatus.PREPARING, "s-progress-scope").let {
            it.copy(configuration = it.configuration.copy(scanTargets = listOf(target)))
        }
        sessions.createSession(session)

        val baselineId = "baseline-${session.id}"
        val baselineItem = FileScanItem(
            id = "$baselineId:0",
            scanRunId = baselineId,
            sessionId = session.id,
            targetId = target.id,
            displayName = "ok.txt",
            documentUri = "${target.uri}/ok.txt",
            mimeType = "text/plain",
            sizeBytes = 10L,
            createdAtEpochMillis = null,
            modifiedAtEpochMillis = now,
            sha256 = "e".repeat(64),
            hashStatus = FileHashStatus.SUCCESS,
            accessStatus = FileAccessStatus.READABLE,
            scannedAtEpochMillis = now,
            classification = EvidenceClassification.OBSERVED
        )
        val baselineRun = ScanRun(
            id = baselineId,
            sessionId = session.id,
            type = ScanType.BASELINE,
            status = ScanStatus.COMPLETED,
            requestedAtEpochMillis = now,
            startedAtEpochMillis = now + 1,
            endedAtEpochMillis = now + 2,
            targetIds = listOf(target.id),
            targetOutcomes = listOf(TargetScanOutcome(target.id, TargetScanStatus.COMPLETE, 1, 1)),
            itemCount = 1,
            hashedCount = 1
        )
        inventory.saveScanResult(FileScanResult(baselineRun, listOf(baselineItem)))

        val vm = buildVm()
        vm.loadSession(session.id)
        tracker.publish(
            BaselineScanProgress(
                sessionId = session.id,
                scanRunId = "unrelated-periodic-scan",
                phase = ScanProgressPhase.PARTIAL,
                discoveredFilesCount = 20,
                scannedFilesCount = 2,
                hashedFilesCount = 1,
                failedFilesCount = 1,
                errors = listOf(
                    ScanProgressError(
                        targetId = target.id,
                        targetName = "Documents",
                        hashStatus = FileHashStatus.PERMISSION_DENIED,
                        message = "Unrelated scan permission error"
                    )
                ),
                reportCoverage = ReportCoverage.PARTIAL,
                updatedAtEpochMillis = now
            )
        )

        val state = vm.uiState.value
        assertEquals(baselineId, state.progress?.scanRunId)
        assertEquals(1, state.progress?.discoveredFilesCount)
        assertFalse(state.hasPartialFailures)
        assertFalse(state.canProceedWithPartialBaseline)
    }

    @Test
    fun partialBaseline_requiresExplicitConfirmationBeforeProceedingAndMarksCoveragePartial() = runBlocking {
        val target = ScanTarget(
            id = RepairAuditFixtures.TARGET_ID,
            type = ScanTargetType.SAF_FOLDER,
            displayName = "Documents",
            uri = RepairAuditFixtures.TARGET_URI
        )
        val session = RepairAuditFixtures.session(SessionStatus.PREPARING, "s-partial-confirm").let {
            it.copy(configuration = it.configuration.copy(scanTargets = listOf(target)))
        }
        sessions.createSession(session)
        modes.updateOperatingMode(
            com.alpha.repairaudit.core.model.OperatingMode.INACTIVE,
            null,
            com.alpha.repairaudit.core.model.OperatingMode.FULL_REPAIR_SESSION,
            session.id,
            now
        )

        val scanId = "baseline-${session.id}"
        val items = listOf(
            FileScanItem(
                id = "$scanId:0",
                scanRunId = scanId,
                sessionId = session.id,
                targetId = target.id,
                displayName = "ok.txt",
                documentUri = "${target.uri}/ok.txt",
                mimeType = "text/plain",
                sizeBytes = 50L,
                createdAtEpochMillis = null,
                modifiedAtEpochMillis = now,
                sha256 = "d".repeat(64),
                hashStatus = FileHashStatus.SUCCESS,
                accessStatus = FileAccessStatus.READABLE,
                scannedAtEpochMillis = now,
                classification = EvidenceClassification.OBSERVED
            ),
            FileScanItem(
                id = "$scanId:1",
                scanRunId = scanId,
                sessionId = session.id,
                targetId = target.id,
                displayName = "offline.jpg",
                documentUri = "${target.uri}/offline.jpg",
                mimeType = "image/jpeg",
                sizeBytes = 200L,
                createdAtEpochMillis = null,
                modifiedAtEpochMillis = now,
                sha256 = null,
                hashStatus = FileHashStatus.CLOUD_ITEM_OFFLINE,
                accessStatus = FileAccessStatus.CLOUD_ITEM_OFFLINE,
                scannedAtEpochMillis = now,
                classification = EvidenceClassification.UNAVAILABLE,
                details = "Cloud item offline"
            )
        )
        val run = ScanRun(
            id = scanId,
            sessionId = session.id,
            type = ScanType.BASELINE,
            status = ScanStatus.PARTIAL,
            requestedAtEpochMillis = now,
            startedAtEpochMillis = now + 5,
            endedAtEpochMillis = now + 20,
            targetIds = listOf(target.id),
            targetOutcomes = listOf(
                TargetScanOutcome(target.id, TargetScanStatus.PARTIAL, 2, 1, "1 cloud offline")
            ),
            itemCount = 2,
            hashedCount = 1,
            details = "Partial baseline"
        )
        inventory.saveScanResult(FileScanResult(run, items))

        val vm = buildVm(retrySucceeds = false)
        vm.loadSession(session.id)

        assertTrue(vm.uiState.value.hasPartialFailures)
        assertTrue(vm.uiState.value.canProceedWithPartialBaseline)
        assertEquals(ReportCoverage.PARTIAL, vm.uiState.value.reportCoverage)

        // Attempting direct confirmation without opening dialog is rejected
        vm.onConfirmPartialBaselineProceed()
        assertFalse(vm.uiState.value.partialConfirmedByOwner)
        assertNotNull(vm.uiState.value.errorMessage)

        // Open explicit confirmation dialog -> does not confirm yet
        vm.onRequestPartialBaselineProceed()
        assertTrue(vm.uiState.value.isPartialConfirmationDialogVisible)
        assertFalse(vm.uiState.value.partialConfirmedByOwner)

        // Confirm partial baseline
        vm.onConfirmPartialBaselineProceed()
        val after = vm.uiState.value
        assertFalse(after.isPartialConfirmationDialogVisible)
        assertNotNull(after.baselineRun)
        assertTrue(after.baselineRun?.id != scanId)
        assertFalse(after.partialConfirmedByOwner)
        assertEquals(ReportCoverage.PARTIAL, after.reportCoverage)
        assertNotNull(after.receipt)
        assertEquals(ReportCoverage.PARTIAL, after.receipt?.scanCoverage)
        assertTrue(after.statusMessage?.contains("has not started") == true)

        // EvidenceRepository must contain the partial baseline confirmation record
        val evRecords = evidence.getEvidence(RecordScope.Session(session.id))
        assertTrue(evRecords.any {
            it.sourceReference == com.alpha.repairaudit.core.model.RecordReference(
                com.alpha.repairaudit.core.model.SourceRecordType.SCAN_RUN,
                scanId
            ) &&
                it.details[BaselineReceiptGenerator.KEY_PARTIAL_CONFIRMED] == "true" &&
                it.details[BaselineReceiptGenerator.KEY_REPORT_COVERAGE] == ReportCoverage.PARTIAL.name
        })
    }

    @Test
    fun completeRetryStartsSessionAndDoesNotInheritEarlierPartialConfirmation() = runBlocking {
        val target = ScanTarget(
            id = RepairAuditFixtures.TARGET_ID,
            type = ScanTargetType.SAF_FOLDER,
            displayName = "Documents",
            uri = RepairAuditFixtures.TARGET_URI
        )
        val session = RepairAuditFixtures.session(SessionStatus.PREPARING, "s-complete-retry").let {
            it.copy(configuration = it.configuration.copy(scanTargets = listOf(target)))
        }
        sessions.createSession(session)
        modes.updateOperatingMode(
            com.alpha.repairaudit.core.model.OperatingMode.INACTIVE,
            null,
            com.alpha.repairaudit.core.model.OperatingMode.FULL_REPAIR_SESSION,
            session.id,
            now
        )
        val scanId = "baseline-${session.id}"
        val item = FileScanItem(
            id = "$scanId:0",
            scanRunId = scanId,
            sessionId = session.id,
            targetId = target.id,
            displayName = "offline.jpg",
            documentUri = "${target.uri}/offline.jpg",
            mimeType = "image/jpeg",
            sizeBytes = 200L,
            createdAtEpochMillis = null,
            modifiedAtEpochMillis = now,
            sha256 = null,
            hashStatus = FileHashStatus.CLOUD_ITEM_OFFLINE,
            accessStatus = FileAccessStatus.CLOUD_ITEM_OFFLINE,
            scannedAtEpochMillis = now,
            classification = EvidenceClassification.UNAVAILABLE,
            details = "Cloud item offline"
        )
        val run = ScanRun(
            id = scanId,
            sessionId = session.id,
            type = ScanType.BASELINE,
            status = ScanStatus.PARTIAL,
            requestedAtEpochMillis = now,
            startedAtEpochMillis = now + 1,
            endedAtEpochMillis = now + 2,
            targetIds = listOf(target.id),
            targetOutcomes = listOf(TargetScanOutcome(target.id, TargetScanStatus.PARTIAL, 1, 0, "Partial baseline")),
            itemCount = 1,
            hashedCount = 0,
            details = "Partial baseline"
        )
        inventory.saveScanResult(FileScanResult(run, listOf(item)))

        val vm = buildVm(retrySucceeds = true)
        vm.loadSession(session.id)
        vm.onRequestPartialBaselineProceed()
        vm.onConfirmPartialBaselineProceed()

        val state = vm.uiState.value
        assertEquals(SessionStatus.ACTIVE, state.session?.status)
        assertTrue(state.baselineRun?.id != scanId)
        assertFalse(state.partialConfirmedByOwner)
        assertEquals(ReportCoverage.COMPLETE_SELECTED_SCOPE, state.receipt?.scanCoverage)
        assertFalse(state.receipt?.partialBaselineConfirmedByOwner ?: true)
        assertTrue(state.statusMessage?.contains("complete selected-scope baseline") == true)
        assertTrue(state.statusMessage?.contains("session is ACTIVE") == true)
    }
}
