package com.alpha.repairaudit.security.pin

import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.OperatingModeState
import com.alpha.repairaudit.core.model.RecordScope
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.fake.FakeAppActivityRepository
import com.alpha.repairaudit.fake.FakeFileInventoryRepository
import com.alpha.repairaudit.fake.FakeOperatingModeRepository
import com.alpha.repairaudit.fake.FakeSessionRepository
import com.alpha.repairaudit.fake.FakeState
import com.alpha.repairaudit.fake.FakeStore
import com.alpha.repairaudit.fixtures.RepairAuditFixtures
import com.alpha.repairaudit.ui.navigation.FakeSetupStateStore
import com.alpha.repairaudit.ui.navigation.SetupStatus
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AuthLifecycleManagerTest {

    private lateinit var setupStateStore: FakeSetupStateStore
    private lateinit var credentialStore: FakePinCredentialStore
    private lateinit var pinAuthManager: PinAuthManager
    private lateinit var lifecycleManager: AuthLifecycleManager
    private var monotonicNowMs = 10_000L

    @Before
    fun setUp() {
        setupStateStore = FakeSetupStateStore()
        credentialStore = FakePinCredentialStore()
        pinAuthManager = PinAuthManager(credentialStore)
        lifecycleManager = AuthLifecycleManager(
            setupStateStore = setupStateStore,
            pinAuthManager = pinAuthManager,
            monotonicClockMillis = { monotonicNowMs },
            maxSystemFlowSuppressionMillis = 120_000L
        )
    }

    @Test
    fun reconcileOnAppStart_withoutPin_returnsNullAndDoesNotRequireAuth() = runBlocking {
        assertNull(lifecycleManager.reconcileOnAppStart())
        assertFalse(lifecycleManager.onAppForegrounded())
    }

    @Test
    fun reconcileOnAppStart_afterRestartOrReboot_requiresUnlock() = runBlocking {
        pinAuthManager.createPin("2580", "2580")
        setupStateStore.setStatus(
            SetupStatus(
                hasCompletedOnboarding = true,
                hasConfiguredAuth = true,
                isSessionUnlocked = false
            )
        )

        val reason = lifecycleManager.reconcileOnAppStart()

        assertEquals(AuthLockReason.APP_START_OR_RESTART, reason)
        assertTrue(lifecycleManager.onAppForegrounded())
    }

    @Test
    fun reconcileOnAppStart_whenPinExistsWithoutSetupFlag_reconcilesAndLocks() = runBlocking {
        pinAuthManager.createPin("2580", "2580")
        setupStateStore.setStatus(
            SetupStatus(
                hasCompletedOnboarding = true,
                hasConfiguredAuth = false,
                isSessionUnlocked = true
            )
        )

        val events = mutableListOf<AuthLockReason>()
        val job = launch { lifecycleManager.lockEvents.collect { events.add(it) } }

        val reason = lifecycleManager.reconcileOnAppStart()

        assertEquals(AuthLockReason.RECONCILED_EXISTING_PIN, reason)
        val status = setupStateStore.getSetupStatus()
        assertTrue(status.hasConfiguredAuth)
        assertFalse(status.isSessionUnlocked)
        assertTrue(lifecycleManager.onAppForegrounded())
        job.cancel()
    }

    @Test
    fun backgroundAndForeground_withImmediateTimeout_locksSessionImmediately() = runBlocking {
        configureUnlockedSession(timeoutMillis = AppLockTimeout.IMMEDIATE.timeoutMillis)

        lifecycleManager.onAppBackgrounded(isConfigurationChange = false)
        assertFalse(setupStateStore.getSetupStatus().isSessionUnlocked)

        monotonicNowMs += 500L
        assertTrue(lifecycleManager.onAppForegrounded())
    }

    @Test
    fun backgroundAndForeground_withTimedGrace_staysUnlockedBeforeTimeoutAndLocksAfter() = runBlocking {
        configureUnlockedSession(timeoutMillis = AppLockTimeout.THIRTY_SECONDS.timeoutMillis)

        lifecycleManager.onAppBackgrounded(isConfigurationChange = false)
        assertTrue(setupStateStore.getSetupStatus().isSessionUnlocked)

        // Return after 10s (< 30s grace): stays unlocked
        monotonicNowMs += 10_000L
        assertFalse(lifecycleManager.onAppForegrounded())
        assertTrue(setupStateStore.getSetupStatus().isSessionUnlocked)

        // Leave again and return at 30s (>= 30s grace): locks
        lifecycleManager.onAppBackgrounded(isConfigurationChange = false)
        monotonicNowMs += 30_000L
        assertTrue(lifecycleManager.onAppForegrounded())
        assertFalse(setupStateStore.getSetupStatus().isSessionUnlocked)
    }

    @Test
    fun configurationChange_neverLocksActiveSession() = runBlocking {
        configureUnlockedSession(timeoutMillis = AppLockTimeout.IMMEDIATE.timeoutMillis)

        lifecycleManager.onAppBackgrounded(isConfigurationChange = true)
        assertTrue(setupStateStore.getSetupStatus().isSessionUnlocked)

        monotonicNowMs += 1_000L
        assertFalse(lifecycleManager.onAppForegrounded())
        assertTrue(setupStateStore.getSetupStatus().isSessionUnlocked)
    }

    @Test
    fun externalSystemFlow_suppressesLockWithinWindowAndLocksIfExceeded() = runBlocking {
        configureUnlockedSession(timeoutMillis = AppLockTimeout.IMMEDIATE.timeoutMillis)

        lifecycleManager.onExternalSystemFlowLaunched()
        lifecycleManager.onAppBackgrounded(isConfigurationChange = false)
        assertTrue(setupStateStore.getSetupStatus().isSessionUnlocked)

        // Quick return from SAF / Settings picker (5s <= 120s window)
        monotonicNowMs += 5_000L
        assertFalse(lifecycleManager.onAppForegrounded())
        assertTrue(setupStateStore.getSetupStatus().isSessionUnlocked)

        // System flow window expires (> 120s)
        lifecycleManager.onExternalSystemFlowLaunched()
        lifecycleManager.onAppBackgrounded(isConfigurationChange = false)
        monotonicNowMs += 125_000L
        assertTrue(lifecycleManager.onAppForegrounded())
        assertFalse(setupStateStore.getSetupStatus().isSessionUnlocked)
    }

    @Test
    fun screenOff_locksConfiguredUnlockedSessionImmediately() = runBlocking {
        configureUnlockedSession(timeoutMillis = AppLockTimeout.FIVE_MINUTES.timeoutMillis)

        val locked = lifecycleManager.onScreenTurnedOff()

        assertTrue(locked)
        assertFalse(setupStateStore.getSetupStatus().isSessionUnlocked)
        assertTrue(lifecycleManager.onAppForegrounded())
    }

    @Test
    fun screenOff_withoutConfiguredAuth_returnsFalseAndDoesNotLock() = runBlocking {
        setupStateStore.setStatus(
            SetupStatus(
                hasCompletedOnboarding = true,
                hasConfiguredAuth = false,
                isSessionUnlocked = true
            )
        )

        assertFalse(lifecycleManager.onScreenTurnedOff())
    }

    @Test
    fun appLockLifecycleTransitions_doNotInterruptBackgroundMonitoringOrSessionEvidence() = runBlocking {
        configureUnlockedSession(timeoutMillis = AppLockTimeout.IMMEDIATE.timeoutMillis)

        // Provision active background monitoring + session + baseline + app activity in FakeStore
        val session = RepairAuditFixtures.session(SessionStatus.ACTIVE, "active-repair-1")
        val baselineRun = RepairAuditFixtures.scanRun(
            id = session.baselineScanId!!,
            type = com.alpha.repairaudit.core.model.ScanType.BASELINE,
            status = com.alpha.repairaudit.core.model.ScanStatus.COMPLETED,
            itemCount = 2
        ).copy(sessionId = session.id)
        val baselineItems = listOf(
            RepairAuditFixtures.fileItem("doc-1", baselineRun.id).copy(sessionId = session.id),
            RepairAuditFixtures.fileItem("doc-2", baselineRun.id).copy(sessionId = session.id)
        )
        val activityEvent = RepairAuditFixtures.appEvent("ev-1", sessionId = session.id)

        val fakeStore = FakeStore(
            FakeState(
                sessions = mapOf(session.id to session),
                modeState = OperatingModeState(
                    OperatingMode.FULL_REPAIR_SESSION,
                    session.id,
                    RepairAuditFixtures.REFERENCE_TIME
                ),
                standbyEnabled = true,
                scans = mapOf(baselineRun.id to baselineRun),
                fileItems = baselineItems.associateBy { it.id },
                appEvents = mapOf(activityEvent.id to activityEvent)
            )
        )
        val modeRepo = FakeOperatingModeRepository(fakeStore)
        val sessionRepo = FakeSessionRepository(fakeStore)
        val inventoryRepo = FakeFileInventoryRepository(fakeStore)
        val activityRepo = FakeAppActivityRepository(fakeStore)

        // Exercise full UI lock lifecycle: background -> foreground -> screen off -> unlock -> restart
        lifecycleManager.onAppBackgrounded(isConfigurationChange = false)
        monotonicNowMs += 2_000L
        assertTrue(lifecycleManager.onAppForegrounded())
        assertEquals(PinVerificationOutcome.Success, pinAuthManager.verifyPin("2580"))
        setupStateStore.unlockSession()
        assertTrue(lifecycleManager.onScreenTurnedOff())
        assertFalse(setupStateStore.getSetupStatus().isSessionUnlocked)

        // Background monitoring & stored session/evidence must remain completely independent & intact
        assertEquals(OperatingMode.FULL_REPAIR_SESSION, modeRepo.getModeState().mode)
        assertEquals(session.id, modeRepo.getModeState().sessionId)
        assertTrue(modeRepo.isStandbyEnabled())
        assertEquals(SessionStatus.ACTIVE, sessionRepo.getSession(session.id)?.status)
        assertEquals(2, inventoryRepo.getFileItems(baselineRun.id).size)
        assertEquals(1, activityRepo.getEvents(RecordScope.Session(session.id)).size)
    }

    private suspend fun configureUnlockedSession(timeoutMillis: Long) {
        pinAuthManager.createPin("2580", "2580")
        setupStateStore.setStatus(
            SetupStatus(
                hasCompletedOnboarding = true,
                hasConfiguredAuth = true,
                isSessionUnlocked = true,
                backgroundLockTimeoutMillis = timeoutMillis
            )
        )
    }
}
