package com.alpha.repairaudit.security.pin

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.fake.FakeFileInventoryRepository
import com.alpha.repairaudit.fake.FakeSessionRepository
import com.alpha.repairaudit.fake.FakeState
import com.alpha.repairaudit.fake.FakeStore
import com.alpha.repairaudit.fixtures.RepairAuditFixtures
import com.alpha.repairaudit.ui.navigation.DataStoreSetupStateStore
import com.alpha.repairaudit.ui.navigation.NavigationViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Base64

/**
 * End-to-end integration tests (B5.7) using real DataStore persistence across simulated
 * application/device restarts, lockouts, background transitions, and safe credential resets.
 */
class PinLifecycleAndResetIntegrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class PassthroughTestProtector : SecretProtector {
        override fun encrypt(plaintext: ByteArray): String =
            Base64.getEncoder().encodeToString(plaintext)

        override fun decrypt(encodedPayload: String): ByteArray =
            Base64.getDecoder().decode(encodedPayload)
    }

    @Test
    fun fullPinLifecycle_restartLockoutBackgroundRotationAndSafeReset(): Unit = runBlocking {
        val pinFile = tempFolder.newFile("pin_creds_integration.preferences_pb")
        val setupFile = tempFolder.newFile("setup_state_integration.preferences_pb")
        val hasher = Pbkdf2PinHasher(iterations = 10_000)
        val protector = PassthroughTestProtector()

        val fakeStore = FakeStore(
            FakeState(
                sessions = mapOf("s1" to RepairAuditFixtures.session(SessionStatus.ACTIVE, "s1"))
            )
        )
        val sessionRepo = FakeSessionRepository(fakeStore)
        val inventoryRepo = FakeFileInventoryRepository(fakeStore)
        inventoryRepo.saveScanResult(
            com.alpha.repairaudit.core.model.FileScanResult(
                RepairAuditFixtures.scanRun(
                    id = "scan-baseline-s1",
                    type = com.alpha.repairaudit.core.model.ScanType.BASELINE,
                    status = com.alpha.repairaudit.core.model.ScanStatus.COMPLETED,
                    itemCount = 1
                ).copy(sessionId = "s1"),
                listOf(RepairAuditFixtures.fileItem("f1", "scan-baseline-s1").copy(sessionId = "s1"))
            )
        )

        var wallClock = 1_735_689_600_000L
        var monotonicClock = 5_000L

        // ── Boot 1: Setup PIN & background/foreground cycle ──────────────────
        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val pinStore1 = DataStorePinCredentialStore(
            dataStore = PreferenceDataStoreFactory.create(scope = scope1) { pinFile },
            pinHasher = hasher,
            secretProtector = protector,
            computeDispatcher = Dispatchers.Unconfined
        )
        val setupStore1 = DataStoreSetupStateStore(
            PreferenceDataStoreFactory.create(scope = scope1) { setupFile }
        )
        val authManager1 = PinAuthManager(pinStore1, clock = { wallClock })

        assertEquals(PinCreationResult.Success, authManager1.createPin("2580", "2580"))
        setupStore1.markOnboardingCompleted()
        setupStore1.markAuthConfigured()
        setupStore1.setBackgroundLockTimeoutMillis(AppLockTimeout.THIRTY_SECONDS.timeoutMillis)

        // Trigger 3 wrong attempts to persist retry delay across restart
        repeat(3) {
            authManager1.verifyPin("9999")
        }
        scope1.coroutineContext.job.cancelAndJoin()

        // ── Boot 2: Simulated app/device restart ─────────────────────────────
        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val pinStore2 = DataStorePinCredentialStore(
            dataStore = PreferenceDataStoreFactory.create(scope = scope2) { pinFile },
            pinHasher = hasher,
            secretProtector = protector,
            computeDispatcher = Dispatchers.Unconfined
        )
        val setupStore2 = DataStoreSetupStateStore(
            PreferenceDataStoreFactory.create(scope = scope2) { setupFile }
        )
        val authManager2 = PinAuthManager(pinStore2, clock = { wallClock })
        val lifecycle2 = AuthLifecycleManager(
            setupStateStore = setupStore2,
            pinAuthManager = authManager2,
            monotonicClockMillis = { monotonicClock }
        )

        val restartedStatus = setupStore2.getSetupStatus()
        assertEquals(
            "authentication?mode=UNLOCK",
            NavigationViewModel.resolveStartDestination(restartedStatus)
        )
        assertEquals(AuthLockReason.APP_START_OR_RESTART, lifecycle2.reconcileOnAppStart())

        // Retry delay must still be enforced after restart
        assertTrue(authManager2.verifyPin("2580") is PinVerificationOutcome.Blocked)
        wallClock += 6_000L
        assertEquals(PinVerificationOutcome.Success, authManager2.verifyPin("2580"))
        setupStore2.unlockSession()

        // Background beyond 30s grace re-locks on return
        lifecycle2.onAppBackgrounded(isConfigurationChange = false)
        monotonicClock += 35_000L
        assertTrue(lifecycle2.onAppForegrounded())
        assertEquals(PinVerificationOutcome.Success, authManager2.verifyPin("2580"))
        setupStore2.unlockSession()

        // Safe PIN rotation + restart
        assertEquals(PinResetResult.PinUpdated, authManager2.changePin("2580", "7531", "7531"))
        scope2.coroutineContext.job.cancelAndJoin()

        // ── Boot 3: Verify new PIN works, old fails, safe removal preserves evidence ──
        val scope3 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val pinStore3 = DataStorePinCredentialStore(
            dataStore = PreferenceDataStoreFactory.create(scope = scope3) { pinFile },
            pinHasher = hasher,
            secretProtector = protector,
            computeDispatcher = Dispatchers.Unconfined
        )
        val setupStore3 = DataStoreSetupStateStore(
            PreferenceDataStoreFactory.create(scope = scope3) { setupFile }
        )
        val authManager3 = PinAuthManager(pinStore3, clock = { wallClock })

        assertTrue(authManager3.verifyPin("2580") is PinVerificationOutcome.InvalidPin)
        assertEquals(PinVerificationOutcome.Success, authManager3.verifyPin("7531"))
        assertEquals(PinResetResult.CredentialsCleared, authManager3.resetAndClearCredentials("7531"))
        setupStore3.clearAuthConfiguration()

        assertFalse(pinStore3.hasPin())
        assertEquals("dashboard", NavigationViewModel.resolveStartDestination(setupStore3.getSetupStatus()))

        // Existing session and evidence remain untouched
        assertEquals(SessionStatus.ACTIVE, sessionRepo.getSession("s1")?.status)
        assertEquals(1, inventoryRepo.getFileItems("scan-baseline-s1").size)

        scope3.coroutineContext.job.cancelAndJoin()
    }
}
