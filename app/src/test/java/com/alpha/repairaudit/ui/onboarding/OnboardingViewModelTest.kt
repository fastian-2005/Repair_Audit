package com.alpha.repairaudit.ui.onboarding

import com.alpha.repairaudit.ui.navigation.FakeSetupStateStore
import com.alpha.repairaudit.ui.navigation.SetupStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingViewModelTest {

    @Test
    fun initialState_startsAtCanMonitorStepWithUnacknowledgedLimitations() {
        val store = FakeSetupStateStore(SetupStatus())
        val viewModel = OnboardingViewModel(store, CoroutineScope(Dispatchers.Unconfined))

        val state = viewModel.uiState.value
        assertEquals(OnboardingStep.CAN_MONITOR, state.currentStep)
        assertFalse(state.limitationsAcknowledged)
        assertFalse(state.hasCompletedOnboarding)
        assertTrue(state.canAdvanceFromCurrentStep)
    }

    @Test
    fun cannotMonitorStep_blocksNextUntilOwnerAcknowledgesLimitations() = runBlocking {
        val store = FakeSetupStateStore(SetupStatus())
        val viewModel = OnboardingViewModel(store, CoroutineScope(Dispatchers.Unconfined))

        viewModel.onNextStep()
        assertEquals(OnboardingStep.CANNOT_MONITOR, viewModel.uiState.value.currentStep)
        assertFalse(viewModel.uiState.value.canAdvanceFromCurrentStep)

        // Attempting to advance without acknowledgment stays on CANNOT_MONITOR
        viewModel.onNextStep()
        assertEquals(OnboardingStep.CANNOT_MONITOR, viewModel.uiState.value.currentStep)

        // Acknowledging persists to store and unlocks progression
        viewModel.onLimitationsAcknowledgedChange(true)
        assertTrue(viewModel.uiState.value.limitationsAcknowledged)
        assertTrue(viewModel.uiState.value.canAdvanceFromCurrentStep)
        assertTrue(store.getSetupStatus().hasAcknowledgedLimitations)

        viewModel.onNextStep()
        assertEquals(OnboardingStep.SCOPE_SETUP, viewModel.uiState.value.currentStep)

        viewModel.onNextStep()
        assertEquals(OnboardingStep.FINISH_AND_AUTH, viewModel.uiState.value.currentStep)
    }

    @Test
    fun onPreviousStep_stepsBackwardAndEmitsBackToWelcomeFromFirstStep() = runBlocking {
        val store = FakeSetupStateStore(SetupStatus())
        val viewModel = OnboardingViewModel(store, CoroutineScope(Dispatchers.Unconfined))
        val actions = mutableListOf<OnboardingNavigationAction>()
        val job = launch(Dispatchers.Unconfined) {
            viewModel.navigationActions.collect { actions.add(it) }
        }

        viewModel.onNextStep()
        assertEquals(OnboardingStep.CANNOT_MONITOR, viewModel.uiState.value.currentStep)

        viewModel.onPreviousStep()
        assertEquals(OnboardingStep.CAN_MONITOR, viewModel.uiState.value.currentStep)
        assertTrue(actions.isEmpty())

        viewModel.onPreviousStep()
        assertEquals(listOf(OnboardingNavigationAction.BackToWelcome), actions)
        job.cancel()
    }

    @Test
    fun scopeSetupActions_emitSafAndMediaStoreNavigationActions() = runBlocking {
        val store = FakeSetupStateStore(SetupStatus())
        val viewModel = OnboardingViewModel(store, CoroutineScope(Dispatchers.Unconfined))
        val actions = mutableListOf<OnboardingNavigationAction>()
        val job = launch(Dispatchers.Unconfined) {
            viewModel.navigationActions.collect { actions.add(it) }
        }

        viewModel.onOpenSafFolderSetup()
        viewModel.onOpenMediaStoreSetup()
        viewModel.onOpenUsageAccessSetup()

        assertEquals(
            listOf(
                OnboardingNavigationAction.OpenSafFolderPicker,
                OnboardingNavigationAction.OpenMediaStoreAccess,
                OnboardingNavigationAction.OpenUsageAccessGuidance
            ),
            actions
        )
        job.cancel()
    }

    @Test
    fun onFinishOnboarding_persistsCompletionAndEmitsAction() = runBlocking {
        val store = FakeSetupStateStore(SetupStatus())
        val viewModel = OnboardingViewModel(store, CoroutineScope(Dispatchers.Unconfined))
        val actions = mutableListOf<OnboardingNavigationAction>()
        val job = launch(Dispatchers.Unconfined) {
            viewModel.navigationActions.collect { actions.add(it) }
        }

        viewModel.onFinishOnboarding(configureAuthNow = true)

        val status = store.getSetupStatus()
        assertTrue(status.hasCompletedOnboarding)
        assertTrue(status.hasAcknowledgedLimitations)
        assertTrue(viewModel.uiState.value.hasCompletedOnboarding)
        assertEquals(
            listOf(OnboardingNavigationAction.CompleteOnboarding(configureAuthNow = true)),
            actions
        )
        job.cancel()
    }

    @Test
    fun alreadyCompletedOnboarding_exposesFlagAndReturnToDashboardAction() = runBlocking {
        val store = FakeSetupStateStore(
            SetupStatus(
                hasCompletedOnboarding = true,
                hasAcknowledgedLimitations = true
            )
        )
        val viewModel = OnboardingViewModel(store, CoroutineScope(Dispatchers.Unconfined))
        val actions = mutableListOf<OnboardingNavigationAction>()
        val job = launch(Dispatchers.Unconfined) {
            viewModel.navigationActions.collect { actions.add(it) }
        }

        assertTrue(viewModel.uiState.value.hasCompletedOnboarding)
        assertTrue(viewModel.uiState.value.limitationsAcknowledged)

        viewModel.onReturnToCompletedSetupDestination()
        assertEquals(listOf(OnboardingNavigationAction.ReturnToDashboard), actions)
        job.cancel()
    }
}
