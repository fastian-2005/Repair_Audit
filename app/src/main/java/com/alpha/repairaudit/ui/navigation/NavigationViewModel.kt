package com.alpha.repairaudit.ui.navigation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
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
 * Immutable UI state describing top-level navigation readiness and entry destination.
 */
data class NavigationUiState(
    val isInitialized: Boolean = false,
    val startDestinationRoute: String = RepairAuditRoute.Welcome.route,
    val hasCompletedOnboarding: Boolean = false,
    val hasConfiguredAuth: Boolean = false,
    val isSessionUnlocked: Boolean = false,
    val backgroundLockTimeoutMillis: Long = 0L
)

/**
 * One-shot navigation commands emitted by [NavigationViewModel].
 */
sealed interface NavigationCommand {
    data class Navigate(
        val route: String,
        val popUpToRoute: String? = null,
        val inclusive: Boolean = false,
        val launchSingleTop: Boolean = true,
        val popAllBackStack: Boolean = false
    ) : NavigationCommand

    data object NavigateBack : NavigationCommand
}

/**
 * Coordinates app-level navigation state (start destination resolution, onboarding completion,
 * and authentication gating) following MVVM unidirectional data flow.
 */
class NavigationViewModel(
    private val setupStateStore: SetupStateStore,
    coroutineScope: CoroutineScope? = null
) : ViewModel() {

    private val scope: CoroutineScope = coroutineScope ?: viewModelScope

    private val _uiState = MutableStateFlow(NavigationUiState())
    val uiState: StateFlow<NavigationUiState> = _uiState.asStateFlow()

    private val _commands = MutableSharedFlow<NavigationCommand>(extraBufferCapacity = 4)
    val commands: SharedFlow<NavigationCommand> = _commands.asSharedFlow()

    init {
        scope.launch {
            setupStateStore.observeSetupStatus().collect { status ->
                val resolvedStart = resolveStartDestination(status)
                val previous = _uiState.value
                _uiState.value = NavigationUiState(
                    isInitialized = true,
                    startDestinationRoute = if (previous.isInitialized) {
                        previous.startDestinationRoute
                    } else {
                        resolvedStart
                    },
                    hasCompletedOnboarding = status.hasCompletedOnboarding,
                    hasConfiguredAuth = status.hasConfiguredAuth,
                    isSessionUnlocked = status.isSessionUnlocked,
                    backgroundLockTimeoutMillis = status.backgroundLockTimeoutMillis
                )
            }
        }
    }

    /**
     * Marks onboarding completed and routes to either authentication setup or the main dashboard.
     */
    fun onOnboardingCompleted(configureAuthNow: Boolean) {
        scope.launch {
            try {
                setupStateStore.markOnboardingCompleted()
                if (configureAuthNow) {
                    _commands.tryEmit(
                        NavigationCommand.Navigate(
                            route = RepairAuditRoute.Authentication.createRoute(AuthMode.SETUP),
                            popUpToRoute = RepairAuditRoute.Welcome.route,
                            inclusive = false
                        )
                    )
                } else {
                    setupStateStore.unlockSession()
                    _commands.tryEmit(
                        NavigationCommand.Navigate(
                            route = RepairAuditRoute.Dashboard.route,
                            popUpToRoute = RepairAuditRoute.Welcome.route,
                            inclusive = true
                        )
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            }
        }
    }

    /**
     * Marks authentication configured or unlocked and clears pre-auth routes from the back stack.
     */
    fun onAuthenticationSucceeded(isInitialSetup: Boolean) {
        scope.launch {
            try {
                if (isInitialSetup) {
                    setupStateStore.markAuthConfigured()
                    setupStateStore.markOnboardingCompleted()
                } else {
                    setupStateStore.unlockSession()
                }
                _commands.tryEmit(
                    NavigationCommand.Navigate(
                        route = RepairAuditRoute.Dashboard.route,
                        popUpToRoute = RepairAuditRoute.Welcome.route,
                        inclusive = true
                    )
                )
            } catch (ce: CancellationException) {
                throw ce
            }
        }
    }

    /**
     * Locks the authenticated session and returns to the authentication gate.
     */
    fun onLockRequested() {
        scope.launch {
            try {
                setupStateStore.lockSession()
                _commands.tryEmit(
                    NavigationCommand.Navigate(
                        route = RepairAuditRoute.Authentication.createRoute(AuthMode.UNLOCK),
                        popUpToRoute = RepairAuditRoute.Dashboard.route,
                        inclusive = true
                    )
                )
            } catch (ce: CancellationException) {
                throw ce
            }
        }
    }

    /**
     * Navigates to the authentication gate after [AuthLifecycleManager] locks the session
     * on background/screen-off/restart transitions, clearing all protected back stack entries.
     */
    fun onSessionLockedByLifecycle() {
        _commands.tryEmit(
            NavigationCommand.Navigate(
                route = RepairAuditRoute.Authentication.createRoute(AuthMode.UNLOCK),
                launchSingleTop = true,
                popAllBackStack = true
            )
        )
    }

    /**
     * Updates the auto-lock background timeout preference.
     */
    fun onBackgroundLockTimeoutSelected(timeoutMillis: Long) {
        scope.launch {
            try {
                setupStateStore.setBackgroundLockTimeoutMillis(timeoutMillis)
            } catch (ce: CancellationException) {
                throw ce
            }
        }
    }

    /**
     * Reopens the Welcome / Onboarding flow (e.g., from Settings).
     */
    fun onReplayWelcomeRequested() {
        _commands.tryEmit(
            NavigationCommand.Navigate(
                route = RepairAuditRoute.Welcome.route,
                launchSingleTop = true
            )
        )
    }

    companion object {
        fun resolveStartDestination(status: SetupStatus): String = when {
            !status.hasCompletedOnboarding -> RepairAuditRoute.Welcome.route
            status.hasConfiguredAuth && !status.isSessionUnlocked ->
                RepairAuditRoute.Authentication.createRoute(AuthMode.UNLOCK)
            else -> RepairAuditRoute.Dashboard.route
        }
    }

    class Factory(
        private val setupStateStore: SetupStateStore
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(NavigationViewModel::class.java)) {
                return NavigationViewModel(setupStateStore) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
