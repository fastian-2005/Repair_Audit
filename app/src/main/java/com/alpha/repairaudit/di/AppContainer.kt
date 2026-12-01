package com.alpha.repairaudit.di

import android.content.Context
import android.os.SystemClock
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.alpha.repairaudit.monitoring.background.MonitoringServices
import com.alpha.repairaudit.monitoring.background.repairAuditDataStore
import com.alpha.repairaudit.platform.capability.AndroidPlatformStateReader
import com.alpha.repairaudit.platform.capability.PlatformCapabilityProbe
import androidx.room.Room
import com.alpha.repairaudit.data.local.AppDatabase
import com.alpha.repairaudit.data.local.ProductionDataLayer
import com.alpha.repairaudit.data.local.repository.RoomFileInventoryRepository
import com.alpha.repairaudit.monitoring.files.FileMetadataCollector
import com.alpha.repairaudit.monitoring.files.FinalScanCoordinator
import com.alpha.repairaudit.monitoring.files.LocalFileScanExecutor
import com.alpha.repairaudit.monitoring.files.PeriodicScanCoordinator
import com.alpha.repairaudit.monitoring.files.SafFolderManager
import com.alpha.repairaudit.monitoring.files.ScanProgressTracker
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreAccessManager
import com.alpha.repairaudit.monitoring.scheduling.AppRecoveryManager
import com.alpha.repairaudit.monitoring.scheduling.DataStoreRecoveryCheckpointStore
import com.alpha.repairaudit.monitoring.scheduling.RecoveryCheckpointStore
import com.alpha.repairaudit.monitoring.scheduling.WorkManagerMonitoringScheduler
import com.alpha.repairaudit.monitoring.scheduling.WorkScheduledMonitoringController
import com.alpha.repairaudit.reporting.AuditReportAssembler
import com.alpha.repairaudit.reporting.SessionCompletionCoordinator
import com.alpha.repairaudit.security.pin.AndroidKeystoreSecretProtector
import com.alpha.repairaudit.security.pin.AuthLifecycleManager
import com.alpha.repairaudit.security.pin.DataStorePinCredentialStore
import com.alpha.repairaudit.security.pin.DeviceBootCounter
import com.alpha.repairaudit.security.pin.PinAuthManager
import com.alpha.repairaudit.security.pin.PinCredentialStore
import com.alpha.repairaudit.ui.navigation.DataStoreSetupStateStore
import com.alpha.repairaudit.ui.navigation.SetupStateStore
import com.alpha.repairaudit.ui.permissions.PermissionStatusChecker
import java.util.UUID

/**
 * Application-scoped dependency container (singleton per process).
 *
 * Ensures [MainActivity] (across Activity recreation / configuration changes), background
 * [androidx.work.CoroutineWorker] instances, and [com.alpha.repairaudit.monitoring.scheduling.BootCompletedReceiver]
 * share the exact same authentication state stores, lifecycle manager, repositories, and
 * WorkManager-backed monitoring controller.
 *
 * WorkManager-dependent singletons ([monitoringWorkScheduler], [monitoringController],
 * [appRecoveryManager]) are **lazy** so that Robolectric tests that never touch scheduling
 * do not trigger `WorkManager.getInstance()` during [AppContainer] construction.
 */
class AppContainer(
    context: Context,
    val clock: () -> Long = { System.currentTimeMillis() },
    idFactory: () -> String = { UUID.randomUUID().toString() }
) {
    private val appContext: Context = context.applicationContext

    val database: AppDatabase = Room.databaseBuilder(
        appContext,
        AppDatabase::class.java,
        "repair_audit_db"
    ).addMigrations(com.alpha.repairaudit.data.local.PACKAGE_MIGRATION_1_2).build()

    val packageChanges = com.alpha.repairaudit.data.local.repository.RoomPackageChangeRepository(database)
    val packageMonitor = com.alpha.repairaudit.monitoring.packages.PackageMonitor(
        com.alpha.repairaudit.monitoring.packages.AndroidPackageInventorySource(appContext), packageChanges, clock)

    val sessionDao = database.sessions()

    private val initialInventoryRepo = RoomFileInventoryRepository(database)

    val safFolderManager: SafFolderManager = SafFolderManager.create(appContext, initialInventoryRepo)
    val mediaStoreAccessManager: MediaStoreAccessManager = MediaStoreAccessManager.create(appContext)
    val permissionStatusChecker: PermissionStatusChecker = PermissionStatusChecker.create(
        appContext,
        initialInventoryRepo
    )
    val scanProgressTracker: ScanProgressTracker = ScanProgressTracker()
    val metadataCollector: FileMetadataCollector = FileMetadataCollector.create(appContext)
    val fileScanExecutor: LocalFileScanExecutor = LocalFileScanExecutor(
        safFolderManager = safFolderManager,
        mediaStoreAccessManager = mediaStoreAccessManager,
        inventoryRepository = initialInventoryRepo,
        metadataCollector = metadataCollector,
        progressTracker = scanProgressTracker
    )

    val productionDataLayer: ProductionDataLayer = ProductionDataLayer(
        database = database,
        operatingModeDataStore = appContext.repairAuditDataStore,
        fileScanExecutor = fileScanExecutor,
        capabilityProbe = PlatformCapabilityProbe(AndroidPlatformStateReader(appContext)) { id ->
            initialInventoryRepo.getScanTargets().firstOrNull { it.id == id }
        },
        clock = clock,
        idFactory = idFactory,
        monitoringFactory = { MonitoringServices.get(appContext).defaultController }
    )

    val recoveryCheckpointStore: RecoveryCheckpointStore = DataStoreRecoveryCheckpointStore(appContext)

    // ── WorkManager-dependent singletons — lazy to avoid initialization in unit tests ──

    /**
     * Lazy: WorkManager must be initialized before this is first accessed.
     * In production this happens via WorkManager's default initializer.
     * In Robolectric tests that need WorkManager, call [androidx.work.testing.WorkManagerTestInitHelper]
     * before accessing this property.
     */
    val monitoringWorkScheduler: WorkManagerMonitoringScheduler by lazy {
        WorkManagerMonitoringScheduler(
            context = appContext,
            metadataStore = recoveryCheckpointStore,
            standbyInterval = { productionDataLayer.standbySettings.getIntervalMinutes() },
            hasCompleteBaseline = { session ->
                session.baselineScanId?.let { productionDataLayer.fileInventory.getScanRun(it)?.isCompleteSelectedScope } == true
            }
        )
    }

    /**
     * Lazy: depends on [monitoringWorkScheduler] which requires WorkManager.
     */
    val monitoringController: WorkScheduledMonitoringController by lazy {
        WorkScheduledMonitoringController(
            delegate = productionDataLayer.monitoring,
            modes = productionDataLayer.operatingMode,
            sessions = productionDataLayer.sessions,
            evidence = productionDataLayer.evidence,
            workScheduler = monitoringWorkScheduler,
            checkpointStore = recoveryCheckpointStore,
            bootCountProvider = { DeviceBootCounter.readBootCount(appContext) },
            clock = clock,
            onBaselineReady = { MonitoringServices.get(appContext).integrityService.issueBaselineReceipt(it) }
        )
    }


    /**
     * Lazy: depends on [monitoringController] which requires WorkManager.
     */
    val appRecoveryManager: AppRecoveryManager by lazy {
        AppRecoveryManager(
            monitoringController = monitoringController,
            checkpointStore = recoveryCheckpointStore,
            bootCountProvider = { DeviceBootCounter.readBootCount(appContext) }
        )
    }

    // Application-scoped authentication & setup state (shared across Activity recreation)
    val setupStateStore: SetupStateStore = DataStoreSetupStateStore(appContext)
    val secretProtector: AndroidKeystoreSecretProtector = AndroidKeystoreSecretProtector()
    val pinCredentialStore: PinCredentialStore = DataStorePinCredentialStore(
        context = appContext,
        secretProtector = secretProtector
    )
    val pinAuthManager: PinAuthManager = PinAuthManager(
        credentialStore = pinCredentialStore,
        clock = { SystemClock.elapsedRealtime() }
    )
    val authLifecycleManager: AuthLifecycleManager = AuthLifecycleManager(
        setupStateStore = setupStateStore,
        pinAuthManager = pinAuthManager
    )

    // File scan & completion coordinators
    val periodicScanCoordinator: PeriodicScanCoordinator = PeriodicScanCoordinator(
        operatingModeRepository = productionDataLayer.operatingMode,
        sessionRepository = productionDataLayer.sessions,
        inventoryRepository = productionDataLayer.fileInventory,
        scanExecutor = fileScanExecutor,
        evidenceRepository = productionDataLayer.evidence,
        clock = clock,
        idGenerator = idFactory
    )

    val finalScanCoordinator: FinalScanCoordinator = FinalScanCoordinator(
        operatingModeRepository = productionDataLayer.operatingMode,
        sessionRepository = productionDataLayer.sessions,
        inventoryRepository = productionDataLayer.fileInventory,
        scanExecutor = fileScanExecutor,
        evidenceRepository = productionDataLayer.evidence,
        clock = clock,
        idGenerator = idFactory
    )

    /**
     * Lazy: depends on [monitoringController] which requires WorkManager.
     */
    val sessionCompletionCoordinator: SessionCompletionCoordinator by lazy {
        SessionCompletionCoordinator(
            monitoringController = monitoringController,
            operatingModeRepository = productionDataLayer.operatingMode,
            sessionRepository = productionDataLayer.sessions,
            fileInventoryRepository = productionDataLayer.fileInventory,
            reportDataProvider = productionDataLayer.reports,
            finalScanOperation = finalScanCoordinator,
            reportAssembler = AuditReportAssembler(fileInventoryRepository = productionDataLayer.fileInventory),
            clock = clock,
            sessionFlow = MonitoringServices.get(appContext).sessionFlow
        )
    }
}
