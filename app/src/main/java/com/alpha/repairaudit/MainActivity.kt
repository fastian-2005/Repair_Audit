package com.alpha.repairaudit

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.alpha.repairaudit.di.AppContainer
import com.alpha.repairaudit.monitoring.files.ui.FolderPickerViewModel
import com.alpha.repairaudit.monitoring.files.ui.MediaStorePickerViewModel
import com.alpha.repairaudit.ui.auth.CredentialResetViewModel
import com.alpha.repairaudit.ui.auth.PinCreationViewModel
import com.alpha.repairaudit.ui.auth.PinVerificationViewModel
import com.alpha.repairaudit.ui.checklist.PreRepairChecklistViewModel
import com.alpha.repairaudit.ui.dashboard.DashboardViewModel
import com.alpha.repairaudit.ui.evidence.EvidenceDetailViewModel
import com.alpha.repairaudit.ui.health.MonitoringHealthViewModel
import com.alpha.repairaudit.ui.navigation.NavigationViewModel
import com.alpha.repairaudit.ui.navigation.RepairAuditApp
import com.alpha.repairaudit.ui.onboarding.OnboardingViewModel
import com.alpha.repairaudit.ui.permissions.PermissionReadinessViewModel
import com.alpha.repairaudit.ui.permissions.UsageAccessViewModel
import com.alpha.repairaudit.ui.reports.ReportsViewModel
import com.alpha.repairaudit.ui.sessions.BaselineScanProgressViewModel
import com.alpha.repairaudit.ui.sessions.FileChangesViewModel
import com.alpha.repairaudit.ui.sessions.FullSessionSetupViewModel
import com.alpha.repairaudit.ui.sessions.RepairSessionsViewModel
import com.alpha.repairaudit.ui.sessions.SessionDetailViewModel
import com.alpha.repairaudit.ui.standby.StandbyViewModel
import com.alpha.repairaudit.ui.theme.RepairAuditTheme
import com.alpha.repairaudit.ui.timeline.ActivityTimelineViewModel
import com.alpha.repairaudit.ui.welcome.WelcomeViewModel
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private var screenOffReceiver: BroadcastReceiver? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Issue 5 fix: retrieve application-scoped AppContainer singletons
        // so Activity recreation/configuration change does not create duplicate
        // stores, auth managers, or monitoring controllers.
        val container = (application as? RepairAuditApplication)?.container
            ?: AppContainer(applicationContext)

        val fileInventoryRepository = container.productionDataLayer.fileInventory
        val sessionRepository = container.productionDataLayer.sessions
        val operatingModeRepository = container.productionDataLayer.operatingMode
        val appActivityRepository = container.productionDataLayer.appActivity
        val usbObservationRepository = container.productionDataLayer.usbObservations
        val evidenceRepository = container.productionDataLayer.evidence
        val reportDataProvider = container.productionDataLayer.reports
        val monitoringController = container.monitoringController
        val setupStateStore = container.setupStateStore
        val pinAuthManager = container.pinAuthManager
        val authLifecycleManager = container.authLifecycleManager
        val periodicScanCoordinator = container.periodicScanCoordinator
        val finalScanCoordinator = container.finalScanCoordinator
        val sessionCompletionCoordinator = container.sessionCompletionCoordinator
        val scanProgressTracker = container.scanProgressTracker
        val monitoringWorkScheduler = container.monitoringWorkScheduler

        val navigationViewModel = ViewModelProvider(
            this,
            NavigationViewModel.Factory(setupStateStore)
        )[NavigationViewModel::class.java]

        val welcomeViewModel = ViewModelProvider(
            this,
            WelcomeViewModel.Factory(setupStateStore)
        )[WelcomeViewModel::class.java]

        val onboardingViewModel = ViewModelProvider(
            this,
            OnboardingViewModel.Factory(setupStateStore)
        )[OnboardingViewModel::class.java]

        val usageAccessViewModel = ViewModelProvider(
            this,
            UsageAccessViewModel.Factory(this)
        )[UsageAccessViewModel::class.java]

        val folderPickerViewModel = ViewModelProvider(
            this,
            FolderPickerViewModel.Factory(this, fileInventoryRepository)
        )[FolderPickerViewModel::class.java]

        val mediaStorePickerViewModel = ViewModelProvider(
            this,
            MediaStorePickerViewModel.Factory(this, fileInventoryRepository)
        )[MediaStorePickerViewModel::class.java]

        val permissionReadinessViewModel = ViewModelProvider(
            this,
            PermissionReadinessViewModel.Factory(this, fileInventoryRepository)
        )[PermissionReadinessViewModel::class.java]

        val preRepairChecklistViewModel = ViewModelProvider(
            this,
            PreRepairChecklistViewModel.Factory(
                context = this,
                inventoryRepository = fileInventoryRepository,
                operatingModeRepository = operatingModeRepository,
                sessionRepository = sessionRepository
            )
        )[PreRepairChecklistViewModel::class.java]

        val pinCreationViewModel = ViewModelProvider(
            this,
            PinCreationViewModel.Factory(pinAuthManager)
        )[PinCreationViewModel::class.java]

        val pinVerificationViewModel = ViewModelProvider(
            this,
            PinVerificationViewModel.Factory(pinAuthManager)
        )[PinVerificationViewModel::class.java]

        val credentialResetViewModel = ViewModelProvider(
            this,
            CredentialResetViewModel.Factory(pinAuthManager, setupStateStore)
        )[CredentialResetViewModel::class.java]

        val standbyViewModel = ViewModelProvider(
            this,
            StandbyViewModel.Factory(
                monitoringController = monitoringController,
                operatingModeRepository = operatingModeRepository,
                setupStateStore = setupStateStore,
                scheduleStatusProvider = monitoringWorkScheduler
            )
        )[StandbyViewModel::class.java]

        val fullSessionSetupViewModel = ViewModelProvider(
            this,
            FullSessionSetupViewModel.Factory(
                context = this,
                monitoringController = monitoringController,
                operatingModeRepository = operatingModeRepository,
                sessionRepository = sessionRepository,
                inventoryRepository = fileInventoryRepository,
                appActivityRepository = appActivityRepository
            )
        )[FullSessionSetupViewModel::class.java]

        val repairSessionsViewModel = ViewModelProvider(
            this,
            RepairSessionsViewModel.Factory(
                monitoringController = monitoringController,
                sessionRepository = sessionRepository,
                fileInventoryRepository = fileInventoryRepository,
                sessionCompletionCoordinator = sessionCompletionCoordinator
            )
        )[RepairSessionsViewModel::class.java]

        val sessionDetailViewModel = ViewModelProvider(
            this,
            SessionDetailViewModel.Factory(
                monitoringController = monitoringController,
                sessionRepository = sessionRepository,
                fileInventoryRepository = fileInventoryRepository,
                reportDataProvider = reportDataProvider,
                sessionCompletionCoordinator = sessionCompletionCoordinator,
                scheduleStatusProvider = monitoringWorkScheduler
            )
        )[SessionDetailViewModel::class.java]

        val baselineScanProgressViewModel = ViewModelProvider(
            this,
            BaselineScanProgressViewModel.Factory(
                monitoringController = monitoringController,
                sessionRepository = sessionRepository,
                fileInventoryRepository = fileInventoryRepository,
                evidenceRepository = evidenceRepository,
                scanProgressTracker = scanProgressTracker
            )
        )[BaselineScanProgressViewModel::class.java]

        val fileChangesViewModel = ViewModelProvider(
            this,
            FileChangesViewModel.Factory(
                sessionRepository = sessionRepository,
                fileInventoryRepository = fileInventoryRepository,
                periodicScanOperation = periodicScanCoordinator,
                finalScanOperation = finalScanCoordinator
            )
        )[FileChangesViewModel::class.java]

        val dashboardViewModel = ViewModelProvider(
            this,
            DashboardViewModel.Factory(
                context = this,
                operatingModeRepository = operatingModeRepository,
                sessionRepository = sessionRepository,
                monitoringController = monitoringController,
                appActivityRepository = appActivityRepository,
                fileInventoryRepository = fileInventoryRepository,
                usbObservationRepository = usbObservationRepository,
                scheduleStatusProvider = monitoringWorkScheduler
            )
        )[DashboardViewModel::class.java]

        val activityTimelineViewModel = ViewModelProvider(
            this,
            ActivityTimelineViewModel.Factory(
                appActivityRepository = appActivityRepository,
                sessionRepository = sessionRepository,
                operatingModeRepository = operatingModeRepository,
                usbObservationRepository = usbObservationRepository,
                monitoringController = monitoringController,
                packageChangeRepository = container.packageChanges
            )
        )[ActivityTimelineViewModel::class.java]

        val monitoringHealthViewModel = ViewModelProvider(
            this,
            MonitoringHealthViewModel.Factory(
                context = this,
                operatingModeRepository = operatingModeRepository,
                sessionRepository = sessionRepository,
                monitoringController = monitoringController,
                inventoryRepository = fileInventoryRepository
            )
        )[MonitoringHealthViewModel::class.java]

        val evidenceDetailViewModel = ViewModelProvider(
            this,
            EvidenceDetailViewModel.Factory(
                sessionRepository = sessionRepository,
                fileInventoryRepository = fileInventoryRepository,
                evidenceRepository = evidenceRepository,
                appActivityRepository = appActivityRepository,
                usbObservationRepository = usbObservationRepository
            )
        )[EvidenceDetailViewModel::class.java]

        val reportsViewModel = ViewModelProvider(
            this,
            ReportsViewModel.Factory(
                context = this,
                reportDataProvider = reportDataProvider,
                sessionRepository = sessionRepository,
                fileInventoryRepository = fileInventoryRepository
            )
        )[ReportsViewModel::class.java]

        lifecycleScope.launch {
            val reason = authLifecycleManager.reconcileOnAppStart()
            if (reason != null) {
                pinVerificationViewModel.refreshBlockStatus()
            }
        }

        lifecycle.addObserver(
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_START -> {
                        lifecycleScope.launch {
                            if (authLifecycleManager.onAppForegrounded()) {
                                pinVerificationViewModel.refreshBlockStatus()
                                navigationViewModel.onSessionLockedByLifecycle()
                            }
                        }
                    }
                    Lifecycle.Event.ON_STOP -> {
                        val isConfigChange = isChangingConfigurations
                        lifecycleScope.launch {
                            authLifecycleManager.onAppBackgrounded(
                                isConfigurationChange = isConfigChange
                            )
                        }
                    }
                    else -> Unit
                }
            }
        )

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                    lifecycleScope.launch {
                        if (authLifecycleManager.onScreenTurnedOff()) {
                            pinVerificationViewModel.refreshBlockStatus()
                            navigationViewModel.onSessionLockedByLifecycle()
                        }
                    }
                }
            }
        }
        screenOffReceiver = receiver
        ContextCompat.registerReceiver(
            this,
            receiver,
            IntentFilter(Intent.ACTION_SCREEN_OFF),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        setContent {
            RepairAuditTheme {
                RepairAuditApp(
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
                    onExternalSystemFlowLaunched = {
                        authLifecycleManager.onExternalSystemFlowLaunched()
                    }
                )
            }
        }
    }

    override fun onDestroy() {
        screenOffReceiver?.let { unregisterReceiver(it) }
        screenOffReceiver = null
        super.onDestroy()
    }
}
