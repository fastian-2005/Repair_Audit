package com.alpha.repairaudit

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.content.ContextCompat
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.alpha.repairaudit.data.local.ProductionDataLayer
import com.alpha.repairaudit.data.local.repository.RoomFileInventoryRepository
import com.alpha.repairaudit.di.AppContainer
import com.alpha.repairaudit.monitoring.files.FileMetadataCollector
import com.alpha.repairaudit.monitoring.files.FinalScanCoordinator
import com.alpha.repairaudit.monitoring.files.LocalFileScanExecutor
import com.alpha.repairaudit.monitoring.files.PeriodicScanCoordinator
import com.alpha.repairaudit.monitoring.files.SafFolderManager
import com.alpha.repairaudit.monitoring.files.ScanProgressTracker
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreAccessManager
import com.alpha.repairaudit.monitoring.files.ui.FolderPickerViewModel
import com.alpha.repairaudit.monitoring.files.ui.MediaStorePickerViewModel
import com.alpha.repairaudit.reporting.AuditReportAssembler
import com.alpha.repairaudit.reporting.SessionCompletionCoordinator
import com.alpha.repairaudit.security.pin.AuthLifecycleManager
import com.alpha.repairaudit.security.pin.DataStorePinCredentialStore
import com.alpha.repairaudit.security.pin.PinAuthManager
import com.alpha.repairaudit.ui.auth.CredentialResetViewModel
import com.alpha.repairaudit.ui.auth.PinCreationViewModel
import com.alpha.repairaudit.ui.auth.PinVerificationViewModel
import com.alpha.repairaudit.ui.checklist.PreRepairChecklistViewModel
import com.alpha.repairaudit.ui.dashboard.DashboardViewModel
import com.alpha.repairaudit.ui.evidence.EvidenceDetailViewModel
import com.alpha.repairaudit.ui.health.MonitoringHealthViewModel
import com.alpha.repairaudit.ui.navigation.DataStoreSetupStateStore
import com.alpha.repairaudit.ui.navigation.NavigationViewModel
import com.alpha.repairaudit.ui.navigation.RepairAuditApp
import com.alpha.repairaudit.ui.onboarding.OnboardingViewModel
import com.alpha.repairaudit.ui.permissions.PermissionReadinessViewModel
import com.alpha.repairaudit.ui.permissions.PermissionStatusChecker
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
import java.util.UUID

private val Context.operatingModeDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "operating_mode"
)

class MainActivity : ComponentActivity() {

    private var screenOffReceiver: BroadcastReceiver? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val container = (application as? RepairAuditApplication)?.container
            ?: AppContainer(applicationContext)
        val initialInventoryRepo = RoomFileInventoryRepository(container.database)
        val safFolderManager = SafFolderManager.create(applicationContext, initialInventoryRepo)
        val mediaStoreAccessManager = MediaStoreAccessManager.create(applicationContext)
        val permissionStatusChecker = PermissionStatusChecker.create(
            applicationContext,
            initialInventoryRepo
        )
        val scanProgressTracker = ScanProgressTracker()
        val metadataCollector = FileMetadataCollector.create(applicationContext)
        val fileScanExecutor = LocalFileScanExecutor(
            safFolderManager = safFolderManager,
            mediaStoreAccessManager = mediaStoreAccessManager,
            inventoryRepository = initialInventoryRepo,
            metadataCollector = metadataCollector,
            progressTracker = scanProgressTracker
        )
        val productionDataLayer = ProductionDataLayer(
            database = container.database,
            operatingModeDataStore = applicationContext.operatingModeDataStore,
            fileScanExecutor = fileScanExecutor,
            capabilityProbe = permissionStatusChecker,
            clock = { System.currentTimeMillis() },
            idFactory = { UUID.randomUUID().toString() }
        )
        val fileInventoryRepository = productionDataLayer.fileInventory
        val sessionRepository = productionDataLayer.sessions
        val operatingModeRepository = productionDataLayer.operatingMode
        val appActivityRepository = productionDataLayer.appActivity
        val usbObservationRepository = productionDataLayer.usbObservations
        val evidenceRepository = productionDataLayer.evidence
        val reportDataProvider = productionDataLayer.reports
        val monitoringController = productionDataLayer.monitoring
        val setupStateStore = DataStoreSetupStateStore(applicationContext)

        val pinCredentialStore = DataStorePinCredentialStore(applicationContext)
        val pinAuthManager = PinAuthManager(pinCredentialStore)
        val authLifecycleManager = AuthLifecycleManager(
            setupStateStore = setupStateStore,
            pinAuthManager = pinAuthManager
        )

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
                setupStateStore = setupStateStore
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

        val periodicScanCoordinator = PeriodicScanCoordinator(
            operatingModeRepository = operatingModeRepository,
            sessionRepository = sessionRepository,
            inventoryRepository = fileInventoryRepository,
            scanExecutor = fileScanExecutor,
            evidenceRepository = evidenceRepository
        )

        val finalScanCoordinator = FinalScanCoordinator(
            operatingModeRepository = operatingModeRepository,
            sessionRepository = sessionRepository,
            inventoryRepository = fileInventoryRepository,
            scanExecutor = fileScanExecutor,
            evidenceRepository = evidenceRepository
        )

        val sessionCompletionCoordinator = SessionCompletionCoordinator(
            monitoringController = monitoringController,
            operatingModeRepository = operatingModeRepository,
            sessionRepository = sessionRepository,
            fileInventoryRepository = fileInventoryRepository,
            reportDataProvider = reportDataProvider,
            finalScanOperation = finalScanCoordinator,
            reportAssembler = AuditReportAssembler(fileInventoryRepository = fileInventoryRepository)
        )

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
                sessionCompletionCoordinator = sessionCompletionCoordinator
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
                usbObservationRepository = usbObservationRepository
            )
        )[DashboardViewModel::class.java]

        val activityTimelineViewModel = ViewModelProvider(
            this,
            ActivityTimelineViewModel.Factory(
                appActivityRepository = appActivityRepository,
                sessionRepository = sessionRepository,
                operatingModeRepository = operatingModeRepository,
                usbObservationRepository = usbObservationRepository,
                monitoringController = monitoringController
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
