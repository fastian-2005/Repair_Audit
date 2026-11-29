package com.alpha.repairaudit.ui.sessions

import com.alpha.repairaudit.core.model.CapabilityId
import com.alpha.repairaudit.core.model.CapabilityStatus
import com.alpha.repairaudit.core.model.CollectorType
import com.alpha.repairaudit.core.model.EvidenceSource
import com.alpha.repairaudit.core.model.GapIntervalKnowledge
import com.alpha.repairaudit.core.model.GapReason
import com.alpha.repairaudit.core.model.GapRecoveryState
import com.alpha.repairaudit.core.model.MonitoringGap
import com.alpha.repairaudit.core.model.MonitoringHealth
import com.alpha.repairaudit.core.model.MonitoringStatus
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.RecoveryTrigger
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.model.StartRepairSessionRequest
import com.alpha.repairaudit.fake.FakeCapabilityChecker
import com.alpha.repairaudit.fake.FakeEvidenceRepository
import com.alpha.repairaudit.fake.FakeFileInventoryRepository
import com.alpha.repairaudit.fake.FakeFileScanExecutor
import com.alpha.repairaudit.fake.FakeMonitoringController
import com.alpha.repairaudit.fake.FakeOperatingModeRepository
import com.alpha.repairaudit.fake.FakeSessionRepository
import com.alpha.repairaudit.fake.FakeStore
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

class RepairSessionsViewModelTest {

    private var now = RepairAuditFixtures.REFERENCE_TIME
    private lateinit var store: FakeStore
    private lateinit var modes: FakeOperatingModeRepository
    private lateinit var sessions: FakeSessionRepository
    private lateinit var inventory: FakeFileInventoryRepository
    private lateinit var evidence: FakeEvidenceRepository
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

    private fun buildVm(): RepairSessionsViewModel = RepairSessionsViewModel(
        monitoringController = controller,
        sessionRepository = sessions,
        fileInventoryRepository = inventory,
        coroutineScope = scope
    )

    @Test
    fun noActiveSession_displaysEmptyActiveState() {
        val vm = buildVm()
        val state = vm.uiState.value
        assertFalse(state.isLoading)
        assertNull(state.currentSession)
        assertNull(state.currentPresentation)
        assertTrue(state.sessions.isEmpty())
    }

    @Test
    fun activeSession_finishRequiresConfirmationThenTriggersEndFullRepairSession() = runBlocking {
        controller.startFullRepairSession(
            StartRepairSessionRequest(
                watchedApps = emptyList(),
                scanTargets = listOf(defaultTarget),
                periodicScanIntervalMinutes = 30L
            )
        )
        val vm = buildVm()

        val initialState = vm.uiState.value
        assertNotNull(initialState.currentSession)
        assertEquals(SessionDisplayStatus.ACTIVE, initialState.currentPresentation?.displayStatus)
        assertTrue(initialState.currentPresentation?.canFinishSession == true)

        // Requesting finish opens dialog without ending session yet
        vm.onRequestFinishCurrentSession()
        assertTrue(vm.uiState.value.isFinishConfirmationVisible)
        assertEquals(SessionStatus.ACTIVE, vm.uiState.value.currentSession?.status)

        // Dismissing keeps session active
        vm.onDismissFinishConfirmation()
        assertFalse(vm.uiState.value.isFinishConfirmationVisible)
        assertEquals(SessionStatus.ACTIVE, vm.uiState.value.currentSession?.status)

        // Confirming triggers MonitoringController.endFullRepairSession -> AWAITING_FINAL_SCAN + FINAL scan
        vm.onRequestFinishCurrentSession()
        vm.onConfirmFinishCurrentSession()

        val afterFinish = vm.uiState.value
        assertFalse(afterFinish.isFinishConfirmationVisible)
        assertEquals(SessionStatus.AWAITING_FINAL_SCAN, afterFinish.currentSession?.status)
        assertEquals(SessionDisplayStatus.AWAITING_FINAL_SCAN, afterFinish.currentPresentation?.displayStatus)
        assertTrue(afterFinish.currentScans.any { it.type == ScanType.FINAL })
        assertNotNull(afterFinish.statusMessage)
    }

    @Test
    fun interruptedSessionWithManualResumeGap_surfacesAwaitingManualResumeAndAllowsFinish() = runBlocking {
        val started = controller.startFullRepairSession(
            StartRepairSessionRequest(
                watchedApps = emptyList(),
                scanTargets = listOf(defaultTarget)
            )
        ) as com.alpha.repairaudit.core.model.MonitoringCommandResult.Success
        val sessionId = started.session!!.id

        val recoveryOutcome = controller.recover(RecoveryTrigger.PROCESS_RESTART)
        assertEquals(MonitoringStatus.MANUAL_RESUME_REQUIRED, recoveryOutcome.status)
        evidence.saveMonitoringHealth(
            MonitoringHealth(
                id = "health-manual-resume",
                operatingMode = OperatingMode.FULL_REPAIR_SESSION,
                sessionId = sessionId,
                collector = CollectorType.SESSION_CONTROLLER,
                status = MonitoringStatus.MANUAL_RESUME_REQUIRED,
                checkedAtEpochMillis = now++,
                lastSuccessfulCollectionAtEpochMillis = null,
                details = "Manual resume required after restart"
            )
        )
        evidence.saveMonitoringGap(
            MonitoringGap(
                id = "gap-extra",
                operatingMode = OperatingMode.FULL_REPAIR_SESSION,
                sessionId = sessionId,
                collector = CollectorType.USAGE,
                startedAtEpochMillis = null,
                endedAtEpochMillis = null,
                detectedAtEpochMillis = now++,
                reason = GapReason.PROCESS_RESTART,
                source = EvidenceSource.MONITORING_SCHEDULER,
                recoveryState = GapRecoveryState.MANUAL_RESUME_REQUIRED,
                intervalKnowledge = GapIntervalKnowledge.UNKNOWN,
                details = "Restart gap"
            )
        )

        val vm = buildVm()
        val state = vm.uiState.value
        assertEquals(SessionStatus.INTERRUPTED, state.currentSession?.status)
        assertEquals(SessionDisplayStatus.AWAITING_MANUAL_RESUME, state.currentPresentation?.displayStatus)
        assertTrue(state.currentPresentation?.requiresManualResume == true)
        assertTrue(state.currentPresentation?.canFinishSession == true)

        vm.onRequestFinishCurrentSession()
        vm.onConfirmFinishCurrentSession()
        assertEquals(SessionStatus.AWAITING_FINAL_SCAN, vm.uiState.value.currentSession?.status)
    }
}
