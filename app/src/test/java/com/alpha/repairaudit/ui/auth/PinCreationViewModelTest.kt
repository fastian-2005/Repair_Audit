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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test

class PinCreationViewModelTest {

    private lateinit var store: FakePinCredentialStore
    private lateinit var manager: PinAuthManager
    private lateinit var scope: CoroutineScope
    private lateinit var vm: PinCreationViewModel

    @Before
    fun setUp() {
        store = FakePinCredentialStore()
        manager = PinAuthManager(store, clock = { 1_000L })
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        vm = PinCreationViewModel(manager, scope)
    }

    @After
    fun tearDown() { scope.cancel() }

    @Test
    fun init_noPinStored_isReplacingExistingPinIsFalse() {
        assertFalse(vm.uiState.value.isReplacingExistingPin)
    }

    @Test
    fun onPinChanged_updatesState_andClearsErrors() = runBlocking {
        vm.onPinChanged("2580")
        assertEquals("2580", vm.uiState.value.pin)
        assertNull(vm.uiState.value.pinError)
    }

    @Test
    fun onConfirmPinChanged_mismatch_setsConfirmError() {
        vm.onPinChanged("2580")
        vm.onConfirmPinChanged("2581")
        assertNotNull(vm.uiState.value.confirmError)
    }

    @Test
    fun onConfirmPinChanged_matches_clearsConfirmError() {
        vm.onPinChanged("2580")
        vm.onConfirmPinChanged("2580")
        assertNull(vm.uiState.value.confirmError)
    }

    @Test
    fun onCreatePinSubmit_validPin_emitsPinCreatedAndClearsFields() = runBlocking {
        val actions = mutableListOf<PinCreationAction>()
        val job = scope.launch { vm.actions.collect { actions.add(it) } }

        vm.onPinChanged("2580")
        vm.onConfirmPinChanged("2580")
        vm.onCreatePinSubmit()

        assertTrue(actions.contains(PinCreationAction.PinCreated))
        assertEquals("", vm.uiState.value.pin)
        assertEquals("", vm.uiState.value.confirmPin)
        assertFalse(vm.uiState.value.isSaving)
        job.cancel()
    }

    @Test
    fun onCreatePinSubmit_weakPin_setsValidationErrors() {
        vm.onPinChanged("1234")
        vm.onConfirmPinChanged("1234")
        vm.onCreatePinSubmit()

        assertNotNull(vm.uiState.value.pinError)
        assertFalse(vm.uiState.value.isSaving)
    }

    @Test
    fun onCreatePinSubmit_mismatch_setsConfirmError() {
        vm.onPinChanged("2580")
        vm.onConfirmPinChanged("2581")
        vm.onCreatePinSubmit()

        assertNotNull(vm.uiState.value.confirmError)
    }

    @Test
    fun init_existingPin_isReplacingExistingPinIsTrue() = runBlocking {
        store.savePin("2580".toCharArray())
        val newScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val newVm = PinCreationViewModel(PinAuthManager(store), newScope)
        assertTrue(newVm.uiState.value.isReplacingExistingPin)
        newScope.cancel()
    }

    @Test
    fun toggleVisibility_flipsState() {
        assertFalse(vm.uiState.value.isPinVisible)
        vm.onTogglePinVisibility()
        assertTrue(vm.uiState.value.isPinVisible)
        vm.onTogglePinVisibility()
        assertFalse(vm.uiState.value.isPinVisible)

        assertFalse(vm.uiState.value.isConfirmPinVisible)
        vm.onToggleConfirmPinVisibility()
        assertTrue(vm.uiState.value.isConfirmPinVisible)
    }
}
