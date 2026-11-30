package com.alpha.repairaudit.ui.standby

import com.alpha.repairaudit.core.model.CollectorType
import com.alpha.repairaudit.core.model.GapIntervalKnowledge
import com.alpha.repairaudit.core.model.GapReason
import com.alpha.repairaudit.core.model.GapRecoveryState
import com.alpha.repairaudit.core.model.MonitoringGap
import com.alpha.repairaudit.core.model.MonitoringHealth
import com.alpha.repairaudit.core.model.MonitoringStatus
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.OperatingModeState
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.fake.FakeCapabilityChecker
import com.alpha.repairaudit.fake.FakeEvidenceRepository
import com.alpha.repairaudit.fake.FakeFileInventoryRepository
import com.alpha.repairaudit.fake.FakeFileScanExecutor
import com.alpha.repairaudit.fake.FakeMonitoringController
import com.alpha.repairaudit.fake.FakeOperatingModeRepository
import com.alpha.repairaudit.fake.FakeSessionRepository
import com.alpha.repairaudit.fake.FakeState
import com.alpha.repairaudit.fake.FakeStore
import com.alpha.repairaudit.fixtures.RepairAuditFixtures
import com.alpha.repairaudit.ui.navigation.FakeSetupStateStore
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

class StandbyViewModelTest {

    private var now = RepairAuditFixtures.REFERENCE_TIME
    private lateinit var store: FakeStore
    private lateinit var modes: FakeOperatingModeRepository
    private lateinit var evidence: FakeEvidenceRepository
    private lateinit var controller: FakeMonitoringController
    private lateinit var setupStateStore: FakeSetupStateStore
    private lateinit var scope: CoroutineScope
    private lateinit var viewModel: StandbyViewModel

    @Before
    fun setUp() {
        store = FakeStore()
        modes = FakeOperatingModeRepository(store)
        val sessions = FakeSessionRepository(store)
        val inventory = FakeFileInventoryRepository(store)
        evidence = FakeEvidenceRepository(store)
        controller = FakeMonitoringController(
            store = store,
            modes = modes,
            sessions = sessions,
            inventory = inventory,
            scanExecutor = FakeFileScanExecutor(inventory) { now++ },
            capabilities = FakeCapabilityChecker({ now++ }),
            evidence = evidence,
            now = { now++ }
        )
        setupStateStore = FakeSetupStateStore()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        viewModel = StandbyViewModel(
            monitoringController = controller,
            operatingModeRepository = modes,
            setupStateStore = setupStateStore,
            clock = { now },
            coroutineScope = scope
        )
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun enablePauseAndDisableStandby_updatesOperatingModeAndDisplayStateCorrectly() = runBlocking {
        // Initially disabled
        assertEquals(StandbyDisplayState.DISABLED, viewModel.uiState.value.displayState)
        assertEquals(OperatingMode.INACTIVE, viewModel.uiState.value.operatingMode)

        // Enable
        viewModel.enableStandby()
        assertEquals(StandbyDisplayState.ENABLED, viewModel.uiState.value.displayState)
        assertEquals(StandbyPauseReason.NONE, viewModel.uiState.value.pauseReason)
        assertEquals(OperatingMode.LIGHTWEIGHT_STANDBY, modes.getModeState().mode)
        assertTrue(modes.isStandbyEnabled())

        // Pause by owner
        viewModel.pauseStandby()
        assertEquals(StandbyDisplayState.PAUSED, viewModel.uiState.value.displayState)
        assertEquals(StandbyPauseReason.OWNER_PAUSED, viewModel.uiState.value.pauseReason)
        assertEquals(OperatingMode.INACTIVE, modes.getModeState().mode)
        assertFalse(modes.isStandbyEnabled())
        assertTrue(setupStateStore.getSetupStatus().isStandbyPausedByOwner)

        // Re-enable clears owner pause
        viewModel.enableStandby()
        assertEquals(StandbyDisplayState.ENABLED, viewModel.uiState.value.displayState)
        assertFalse(setupStateStore.getSetupStatus().isStandbyPausedByOwner)

        // Disable clears everything
        viewModel.disableStandby()
        assertEquals(StandbyDisplayState.DISABLED, viewModel.uiState.value.displayState)
        assertEquals(StandbyPauseReason.NONE, viewModel.uiState.value.pauseReason)
        assertEquals(OperatingMode.INACTIVE, modes.getModeState().mode)
        assertFalse(modes.isStandbyEnabled())
        assertFalse(setupStateStore.getSetupStatus().isStandbyPausedByOwner)
    }

    @Test
    fun activeFullSession_showsStandbyPausedAndRejectsEnableStandby() = runBlocking {
        val session = RepairAuditFixtures.session(SessionStatus.ACTIVE, "s-active")
        store.update {
            FakeState(
                sessions = mapOf(session.id to session),
                modeState = OperatingModeState(OperatingMode.FULL_REPAIR_SESSION, session.id, now),
                standbyEnabled = true
            )
        }

        val state = viewModel.uiState.value
        assertEquals(StandbyDisplayState.PAUSED, state.displayState)
        assertEquals(StandbyPauseReason.ACTIVE_FULL_SESSION, state.pauseReason)
        assertEquals(session.id, state.activeFullSessionId)

        viewModel.enableStandby()
        assertNotNull(viewModel.uiState.value.errorMessage)
        assertEquals(OperatingMode.FULL_REPAIR_SESSION, modes.getModeState().mode)
    }

    @Test
    fun standbyStatus_surfacesLatestCollectionTimeDelaysAndRecordedGaps() = runBlocking {
        val lastSuccess = now - 900_000L // 15m ago
        val checkedAt = now - 60_000L // 1m ago -> 14m lag at check
        val gapStart = now - 1_200_000L
        val gapEnd = now - 300_000L // 15m delay gap

        store.update {
            FakeState(
                modeState = OperatingModeState(OperatingMode.LIGHTWEIGHT_STANDBY, null, now),
                standbyEnabled = true,
                health = mapOf(
                    "h1" to MonitoringHealth(
                        id = "h1",
                        operatingMode = OperatingMode.LIGHTWEIGHT_STANDBY,
                        sessionId = null,
                        collector = CollectorType.USAGE,
                        status = MonitoringStatus.PAUSED_BY_SYSTEM,
                        checkedAtEpochMillis = checkedAt,
                        lastSuccessfulCollectionAtEpochMillis = lastSuccess,
                        details = "Deferred during Doze maintenance window."
                    )
                ),
                gaps = mapOf(
                    "g1" to MonitoringGap(
                        id = "g1",
                        operatingMode = OperatingMode.LIGHTWEIGHT_STANDBY,
                        sessionId = null,
                        collector = CollectorType.USAGE,
                        startedAtEpochMillis = gapStart,
                        endedAtEpochMillis = gapEnd,
                        detectedAtEpochMillis = gapEnd,
                        reason = GapReason.SYSTEM_DELAYED_WORK,
                        source = com.alpha.repairaudit.core.model.EvidenceSource.MONITORING_SCHEDULER,
                        recoveryState = GapRecoveryState.RECOVERED,
                        intervalKnowledge = GapIntervalKnowledge.ESTIMATED,
                        details = "WorkManager delayed job by 15 minutes."
                    )
                )
            )
        }

        val state = viewModel.uiState.value
        assertEquals(StandbyDisplayState.PAUSED, state.displayState)
        assertEquals(StandbyPauseReason.SYSTEM_PAUSED, state.pauseReason)
        assertEquals(lastSuccess, state.latestSuccessfulCollectionAtEpochMillis)
        assertEquals(900_000L, state.currentLagSinceLastSuccessMillis)
        assertEquals(900_000L, state.maxRecordedDelayMillis)
        assertTrue(state.delayObservations.isNotEmpty())
        assertEquals(1, state.collectorHealthItems.size)
        assertEquals(1, state.gaps.size)
        assertEquals(900_000L, state.gaps.single().durationMillis)
    }

    @Test
    fun standbyStatus_whenDisabled_clearsCurrentLagMetric() = runBlocking {
        assertNull(viewModel.uiState.value.latestSuccessfulCollectionAtEpochMillis)
        assertNull(viewModel.uiState.value.currentLagSinceLastSuccessMillis)
    }
}
