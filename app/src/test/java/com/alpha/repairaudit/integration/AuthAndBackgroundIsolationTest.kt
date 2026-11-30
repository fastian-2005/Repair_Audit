package com.alpha.repairaudit.integration

import android.Manifest
import android.app.AppOpsManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.room.Room
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import com.alpha.repairaudit.MainActivity
import com.alpha.repairaudit.RepairAuditApplication
import com.alpha.repairaudit.core.model.AppActivityEvent
import com.alpha.repairaudit.core.model.AppActivityType
import com.alpha.repairaudit.core.model.CapabilityStatus
import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.EvidenceSource
import com.alpha.repairaudit.core.model.FileChangeType
import com.alpha.repairaudit.core.model.MonitoringCommandResult
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.RecordScope
import com.alpha.repairaudit.core.model.RecoveryTrigger
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.model.StartRepairSessionRequest
import com.alpha.repairaudit.core.model.WatchedApp
import com.alpha.repairaudit.data.local.AppDatabase
import com.alpha.repairaudit.data.local.ProductionDataLayer
import com.alpha.repairaudit.data.local.repository.RoomFileInventoryRepository
import com.alpha.repairaudit.monitoring.files.DefaultSafFolderEnumerator
import com.alpha.repairaudit.monitoring.files.EnumeratedFile
import com.alpha.repairaudit.monitoring.files.FileAccessAndHasher
import com.alpha.repairaudit.monitoring.files.FileMetadataCollector
import com.alpha.repairaudit.monitoring.files.FinalScanCoordinator
import com.alpha.repairaudit.monitoring.files.FolderAccessStatus
import com.alpha.repairaudit.monitoring.files.LocalFileScanExecutor
import com.alpha.repairaudit.monitoring.files.PeriodicScanCoordinator
import com.alpha.repairaudit.monitoring.files.PeriodicScanOutcome
import com.alpha.repairaudit.monitoring.files.SafFolderManager
import com.alpha.repairaudit.monitoring.files.ScanProgressTracker
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreAccessManager
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreQueryResult
import com.alpha.repairaudit.reporting.AuditReportAssembler
import com.alpha.repairaudit.reporting.SessionCompletionCoordinator
import com.alpha.repairaudit.reporting.SessionCompletionResult
import com.alpha.repairaudit.security.pin.AppLockTimeout
import com.alpha.repairaudit.security.pin.AuthLifecycleManager
import com.alpha.repairaudit.security.pin.AuthLockReason
import com.alpha.repairaudit.security.pin.DataStorePinCredentialStore
import com.alpha.repairaudit.security.pin.Pbkdf2PinHasher
import com.alpha.repairaudit.security.pin.PinAuthManager
import com.alpha.repairaudit.security.pin.SecretProtector
import com.alpha.repairaudit.ui.auth.PinVerificationAction
import com.alpha.repairaudit.ui.auth.PinVerificationViewModel
import com.alpha.repairaudit.ui.navigation.AuthMode
import com.alpha.repairaudit.ui.navigation.DataStoreSetupStateStore
import com.alpha.repairaudit.ui.navigation.NavigationViewModel
import com.alpha.repairaudit.ui.navigation.RepairAuditRoute
import com.alpha.repairaudit.ui.permissions.PermissionStatusChecker
import com.alpha.repairaudit.ui.permissions.UsageAccessManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileInputStream
import java.nio.file.Files
import java.util.Base64
import java.util.UUID

/**
 * B10.4 – Verifies that:
 * 1. Protected screens strictly require owner authentication across start, cold restart,
 *    screen-off, and background timeout (while pre-auth welcome/onboarding/PIN routes stay accessible).
 * 2. Background monitoring (`LIGHTWEIGHT_STANDBY`, `FULL_REPAIR_SESSION`, periodic/final file scans,
 *    app activity logging, and session persistence) continues independently of UI locking.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], application = RepairAuditApplication::class)
class AuthAndBackgroundIsolationTest {

    private lateinit var tempRoot: File
    private lateinit var docsDir: File
    private lateinit var database: AppDatabase
    private lateinit var dataStoreScope: CoroutineScope
    private lateinit var vmScope: CoroutineScope
    private lateinit var setupDataStore: DataStore<Preferences>
    private lateinit var pinDataStore: DataStore<Preferences>
    private lateinit var modeDataStore: DataStore<Preferences>

    private var wallClock = 1_770_000_000_000L
    private var monotonicClock = 10_000L
    private val docsTreeUri = "content://com.android.externalstorage.documents/tree/primary%3AAuditDocs"

    private val base64TestProtector = object : SecretProtector {
        override fun encrypt(plaintext: ByteArray): String =
            Base64.getEncoder().encodeToString(plaintext)

        override fun decrypt(encodedPayload: String): ByteArray =
            Base64.getDecoder().decode(encodedPayload)
    }

    @Before
    fun setUp() {
        val context: Context = RuntimeEnvironment.getApplication()
        tempRoot = Files.createTempDirectory("repair-audit-b10-auth").toFile()
        docsDir = File(tempRoot, "docs").apply { mkdirs() }
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        vmScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        setupDataStore = PreferenceDataStoreFactory.create(
            scope = dataStoreScope,
            produceFile = { File(tempRoot, "setup_auth.preferences_pb") }
        )
        pinDataStore = PreferenceDataStoreFactory.create(
            scope = dataStoreScope,
            produceFile = { File(tempRoot, "pin_auth.preferences_pb") }
        )
        modeDataStore = PreferenceDataStoreFactory.create(
            scope = dataStoreScope,
            produceFile = { File(tempRoot, "mode_auth.preferences_pb") }
        )
    }

    @After
    fun tearDown() {
        vmScope.cancel()
        runBlocking {
            dataStoreScope.coroutineContext[Job]?.cancel()
        }
        database.close()
        tempRoot.deleteRecursively()
    }

    private fun nextWall(): Long {
        wallClock += 1_000L
        return wallClock
    }

    private fun buildProductionLayer(): ProductionDataLayer {
        val initialInventoryRepo = RoomFileInventoryRepository(database)
        val hasher = FileAccessAndHasher(
            openInputStream = { uri ->
                val rel = Uri.decode(uri.toString().substringAfter("$docsTreeUri/document/"))
                File(docsDir, rel).takeIf { it.isFile }?.let { FileInputStream(it) }
            },
            ioDispatcher = Dispatchers.Unconfined
        )
        val enumerator = DefaultSafFolderEnumerator(
            queryChildren = { treeUri, docId ->
                val sub = if (docId.isBlank() || !docId.startsWith("dir:")) {
                    docsDir
                } else {
                    File(docsDir, docId.removePrefix("dir:"))
                }
                sub.listFiles()?.sortedBy { it.name }.orEmpty().map { child ->
                    val rel = child.relativeTo(docsDir).invariantSeparatorsPath
                    EnumeratedFile(
                        documentUri = "$treeUri/document/${Uri.encode(rel)}",
                        documentId = if (child.isDirectory) "dir:$rel" else "doc:$rel",
                        displayName = child.name,
                        mimeType = if (child.isDirectory) DocumentsContract.Document.MIME_TYPE_DIR else "text/plain",
                        sizeBytes = if (child.isFile) child.length() else null,
                        lastModifiedEpochMillis = child.lastModified(),
                        isDirectory = child.isDirectory,
                        relativePath = rel
                    )
                }
            },
            ioDispatcher = Dispatchers.Unconfined
        )
        val safFolderManager = SafFolderManager(
            repository = initialInventoryRepo,
            takePersistablePermission = {},
            releasePersistablePermission = {},
            checkFolderAccess = { FolderAccessStatus.Accessible },
            resolveDisplayName = { "AuditDocs" },
            enumerator = enumerator,
            fileHasher = hasher,
            ioDispatcher = Dispatchers.Unconfined
        )
        val mediaStoreAccessManager = MediaStoreAccessManager(
            checkPermission = { it == Manifest.permission.READ_MEDIA_IMAGES },
            queryCategory = { _, _ -> MediaStoreQueryResult(emptyList()) },
            fileHasher = hasher,
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined
        )
        val checker = PermissionStatusChecker(
            usageAccessManager = UsageAccessManager(
                checkAppOpsMode = { AppOpsManager.MODE_ALLOWED },
                checkManifestPermissionGranted = { true },
                clock = ::nextWall
            ),
            mediaStoreAccessManager = mediaStoreAccessManager,
            safFolderManager = safFolderManager,
            checkNotificationStatus = { CapabilityStatus.GRANTED },
            checkBatteryOptimizationStatus = { CapabilityStatus.GRANTED },
            checkBackgroundExecutionStatus = { CapabilityStatus.GRANTED },
            checkUsbObservationStatus = { CapabilityStatus.GRANTED },
            checkPackageLookupStatus = { CapabilityStatus.GRANTED },
            clock = ::nextWall
        )
        val executor = LocalFileScanExecutor(
            safFolderManager = safFolderManager,
            mediaStoreAccessManager = mediaStoreAccessManager,
            inventoryRepository = initialInventoryRepo,
            metadataCollector = FileMetadataCollector(),
            progressTracker = ScanProgressTracker(),
            clock = ::nextWall
        )
        return ProductionDataLayer(
            database = database,
            operatingModeDataStore = modeDataStore,
            fileScanExecutor = executor,
            capabilityProbe = checker,
            clock = ::nextWall,
            idFactory = { UUID.randomUUID().toString() },
            monitoringFactory = { integrationController(it, ::nextWall) }
        )
    }

    @Test
    fun mainActivity_recreation_reusesApplicationScopedProductionWiring() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            RuntimeEnvironment.getApplication(),
            Configuration.Builder().build()
        )
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val application = controller.get().application as RepairAuditApplication
        val containerBefore = application.container

        controller.recreate()

        val containerAfter = application.container
        assertTrue(containerAfter === containerBefore)
        assertTrue(containerAfter.productionDataLayer === containerBefore.productionDataLayer)
        assertTrue(containerAfter.pinAuthManager === containerBefore.pinAuthManager)
        assertTrue(containerAfter.authLifecycleManager === containerBefore.authLifecycleManager)
        assertTrue(containerAfter.setupStateStore === containerBefore.setupStateStore)
        controller.pause().stop().destroy()
    }

    @Test
    fun allProtectedRoutesRequireAuthUnlock_whenPinConfiguredAndSessionLocked() = runBlocking {
        val setupStore = DataStoreSetupStateStore(setupDataStore)
        setupStore.markOnboardingCompleted()

        val pinStore = DataStorePinCredentialStore(
            dataStore = pinDataStore,
            pinHasher = Pbkdf2PinHasher(iterations = 10_000),
            secretProtector = base64TestProtector,
            computeDispatcher = Dispatchers.Unconfined
        )
        val pinManager = PinAuthManager(
            credentialStore = pinStore,
            clock = ::nextWall
        )
        pinManager.createPin("2580", "2580")

        // Simulate fresh app start (PIN persisted on disk, in-memory unlock = false)
        val lifecycleManager = AuthLifecycleManager(
            setupStateStore = setupStore,
            pinAuthManager = pinManager,
            monotonicClockMillis = { monotonicClock }
        )
        val lockReason = lifecycleManager.reconcileOnAppStart()
        assertEquals(AuthLockReason.RECONCILED_EXISTING_PIN, lockReason)

        val navVm = NavigationViewModel(setupStore, coroutineScope = vmScope)
        withTimeout(5_000) { navVm.uiState.first { it.isInitialized } }
        assertEquals(
            RepairAuditRoute.Authentication.createRoute(AuthMode.UNLOCK),
            navVm.uiState.value.startDestinationRoute
        )
        assertFalse(navVm.uiState.value.isSessionUnlocked)

        // Pre-auth routes stay accessible while every protected route requires unlock
        assertFalse(RepairAuditRoute.requiresUnlockedAuth(RepairAuditRoute.ROUTE_WELCOME))
        assertFalse(RepairAuditRoute.requiresUnlockedAuth(RepairAuditRoute.ROUTE_ONBOARDING))
        assertFalse(RepairAuditRoute.requiresUnlockedAuth(RepairAuditRoute.ROUTE_AUTHENTICATION))

        val protectedRoutes = listOf(
            RepairAuditRoute.ROUTE_DASHBOARD,
            RepairAuditRoute.ROUTE_PRE_REPAIR_CHECKLIST,
            RepairAuditRoute.ROUTE_PERMISSION_READINESS,
            RepairAuditRoute.ROUTE_USAGE_ACCESS,
            RepairAuditRoute.ROUTE_CAPABILITIES,
            RepairAuditRoute.ROUTE_SAF_FOLDERS,
            RepairAuditRoute.ROUTE_MEDIASTORE_ACCESS,
            RepairAuditRoute.ROUTE_STANDBY_SETTINGS,
            RepairAuditRoute.ROUTE_STANDBY_STATUS,
            RepairAuditRoute.ROUTE_FULL_SESSION_SETUP,
            RepairAuditRoute.ROUTE_REPAIR_SESSIONS,
            RepairAuditRoute.RepairSessionDetail.createRoute("s1"),
            RepairAuditRoute.BaselineScanProgress.createRoute("s1"),
            RepairAuditRoute.FileChanges.createRoute("s1"),
            RepairAuditRoute.Timeline.createRoute("s1"),
            RepairAuditRoute.MonitoringHealth.createRoute("s1"),
            RepairAuditRoute.EvidenceDetail.createRoute(sessionId = "s1"),
            RepairAuditRoute.Reports.createRoute("s1"),
            RepairAuditRoute.ROUTE_CREDENTIAL_RESET,
            RepairAuditRoute.ROUTE_SETTINGS
        )
        protectedRoutes.forEach { route ->
            assertTrue("Expected $route to require authentication", RepairAuditRoute.requiresUnlockedAuth(route))
        }

        // Wrong PIN fails and enforces retry counter without unlocking
        val actions = mutableListOf<PinVerificationAction>()
        val verifyVm = PinVerificationViewModel(
            pinAuthManager = pinManager,
            coroutineScope = vmScope,
            enableCountdownTicker = false
        )
        withTimeout(5_000) { verifyVm.uiState.first { !it.isCheckingConfig } }
        val collectJob = vmScope.launch {
            verifyVm.actions.collect { actions.add(it) }
        }
        verifyVm.onPinChanged("9999")
        verifyVm.onVerifySubmit()
        withTimeout(5_000) { verifyVm.uiState.first { !it.isVerifying && it.failedAttempts == 1 } }
        assertTrue(actions.isEmpty())
        assertEquals(1, verifyVm.uiState.value.failedAttempts)
        assertNotNull(verifyVm.uiState.value.errorMessage)
        assertFalse(navVm.uiState.value.isSessionUnlocked)

        // Correct PIN unlocks protected routes
        verifyVm.onPinChanged("2580")
        verifyVm.onVerifySubmit()
        withTimeout(5_000) {
            verifyVm.uiState.first { !it.isVerifying && it.failedAttempts == 0 }
            while (actions.isEmpty()) {
                kotlinx.coroutines.delay(10)
            }
        }
        assertEquals(listOf(PinVerificationAction.AccessGranted), actions)
        navVm.onAuthenticationSucceeded(isInitialSetup = false)
        withTimeout(5_000) { navVm.uiState.first { it.isSessionUnlocked } }
        assertEquals(
            RepairAuditRoute.Dashboard.route,
            NavigationViewModel.resolveStartDestination(setupStore.getSetupStatus())
        )

        // Configuration change does NOT lock; screen-off DOES lock
        lifecycleManager.onAppBackgrounded(isConfigurationChange = true)
        assertFalse(lifecycleManager.onAppForegrounded())
        assertTrue(lifecycleManager.onScreenTurnedOff())
        navVm.onSessionLockedByLifecycle()
        assertFalse(setupStore.getSetupStatus().isSessionUnlocked)
        assertEquals(
            RepairAuditRoute.Authentication.createRoute(AuthMode.UNLOCK),
            NavigationViewModel.resolveStartDestination(setupStore.getSetupStatus())
        )
        collectJob.cancel()
    }

    @Test
    fun backgroundMonitoringAndFileScanningContinueIndependentlyOfAppLockAndRestarts() = runBlocking {
        val layer = buildProductionLayer()
        val setupStore = DataStoreSetupStateStore(setupDataStore)
        setupStore.markOnboardingCompleted()

        val pinStore = DataStorePinCredentialStore(
            dataStore = pinDataStore,
            pinHasher = Pbkdf2PinHasher(iterations = 10_000),
            secretProtector = base64TestProtector,
            computeDispatcher = Dispatchers.Unconfined
        )
        val pinManager = PinAuthManager(
            credentialStore = pinStore,
            clock = ::nextWall
        )
        pinManager.createPin("1357", "1357")

        val lifecycleManager = AuthLifecycleManager(
            setupStateStore = setupStore,
            pinAuthManager = pinManager,
            monotonicClockMillis = { monotonicClock }
        )
        lifecycleManager.setBackgroundLockTimeout(AppLockTimeout.THIRTY_SECONDS)

        val navVm = NavigationViewModel(setupStore, coroutineScope = vmScope)
        withTimeout(5_000) { navVm.uiState.first { it.isInitialized } }
        navVm.onAuthenticationSucceeded(isInitialSetup = true)
        withTimeout(5_000) { navVm.uiState.first { it.isSessionUnlocked } }

        // 1. Enable Standby, then lock UI -> LIGHTWEIGHT_STANDBY remains unaffected
        layer.monitoring.startLightweightStandby()
        assertTrue(lifecycleManager.onScreenTurnedOff())
        navVm.onSessionLockedByLifecycle()
        assertFalse(setupStore.getSetupStatus().isSessionUnlocked)
        assertEquals(OperatingMode.LIGHTWEIGHT_STANDBY, layer.operatingMode.getModeState().mode)

        // Unlock to set up a Full Repair Session
        setupStore.unlockSession()
        File(docsDir, "before.txt").writeText("owner baseline content")
        val target = ScanTarget("saf-audit", ScanTargetType.SAF_FOLDER, "AuditDocs", docsTreeUri)
        layer.fileInventory.replaceScanTargets(listOf(target))
        val started = layer.monitoring.startFullRepairSession(
            StartRepairSessionRequest(
                watchedApps = listOf(WatchedApp("com.android.settings", "Settings")),
                scanTargets = listOf(target),
                periodicScanIntervalMinutes = 15L
            )
        ) as MonitoringCommandResult.Success
        val sessionId = started.session!!.id
        assertEquals(SessionStatus.ACTIVE, started.session?.status)

        // 2. Owner hands device to technician -> Screen turns off -> UI locks
        assertTrue(lifecycleManager.onScreenTurnedOff())
        navVm.onSessionLockedByLifecycle()
        assertFalse(setupStore.getSetupStatus().isSessionUnlocked)

        // Also simulate background grace period expiring -> remains locked
        monotonicClock += 45_000L
        assertTrue(lifecycleManager.onAppForegrounded())
        navVm.onSessionLockedByLifecycle()
        assertEquals(
            RepairAuditRoute.Authentication.createRoute(AuthMode.UNLOCK),
            NavigationViewModel.resolveStartDestination(setupStore.getSetupStatus())
        )

        // 3. While UI is LOCKED, background monitoring continues undisturbed:
        //    a) Operating mode stays FULL_REPAIR_SESSION
        //    b) App activity collection persists
        //    c) PeriodicScanCoordinator detects file changes and saves Room findings + evidence
        assertEquals(OperatingMode.FULL_REPAIR_SESSION, layer.operatingMode.getModeState().mode)
        File(docsDir, "before.txt").writeText("modified while app locked!")
        File(docsDir, "dropped_by_tech.apk").writeText("TECH-APK")

        layer.appActivity.saveEvents(
            listOf(
                AppActivityEvent(
                    id = "locked-bg-app-event",
                    packageName = "com.android.settings",
                    appLabelSnapshot = "Settings",
                    eventType = AppActivityType.FOREGROUND,
                    platformEventType = null,
                    eventAtEpochMillis = nextWall(),
                    collectedAtEpochMillis = nextWall(),
                    source = EvidenceSource.USAGE_STATS_EVENTS,
                    classification = EvidenceClassification.OBSERVED,
                    operatingMode = OperatingMode.FULL_REPAIR_SESSION,
                    sessionId = sessionId,
                    belongsToRepairSession = true
                )
            )
        )

        val periodicCoordinator = PeriodicScanCoordinator(
            operatingModeRepository = layer.operatingMode,
            sessionRepository = layer.sessions,
            inventoryRepository = layer.fileInventory,
            scanExecutor = layer.scanExecutor,
            evidenceRepository = layer.evidence,
            clock = ::nextWall
        )
        val periodicOutcome = periodicCoordinator.runPeriodicScan(sessionId) as PeriodicScanOutcome.Executed
        assertTrue(
            periodicOutcome.analysis?.repositoryFindings?.any { it.type == FileChangeType.MODIFIED } == true
        )
        assertTrue(
            periodicOutcome.analysis?.repositoryFindings?.any { it.type == FileChangeType.ADDED } == true
        )
        assertEquals(1, layer.appActivity.getEvents(RecordScope.Session(sessionId)).size)

        // 4. Simulate process restart (new AuthLifecycleManager reconciling from persisted stores)
        val restartedSetupStore = DataStoreSetupStateStore(setupDataStore)
        val restartedLifecycle = AuthLifecycleManager(
            setupStateStore = restartedSetupStore,
            pinAuthManager = pinManager,
            monotonicClockMillis = { monotonicClock }
        )
        assertEquals(AuthLockReason.APP_START_OR_RESTART, restartedLifecycle.reconcileOnAppStart())
        assertFalse(restartedSetupStore.getSetupStatus().isSessionUnlocked)

        // Recovery controller reconciles Room/DataStore monitoring independently of UI lock
        layer.monitoring.recover(RecoveryTrigger.PROCESS_RESTART)
        assertEquals(OperatingMode.FULL_REPAIR_SESSION, layer.operatingMode.getModeState().mode)
        assertEquals(SessionStatus.INTERRUPTED, layer.sessions.getSession(sessionId)?.status)

        // 5. Final scan & report finalization can execute cleanly even while UI is locked,
        //    and standby preference is faithfully restored.
        val completionCoordinator = SessionCompletionCoordinator(
            monitoringController = layer.monitoring,
            operatingModeRepository = layer.operatingMode,
            sessionRepository = layer.sessions,
            fileInventoryRepository = layer.fileInventory,
            reportDataProvider = layer.reports,
            finalScanOperation = FinalScanCoordinator(
                operatingModeRepository = layer.operatingMode,
                sessionRepository = layer.sessions,
                inventoryRepository = layer.fileInventory,
                scanExecutor = layer.scanExecutor,
                evidenceRepository = layer.evidence,
                clock = ::nextWall
            ),
            reportAssembler = AuditReportAssembler(layer.fileInventory, clock = ::nextWall),
            clock = ::nextWall
        )
        val finalized = completionCoordinator.finishAndFinalizeSession(sessionId)
            as SessionCompletionResult.Completed
        assertEquals(SessionStatus.COMPLETED, finalized.session.status)
        assertEquals(OperatingMode.LIGHTWEIGHT_STANDBY, layer.operatingMode.getModeState().mode)
    }
}
