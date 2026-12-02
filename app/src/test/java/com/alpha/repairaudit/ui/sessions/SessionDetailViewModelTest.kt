package com.alpha.repairaudit.ui.sessions

import com.alpha.repairaudit.core.model.CapabilityId
import com.alpha.repairaudit.core.model.CapabilityStatus
import com.alpha.repairaudit.core.model.CollectorType
import com.alpha.repairaudit.core.model.MonitoringCommandResult
import com.alpha.repairaudit.core.model.MonitoringHealth
import com.alpha.repairaudit.core.model.MonitoringStatus
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.RecoveryTrigger
import com.alpha.repairaudit.core.model.ReportCoverage
import com.alpha.repairaudit.core.model.ReportSummary
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.model.StartRepairSessionRequest
import com.alpha.repairaudit.fake.FakeAppActivityRepository
import com.alpha.repairaudit.fake.FakeCapabilityChecker
import com.alpha.repairaudit.fake.FakeEvidenceRepository
import com.alpha.repairaudit.fake.FakeFileInventoryRepository
import com.alpha.repairaudit.fake.FakeFileScanExecutor
import com.alpha.repairaudit.fake.FakeMonitoringController
import com.alpha.repairaudit.fake.FakeOperatingModeRepository
import com.alpha.repairaudit.fake.FakeReportDataProvider
import com.alpha.repairaudit.fake.FakeSessionRepository
import com.alpha.repairaudit.fake.FakeStore
import com.alpha.repairaudit.fake.FakeUsbObservationRepository
import com.alpha.repairaudit.fixtures.RepairAuditFixtures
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

class SessionDetailViewModelTest {

    private var now = RepairAuditFixtures.REFERENCE_TIME
    private lateinit var store: FakeStore
    private lateinit var modes: FakeOperatingModeRepository
    private lateinit var sessions: FakeSessionRepository
    private lateinit var inventory: FakeFileInventoryRepository
    private lateinit var evidence: FakeEvidenceRepository
    private lateinit var reports: FakeReportDataProvider
    private lateinit var controller: FakeMonitoringController
    private lateinit var scope: CoroutineScope

    private val defaultTarget = ScanTarget(
        id = RepairAuditFixtures.TARGET_ID,
        type = ScanTargetType.SAF_FOLDER,
        displayName = "Documents",
        uri = RepairAuditFixtures.TARGET_URI
    )

    @Before
    fun setUp() {
        store = FakeStore()
        modes = FakeOperatingModeRepository(store)
        sessions = FakeSessionRepository(store)
        inventory = FakeFileInventoryRepository(store)
        evidence = FakeEvidenceRepository(store)
        reports = FakeReportDataProvider(
            store = store,
            appRepo = FakeAppActivityRepository(store),
            inventoryRepo = inventory,
            evidenceRepo = evidence,
            usbRepo = FakeUsbObservationRepository(store),
            sessionRepo = sessions
        )
        val capabilityChecker = FakeCapabilityChecker({ now++ }).apply {
            setStatus(CapabilityId.USAGE_ACCESS, CapabilityStatus.GRANTED)
            setStatus(CapabilityId.SAF_FOLDER_ACCESS, CapabilityStatus.GRANTED, RepairAuditFixtures.TARGET_ID)
        }
        controller = FakeMonitoringController(
            store = store,
            modes = modes,
            sessions = sessions,
            inventory = inventory,
            scanExecutor = FakeFileScanExecutor(inventory) { now++ },
            capabilities = capabilityChecker,
            evidence = evidence,
            now = { now++ }
        )
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun buildVm(): SessionDetailViewModel = SessionDetailViewModel(
        monitoringController = controller,
        sessionRepository = sessions,
        fileInventoryRepository = inventory,
        reportDataProvider = reports,
        coroutineScope = scope
    )

    @Test
    fun missingSessionId_showsNotFoundStateSafely() {
        val vm = buildVm()
        vm.loadSession("unknown-session")

        val state = vm.uiState.value
        assertFalse(state.isLoading)
        assertNull(state.session)
        assertNull(state.presentation)
    }

    @Test
    fun activeAndCompletedTransitions_renderExpectedStatusAndReportAvailability() = runBlocking {
        val started = controller.startFullRepairSession(
            StartRepairSessionRequest(
                watchedApps = emptyList(),
                scanTargets = listOf(defaultTarget)
            )
        ) as MonitoringCommandResult.Success
        val sessionId = started.session!!.id

        val vm = buildVm()
        vm.loadSession(sessionId)

        assertEquals(SessionDisplayStatus.ACTIVE, vm.uiState.value.presentation?.displayStatus)
        assertTrue(vm.uiState.value.presentation?.canFinishSession == true)

        // Trigger completion workflow (B3.6)
        vm.onRequestFinishSession()
        assertTrue(vm.uiState.value.isFinishConfirmationVisible)
        vm.onConfirmFinishSession()

        assertEquals(SessionStatus.AWAITING_FINAL_SCAN, vm.uiState.value.session?.status)
        assertEquals(SessionDisplayStatus.AWAITING_FINAL_SCAN, vm.uiState.value.presentation?.displayStatus)
        assertFalse(vm.uiState.value.presentation?.canFinishSession == true)

        // Simulate Member A report pipeline completion
        val completedSession = vm.uiState.value.session!!
        val finalScanId = "final-$sessionId"
        val reportId = "report-$sessionId"
        reports.saveReportSummary(
            ReportSummary(
                id = reportId,
                sessionId = sessionId,
                generatedAtEpochMillis = now++,
                monitoredScope = completedSession.configuration,
                baselineScanId = completedSession.baselineScanId,
                finalScanId = finalScanId,
                coverage = ReportCoverage.COMPLETE_SELECTED_SCOPE,
                appActivityCount = 2,
                fileChangeCount = 1,
                monitoringGapCount = 0,
                evidenceCounts = emptyMap(),
                limitations = emptyList()
            )
        )
        sessions.completeSession(sessionId, finalScanId, reportId, now++)

        val completedState = vm.uiState.value
        assertEquals(SessionStatus.COMPLETED, completedState.session?.status)
        assertEquals(SessionDisplayStatus.COMPLETED, completedState.presentation?.displayStatus)
        assertTrue(completedState.presentation?.canViewReport == true)
        assertNotNull(completedState.reportData?.summary)
    }

    @Test
    fun interruptedSession_showsManualResumeStatusGapsAndAllowsRecoveryOrFinish() = runBlocking {
        val started = controller.startFullRepairSession(
            StartRepairSessionRequest(
                watchedApps = emptyList(),
                scanTargets = listOf(defaultTarget)
            )
        ) as MonitoringCommandResult.Success
        val sessionId = started.session!!.id

        controller.recover(RecoveryTrigger.BOOT)
        evidence.saveMonitoringHealth(
            MonitoringHealth(
                id = "health-boot",
                operatingMode = OperatingMode.FULL_REPAIR_SESSION,
                sessionId = sessionId,
                collector = CollectorType.SESSION_CONTROLLER,
                status = MonitoringStatus.MANUAL_RESUME_REQUIRED,
                checkedAtEpochMillis = now++,
                lastSuccessfulCollectionAtEpochMillis = null,
                details = "Device rebooted"
            )
        )

        val vm = buildVm()
        vm.loadSession(sessionId)

        val interruptedState = vm.uiState.value
        assertEquals(SessionDisplayStatus.AWAITING_MANUAL_RESUME, interruptedState.presentation?.displayStatus)
        assertTrue(interruptedState.presentation?.requiresManualResume == true)
        assertTrue(interruptedState.presentation?.canReconcileRecovery == true)
        assertTrue(interruptedState.presentation?.canFinishSession == true)
        assertTrue(interruptedState.gaps.isNotEmpty())

        vm.onReconcileRecovery()
        assertNotNull(vm.uiState.value.statusMessage)

        vm.onRequestFinishSession()
        vm.onConfirmFinishSession()
        assertEquals(SessionStatus.AWAITING_FINAL_SCAN, vm.uiState.value.session?.status)
        assertTrue(vm.uiState.value.scans.any { it.type == ScanType.FINAL && it.status == ScanStatus.COMPLETED })
    }

    @Test
    fun failedSession_displaysFailureReason() = runBlocking {
        val failed = RepairAuditFixtures.session(SessionStatus.FAILED, "failed-session-1")
        store.update {
            it.copy(sessions = it.sessions + (failed.id to failed))
        }

        val vm = buildVm()
        vm.loadSession(failed.id)

        val state = vm.uiState.value
        assertEquals(SessionDisplayStatus.FAILED, state.presentation?.displayStatus)
        assertEquals("The repair check could not finish. Review access and try again.", state.presentation?.description)
        assertEquals(failed.failureReason, state.session?.failureReason)
        assertFalse(state.presentation?.canFinishSession == true)
    }
}
