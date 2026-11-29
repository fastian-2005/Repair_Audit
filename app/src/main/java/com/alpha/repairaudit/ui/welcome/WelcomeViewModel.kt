package com.alpha.repairaudit.ui.welcome

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.alpha.repairaudit.ui.navigation.SetupStateStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Concise feature summary shown on the Welcome screen.
 */
data class WelcomeFeatureItem(
    val title: String,
    val description: String
)

/**
 * Immutable UI state for [WelcomeScreen].
 */
data class WelcomeUiState(
    val appTitle: String = "Repair Session Audit",
    val subtitle: String = "Independent before-and-after verification for device repairs",
    val purposeSummary: String = "Record a cryptographic baseline of selected storage before handing over your device, observe foreground app and USB connection signals during repair, and inspect an honest audit report afterward.",
    val workflowSteps: List<WelcomeFeatureItem> = defaultWorkflowSteps(),
    val honestBoundaries: List<String> = defaultHonestBoundaries(),
    val hasCompletedOnboarding: Boolean = false,
    val hasConfiguredAuth: Boolean = false,
    val isSessionUnlocked: Boolean = false
) {
    val primaryActionLabel: String
        get() = if (hasCompletedOnboarding) {
            "Review First-Time Setup"
        } else {
            "Start First-Time Setup"
        }

    val secondaryActionLabel: String?
        get() = when {
            !hasCompletedOnboarding -> null
            hasConfiguredAuth && !isSessionUnlocked -> "Unlock & Continue"
            else -> "Open Dashboard"
        }

    companion object {
        fun defaultWorkflowSteps(): List<WelcomeFeatureItem> = listOf(
            WelcomeFeatureItem(
                title = "1. Select Scope & Baseline",
                description = "Choose specific SAF folders and permitted MediaStore categories to record pre-repair file hashes and metadata."
            ),
            WelcomeFeatureItem(
                title = "2. Track Session Signals",
                description = "Monitor foreground app transitions, screen/keyguard events, and USB connection observations during the repair window."
            ),
            WelcomeFeatureItem(
                title = "3. Verify & Inspect Report",
                description = "Run a post-repair scan to review added, modified, or removed files along with explicit coverage status."
            )
        )

        fun defaultHonestBoundaries(): List<String> = listOf(
            "Monitors only user-selected SAF folders and accessible MediaStore categories.",
            "Cannot identify exact individual files transferred over USB/MTP connections.",
            "Lightweight standby checks use WorkManager only; full file scans do not run in standby."
        )
    }
}

/**
 * One-shot navigation actions triggered from the Welcome screen.
 */
sealed interface WelcomeNavigationAction {
    data object ToOnboarding : WelcomeNavigationAction
    data object ToAuthentication : WelcomeNavigationAction
    data object ToDashboard : WelcomeNavigationAction
}

/**
 * ViewModel for [WelcomeScreen] following MVVM unidirectional data flow.
 */
class WelcomeViewModel(
    private val setupStateStore: SetupStateStore,
    coroutineScope: CoroutineScope? = null
) : ViewModel() {

    private val scope: CoroutineScope = coroutineScope ?: viewModelScope

    private val _uiState = MutableStateFlow(WelcomeUiState())
    val uiState: StateFlow<WelcomeUiState> = _uiState.asStateFlow()

    private val _navigationActions = MutableSharedFlow<WelcomeNavigationAction>(
        extraBufferCapacity = 4
    )
    val navigationActions: SharedFlow<WelcomeNavigationAction> = _navigationActions.asSharedFlow()

    init {
        scope.launch {
            setupStateStore.observeSetupStatus().collect { status ->
                _uiState.value = _uiState.value.copy(
                    hasCompletedOnboarding = status.hasCompletedOnboarding,
                    hasConfiguredAuth = status.hasConfiguredAuth,
                    isSessionUnlocked = status.isSessionUnlocked
                )
            }
        }
    }

    /**
     * Begins the first-time setup / onboarding flow.
     */
    fun onStartFirstTimeSetupClick() {
        _navigationActions.tryEmit(WelcomeNavigationAction.ToOnboarding)
    }

    /**
     * Continues to Authentication or Dashboard when onboarding has already been completed.
     * Falls back to Onboarding if setup is still incomplete.
     */
    fun onContinueExistingSetupClick() {
        val state = _uiState.value
        val action = when {
            !state.hasCompletedOnboarding -> WelcomeNavigationAction.ToOnboarding
            state.hasConfiguredAuth && !state.isSessionUnlocked ->
                WelcomeNavigationAction.ToAuthentication
            else -> WelcomeNavigationAction.ToDashboard
        }
        _navigationActions.tryEmit(action)
    }

    class Factory(
        private val setupStateStore: SetupStateStore
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(WelcomeViewModel::class.java)) {
                return WelcomeViewModel(setupStateStore) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
