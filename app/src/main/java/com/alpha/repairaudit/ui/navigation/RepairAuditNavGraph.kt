package com.alpha.repairaudit.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.alpha.repairaudit.monitoring.files.ui.FolderPickerViewModel
import com.alpha.repairaudit.monitoring.files.ui.MediaStorePickerScreen
import com.alpha.repairaudit.monitoring.files.ui.MediaStorePickerViewModel
import com.alpha.repairaudit.monitoring.files.ui.SafFolderPickerScreen
import com.alpha.repairaudit.ui.auth.AuthenticationScreen
import com.alpha.repairaudit.ui.auth.CredentialResetScreen
import com.alpha.repairaudit.ui.auth.CredentialResetViewModel
import com.alpha.repairaudit.ui.auth.LocalExternalSystemFlowNotifier
import com.alpha.repairaudit.ui.auth.PinCreationViewModel
import com.alpha.repairaudit.ui.auth.PinVerificationViewModel
import com.alpha.repairaudit.ui.capabilities.CapabilityExplanationScreen
import com.alpha.repairaudit.ui.checklist.PreRepairChecklistScreen
import com.alpha.repairaudit.ui.checklist.PreRepairChecklistViewModel
import com.alpha.repairaudit.ui.dashboard.DashboardScreen
import com.alpha.repairaudit.ui.dashboard.DashboardViewModel
import com.alpha.repairaudit.ui.evidence.EvidenceDetailScreen
import com.alpha.repairaudit.ui.evidence.EvidenceDetailViewModel
import com.alpha.repairaudit.ui.health.MonitoringHealthScreen
import com.alpha.repairaudit.ui.health.MonitoringHealthViewModel
import com.alpha.repairaudit.ui.onboarding.OnboardingScreen
import com.alpha.repairaudit.ui.onboarding.OnboardingViewModel
import com.alpha.repairaudit.ui.permissions.PermissionReadinessScreen
import com.alpha.repairaudit.ui.permissions.PermissionReadinessViewModel
import com.alpha.repairaudit.ui.permissions.UsageAccessGuidanceScreen
import com.alpha.repairaudit.ui.permissions.UsageAccessViewModel
import com.alpha.repairaudit.ui.reports.ReportsScreen
import com.alpha.repairaudit.ui.reports.ReportsViewModel
import com.alpha.repairaudit.ui.sessions.BaselineScanProgressScreen
import com.alpha.repairaudit.ui.sessions.BaselineScanProgressViewModel
import com.alpha.repairaudit.ui.sessions.FileChangesScreen
import com.alpha.repairaudit.ui.sessions.FileChangesViewModel
import com.alpha.repairaudit.ui.sessions.FullSessionSetupScreen
import com.alpha.repairaudit.ui.sessions.FullSessionSetupViewModel
import com.alpha.repairaudit.ui.sessions.RepairSessionsScreen
import com.alpha.repairaudit.ui.sessions.RepairSessionsViewModel
import com.alpha.repairaudit.ui.sessions.SessionDetailScreen
import com.alpha.repairaudit.ui.sessions.SessionDetailViewModel
import com.alpha.repairaudit.ui.standby.StandbySettingsScreen
import com.alpha.repairaudit.ui.standby.StandbyStatusScreen
import com.alpha.repairaudit.ui.standby.StandbyViewModel
import com.alpha.repairaudit.ui.timeline.ActivityTimelineScreen
import com.alpha.repairaudit.ui.timeline.ActivityTimelineViewModel
import com.alpha.repairaudit.ui.welcome.WelcomeScreen
import com.alpha.repairaudit.ui.welcome.WelcomeViewModel

/**
 * Root Compose application shell managing navigation chrome, top-level bottom navigation,
 * and [RepairAuditNavHost].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RepairAuditApp(
    navigationViewModel: NavigationViewModel,
    welcomeViewModel: WelcomeViewModel,
    onboardingViewModel: OnboardingViewModel,
    usageAccessViewModel: UsageAccessViewModel,
    folderPickerViewModel: FolderPickerViewModel,
    mediaStorePickerViewModel: MediaStorePickerViewModel,
    permissionReadinessViewModel: PermissionReadinessViewModel,
    preRepairChecklistViewModel: PreRepairChecklistViewModel,
    pinCreationViewModel: PinCreationViewModel,
    pinVerificationViewModel: PinVerificationViewModel,
    credentialResetViewModel: CredentialResetViewModel,
    standbyViewModel: StandbyViewModel,
    fullSessionSetupViewModel: FullSessionSetupViewModel,
    repairSessionsViewModel: RepairSessionsViewModel,
    sessionDetailViewModel: SessionDetailViewModel,
    baselineScanProgressViewModel: BaselineScanProgressViewModel? = null,
    fileChangesViewModel: FileChangesViewModel? = null,
    dashboardViewModel: DashboardViewModel? = null,
    activityTimelineViewModel: ActivityTimelineViewModel? = null,
    monitoringHealthViewModel: MonitoringHealthViewModel? = null,
    evidenceDetailViewModel: EvidenceDetailViewModel? = null,
    reportsViewModel: ReportsViewModel? = null,
    modifier: Modifier = Modifier,
    onExternalSystemFlowLaunched: () -> Unit = {},
    navController: NavHostController = rememberNavController()
) {
    val navUiState by navigationViewModel.uiState.collectAsState()

    if (!navUiState.isInitialized) {
        Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator()
        }
        return
    }

    LaunchedEffect(navigationViewModel, navController) {
        navigationViewModel.commands.collect { command ->
            when (command) {
                is NavigationCommand.Navigate -> {
                    navController.navigate(command.route) {
                        launchSingleTop = command.launchSingleTop
                        if (command.popAllBackStack) {
                            popUpTo(navController.graph.id) {
                                inclusive = true
                            }
                        } else {
                            command.popUpToRoute?.let { popRoute ->
                                popUpTo(popRoute) {
                                    inclusive = command.inclusive
                                }
                            }
                        }
                    }
                }
                NavigationCommand.NavigateBack -> {
                    navController.popBackStack()
                }
            }
        }
    }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    LaunchedEffect(
        navUiState.hasConfiguredAuth,
        navUiState.isSessionUnlocked,
        currentRoute
    ) {
        if (navUiState.hasConfiguredAuth &&
            !navUiState.isSessionUnlocked &&
            RepairAuditRoute.requiresUnlockedAuth(currentRoute)
        ) {
            pinVerificationViewModel.refreshBlockStatus()
            navController.navigate(
                RepairAuditRoute.Authentication.createRoute(AuthMode.UNLOCK)
            ) {
                launchSingleTop = true
                popUpTo(navController.graph.id) {
                    inclusive = true
                }
            }
        }
    }

    val showBottomBar = RepairAuditRoute.shouldShowBottomBar(currentRoute)
    val subScreenTitle = resolveSubScreenTitle(currentRoute)

    CompositionLocalProvider(
        LocalExternalSystemFlowNotifier provides onExternalSystemFlowLaunched
    ) {
        Scaffold(
            modifier = modifier,
            topBar = {
                if (subScreenTitle != null) {
                    TopAppBar(
                        title = { Text(com.alpha.repairaudit.ui.components.consumerCopy(subScreenTitle)) },
                        navigationIcon = {
                            IconButton(onClick = { navController.popBackStack() }) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Back"
                                )
                            }
                        }
                    )
                }
            },
            bottomBar = {
                if (showBottomBar) {
                    RepairAuditBottomBar(
                        currentRoute = currentRoute,
                        onSelectDestination = { destination ->
                            navController.navigateToTopLevel(destination.navigationRoute)
                        }
                    )
                }
            }
        ) { innerPadding ->
            RepairAuditNavHost(
                navController = navController,
                startDestination = navUiState.startDestinationRoute,
                navigationViewModel = navigationViewModel,
                welcomeViewModel = welcomeViewModel,
                onboardingViewModel = onboardingViewModel,
                usageAccessViewModel = usageAccessViewModel,
                folderPickerViewModel = folderPickerViewModel,
                mediaStorePickerViewModel = mediaStorePickerViewModel,
                permissionReadinessViewModel = permissionReadinessViewModel,
                preRepairChecklistViewModel = preRepairChecklistViewModel,
                pinCreationViewModel = pinCreationViewModel,
                pinVerificationViewModel = pinVerificationViewModel,
                credentialResetViewModel = credentialResetViewModel,
                standbyViewModel = standbyViewModel,
                fullSessionSetupViewModel = fullSessionSetupViewModel,
                repairSessionsViewModel = repairSessionsViewModel,
                sessionDetailViewModel = sessionDetailViewModel,
                baselineScanProgressViewModel = baselineScanProgressViewModel,
                fileChangesViewModel = fileChangesViewModel,
                dashboardViewModel = dashboardViewModel,
                activityTimelineViewModel = activityTimelineViewModel,
                monitoringHealthViewModel = monitoringHealthViewModel,
                evidenceDetailViewModel = evidenceDetailViewModel,
                reportsViewModel = reportsViewModel,
                modifier = Modifier.padding(innerPadding)
            )
        }
    }
}

/**
 * Defines all application routes and their composable screens.
 */
@Composable
fun RepairAuditNavHost(
    navController: NavHostController,
    startDestination: String,
    navigationViewModel: NavigationViewModel,
    welcomeViewModel: WelcomeViewModel,
    onboardingViewModel: OnboardingViewModel,
    usageAccessViewModel: UsageAccessViewModel,
    folderPickerViewModel: FolderPickerViewModel,
    mediaStorePickerViewModel: MediaStorePickerViewModel,
    permissionReadinessViewModel: PermissionReadinessViewModel,
    preRepairChecklistViewModel: PreRepairChecklistViewModel,
    pinCreationViewModel: PinCreationViewModel,
    pinVerificationViewModel: PinVerificationViewModel,
    credentialResetViewModel: CredentialResetViewModel,
    standbyViewModel: StandbyViewModel,
    fullSessionSetupViewModel: FullSessionSetupViewModel,
    repairSessionsViewModel: RepairSessionsViewModel,
    sessionDetailViewModel: SessionDetailViewModel,
    baselineScanProgressViewModel: BaselineScanProgressViewModel? = null,
    fileChangesViewModel: FileChangesViewModel? = null,
    dashboardViewModel: DashboardViewModel? = null,
    activityTimelineViewModel: ActivityTimelineViewModel? = null,
    monitoringHealthViewModel: MonitoringHealthViewModel? = null,
    evidenceDetailViewModel: EvidenceDetailViewModel? = null,
    reportsViewModel: ReportsViewModel? = null,
    modifier: Modifier = Modifier
) {
    NavHost(
        navController = navController,
        startDestination = startDestination,
        modifier = modifier
    ) {
        composable(route = RepairAuditRoute.Welcome.route) {
            WelcomeScreen(
                viewModel = welcomeViewModel,
                onNavigateToOnboarding = {
                    navController.navigate(RepairAuditRoute.Onboarding.route) {
                        launchSingleTop = true
                    }
                },
                onNavigateToAuthentication = {
                    navController.navigate(
                        RepairAuditRoute.Authentication.createRoute(AuthMode.UNLOCK)
                    ) {
                        launchSingleTop = true
                    }
                },
                onNavigateToDashboard = {
                    navController.navigate(RepairAuditRoute.Dashboard.route) {
                        popUpTo(RepairAuditRoute.Welcome.route) {
                            inclusive = true
                        }
                        launchSingleTop = true
                    }
                }
            )
        }

        composable(route = RepairAuditRoute.Onboarding.route) {
            OnboardingScreen(
                viewModel = onboardingViewModel,
                onOpenSafFolderPicker = {
                    navController.navigate(RepairAuditRoute.SafFolders.route)
                },
                onOpenMediaStoreAccess = {
                    navController.navigate(RepairAuditRoute.MediaStoreAccess.route)
                },
                onOpenUsageAccessGuidance = {
                    navController.navigate(RepairAuditRoute.UsageAccess.route)
                },
                onCompleteOnboarding = { configureAuthNow ->
                    navigationViewModel.onOnboardingCompleted(configureAuthNow = configureAuthNow)
                },
                onReturnToDashboard = {
                    val destination = if (navigationViewModel.uiState.value.hasConfiguredAuth &&
                        !navigationViewModel.uiState.value.isSessionUnlocked
                    ) {
                        RepairAuditRoute.Authentication.createRoute(AuthMode.UNLOCK)
                    } else {
                        RepairAuditRoute.Dashboard.route
                    }
                    navController.navigate(destination) {
                        popUpTo(RepairAuditRoute.Welcome.route) {
                            inclusive = true
                        }
                        launchSingleTop = true
                    }
                },
                onBackToWelcome = {
                    navController.popBackStack()
                }
            )
        }

        composable(
            route = RepairAuditRoute.Authentication.route,
            arguments = listOf(
                navArgument(RepairAuditRoute.Authentication.ARG_MODE) {
                    type = NavType.StringType
                    defaultValue = AuthMode.UNLOCK.name
                }
            )
        ) { entry ->
            val mode = AuthMode.fromRaw(
                entry.arguments?.getString(RepairAuditRoute.Authentication.ARG_MODE)
            )
            val navUiState by navigationViewModel.uiState.collectAsState()
            AuthenticationScreen(
                mode = mode,
                isSessionUnlocked = navUiState.isSessionUnlocked,
                pinCreationViewModel = pinCreationViewModel,
                pinVerificationViewModel = pinVerificationViewModel,
                onAuthSucceeded = { isInitialSetup ->
                    navigationViewModel.onAuthenticationSucceeded(isInitialSetup)
                },
                onSwitchToSetup = {
                    navController.navigate(
                        RepairAuditRoute.Authentication.createRoute(AuthMode.SETUP)
                    ) { launchSingleTop = true }
                },
                onBackClick = if (navController.previousBackStackEntry != null) {
                    { navController.popBackStack() }
                } else {
                    null
                }
            )
        }

        composable(route = RepairAuditRoute.Dashboard.route) {
            if (dashboardViewModel != null) {
                DashboardScreen(
                    viewModel = dashboardViewModel,
                    onOpenRepairSessions = {
                        navController.navigateToTopLevel(RepairAuditRoute.RepairSessions.route)
                    },
                    onOpenSessionDetail = { sessionId ->
                        navController.navigate(RepairAuditRoute.RepairSessionDetail.createRoute(sessionId))
                    },
                    onOpenFullSessionSetup = {
                        navController.navigate(RepairAuditRoute.FullSessionSetup.route) {
                            launchSingleTop = true
                        }
                    },
                    onOpenStandbyStatus = {
                        navController.navigate(RepairAuditRoute.StandbyStatus.route) {
                            launchSingleTop = true
                        }
                    },
                    onOpenStandbySettings = {
                        navController.navigate(RepairAuditRoute.StandbySettings.route) {
                            launchSingleTop = true
                        }
                    },
                    onOpenMonitoringHealth = if (monitoringHealthViewModel != null) {
                        { sessionId ->
                            navController.navigate(RepairAuditRoute.MonitoringHealth.createRoute(sessionId)) {
                                launchSingleTop = true
                            }
                        }
                    } else {
                        { navController.navigate(RepairAuditRoute.PermissionReadiness.route) }
                    },
                    onOpenTimeline = { sessionId ->
                        if (sessionId.isNullOrBlank()) {
                            navController.navigateToTopLevel(RepairAuditRoute.Timeline.createRoute())
                        } else {
                            navController.navigate(RepairAuditRoute.Timeline.createRoute(sessionId))
                        }
                    },
                    onOpenFileChanges = if (fileChangesViewModel != null) {
                        { sessionId ->
                            navController.navigate(RepairAuditRoute.FileChanges.createRoute(sessionId)) {
                                launchSingleTop = true
                            }
                        }
                    } else {
                        null
                    },
                    onOpenReports = { sessionId ->
                        if (sessionId.isNullOrBlank()) {
                            navController.navigateToTopLevel(RepairAuditRoute.Reports.createRoute())
                        } else {
                            navController.navigate(RepairAuditRoute.Reports.createRoute(sessionId))
                        }
                    },
                    onOpenSafFolders = {
                        navController.navigate(RepairAuditRoute.SafFolders.route)
                    },
                    onOpenMediaStoreAccess = {
                        navController.navigate(RepairAuditRoute.MediaStoreAccess.route)
                    },
                    onOpenUsageAccess = {
                        navController.navigate(RepairAuditRoute.UsageAccess.route)
                    },
                    onOpenPermissionReadiness = {
                        navController.navigate(RepairAuditRoute.PermissionReadiness.route)
                    },
                    onOpenPreRepairChecklist = {
                        navController.navigate(RepairAuditRoute.PreRepairChecklist.route)
                    },
                    onOpenCapabilities = {
                        navController.navigate(RepairAuditRoute.Capabilities.route)
                    },
                    onOpenEvidenceDetail = if (evidenceDetailViewModel != null) {
                        { sessionId, findingId, baselineScanId, comparisonScanId ->
                            navController.navigate(
                                RepairAuditRoute.EvidenceDetail.createRoute(
                                    sessionId = sessionId,
                                    findingId = findingId,
                                    baselineScanId = baselineScanId,
                                    comparisonScanId = comparisonScanId
                                )
                            ) {
                                launchSingleTop = true
                            }
                        }
                    } else {
                        null
                    }
                )
            } else {
                DashboardDestinationScreen(
                    onOpenRepairSessions = {
                        navController.navigateToTopLevel(RepairAuditRoute.RepairSessions.route)
                    },
                    onOpenFullSessionSetup = {
                        navController.navigate(RepairAuditRoute.FullSessionSetup.route) {
                            launchSingleTop = true
                        }
                    },
                    onOpenStandbyStatus = {
                        navController.navigate(RepairAuditRoute.StandbyStatus.route) {
                            launchSingleTop = true
                        }
                    },
                    onOpenStandbySettings = {
                        navController.navigate(RepairAuditRoute.StandbySettings.route) {
                            launchSingleTop = true
                        }
                    },
                    onOpenTimeline = {
                        navController.navigateToTopLevel(RepairAuditRoute.Timeline.createRoute())
                    },
                    onOpenReports = {
                        navController.navigateToTopLevel(RepairAuditRoute.Reports.createRoute())
                    },
                    onOpenSafFolders = {
                        navController.navigate(RepairAuditRoute.SafFolders.route)
                    },
                    onOpenMediaStoreAccess = {
                        navController.navigate(RepairAuditRoute.MediaStoreAccess.route)
                    },
                    onOpenUsageAccess = {
                        navController.navigate(RepairAuditRoute.UsageAccess.route)
                    },
                    onOpenPermissionReadiness = {
                        navController.navigate(RepairAuditRoute.PermissionReadiness.route)
                    },
                    onOpenPreRepairChecklist = {
                        navController.navigate(RepairAuditRoute.PreRepairChecklist.route)
                    },
                    onOpenCapabilities = {
                        navController.navigate(RepairAuditRoute.Capabilities.route)
                    }
                )
            }
        }

        composable(route = RepairAuditRoute.RepairSessions.route) {
            RepairSessionsScreen(
                viewModel = repairSessionsViewModel,
                onOpenFullSessionSetup = {
                    navController.navigate(RepairAuditRoute.FullSessionSetup.route) {
                        launchSingleTop = true
                    }
                },
                onOpenPreRepairChecklist = {
                    navController.navigate(RepairAuditRoute.PreRepairChecklist.route)
                },
                onOpenSessionDetail = { sessionId ->
                    navController.navigate(RepairAuditRoute.RepairSessionDetail.createRoute(sessionId))
                },
                onOpenTimeline = { sessionId ->
                    navController.navigate(RepairAuditRoute.Timeline.createRoute(sessionId))
                },
                onOpenReports = { sessionId ->
                    navController.navigate(RepairAuditRoute.Reports.createRoute(sessionId))
                }
            )
        }

        composable(
            route = RepairAuditRoute.RepairSessionDetail.route,
            arguments = listOf(
                navArgument(RepairAuditRoute.RepairSessionDetail.ARG_SESSION_ID) {
                    type = NavType.StringType
                }
            )
        ) { entry ->
            val sessionId = entry.arguments
                ?.getString(RepairAuditRoute.RepairSessionDetail.ARG_SESSION_ID)
                .orEmpty()
            SessionDetailScreen(
                sessionId = sessionId,
                viewModel = sessionDetailViewModel,
                onOpenTimeline = { id ->
                    navController.navigate(RepairAuditRoute.Timeline.createRoute(id))
                },
                onOpenReport = { id ->
                    navController.navigate(RepairAuditRoute.Reports.createRoute(id))
                },
                onOpenNewSessionSetup = {
                    navController.navigate(RepairAuditRoute.FullSessionSetup.route) {
                        launchSingleTop = true
                    }
                },
                onOpenScanProgress = if (baselineScanProgressViewModel != null) {
                    { id ->
                        navController.navigate(RepairAuditRoute.BaselineScanProgress.createRoute(id)) {
                            launchSingleTop = true
                        }
                    }
                } else {
                    null
                },
                onOpenFileChanges = if (fileChangesViewModel != null) {
                    { id ->
                        navController.navigate(RepairAuditRoute.FileChanges.createRoute(id)) {
                            launchSingleTop = true
                        }
                    }
                } else {
                    null
                },
                onOpenMonitoringHealth = if (monitoringHealthViewModel != null) {
                    { id ->
                        navController.navigate(RepairAuditRoute.MonitoringHealth.createRoute(id)) {
                            launchSingleTop = true
                        }
                    }
                } else {
                    null
                }
            )
        }

        composable(
            route = RepairAuditRoute.BaselineScanProgress.route,
            arguments = listOf(
                navArgument(RepairAuditRoute.BaselineScanProgress.ARG_SESSION_ID) {
                    type = NavType.StringType
                }
            )
        ) { entry ->
            val sessionId = entry.arguments
                ?.getString(RepairAuditRoute.BaselineScanProgress.ARG_SESSION_ID)
                .orEmpty()
            if (baselineScanProgressViewModel != null) {
                BaselineScanProgressScreen(
                    sessionId = sessionId,
                    viewModel = baselineScanProgressViewModel,
                    onBackToSessionDetail = { _ ->
                        navController.popBackStack()
                    }
                )
            }
        }

        composable(
            route = RepairAuditRoute.FileChanges.route,
            arguments = listOf(
                navArgument(RepairAuditRoute.FileChanges.ARG_SESSION_ID) {
                    type = NavType.StringType
                }
            )
        ) { entry ->
            val sessionId = entry.arguments
                ?.getString(RepairAuditRoute.FileChanges.ARG_SESSION_ID)
                .orEmpty()
            if (fileChangesViewModel != null) {
                FileChangesScreen(
                    sessionId = sessionId,
                    viewModel = fileChangesViewModel,
                    onBackToSessionDetail = { _ ->
                        navController.popBackStack()
                    },
                    onOpenFindingDetail = if (evidenceDetailViewModel != null) {
                        { findingId, baselineScanId, comparisonScanId ->
                            navController.navigate(
                                RepairAuditRoute.EvidenceDetail.createRoute(
                                    sessionId = sessionId,
                                    findingId = findingId,
                                    baselineScanId = baselineScanId,
                                    comparisonScanId = comparisonScanId
                                )
                            ) {
                                launchSingleTop = true
                            }
                        }
                    } else {
                        null
                    }
                )
            }
        }

        composable(
            route = RepairAuditRoute.EvidenceDetail.route,
            arguments = listOf(
                navArgument(RepairAuditRoute.EvidenceDetail.ARG_SESSION_ID) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument(RepairAuditRoute.EvidenceDetail.ARG_FINDING_ID) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument(RepairAuditRoute.EvidenceDetail.ARG_EVIDENCE_ID) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument(RepairAuditRoute.EvidenceDetail.ARG_BASELINE_SCAN_ID) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument(RepairAuditRoute.EvidenceDetail.ARG_COMPARISON_SCAN_ID) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                }
            )
        ) { entry ->
            val sessionId = entry.arguments?.getString(RepairAuditRoute.EvidenceDetail.ARG_SESSION_ID)
            val findingId = entry.arguments?.getString(RepairAuditRoute.EvidenceDetail.ARG_FINDING_ID)
            val evidenceId = entry.arguments?.getString(RepairAuditRoute.EvidenceDetail.ARG_EVIDENCE_ID)
            val baselineScanId = entry.arguments?.getString(RepairAuditRoute.EvidenceDetail.ARG_BASELINE_SCAN_ID)
            val comparisonScanId = entry.arguments?.getString(RepairAuditRoute.EvidenceDetail.ARG_COMPARISON_SCAN_ID)
            if (evidenceDetailViewModel != null) {
                EvidenceDetailScreen(
                    sessionId = sessionId,
                    findingId = findingId,
                    evidenceId = evidenceId,
                    baselineScanId = baselineScanId,
                    comparisonScanId = comparisonScanId,
                    viewModel = evidenceDetailViewModel,
                    onBack = { navController.popBackStack() }
                )
            }
        }

        composable(
            route = RepairAuditRoute.Timeline.route,
            arguments = listOf(
                navArgument(RepairAuditRoute.Timeline.ARG_SESSION_ID) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                }
            )
        ) { entry ->
            val sessionId = entry.arguments?.getString(RepairAuditRoute.Timeline.ARG_SESSION_ID)
            if (activityTimelineViewModel != null) {
                ActivityTimelineScreen(
                    sessionId = sessionId,
                    viewModel = activityTimelineViewModel
                )
            } else {
                TimelineDestinationScreen(sessionId = sessionId)
            }
        }

        composable(
            route = RepairAuditRoute.MonitoringHealth.route,
            arguments = listOf(
                navArgument(RepairAuditRoute.MonitoringHealth.ARG_SESSION_ID) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                }
            )
        ) { entry ->
            val sessionId = entry.arguments?.getString(RepairAuditRoute.MonitoringHealth.ARG_SESSION_ID)
            if (monitoringHealthViewModel != null) {
                MonitoringHealthScreen(
                    sessionId = sessionId,
                    viewModel = monitoringHealthViewModel,
                    onOpenPermissionReadiness = {
                        navController.navigate(RepairAuditRoute.PermissionReadiness.route)
                    },
                    onOpenUsageAccess = {
                        navController.navigate(RepairAuditRoute.UsageAccess.route)
                    },
                    onOpenSafFolders = {
                        navController.navigate(RepairAuditRoute.SafFolders.route)
                    },
                    onOpenMediaStoreAccess = {
                        navController.navigate(RepairAuditRoute.MediaStoreAccess.route)
                    }
                )
            }
        }

        composable(
            route = RepairAuditRoute.Reports.route,
            arguments = listOf(
                navArgument(RepairAuditRoute.Reports.ARG_SESSION_ID) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                }
            )
        ) { entry ->
            val sessionId = entry.arguments?.getString(RepairAuditRoute.Reports.ARG_SESSION_ID)
            if (reportsViewModel != null) {
                ReportsScreen(
                    sessionId = sessionId,
                    viewModel = reportsViewModel,
                    onOpenEvidenceDetail = if (evidenceDetailViewModel != null) {
                        { sid, findingId, baselineScanId, comparisonScanId ->
                            navController.navigate(
                                RepairAuditRoute.EvidenceDetail.createRoute(
                                    sessionId = sid,
                                    findingId = findingId,
                                    baselineScanId = baselineScanId,
                                    comparisonScanId = comparisonScanId
                                )
                            ) {
                                launchSingleTop = true
                            }
                        }
                    } else {
                        null
                    },
                    onOpenTimeline = { sid ->
                        navController.navigate(RepairAuditRoute.Timeline.createRoute(sid))
                    },
                    onOpenFileChanges = if (fileChangesViewModel != null) {
                        { sid ->
                            navController.navigate(RepairAuditRoute.FileChanges.createRoute(sid)) {
                                launchSingleTop = true
                            }
                        }
                    } else {
                        null
                    },
                    onOpenMonitoringHealth = if (monitoringHealthViewModel != null) {
                        { sid ->
                            navController.navigate(RepairAuditRoute.MonitoringHealth.createRoute(sid)) {
                                launchSingleTop = true
                            }
                        }
                    } else {
                        null
                    }
                )
            } else {
                ReportsDestinationScreen(sessionId = sessionId)
            }
        }

        composable(route = RepairAuditRoute.Settings.route) {
            val navUiState by navigationViewModel.uiState.collectAsState()
            SettingsDestinationScreen(
                hasConfiguredAuth = navUiState.hasConfiguredAuth,
                backgroundLockTimeoutMillis = navUiState.backgroundLockTimeoutMillis,
                onSelectBackgroundLockTimeout = navigationViewModel::onBackgroundLockTimeoutSelected,
                onOpenPinSetup = {
                    navController.navigate(
                        RepairAuditRoute.Authentication.createRoute(AuthMode.SETUP)
                    ) {
                        launchSingleTop = true
                    }
                },
                onOpenCredentialReset = {
                    credentialResetViewModel.refreshStatus()
                    navController.navigate(RepairAuditRoute.CredentialReset.route) {
                        launchSingleTop = true
                    }
                },
                onOpenStandbySettings = {
                    navController.navigate(RepairAuditRoute.StandbySettings.route) {
                        launchSingleTop = true
                    }
                },
                onOpenStandbyStatus = {
                    navController.navigate(RepairAuditRoute.StandbyStatus.route) {
                        launchSingleTop = true
                    }
                },
                onOpenSafFolders = {
                    navController.navigate(RepairAuditRoute.SafFolders.route)
                },
                onOpenMediaStoreAccess = {
                    navController.navigate(RepairAuditRoute.MediaStoreAccess.route)
                },
                onOpenUsageAccess = {
                    navController.navigate(RepairAuditRoute.UsageAccess.route)
                },
                onOpenPermissionReadiness = {
                    navController.navigate(RepairAuditRoute.PermissionReadiness.route)
                },
                onOpenCapabilities = {
                    navController.navigate(RepairAuditRoute.Capabilities.route)
                },
                onReplayWelcome = {
                    navigationViewModel.onReplayWelcomeRequested()
                },
                onLockApp = {
                    navigationViewModel.onLockRequested()
                },
                onOpenMonitoringHealth = if (monitoringHealthViewModel != null) {
                    {
                        navController.navigate(RepairAuditRoute.MonitoringHealth.createRoute()) {
                            launchSingleTop = true
                        }
                    }
                } else {
                    null
                }
            )
        }

        composable(route = RepairAuditRoute.StandbySettings.route) {
            StandbySettingsScreen(
                viewModel = standbyViewModel,
                onOpenStandbyStatus = {
                    navController.navigate(RepairAuditRoute.StandbyStatus.route) {
                        launchSingleTop = true
                    }
                }
            )
        }

        composable(route = RepairAuditRoute.StandbyStatus.route) {
            StandbyStatusScreen(
                viewModel = standbyViewModel,
                onOpenStandbySettings = {
                    navController.navigate(RepairAuditRoute.StandbySettings.route) {
                        launchSingleTop = true
                    }
                }
            )
        }

        composable(route = RepairAuditRoute.FullSessionSetup.route) {
            FullSessionSetupScreen(
                viewModel = fullSessionSetupViewModel,
                onOpenSessionDetail = { sessionId ->
                    navController.navigate(
                        RepairAuditRoute.RepairSessionDetail.createRoute(sessionId)
                    ) {
                        launchSingleTop = true
                    }
                },
                onOpenSafFolders = {
                    navController.navigate(RepairAuditRoute.SafFolders.route)
                },
                onOpenMediaStoreScope = {
                    navController.navigate(RepairAuditRoute.MediaStoreAccess.route)
                },
                onOpenUsageAccess = {
                    navController.navigate(RepairAuditRoute.UsageAccess.route)
                },
                onOpenPermissionReadiness = {
                    navController.navigate(RepairAuditRoute.PermissionReadiness.route)
                },
                onOpenPreRepairChecklist = {
                    navController.navigate(RepairAuditRoute.PreRepairChecklist.route)
                }
            )
        }

        composable(route = RepairAuditRoute.CredentialReset.route) {
            CredentialResetScreen(
                viewModel = credentialResetViewModel,
                onOpenCreatePin = {
                    navController.navigate(
                        RepairAuditRoute.Authentication.createRoute(AuthMode.SETUP)
                    ) {
                        popUpTo(RepairAuditRoute.CredentialReset.route) {
                            inclusive = true
                        }
                        launchSingleTop = true
                    }
                },
                onDone = {
                    navController.popBackStack()
                }
            )
        }

        composable(route = RepairAuditRoute.Capabilities.route) {
            CapabilityExplanationScreen()
        }

        composable(route = RepairAuditRoute.UsageAccess.route) {
            UsageAccessGuidanceScreen(viewModel = usageAccessViewModel)
        }

        composable(route = RepairAuditRoute.SafFolders.route) {
            SafFolderPickerScreen(viewModel = folderPickerViewModel)
        }

        composable(route = RepairAuditRoute.MediaStoreAccess.route) {
            MediaStorePickerScreen(viewModel = mediaStorePickerViewModel)
        }

        composable(route = RepairAuditRoute.PermissionReadiness.route) {
            PermissionReadinessScreen(
                viewModel = permissionReadinessViewModel,
                onOpenUsageAccess = {
                    navController.navigate(RepairAuditRoute.UsageAccess.route)
                },
                onOpenMediaStoreScope = {
                    navController.navigate(RepairAuditRoute.MediaStoreAccess.route)
                },
                onOpenSafFolders = {
                    navController.navigate(RepairAuditRoute.SafFolders.route)
                },
                onOpenPreRepairChecklist = {
                    navController.navigate(RepairAuditRoute.PreRepairChecklist.route) {
                        launchSingleTop = true
                    }
                }
            )
        }

        composable(route = RepairAuditRoute.PreRepairChecklist.route) {
            PreRepairChecklistScreen(
                viewModel = preRepairChecklistViewModel,
                onOpenPermissionReadiness = {
                    navController.navigate(RepairAuditRoute.PermissionReadiness.route) {
                        launchSingleTop = true
                    }
                },
                onOpenSafFolders = {
                    navController.navigate(RepairAuditRoute.SafFolders.route)
                },
                onOpenMediaStoreScope = {
                    navController.navigate(RepairAuditRoute.MediaStoreAccess.route)
                },
                onProceedToRepairSessions = {
                    navController.navigateToTopLevel(RepairAuditRoute.RepairSessions.route)
                }
            )
        }
    }
}

@Composable
private fun RepairAuditBottomBar(
    currentRoute: String?,
    onSelectDestination: (TopLevelDestination) -> Unit
) {
    val baseCurrentRoute = currentRoute?.substringBefore('?')
    NavigationBar {
        TopLevelDestination.entries.forEach { destination ->
            NavigationBarItem(
                selected = baseCurrentRoute == destination.baseRoute,
                onClick = { onSelectDestination(destination) },
                icon = {
                    Icon(
                        imageVector = destination.icon(),
                        contentDescription = consumerDestinationLabel(destination)
                    )
                },
                label = { Text(consumerDestinationLabel(destination)) }
            )
        }
    }
}

private fun consumerDestinationLabel(destination: TopLevelDestination): String = when (destination) {
    TopLevelDestination.DASHBOARD -> "Home"
    TopLevelDestination.REPAIR_SESSIONS -> "Repairs"
    TopLevelDestination.TIMELINE -> "Activity"
    TopLevelDestination.REPORTS -> "Reports"
    TopLevelDestination.SETTINGS -> "Settings"
}

private fun TopLevelDestination.icon(): ImageVector = when (this) {
    TopLevelDestination.DASHBOARD -> Icons.Default.Dashboard
    TopLevelDestination.REPAIR_SESSIONS -> Icons.Default.Security
    TopLevelDestination.TIMELINE -> Icons.Default.History
    TopLevelDestination.REPORTS -> Icons.Default.Assessment
    TopLevelDestination.SETTINGS -> Icons.Default.Settings
}

private fun NavHostController.navigateToTopLevel(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) {
            saveState = true
        }
        launchSingleTop = true
        restoreState = true
    }
}

internal fun resolveSubScreenTitle(currentRoute: String?): String? =
    when (currentRoute?.substringBefore('?')) {
        RepairAuditRoute.ROUTE_SAF_FOLDERS -> "Folders to check"
        RepairAuditRoute.ROUTE_MEDIASTORE_ACCESS -> "Photos, videos and audio"
        RepairAuditRoute.ROUTE_USAGE_ACCESS -> "App activity"
        RepairAuditRoute.ROUTE_PERMISSION_READINESS -> "Review access"
        RepairAuditRoute.ROUTE_PRE_REPAIR_CHECKLIST -> "Before handing over"
        RepairAuditRoute.ROUTE_CAPABILITIES -> "What the app can check"
        RepairAuditRoute.ROUTE_CREDENTIAL_RESET -> "Owner PIN Reset"
        RepairAuditRoute.ROUTE_STANDBY_SETTINGS -> "Background check settings"
        RepairAuditRoute.ROUTE_STANDBY_STATUS -> "Background check status"
        RepairAuditRoute.ROUTE_FULL_SESSION_SETUP -> "Start a repair check"
        RepairAuditRoute.ROUTE_REPAIR_SESSION_DETAIL_PATTERN -> "Repair check"
        RepairAuditRoute.ROUTE_BASELINE_SCAN_PROGRESS_PATTERN -> "Checking your files"
        RepairAuditRoute.ROUTE_FILE_CHANGES_PATTERN -> "File changes"
        RepairAuditRoute.ROUTE_MONITORING_HEALTH -> "Check status"
        RepairAuditRoute.ROUTE_EVIDENCE_DETAIL_PATTERN -> "Change details"
        else -> null
    }
