package com.alpha.repairaudit.ui.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.alpha.repairaudit.ui.capabilities.CapabilityDisclosureItem
import com.alpha.repairaudit.ui.capabilities.CapabilityExplanationUiState
import com.alpha.repairaudit.ui.navigation.SetupStateStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Ordered steps of the first-launch onboarding flow.
 */
enum class OnboardingStep(val stepNumber: Int, val title: String) {
    CAN_MONITOR(1, "What Can Be Monitored"),
    CANNOT_MONITOR(2, "Limitations & Boundaries"),
    SCOPE_SETUP(3, "Storage & Media Scope"),
    FINISH_AND_AUTH(4, "Standby & Owner Lock");

    companion object {
        val totalSteps: Int = entries.size
    }
}

/**
 * Immutable UI state for [OnboardingScreen].
 */
data class OnboardingUiState(
    val currentStep: OnboardingStep = OnboardingStep.CAN_MONITOR,
    val canMonitorItems: List<CapabilityDisclosureItem> = CapabilityExplanationUiState.defaultCanMonitorItems(),
    val cannotMonitorItems: List<CapabilityDisclosureItem> = CapabilityExplanationUiState.defaultCannotMonitorItems(),
    val limitationsAcknowledged: Boolean = false,
    val hasCompletedOnboarding: Boolean = false,
    val hasConfiguredAuth: Boolean = false,
    val isSubmitting: Boolean = false
) {
    val progressFraction: Float
        get() = currentStep.stepNumber.toFloat() / OnboardingStep.totalSteps.toFloat()

    val canAdvanceFromCurrentStep: Boolean
        get() = when (currentStep) {
            OnboardingStep.CANNOT_MONITOR -> limitationsAcknowledged
            else -> true
        }
}

/**
 * One-shot navigation actions emitted by [OnboardingViewModel].
 */
sealed interface OnboardingNavigationAction {
    data object OpenSafFolderPicker : OnboardingNavigationAction
    data object OpenMediaStoreAccess : OnboardingNavigationAction
    data object OpenUsageAccessGuidance : OnboardingNavigationAction
    data class CompleteOnboarding(val configureAuthNow: Boolean) : OnboardingNavigationAction
    data object ReturnToDashboard : OnboardingNavigationAction
    data object BackToWelcome : OnboardingNavigationAction
}

/**
 * Coordinates the multi-step onboarding experience, limitation acknowledgment,
 * and completion persistence to prevent unnecessary repetition of setup.
 */
class OnboardingViewModel(
    private val setupStateStore: SetupStateStore,
    coroutineScope: CoroutineScope? = null
) : ViewModel() {

    private val scope: CoroutineScope = coroutineScope ?: viewModelScope

    private val _uiState = MutableStateFlow(OnboardingUiState())
    val uiState: StateFlow<OnboardingUiState> = _uiState.asStateFlow()

    private val _navigationActions = MutableSharedFlow<OnboardingNavigationAction>(
        extraBufferCapacity = 4
    )
    val navigationActions: SharedFlow<OnboardingNavigationAction> = _navigationActions.asSharedFlow()

    init {
        scope.launch {
            setupStateStore.observeSetupStatus().collect { status ->
                _uiState.value = _uiState.value.copy(
                    hasCompletedOnboarding = status.hasCompletedOnboarding,
                    hasConfiguredAuth = status.hasConfiguredAuth,
                    limitationsAcknowledged = _uiState.value.limitationsAcknowledged ||
                        status.hasAcknowledgedLimitations
                )
            }
        }
    }

    fun onLimitationsAcknowledgedChange(acknowledged: Boolean) {
        _uiState.value = _uiState.value.copy(limitationsAcknowledged = acknowledged)
        if (acknowledged) {
            scope.launch {
                try {
                    setupStateStore.markLimitationsAcknowledged()
                } catch (ce: CancellationException) {
                    throw ce
                }
            }
        }
    }

    fun onNextStep() {
        val state = _uiState.value
        if (!state.canAdvanceFromCurrentStep) return

        val nextStep = when (state.currentStep) {
            OnboardingStep.CAN_MONITOR -> OnboardingStep.CANNOT_MONITOR
            OnboardingStep.CANNOT_MONITOR -> OnboardingStep.SCOPE_SETUP
            OnboardingStep.SCOPE_SETUP -> OnboardingStep.FINISH_AND_AUTH
            OnboardingStep.FINISH_AND_AUTH -> null
        }

        if (nextStep != null) {
            _uiState.value = state.copy(currentStep = nextStep)
        }
    }

    fun onPreviousStep() {
        val state = _uiState.value
        val previousStep = when (state.currentStep) {
            OnboardingStep.CAN_MONITOR -> null
            OnboardingStep.CANNOT_MONITOR -> OnboardingStep.CAN_MONITOR
            OnboardingStep.SCOPE_SETUP -> OnboardingStep.CANNOT_MONITOR
            OnboardingStep.FINISH_AND_AUTH -> OnboardingStep.SCOPE_SETUP
        }

        if (previousStep != null) {
            _uiState.value = state.copy(currentStep = previousStep)
        } else {
            _navigationActions.tryEmit(OnboardingNavigationAction.BackToWelcome)
        }
    }

    fun onOpenSafFolderSetup() {
        _navigationActions.tryEmit(OnboardingNavigationAction.OpenSafFolderPicker)
    }

    fun onOpenMediaStoreSetup() {
        _navigationActions.tryEmit(OnboardingNavigationAction.OpenMediaStoreAccess)
    }

    fun onOpenUsageAccessSetup() {
        _navigationActions.tryEmit(OnboardingNavigationAction.OpenUsageAccessGuidance)
    }

    fun onFinishOnboarding(configureAuthNow: Boolean) {
        val state = _uiState.value
        if (state.isSubmitting) return

        _uiState.value = state.copy(isSubmitting = true)
        scope.launch {
            try {
                setupStateStore.markLimitationsAcknowledged()
                setupStateStore.markOnboardingCompleted()
                _uiState.value = _uiState.value.copy(
                    isSubmitting = false,
                    hasCompletedOnboarding = true,
                    limitationsAcknowledged = true
                )
                _navigationActions.tryEmit(
                    OnboardingNavigationAction.CompleteOnboarding(configureAuthNow = configureAuthNow)
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                _uiState.value = _uiState.value.copy(isSubmitting = false)
            }
        }
    }

    fun onReturnToCompletedSetupDestination() {
        _navigationActions.tryEmit(OnboardingNavigationAction.ReturnToDashboard)
    }

    class Factory(
        private val setupStateStore: SetupStateStore
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(OnboardingViewModel::class.java)) {
                return OnboardingViewModel(setupStateStore) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
