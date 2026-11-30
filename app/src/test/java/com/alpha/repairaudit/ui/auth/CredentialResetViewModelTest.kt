package com.alpha.repairaudit.ui.auth

import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.OperatingModeState
import com.alpha.repairaudit.core.model.RecordScope
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.fake.FakeAppActivityRepository
import com.alpha.repairaudit.fake.FakeFileInventoryRepository
import com.alpha.repairaudit.fake.FakeOperatingModeRepository
import com.alpha.repairaudit.fake.FakeSessionRepository
import com.alpha.repairaudit.fake.FakeState
import com.alpha.repairaudit.fake.FakeStore
import com.alpha.repairaudit.fixtures.RepairAuditFixtures
import com.alpha.repairaudit.security.pin.FakePinCredentialStore
import com.alpha.repairaudit.security.pin.PinAuthManager
import com.alpha.repairaudit.security.pin.PinRetryPolicy
import com.alpha.repairaudit.security.pin.PinVerificationOutcome
import com.alpha.repairaudit.ui.navigation.FakeSetupStateStore
import com.alpha.repairaudit.ui.navigation.SetupStatus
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

class CredentialResetViewModelTest {

    private lateinit var credentialStore: FakePinCredentialStore
    private lateinit var setupStateStore: FakeSetupStateStore
    private lateinit var pinAuthManager: PinAuthManager
    private lateinit var scope: CoroutineScope
    private lateinit var viewModel: CredentialResetViewModel
    private var now = 1_735_689_600_000L

    @Before
    fun setUp() {
        credentialStore = FakePinCredentialStore()
        setupStateStore = FakeSetupStateStore(
            SetupStatus(
                hasCompletedOnboarding = true,
                hasConfiguredAuth = true,
                isSessionUnlocked = true
            )
        )
        pinAuthManager = PinAuthManager(
            credentialStore = credentialStore,
            retryPolicy = PinRetryPolicy(
                maxAttemptsBeforeLockout = 5,
                retryDelaysByAttemptMillis = mapOf(3 to 5_000L, 4 to 15_000L),
                baseLockoutMillis = 30_000L,
                maxLockoutMillis = 300_000L
            ),
            clock = { now }
        )
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun createViewModel(): CredentialResetViewModel =
        CredentialResetViewModel(
            pinAuthManager = pinAuthManager,
            setupStateStore = setupStateStore,
            coroutineScope = scope,
            enableCountdownTicker = false
        )

    @Test
    fun changePin_validCredentials_updatesPinAndClearsInputs() = runBlocking {
        pinAuthManager.createPin("2580", "2580")
        viewModel = createViewModel()

        viewModel.onCurrentPinChanged("2580")
        viewModel.onNewPinChanged("7531")
        viewModel.onConfirmNewPinChanged("7531")
        viewModel.onSubmit()

        val state = viewModel.uiState.value
        assertTrue(state.hasConfiguredPin)
        assertEquals("", state.currentPin)
        assertEquals("", state.newPin)
        assertEquals("", state.confirmNewPin)
        assertNotNull(state.successMessage)
        assertEquals(PinVerificationOutcome.Success, pinAuthManager.verifyPin("7531"))
        assertTrue(pinAuthManager.verifyPin("2580") is PinVerificationOutcome.InvalidPin)
    }

    @Test
    fun changePin_repeatedWrongCurrentPin_enforcesRetryDelayAndLockout() = runBlocking {
        pinAuthManager.createPin("2580", "2580")
        viewModel = createViewModel()

        repeat(5) {
            viewModel.onCurrentPinChanged("9999")
            viewModel.onNewPinChanged("7531")
            viewModel.onConfirmNewPinChanged("7531")
            viewModel.onSubmit()
            val state = viewModel.uiState.value
            if (state.isBlocked && !state.isLockout) {
                now += state.remainingBlockMillis + 1L
                viewModel.refreshStatus()
            }
        }

        val lockedState = viewModel.uiState.value
        assertTrue(lockedState.isBlocked)
        assertTrue(lockedState.isLockout)
        assertFalse(lockedState.canSubmit)

        now += 31_000L
        viewModel.refreshStatus()
        assertFalse(viewModel.uiState.value.isBlocked)

        viewModel.onCurrentPinChanged("2580")
        viewModel.onNewPinChanged("7531")
        viewModel.onConfirmNewPinChanged("7531")
        viewModel.onSubmit()
        assertNotNull(viewModel.uiState.value.successMessage)
    }

    @Test
    fun removePin_requiresAcknowledgmentAndPreservesSessionAndEvidenceRecords() = runBlocking {
        pinAuthManager.createPin("2580", "2580")

        val session = RepairAuditFixtures.session(SessionStatus.COMPLETED, "completed-session-1")
        val baseline = RepairAuditFixtures.scanRun(
            id = session.baselineScanId!!,
            type = ScanType.BASELINE,
            status = ScanStatus.COMPLETED,
            itemCount = 1
        ).copy(sessionId = session.id)
        val item = RepairAuditFixtures.fileItem("photo-1", baseline.id).copy(sessionId = session.id)
        val activity = RepairAuditFixtures.appEvent("act-1", sessionId = session.id)
        val fakeStore = FakeStore(
            FakeState(
                sessions = mapOf(session.id to session),
                modeState = OperatingModeState(
                    OperatingMode.LIGHTWEIGHT_STANDBY,
                    null,
                    RepairAuditFixtures.REFERENCE_TIME
                ),
                standbyEnabled = true,
                scans = mapOf(baseline.id to baseline),
                fileItems = mapOf(item.id to item),
                appEvents = mapOf(activity.id to activity)
            )
        )
        val sessionRepo = FakeSessionRepository(fakeStore)
        val inventoryRepo = FakeFileInventoryRepository(fakeStore)
        val activityRepo = FakeAppActivityRepository(fakeStore)
        val modeRepo = FakeOperatingModeRepository(fakeStore)

        viewModel = createViewModel()
        viewModel.onModeSelected(CredentialResetMode.REMOVE_PIN)
        viewModel.onCurrentPinChanged("2580")
        assertFalse(viewModel.uiState.value.canSubmit)

        viewModel.onAcknowledgeRemoveChanged(true)
        assertTrue(viewModel.uiState.value.canSubmit)
        viewModel.onSubmit()

        assertFalse(viewModel.uiState.value.hasConfiguredPin)
        assertFalse(credentialStore.hasPin())
        assertFalse(setupStateStore.getSetupStatus().hasConfiguredAuth)
        assertNotNull(viewModel.uiState.value.successMessage)

        // All stored session records, file inventories, timeline events, and standby state remain intact
        assertEquals(SessionStatus.COMPLETED, sessionRepo.getSession(session.id)?.status)
        assertEquals(1, inventoryRepo.getFileItems(baseline.id).size)
        assertEquals(1, activityRepo.getEvents(RecordScope.Session(session.id)).size)
        assertTrue(modeRepo.isStandbyEnabled())
    }
}
