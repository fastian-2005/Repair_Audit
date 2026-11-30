package com.alpha.repairaudit.ui.welcome

import com.alpha.repairaudit.ui.navigation.FakeSetupStateStore
import com.alpha.repairaudit.ui.navigation.SetupStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WelcomeViewModelTest {

    @Test
    fun initialState_containsHonestPurposeAndScopeBoundaries() {
        val store = FakeSetupStateStore(SetupStatus())
        val viewModel = WelcomeViewModel(store, CoroutineScope(Dispatchers.Unconfined))

        val state = viewModel.uiState.value
        assertEquals("Repair Session Audit", state.appTitle)
        assertEquals(3, state.workflowSteps.size)
        assertTrue(state.honestBoundaries.any { it.contains("USB/MTP") && it.contains("Cannot identify") })
        assertTrue(state.honestBoundaries.any { it.contains("SAF") && it.contains("MediaStore") })
        assertTrue(state.honestBoundaries.any { it.contains("WorkManager") })
        assertEquals("Start First-Time Setup", state.primaryActionLabel)
        assertNull(state.secondaryActionLabel)
        assertFalse(state.hasCompletedOnboarding)
    }

    @Test
    fun state_updatesLabelsForReturningUsers() {
        val store = FakeSetupStateStore(
            SetupStatus(hasCompletedOnboarding = true, hasConfiguredAuth = true, isSessionUnlocked = false)
        )
        val viewModel = WelcomeViewModel(store, CoroutineScope(Dispatchers.Unconfined))

        assertEquals("Review First-Time Setup", viewModel.uiState.value.primaryActionLabel)
        assertEquals("Unlock & Continue", viewModel.uiState.value.secondaryActionLabel)

        store.setStatus(
            SetupStatus(hasCompletedOnboarding = true, hasConfiguredAuth = true, isSessionUnlocked = true)
        )
        assertEquals("Open Dashboard", viewModel.uiState.value.secondaryActionLabel)
    }

    @Test
    fun onStartFirstTimeSetupClick_emitsToOnboardingAction() = runBlocking {
        val store = FakeSetupStateStore(SetupStatus())
        val viewModel = WelcomeViewModel(store, CoroutineScope(Dispatchers.Unconfined))
        val actions = mutableListOf<WelcomeNavigationAction>()
        val job = launch(Dispatchers.Unconfined) {
            viewModel.navigationActions.collect { actions.add(it) }
        }

        viewModel.onStartFirstTimeSetupClick()

        assertEquals(listOf(WelcomeNavigationAction.ToOnboarding), actions)
        job.cancel()
    }

    @Test
    fun onContinueExistingSetupClick_routesBasedOnOnboardingAndAuthState() = runBlocking {
        val store = FakeSetupStateStore(SetupStatus(hasCompletedOnboarding = false))
        val viewModel = WelcomeViewModel(store, CoroutineScope(Dispatchers.Unconfined))
        val actions = mutableListOf<WelcomeNavigationAction>()
        val job = launch(Dispatchers.Unconfined) {
            viewModel.navigationActions.collect { actions.add(it) }
        }

        // First-time user -> falls back to Onboarding
        viewModel.onContinueExistingSetupClick()

        // Onboarded & locked -> Authentication
        store.setStatus(SetupStatus(hasCompletedOnboarding = true, hasConfiguredAuth = true, isSessionUnlocked = false))
        viewModel.onContinueExistingSetupClick()

        // Onboarded & unlocked -> Dashboard
        store.setStatus(SetupStatus(hasCompletedOnboarding = true, hasConfiguredAuth = true, isSessionUnlocked = true))
        viewModel.onContinueExistingSetupClick()

        assertEquals(
            listOf(
                WelcomeNavigationAction.ToOnboarding,
                WelcomeNavigationAction.ToAuthentication,
                WelcomeNavigationAction.ToDashboard
            ),
            actions
        )
        job.cancel()
    }
}
