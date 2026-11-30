package com.alpha.repairaudit.ui.navigation

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeSetupStateStore(
    initial: SetupStatus = SetupStatus()
) : SetupStateStore {
    private val state = MutableStateFlow(initial)

    override fun observeSetupStatus(): Flow<SetupStatus> = state.asStateFlow()

    override suspend fun getSetupStatus(): SetupStatus = state.value

    override suspend fun markLimitationsAcknowledged() {
        state.value = state.value.copy(hasAcknowledgedLimitations = true)
    }

    override suspend fun markOnboardingCompleted() {
        state.value = state.value.copy(
            hasCompletedOnboarding = true,
            hasAcknowledgedLimitations = true
        )
    }

    override suspend fun markAuthConfigured() {
        state.value = state.value.copy(
            hasConfiguredAuth = true,
            isSessionUnlocked = true
        )
    }

    override suspend fun markAuthConfiguredLocked() {
        state.value = state.value.copy(
            hasConfiguredAuth = true,
            isSessionUnlocked = false
        )
    }

    override suspend fun clearAuthConfiguration() {
        state.value = state.value.copy(
            hasConfiguredAuth = false,
            isSessionUnlocked = false
        )
    }

    override suspend fun setBackgroundLockTimeoutMillis(timeoutMillis: Long) {
        require(timeoutMillis >= 0L) { "timeoutMillis must be >= 0" }
        state.value = state.value.copy(backgroundLockTimeoutMillis = timeoutMillis)
    }

    override suspend fun setStandbyPausedByOwner(paused: Boolean) {
        state.value = state.value.copy(isStandbyPausedByOwner = paused)
    }

    override suspend fun unlockSession() {
        state.value = state.value.copy(isSessionUnlocked = true)
    }

    override suspend fun lockSession() {
        state.value = state.value.copy(isSessionUnlocked = false)
    }

    override suspend fun resetOnboarding() {
        state.value = state.value.copy(
            hasCompletedOnboarding = false,
            isSessionUnlocked = false
        )
    }

    fun setStatus(status: SetupStatus) {
        state.value = status
    }
}

class NavigationViewModelTest {

    @Test
    fun monitoringHealthRoute_resolvesTitleAndKeepsBackControl() {
        assertEquals(
            "Monitoring Health",
            resolveSubScreenTitle(
                RepairAuditRoute.MonitoringHealth.createRoute("session-123")
            )
        )
        assertEquals(
            "Monitoring Health",
            resolveSubScreenTitle(RepairAuditRoute.MonitoringHealth.route)
        )
    }

    @Test
    fun resolveStartDestination_handlesFirstTimeAndReturningStates() {
        assertEquals(
            RepairAuditRoute.Welcome.route,
            NavigationViewModel.resolveStartDestination(
                SetupStatus(hasCompletedOnboarding = false, hasConfiguredAuth = false, isSessionUnlocked = false)
            )
        )
        assertEquals(
            "authentication?mode=UNLOCK",
            NavigationViewModel.resolveStartDestination(
                SetupStatus(hasCompletedOnboarding = true, hasConfiguredAuth = true, isSessionUnlocked = false)
            )
        )
        assertEquals(
            RepairAuditRoute.Dashboard.route,
            NavigationViewModel.resolveStartDestination(
                SetupStatus(hasCompletedOnboarding = true, hasConfiguredAuth = true, isSessionUnlocked = true)
            )
        )
        assertEquals(
            RepairAuditRoute.Dashboard.route,
            NavigationViewModel.resolveStartDestination(
                SetupStatus(hasCompletedOnboarding = true, hasConfiguredAuth = false, isSessionUnlocked = false)
            )
        )
    }

    @Test
    fun init_firstTimeUser_setsWelcomeStartDestination() {
        val store = FakeSetupStateStore(SetupStatus(hasCompletedOnboarding = false))
        val viewModel = NavigationViewModel(store, CoroutineScope(Dispatchers.Unconfined))

        val uiState = viewModel.uiState.value
        assertTrue(uiState.isInitialized)
        assertEquals(RepairAuditRoute.Welcome.route, uiState.startDestinationRoute)
        assertFalse(uiState.hasCompletedOnboarding)
    }

    @Test
    fun onOnboardingCompleted_withAuthSetup_marksCompletedAndNavigatesToAuthSetup() = runBlocking {
        val store = FakeSetupStateStore(SetupStatus(hasCompletedOnboarding = false))
        val viewModel = NavigationViewModel(store, CoroutineScope(Dispatchers.Unconfined))
        val commands = mutableListOf<NavigationCommand>()
        val job = launch(Dispatchers.Unconfined) {
            viewModel.commands.collect { commands.add(it) }
        }

        viewModel.onOnboardingCompleted(configureAuthNow = true)

        assertTrue(store.getSetupStatus().hasCompletedOnboarding)
        assertEquals(
            listOf(
                NavigationCommand.Navigate(
                    route = "authentication?mode=SETUP",
                    popUpToRoute = RepairAuditRoute.Welcome.route,
                    inclusive = false
                )
            ),
            commands
        )
        job.cancel()
    }

    @Test
    fun onOnboardingCompleted_skipAuth_unlocksAndNavigatesToDashboardClearingWelcome() = runBlocking {
        val store = FakeSetupStateStore(SetupStatus(hasCompletedOnboarding = false))
        val viewModel = NavigationViewModel(store, CoroutineScope(Dispatchers.Unconfined))
        val commands = mutableListOf<NavigationCommand>()
        val job = launch(Dispatchers.Unconfined) {
            viewModel.commands.collect { commands.add(it) }
        }

        viewModel.onOnboardingCompleted(configureAuthNow = false)

        val status = store.getSetupStatus()
        assertTrue(status.hasCompletedOnboarding)
        assertTrue(status.isSessionUnlocked)
        assertEquals(
            listOf(
                NavigationCommand.Navigate(
                    route = RepairAuditRoute.Dashboard.route,
                    popUpToRoute = RepairAuditRoute.Welcome.route,
                    inclusive = true
                )
            ),
            commands
        )
        job.cancel()
    }

    @Test
    fun onAuthenticationSucceeded_initialSetup_persistsAuthAndNavigatesToDashboard() = runBlocking {
        val store = FakeSetupStateStore(SetupStatus(hasCompletedOnboarding = true, hasConfiguredAuth = false))
        val viewModel = NavigationViewModel(store, CoroutineScope(Dispatchers.Unconfined))
        val commands = mutableListOf<NavigationCommand>()
        val job = launch(Dispatchers.Unconfined) {
            viewModel.commands.collect { commands.add(it) }
        }

        viewModel.onAuthenticationSucceeded(isInitialSetup = true)

        val status = store.getSetupStatus()
        assertTrue(status.hasConfiguredAuth)
        assertTrue(status.isSessionUnlocked)
        assertEquals(
            listOf(
                NavigationCommand.Navigate(
                    route = RepairAuditRoute.Dashboard.route,
                    popUpToRoute = RepairAuditRoute.Welcome.route,
                    inclusive = true
                )
            ),
            commands
        )
        job.cancel()
    }

    @Test
    fun onLockRequested_locksSessionAndNavigatesToUnlock() = runBlocking {
        val store = FakeSetupStateStore(
            SetupStatus(hasCompletedOnboarding = true, hasConfiguredAuth = true, isSessionUnlocked = true)
        )
        val viewModel = NavigationViewModel(store, CoroutineScope(Dispatchers.Unconfined))
        val commands = mutableListOf<NavigationCommand>()
        val job = launch(Dispatchers.Unconfined) {
            viewModel.commands.collect { commands.add(it) }
        }

        viewModel.onLockRequested()

        assertFalse(store.getSetupStatus().isSessionUnlocked)
        assertEquals(
            listOf(
                NavigationCommand.Navigate(
                    route = "authentication?mode=UNLOCK",
                    popUpToRoute = RepairAuditRoute.Dashboard.route,
                    inclusive = true
                )
            ),
            commands
        )
        job.cancel()
    }

    @Test
    fun onSessionLockedByLifecycle_emitsUnlockClearingAllBackStack() = runBlocking {
        val store = FakeSetupStateStore(
            SetupStatus(hasCompletedOnboarding = true, hasConfiguredAuth = true, isSessionUnlocked = false)
        )
        val viewModel = NavigationViewModel(store, CoroutineScope(Dispatchers.Unconfined))
        val commands = mutableListOf<NavigationCommand>()
        val job = launch(Dispatchers.Unconfined) {
            viewModel.commands.collect { commands.add(it) }
        }

        viewModel.onSessionLockedByLifecycle()

        assertEquals(
            listOf(
                NavigationCommand.Navigate(
                    route = "authentication?mode=UNLOCK",
                    launchSingleTop = true,
                    popAllBackStack = true
                )
            ),
            commands
        )
        job.cancel()
    }

    @Test
    fun onBackgroundLockTimeoutSelected_updatesUiStateAndStore() = runBlocking {
        val store = FakeSetupStateStore(
            SetupStatus(hasCompletedOnboarding = true, hasConfiguredAuth = true, isSessionUnlocked = true)
        )
        val viewModel = NavigationViewModel(store, CoroutineScope(Dispatchers.Unconfined))

        viewModel.onBackgroundLockTimeoutSelected(60_000L)

        assertEquals(60_000L, store.getSetupStatus().backgroundLockTimeoutMillis)
        assertEquals(60_000L, viewModel.uiState.value.backgroundLockTimeoutMillis)
    }
}
