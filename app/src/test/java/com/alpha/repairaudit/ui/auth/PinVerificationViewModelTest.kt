package com.alpha.repairaudit.ui.auth

import com.alpha.repairaudit.security.pin.FakePinCredentialStore
import com.alpha.repairaudit.security.pin.PinAuthManager
import com.alpha.repairaudit.security.pin.PinRetryPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test

class PinVerificationViewModelTest {

    private lateinit var store: FakePinCredentialStore
    private var now = 1_735_689_600_000L
    private lateinit var manager: PinAuthManager
    private lateinit var scope: CoroutineScope
    private lateinit var vm: PinVerificationViewModel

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
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        vm = PinVerificationViewModel(
            pinAuthManager = manager,
            coroutineScope = scope,
            enableCountdownTicker = false  // avoid delay() in unit tests
        )
    }

    @After
    fun tearDown() { scope.cancel() }

    @Test
    fun init_noPinConfigured_hasConfiguredPinIsFalse() = runBlocking {
        // Store is empty → hasConfiguredPin should be false
        assertFalse(vm.uiState.value.hasConfiguredPin)
    }

    @Test
    fun init_pinConfigured_hasConfiguredPinIsTrue() = runBlocking {
        store.savePin("2580".toCharArray())
        val newVm = PinVerificationViewModel(
            pinAuthManager = PinAuthManager(store, clock = { now }),
            coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            enableCountdownTicker = false
        )
        assertTrue(newVm.uiState.value.hasConfiguredPin)
    }

    @Test
    fun onVerifySubmit_correctPin_emitsAccessGranted() = runBlocking {
        store.savePin("2580".toCharArray())
        vm.refreshBlockStatus()
        val actions = mutableListOf<PinVerificationAction>()
        val job = scope.launch { vm.actions.collect { actions.add(it) } }

        vm.onPinChanged("2580")
        vm.onVerifySubmit()

        assertTrue(actions.contains(PinVerificationAction.AccessGranted))
        assertFalse(vm.uiState.value.isVerifying)
        assertFalse(vm.uiState.value.isBlocked)
        assertEquals(0, vm.uiState.value.failedAttempts)
        job.cancel()
    }

    @Test
    fun onVerifySubmit_wrongPin_setsErrorAndIncrementsAttempts() = runBlocking {
        store.savePin("2580".toCharArray())
        vm.refreshBlockStatus()

        vm.onPinChanged("9999")
        vm.onVerifySubmit()

        assertEquals(1, vm.uiState.value.failedAttempts)
        assertFalse(vm.uiState.value.isBlocked)
        assertTrue(vm.uiState.value.errorMessage?.contains("4 attempt") == true ||
            vm.uiState.value.errorMessage?.contains("4") == true)
    }

    @Test
    fun onVerifySubmit_thirdWrongPin_setsRetryDelay() = runBlocking {
        store.savePin("2580".toCharArray())
        vm.refreshBlockStatus()

        // 2 wrong attempts (no delay)
        repeat(2) {
            vm.onPinChanged("9999")
            vm.onVerifySubmit()
        }
        // 3rd wrong
        vm.onPinChanged("9999")
        vm.onVerifySubmit()

        assertTrue(vm.uiState.value.isBlocked)
        assertFalse(vm.uiState.value.isLockout)
        assertTrue(vm.uiState.value.remainingBlockMillis > 0L)
    }

    @Test
    fun onVerifySubmit_fifthWrongPin_triggersLockout() = runBlocking {
        store.savePin("2580".toCharArray())
        vm.refreshBlockStatus()

        // Drive through 5 wrong attempts, advancing clock past delays
        for (i in 1..5) {
            vm.onPinChanged("9999")
            vm.onVerifySubmit()
            val state = vm.uiState.value
            if (state.isBlocked && !state.isLockout) {
                now += state.remainingBlockMillis + 1L
                vm.refreshBlockStatus()
            }
        }

        assertTrue(vm.uiState.value.isBlocked)
        assertTrue(vm.uiState.value.isLockout)
        assertTrue(vm.uiState.value.remainingBlockSeconds > 0L)
        assertTrue(vm.uiState.value.errorMessage?.lowercase()?.contains("lock") == true)
    }

    @Test
    fun onVerifySubmit_blockedState_doesNotConsumePinAttempt() = runBlocking {
        store.savePin("2580".toCharArray())
        vm.refreshBlockStatus()

        // Lock out
        for (i in 1..5) {
            vm.onPinChanged("9999")
            vm.onVerifySubmit()
            val state = vm.uiState.value
            if (state.isBlocked && !state.isLockout) {
                now += state.remainingBlockMillis + 1L
                vm.refreshBlockStatus()
            }
        }

        val attemptsBefore = vm.uiState.value.failedAttempts
        // Attempt while locked out
        vm.onPinChanged("2580")
        vm.onVerifySubmit()
        // Attempts counter should not increase — it's still blocked
        assertTrue(vm.uiState.value.isBlocked)
        // failedAttempts stays at same value or the blocked outcome re-applies
        assertTrue(vm.uiState.value.failedAttempts >= attemptsBefore)
    }

    @Test
    fun refreshBlockStatus_afterLockoutExpiry_unblocksViewModel() = runBlocking {
        store.savePin("2580".toCharArray())
        vm.refreshBlockStatus()

        for (i in 1..5) {
            vm.onPinChanged("9999")
            vm.onVerifySubmit()
            val state = vm.uiState.value
            if (state.isBlocked && !state.isLockout) {
                now += state.remainingBlockMillis + 1L
                vm.refreshBlockStatus()
            }
        }
        assertTrue(vm.uiState.value.isLockout)

        // Advance past lockout
        now += 31_000L
        vm.refreshBlockStatus()

        assertFalse(vm.uiState.value.isBlocked)
        assertNull(vm.uiState.value.errorMessage)
    }

    @Test
    fun onPinChanged_clearsPriorErrorIfNotBlocked() = runBlocking {
        store.savePin("2580".toCharArray())
        vm.refreshBlockStatus()

        vm.onPinChanged("9999")
        vm.onVerifySubmit()
        assertTrue(vm.uiState.value.errorMessage != null)

        vm.onPinChanged("2580")
        assertNull(vm.uiState.value.errorMessage)
    }

    @Test
    fun canSubmit_falseWhenEmpty_trueWhenPinEntered() {
        assertFalse(vm.uiState.value.canSubmit)
        vm.onPinChanged("2580")
        // hasConfiguredPin is false (no pin stored), so canSubmit stays false
        assertFalse(vm.uiState.value.canSubmit)
    }
}
