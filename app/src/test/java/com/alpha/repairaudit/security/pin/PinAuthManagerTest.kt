package com.alpha.repairaudit.security.pin

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * In-memory PIN credential store for unit testing (no Android Keystore / DataStore).
 */
class FakePinCredentialStore(
    private val hasher: Pbkdf2PinHasher = Pbkdf2PinHasher(iterations = 10_000)
) : PinCredentialStore {
    private var verifierRecord: PinVerifierRecord? = null
    private var retryState = MutableStateFlow(PinRetryState())

    override fun observeHasPin(): Flow<Boolean> = retryState.asStateFlow().map { verifierRecord != null }
    override suspend fun hasPin(): Boolean = verifierRecord != null

    override suspend fun savePin(pinChars: CharArray) {
        verifierRecord = hasher.createVerifier(pinChars)
    }

    override suspend fun verifyPin(candidatePinChars: CharArray): Boolean {
        val record = verifierRecord ?: return false
        return hasher.verify(candidatePinChars, record)
    }

    override fun observeRetryState(): Flow<PinRetryState> = retryState.asStateFlow()
    override suspend fun getRetryState(): PinRetryState = retryState.value

    override suspend fun updateRetryState(retryState: PinRetryState) {
        this.retryState.value = retryState
    }

    override suspend fun clearAll() {
        verifierRecord = null
        retryState.value = PinRetryState()
    }
}

class PinAuthManagerTest {

    private lateinit var store: FakePinCredentialStore
    private lateinit var manager: PinAuthManager
    private var now = 1_735_689_600_000L

    @Before
    fun setUp() {
        store = FakePinCredentialStore()
        manager = PinAuthManager(
            credentialStore = store,
            retryPolicy = PinRetryPolicy(
                maxAttemptsBeforeLockout = 5,
                retryDelaysByAttemptMillis = mapOf(3 to 5_000L, 4 to 15_000L),
                baseLockoutMillis = 30_000L,
                maxLockoutMillis = 300_000L
            ),
            clock = { now }
        )
    }

    // ── B5.1 PIN Creation ──────────────────────────────────────────────────

    @Test
    fun createPin_validPin_returnsSuccess() = runBlocking {
        val result = manager.createPin("2580", "2580")
        assertEquals(PinCreationResult.Success, result)
        assertTrue(store.hasPin())
    }

    @Test
    fun createPin_mismatchedPins_returnsValidationFailed() = runBlocking {
        val result = manager.createPin("2580", "2581") as PinCreationResult.ValidationFailed
        assertTrue(result.confirmError?.contains("match") == true)
        assertFalse(store.hasPin())
    }

    @Test
    fun createPin_sequentialPin_returnsValidationFailed() = runBlocking {
        val result = manager.createPin("1234", "1234") as PinCreationResult.ValidationFailed
        assertTrue(result.pinError != null)
    }

    @Test
    fun createPin_repeatedDigitsPin_returnsValidationFailed() = runBlocking {
        val result = manager.createPin("0000", "0000") as PinCreationResult.ValidationFailed
        assertTrue(result.pinError != null)
    }

    @Test
    fun createPin_tooShort_returnsValidationFailed() = runBlocking {
        val result = manager.createPin("12", "12") as PinCreationResult.ValidationFailed
        assertTrue(result.pinError != null)
    }

    // ── B5.3 PIN Verification ─────────────────────────────────────────────

    @Test
    fun verifyPin_notConfigured_returnsNotConfigured() = runBlocking {
        assertEquals(PinVerificationOutcome.NotConfigured, manager.verifyPin("2580"))
    }

    @Test
    fun verifyPin_correctPin_returnsSuccess() = runBlocking {
        manager.createPin("2580", "2580")
        assertEquals(PinVerificationOutcome.Success, manager.verifyPin("2580"))
    }

    @Test
    fun verifyPin_successResetsRetryCounter() = runBlocking {
        manager.createPin("2580", "2580")
        // Two wrong attempts
        manager.verifyPin("9999")
        manager.verifyPin("9999")
        assertEquals(2, store.getRetryState().failedAttempts)
        // Correct attempt
        val result = manager.verifyPin("2580")
        assertEquals(PinVerificationOutcome.Success, result)
        assertEquals(0, store.getRetryState().failedAttempts)
    }

    @Test
    fun verifyPin_wrongPin_returnsInvalidPinAndIncrementsCounter() = runBlocking {
        manager.createPin("2580", "2580")
        val outcome = manager.verifyPin("9999") as PinVerificationOutcome.InvalidPin
        assertEquals(1, outcome.failedAttempts)
        assertEquals(4, outcome.attemptsRemainingBeforeLockout)
        assertFalse(outcome.isLockout)
        assertEquals(1, store.getRetryState().failedAttempts)
    }

    // ── B5.4 Retry Protection ─────────────────────────────────────────────

    @Test
    fun verifyPin_thirdAttempt_appliesRetryDelay() = runBlocking {
        manager.createPin("2580", "2580")
        repeat(2) { manager.verifyPin("9999") }
        val outcome = manager.verifyPin("9999") as PinVerificationOutcome.InvalidPin
        assertEquals(3, outcome.failedAttempts)
        assertEquals(5_000L, outcome.appliedBlockMillis)
        assertFalse(outcome.isLockout)
        assertTrue(outcome.message.contains("5s"))
    }

    @Test
    fun verifyPin_duringRetryDelay_returnsBlocked() = runBlocking {
        manager.createPin("2580", "2580")
        repeat(3) { manager.verifyPin("9999") }
        // Now blocked for 5000ms. Try again at same time (block still active).
        val outcome = manager.verifyPin("2580") as PinVerificationOutcome.Blocked
        assertTrue(outcome.remainingMillis > 0L)
        assertFalse(outcome.isLockout)
    }

    @Test
    fun verifyPin_afterRetryDelayExpires_allowsAttempt() = runBlocking {
        manager.createPin("2580", "2580")
        repeat(3) { manager.verifyPin("9999") }
        // Advance clock past the 5s delay
        now += 6_000L
        val outcome = manager.verifyPin("2580")
        assertEquals(PinVerificationOutcome.Success, outcome)
    }

    @Test
    fun verifyPin_fifthAttempt_triggersLockout() = runBlocking {
        manager.createPin("2580", "2580")
        // 1st and 2nd - no delay; 3rd - 5s delay, skip block; 4th - 15s delay, skip; 5th - lockout
        repeat(2) { manager.verifyPin("9999") }
        now += 1_000L  // past nothing
        // 3rd: triggers 5s delay
        manager.verifyPin("9999")
        now += 6_000L
        // 4th: triggers 15s delay
        manager.verifyPin("9999")
        now += 16_000L
        // 5th: lockout
        val outcome = manager.verifyPin("9999") as PinVerificationOutcome.InvalidPin
        assertTrue(outcome.isLockout)
        assertEquals(30_000L, outcome.appliedBlockMillis)
        assertTrue(outcome.message.contains("lock") || outcome.message.contains("Lock"))
    }

    private suspend fun driveToLockout() {
        repeat(2) { manager.verifyPin("9999") }
        manager.verifyPin("9999")
        now += 6_000L
        manager.verifyPin("9999")
        now += 16_000L
        manager.verifyPin("9999")
    }

    @Test
    fun verifyPin_duringLockout_returnsBlockedWithIsLockoutTrue() = runBlocking {
        manager.createPin("2580", "2580")
        driveToLockout()
        // Now in lockout, try with correct PIN
        val blocked = manager.verifyPin("2580") as PinVerificationOutcome.Blocked
        assertTrue(blocked.isLockout)
        assertTrue(blocked.remainingMillis > 0L)
    }

    @Test
    fun verifyPin_afterLockoutExpires_allowsCorrectPin() = runBlocking {
        manager.createPin("2580", "2580")
        driveToLockout()
        // Advance past the lockout (30s)
        now += 31_000L
        val outcome = manager.verifyPin("2580")
        assertEquals(PinVerificationOutcome.Success, outcome)
    }

    @Test
    fun getCurrentBlockStatus_noAttempts_notBlocked() = runBlocking {
        val status = manager.getCurrentBlockStatus()
        assertFalse(status.isBlocked)
        assertEquals(0L, status.remainingMillis)
    }

    @Test
    fun ceilSeconds_roundsUpCorrectly() {
        assertEquals(0L, PinAuthManager.ceilSeconds(0L))
        assertEquals(1L, PinAuthManager.ceilSeconds(1L))
        assertEquals(1L, PinAuthManager.ceilSeconds(999L))
        assertEquals(1L, PinAuthManager.ceilSeconds(1_000L))
        assertEquals(2L, PinAuthManager.ceilSeconds(1_001L))
        assertEquals(5L, PinAuthManager.ceilSeconds(5_000L))
        assertEquals(28L, PinAuthManager.ceilSeconds(27_400L))
    }

    // ── B5.6 Safe Credential Reset ────────────────────────────────────────

    @Test
    fun changePin_validCurrentAndNewPin_updatesVerifierAndInvalidatesOldPin() = runBlocking {
        manager.createPin("2580", "2580")

        val result = manager.changePin("2580", "7531", "7531")

        assertEquals(PinResetResult.PinUpdated, result)
        assertEquals(PinVerificationOutcome.Success, manager.verifyPin("7531"))
        val oldAttempt = manager.verifyPin("2580")
        assertTrue(oldAttempt is PinVerificationOutcome.InvalidPin)
    }

    @Test
    fun changePin_wrongCurrentPin_appliesRetryProtectionAndKeepsExistingPin() = runBlocking {
        manager.createPin("2580", "2580")

        repeat(2) {
            val failed = manager.changePin("9999", "7531", "7531")
            assertTrue(failed is PinResetResult.AuthFailed)
        }
        val third = manager.changePin("9999", "7531", "7531") as PinResetResult.AuthFailed
        assertEquals(3, third.failedAttempts)
        assertEquals(5_000L, third.appliedBlockMillis)

        val blocked = manager.changePin("2580", "7531", "7531") as PinResetResult.Blocked
        assertTrue(blocked.remainingMillis > 0L)

        now += 6_000L
        assertEquals(PinResetResult.PinUpdated, manager.changePin("2580", "7531", "7531"))
        assertEquals(0, store.getRetryState().failedAttempts)
    }

    @Test
    fun changePin_invalidNewPin_doesNotModifyExistingPinOrConsumeRetry() = runBlocking {
        manager.createPin("2580", "2580")

        val validation = manager.changePin("2580", "1234", "1234") as PinResetResult.ValidationFailed
        assertTrue(validation.newPinError != null)
        assertEquals(0, store.getRetryState().failedAttempts)
        assertEquals(PinVerificationOutcome.Success, manager.verifyPin("2580"))
    }

    @Test
    fun resetAndClearCredentials_validCurrentPin_clearsCredentialStore() = runBlocking {
        manager.createPin("2580", "2580")

        val result = manager.resetAndClearCredentials("2580")

        assertEquals(PinResetResult.CredentialsCleared, result)
        assertFalse(store.hasPin())
        assertEquals(0, store.getRetryState().failedAttempts)
        assertEquals(PinVerificationOutcome.NotConfigured, manager.verifyPin("2580"))
    }

    @Test
    fun resetAndClearCredentials_duringLockout_blocksResetAttempt() = runBlocking {
        manager.createPin("2580", "2580")
        driveToLockout()

        val blocked = manager.resetAndClearCredentials("2580") as PinResetResult.Blocked
        assertTrue(blocked.isLockout)
        assertTrue(store.hasPin())

        now += 31_000L
        assertEquals(PinResetResult.CredentialsCleared, manager.resetAndClearCredentials("2580"))
        assertFalse(store.hasPin())
    }

    @Test
    fun resetMethods_whenNotConfigured_returnNotConfigured() = runBlocking {
        assertEquals(PinResetResult.NotConfigured, manager.changePin("2580", "7531", "7531"))
        assertEquals(PinResetResult.NotConfigured, manager.resetAndClearCredentials("2580"))
    }
}
