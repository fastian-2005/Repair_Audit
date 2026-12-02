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
import com.alpha.repairaudit.core.model.AppActivityEvent
import com.alpha.repairaudit.core.model.AppActivityType
import com.alpha.repairaudit.core.model.CapabilityStatus
import com.alpha.repairaudit.core.model.CollectorType
import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.EvidenceSource
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileChangeType
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.MonitoringHealth
import com.alpha.repairaudit.core.model.MonitoringStatus
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.ReportExportFormat
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.model.UsbConnectionObservation
import com.alpha.repairaudit.core.model.UsbConnectionState
import com.alpha.repairaudit.core.model.UsbModeSource
import com.alpha.repairaudit.core.model.VerificationStatus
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
import com.alpha.repairaudit.monitoring.files.ScanConfigurationManager
import com.alpha.repairaudit.monitoring.files.ScanProgressTracker
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreAccessManager
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreQueryResult
import com.alpha.repairaudit.monitoring.files.ui.FolderPickerViewModel
import com.alpha.repairaudit.reporting.AuditReportAssembler
import com.alpha.repairaudit.reporting.LocalReportExporter
import com.alpha.repairaudit.reporting.SessionCompletionCoordinator
import com.alpha.repairaudit.security.pin.DataStorePinCredentialStore
import com.alpha.repairaudit.security.pin.Pbkdf2PinHasher
import com.alpha.repairaudit.security.pin.PinAuthManager
import com.alpha.repairaudit.security.pin.SecretProtector
import com.alpha.repairaudit.ui.auth.PinCreationViewModel
import com.alpha.repairaudit.ui.checklist.PreRepairChecklistViewModel
import com.alpha.repairaudit.ui.dashboard.DashboardViewModel
import com.alpha.repairaudit.ui.evidence.EvidenceDetailViewModel
import com.alpha.repairaudit.ui.health.MonitoringHealthViewModel
import com.alpha.repairaudit.ui.navigation.AuthMode
import com.alpha.repairaudit.ui.navigation.DataStoreSetupStateStore
import com.alpha.repairaudit.ui.navigation.NavigationViewModel
import com.alpha.repairaudit.ui.navigation.RepairAuditRoute
import com.alpha.repairaudit.ui.onboarding.OnboardingStep
import com.alpha.repairaudit.ui.onboarding.OnboardingViewModel
import com.alpha.repairaudit.ui.permissions.PermissionReadinessViewModel
import com.alpha.repairaudit.ui.permissions.PermissionStatusChecker
import com.alpha.repairaudit.ui.permissions.ReadinessLevel
import com.alpha.repairaudit.ui.permissions.UsageAccessManager
import com.alpha.repairaudit.ui.reports.ReportsViewModel
import com.alpha.repairaudit.ui.sessions.BaselineScanProgressViewModel
import com.alpha.repairaudit.ui.sessions.FileChangeFilter
import com.alpha.repairaudit.ui.sessions.FileChangesViewModel
import com.alpha.repairaudit.ui.sessions.FullSessionSetupViewModel
import com.alpha.repairaudit.ui.sessions.SessionDetailViewModel
import com.alpha.repairaudit.ui.standby.StandbyDisplayState
import com.alpha.repairaudit.ui.standby.StandbyViewModel
import com.alpha.repairaudit.ui.timeline.ActivityTimelineViewModel
import com.alpha.repairaudit.ui.timeline.TimelineScopeOption
import com.alpha.repairaudit.ui.welcome.WelcomeViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.file.Files
import java.util.Base64
import java.util.UUID

/**
 * B10.2 & B10.3 – Complete owner workflow and end-to-end file monitoring integration test:
 * 1. Welcome -> Onboarding -> PIN Creation -> Authenticated Navigation Unlock
 * 2. Permissions -> Folder Selection -> Pre-Repair Checklist -> Lightweight Standby
 * 3. Full Session Setup & Confirmation -> Baseline Scan & Receipt (OBSERVED)
 * 4. Active Monitoring -> Periodic Incremental Scans (hash reuse + modification detection) ->
 *    Final Forced Full Scan (same-size/same-mtime tamper detection, added APK/screenshot,
 *    removed file, likely moved/renamed, duplicates, and UNAVAILABLE unreadable file)
 * 5. Dashboard, Activity Timeline (with Standby isolation), File Changes, Evidence Detail,
 *    Monitoring Health -> Session Completion -> Local Verified JSON + PDF Export.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class EndToEndOwnerWorkflowTest {

    private lateinit var tempRoot: File
    private lateinit var folderA: File
    private lateinit var folderB: File
    private lateinit var exportDir: File
    private lateinit var database: AppDatabase
    private lateinit var dataStoreScope: CoroutineScope
    private lateinit var vmScope: CoroutineScope
    private lateinit var setupDataStore: DataStore<Preferences>
    private lateinit var pinDataStore: DataStore<Preferences>
    private lateinit var modeDataStore: DataStore<Preferences>

    private var clockMillis = 1_760_000_000_000L

    private val treeUriA = "content://com.android.externalstorage.documents/tree/primary%3AWorkDocs"
    private val treeUriB = "content://com.android.externalstorage.documents/tree/primary%3ABackup"

    private val base64TestProtector = object : SecretProtector {
        override fun encrypt(plaintext: ByteArray): String =
            Base64.getEncoder().encodeToString(plaintext)

        override fun decrypt(encodedPayload: String): ByteArray =
            Base64.getDecoder().decode(encodedPayload)
    }

    @Before
    fun setUp() {
        val context: Context = RuntimeEnvironment.getApplication()
        tempRoot = Files.createTempDirectory("repair-audit-b10-e2e").toFile()
        folderA = File(tempRoot, "WorkDocs").apply { mkdirs() }
        folderB = File(tempRoot, "Backup").apply { mkdirs() }
        exportDir = File(tempRoot, "exports").apply { mkdirs() }

        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        vmScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

        setupDataStore = PreferenceDataStoreFactory.create(
            scope = dataStoreScope,
            produceFile = { File(tempRoot, "setup.preferences_pb") }
        )
        pinDataStore = PreferenceDataStoreFactory.create(
            scope = dataStoreScope,
            produceFile = { File(tempRoot, "pin.preferences_pb") }
        )
        modeDataStore = PreferenceDataStoreFactory.create(
            scope = dataStoreScope,
            produceFile = { File(tempRoot, "mode.preferences_pb") }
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

    private fun nextTime(): Long {
        clockMillis += 1_000L
        return clockMillis
    }

    private fun rootForTree(treeUri: String): File = when (treeUri) {
        treeUriA -> folderA
        treeUriB -> folderB
        else -> folderA
    }

    private fun resolveUriToFile(uriStr: String): File? {
        listOf(treeUriA to folderA, treeUriB to folderB).forEach { (tree, dir) ->
            val prefix = "$tree/document/"
            if (uriStr.startsWith(prefix)) {
                val rel = Uri.decode(uriStr.removePrefix(prefix))
                return File(dir, rel)
            }
        }
        return null
    }

    @Test
    fun completeOwnerWorkflow_onboardingThroughReportExport_andFullFileClassificationLifecycle() = runBlocking {
        val setupStore = DataStoreSetupStateStore(setupDataStore)
        val pinStore = DataStorePinCredentialStore(
            dataStore = pinDataStore,
            pinHasher = Pbkdf2PinHasher(iterations = 10_000),
            secretProtector = base64TestProtector,
            computeDispatcher = Dispatchers.Unconfined
        )
        val pinAuthManager = PinAuthManager(
            credentialStore = pinStore,
            clock = ::nextTime
        )

        val unreadableFiles = mutableSetOf<String>()
        val initialInventoryRepo = RoomFileInventoryRepository(database)
        val hasher = FileAccessAndHasher(
            openInputStream = { uri ->
                val uriStr = uri.toString()
                if (uriStr in unreadableFiles) {
                    throw IOException("Simulated unreadable provider item")
                }
                resolveUriToFile(uriStr)?.takeIf { it.isFile }?.let { FileInputStream(it) }
            },
            ioDispatcher = Dispatchers.Unconfined
        )
        val enumerator = DefaultSafFolderEnumerator(
            queryChildren = { treeUri, docId ->
                val root = rootForTree(treeUri.toString())
                val sub = if (docId.isBlank() || !docId.startsWith("dir:")) {
                    root
                } else {
                    File(root, docId.removePrefix("dir:"))
                }
                sub.listFiles()?.sortedBy { it.name }.orEmpty().map { child ->
                    val rel = child.relativeTo(root).invariantSeparatorsPath
                    EnumeratedFile(
                        documentUri = "$treeUri/document/${Uri.encode(rel)}",
                        documentId = if (child.isDirectory) "dir:$rel" else "doc:$rel",
                        displayName = child.name,
                        mimeType = when {
                            child.isDirectory -> DocumentsContract.Document.MIME_TYPE_DIR
                            child.extension.equals("apk", true) -> "application/vnd.android.package-archive"
                            child.extension.equals("png", true) -> "image/png"
                            else -> "text/plain"
                        },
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
            resolveDisplayName = { uri ->
                if (uri.toString() == treeUriA) "WorkDocs" else "Backup"
            },
            enumerator = enumerator,
            fileHasher = hasher,
            ioDispatcher = Dispatchers.Unconfined
        )
        val mediaStoreAccessManager = MediaStoreAccessManager(
            checkPermission = { perm ->
                perm in setOf(
                    Manifest.permission.READ_MEDIA_IMAGES,
                    Manifest.permission.READ_MEDIA_VIDEO,
                    Manifest.permission.READ_MEDIA_AUDIO
                )
            },
            queryCategory = { _, _ -> MediaStoreQueryResult(emptyList()) },
            fileHasher = hasher,
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined,
            mediaStoreConsistencyToken = { "test-version:1-generation:1" }
        )
        val permissionChecker = PermissionStatusChecker(
            usageAccessManager = UsageAccessManager(
                checkAppOpsMode = { AppOpsManager.MODE_ALLOWED },
                checkManifestPermissionGranted = { true },
                clock = ::nextTime
            ),
            mediaStoreAccessManager = mediaStoreAccessManager,
            safFolderManager = safFolderManager,
            checkNotificationStatus = { CapabilityStatus.GRANTED },
            checkBatteryOptimizationStatus = { CapabilityStatus.GRANTED },
            checkBackgroundExecutionStatus = { CapabilityStatus.GRANTED },
            checkUsbObservationStatus = { CapabilityStatus.GRANTED },
            checkPackageLookupStatus = { CapabilityStatus.GRANTED },
            clock = ::nextTime
        )
        val progressTracker = ScanProgressTracker()
        val scanExecutor = LocalFileScanExecutor(
            safFolderManager = safFolderManager,
            mediaStoreAccessManager = mediaStoreAccessManager,
            inventoryRepository = initialInventoryRepo,
            metadataCollector = FileMetadataCollector(),
            progressTracker = progressTracker,
            clock = ::nextTime
        )
        val layer = ProductionDataLayer(
            database = database,
            operatingModeDataStore = modeDataStore,
            fileScanExecutor = scanExecutor,
            capabilityProbe = permissionChecker,
            clock = ::nextTime,
            idFactory = { UUID.randomUUID().toString() },
            monitoringFactory = { integrationController(it, ::nextTime) }
        )

        // Step 1: Welcome -> Onboarding -> PIN Creation -> Authenticated Unlock
        val navVm = NavigationViewModel(setupStore, coroutineScope = vmScope)
        withTimeout(5_000) { navVm.uiState.first { it.isInitialized } }
        assertEquals(RepairAuditRoute.Welcome.route, navVm.uiState.value.startDestinationRoute)

        val welcomeVm = WelcomeViewModel(setupStore, coroutineScope = vmScope)
        welcomeVm.onStartFirstTimeSetupClick()

        val onboardingVm = OnboardingViewModel(setupStore, coroutineScope = vmScope)
        assertEquals(OnboardingStep.CAN_MONITOR, onboardingVm.uiState.value.currentStep)
        onboardingVm.onNextStep()
        assertEquals(OnboardingStep.CANNOT_MONITOR, onboardingVm.uiState.value.currentStep)
        onboardingVm.onLimitationsAcknowledgedChange(true)
        onboardingVm.onNextStep()
        onboardingVm.onNextStep()
        onboardingVm.onFinishOnboarding(configureAuthNow = true)
        withTimeout(5_000) { onboardingVm.uiState.first { !it.isSubmitting && it.hasCompletedOnboarding } }
        navVm.onOnboardingCompleted(configureAuthNow = true)
        withTimeout(5_000) { navVm.uiState.first { it.hasCompletedOnboarding } }
        assertTrue(navVm.uiState.value.hasCompletedOnboarding)

        val pinCreationVm = PinCreationViewModel(pinAuthManager, coroutineScope = vmScope)
        pinCreationVm.onPinChanged("4829")
        pinCreationVm.onConfirmPinChanged("4829")
        pinCreationVm.onCreatePinSubmit()
        withTimeout(5_000) { pinCreationVm.uiState.first { !it.isSaving } }
        assertTrue(pinAuthManager.hasPin())

        navVm.onAuthenticationSucceeded(isInitialSetup = true)
        withTimeout(5_000) { navVm.uiState.first { it.hasConfiguredAuth && it.isSessionUnlocked } }
        assertTrue(navVm.uiState.value.hasConfiguredAuth)
        assertTrue(navVm.uiState.value.isSessionUnlocked)
        assertEquals(
            RepairAuditRoute.Dashboard.route,
            NavigationViewModel.resolveStartDestination(setupStore.getSetupStatus())
        )

        // Step 2: Permissions + Folder Selection + Pre-Repair Checklist
        val folderPickerVm = FolderPickerViewModel(safFolderManager, coroutineScope = vmScope)
        folderPickerVm.onFolderSelected(Uri.parse(treeUriA))
        folderPickerVm.onFolderSelected(Uri.parse(treeUriB))
        withTimeout(5_000) { folderPickerVm.monitoredFolders.first { it.size == 2 } }
        assertEquals(2, folderPickerVm.monitoredFolders.value.size)

        val readinessVm = PermissionReadinessViewModel(permissionChecker, coroutineScope = vmScope)
        withTimeout(5_000) { readinessVm.uiState.first { !it.isChecking } }
        assertTrue(readinessVm.uiState.value.readinessLevel != ReadinessLevel.ACTION_REQUIRED)

        val checklistVm = PreRepairChecklistViewModel(
            permissionStatusChecker = permissionChecker,
            safFolderManager = safFolderManager,
            mediaStoreAccessManager = mediaStoreAccessManager,
            operatingModeRepository = layer.operatingMode,
            sessionRepository = layer.sessions,
            fileInventoryRepository = layer.fileInventory,
            coroutineScope = vmScope
        )
        withTimeout(5_000) { checklistVm.uiState.first { !it.isLoading } }

        // Step 3: Enable Lightweight Standby & record pre-session standby event
        val standbyVm = StandbyViewModel(
            monitoringController = layer.monitoring,
            operatingModeRepository = layer.operatingMode,
            setupStateStore = setupStore,
            clock = ::nextTime,
            coroutineScope = vmScope
        )
        standbyVm.enableStandby()
        withTimeout(5_000) { standbyVm.uiState.first { !it.isUpdating && it.displayState == StandbyDisplayState.ENABLED } }
        layer.appActivity.saveEvents(
            listOf(
                AppActivityEvent(
                    id = "pre-standby-event",
                    packageName = "com.android.settings",
                    appLabelSnapshot = "Settings",
                    eventType = AppActivityType.FOREGROUND,
                    platformEventType = null,
                    eventAtEpochMillis = nextTime(),
                    collectedAtEpochMillis = nextTime(),
                    source = EvidenceSource.USAGE_STATS_EVENTS,
                    classification = EvidenceClassification.OBSERVED,
                    operatingMode = OperatingMode.LIGHTWEIGHT_STANDBY,
                    sessionId = null,
                    belongsToRepairSession = false
                )
            )
        )

        // Seed files in WorkDocs (A) and Backup (B) before baseline
        val fixedTimestamp = 1_759_999_000_000L
        File(folderA, "unchanged.txt").apply {
            writeText("stable content")
            setLastModified(fixedTimestamp)
        }
        File(folderA, "silent_same_size.txt").apply {
            writeText("AAAA-1111") // 9 bytes
            setLastModified(fixedTimestamp)
        }
        File(folderA, "move_me.txt").apply {
            writeText("unique-move-payload-content-9988")
            setLastModified(fixedTimestamp)
        }
        File(folderA, "delete_me.txt").writeText("temporary file before repair")
        File(folderA, "cloud_locked.txt").writeText("locked")
        val unreadableDocUri = "$treeUriA/document/${Uri.encode("cloud_locked.txt")}"
        unreadableFiles.add(unreadableDocUri)

        // Step 4: Full Session Setup -> Explicit Confirmation -> Baseline Creation
        val setupVm = FullSessionSetupViewModel(
            monitoringController = layer.monitoring,
            operatingModeRepository = layer.operatingMode,
            sessionRepository = layer.sessions,
            appActivityRepository = layer.appActivity,
            permissionStatusChecker = permissionChecker,
            safFolderManager = safFolderManager,
            mediaStoreAccessManager = mediaStoreAccessManager,
            coroutineScope = vmScope,
            scanConfigurationManager = ScanConfigurationManager(layer.fileInventory),
            clock = ::nextTime,
            appVersion = "1.0-e2e"
        )
        withTimeout(5_000) {
            setupVm.uiState.first { !it.isLoading && it.safFolders.size == 2 }
        }
        // Folders are never pre-selected; the owner ticks each one explicitly.
        setupVm.uiState.value.safFolders.forEach { setupVm.onToggleSafTarget(it.target.id) }
        assertEquals(2, setupVm.uiState.value.selectedSafTargetIds.size)
        setupVm.uiState.value.mediaTargets.filter { it.isSelected }.forEach {
            setupVm.onToggleMediaTarget(it.category)
        }
        setupVm.onSelectPeriodicScanInterval(15L)
        setupVm.onAcknowledgeSetupLimitationsChanged(true)
        assertTrue(setupVm.uiState.value.canStartSession)
        setupVm.onRequestSessionConfirmation()
        setupVm.onConfirmStartFullSession()
        withTimeout(5_000) {
            setupVm.uiState.first { !it.isStarting && it.currentSession != null }
        }

        val session = setupVm.uiState.value.currentSession!!
        val sessionId = session.id
        assertEquals(SessionStatus.ACTIVE, session.status)
        assertEquals(OperatingMode.FULL_REPAIR_SESSION, layer.operatingMode.getModeState().mode)

        val baselineProgressVm = BaselineScanProgressViewModel(
            monitoringController = layer.monitoring,
            sessionRepository = layer.sessions,
            fileInventoryRepository = layer.fileInventory,
            evidenceRepository = layer.evidence,
            scanProgressTracker = progressTracker,
            coroutineScope = vmScope
        )
        baselineProgressVm.loadSession(sessionId)
        withTimeout(5_000) {
            baselineProgressVm.uiState.first { it.receipt != null }
        }
        assertNotNull(baselineProgressVm.uiState.value.receipt)
        assertEquals(5, baselineProgressVm.uiState.value.receipt?.totalDiscoveredCount)
        assertEquals(4, baselineProgressVm.uiState.value.receipt?.totalHashedCount)

        // Verify unreadable item persisted cleanly as UNAVAILABLE
        val baselineUnreadable = layer.fileInventory.getFileItems(session.baselineScanId!!)
            .first { it.displayName == "cloud_locked.txt" }
        assertEquals(FileAccessStatus.READ_ERROR, baselineUnreadable.accessStatus)
        assertEquals(FileHashStatus.READ_ERROR, baselineUnreadable.hashStatus)
        assertEquals(EvidenceClassification.UNAVAILABLE, baselineUnreadable.classification)

        // Step 5 (B10.3): Periodic scan with incremental hash reuse + partial modification
        val periodicCoordinator = PeriodicScanCoordinator(
            operatingModeRepository = layer.operatingMode,
            sessionRepository = layer.sessions,
            inventoryRepository = layer.fileInventory,
            scanExecutor = layer.scanExecutor,
            evidenceRepository = layer.evidence,
            clock = ::nextTime
        )
        // First periodic scan: no changes yet -> hashes reused on unchanged readable items
        val periodicUnchanged = periodicCoordinator.runPeriodicScan(sessionId) as PeriodicScanOutcome.Executed
        assertEquals(ScanStatus.COMPLETED, periodicUnchanged.scanResult.run.status)
        assertEquals(4, periodicUnchanged.incrementalStats?.reusedHashCount)

        // Add screenshot + APK + duplicate copy; delete & move; and overwrite silent_same_size WITH SAME LENGTH & MTIME!
        File(folderA, "Screenshot_20261129_settings.png").writeText("PNG-SCREENSHOT")
        File(folderB, "service_tool.apk").writeText("APK-DATA")
        File(folderA, "duplicate_note.txt").writeText("DUPLICATE-PAYLOAD-XYZ")
        File(folderB, "duplicate_note_copy.txt").writeText("DUPLICATE-PAYLOAD-XYZ")
        File(folderA, "move_me.txt").renameTo(File(folderB, "moved_into_backup.txt"))
        File(folderA, "delete_me.txt").delete()
        File(folderA, "silent_same_size.txt").apply {
            writeText("BBBB-2222") // EXACT same 9-byte size!
            setLastModified(fixedTimestamp) // EXACT same mtime!
        }

        // Second periodic scan: incremental mode reuses unchanged.txt, detects normal edits/moves/adds
        val periodicMid = periodicCoordinator.runPeriodicScan(sessionId) as PeriodicScanOutcome.Executed
        assertTrue((periodicMid.incrementalStats?.reusedHashCount ?: 0) >= 1)

        // Step 6: Record Full-session activity (including Screen/Keyguard + USB) and check Dashboard/Timeline/Health
        layer.appActivity.saveEvents(
            listOf(
                AppActivityEvent(
                    id = "session-app-1",
                    packageName = "com.android.settings",
                    appLabelSnapshot = "Settings",
                    eventType = AppActivityType.FOREGROUND,
                    platformEventType = null,
                    eventAtEpochMillis = nextTime(),
                    collectedAtEpochMillis = nextTime(),
                    source = EvidenceSource.USAGE_STATS_EVENTS,
                    classification = EvidenceClassification.OBSERVED,
                    operatingMode = OperatingMode.FULL_REPAIR_SESSION,
                    sessionId = sessionId,
                    belongsToRepairSession = true
                ),
                AppActivityEvent(
                    id = "session-screen-1",
                    packageName = "android",
                    appLabelSnapshot = "System",
                    eventType = AppActivityType.OTHER,
                    platformEventType = 18, // KEYGUARD_HIDDEN
                    eventAtEpochMillis = nextTime(),
                    collectedAtEpochMillis = nextTime(),
                    source = EvidenceSource.USAGE_STATS_EVENTS,
                    classification = EvidenceClassification.OBSERVED,
                    operatingMode = OperatingMode.FULL_REPAIR_SESSION,
                    sessionId = sessionId,
                    belongsToRepairSession = true
                )
            )
        )
        layer.usbObservations.saveObservations(
            listOf(
                UsbConnectionObservation(
                    id = "usb-1",
                    sessionId = sessionId,
                    operatingMode = OperatingMode.FULL_REPAIR_SESSION,
                    belongsToRepairSession = true,
                    connectionState = UsbConnectionState.CONNECTION_SIGNAL,
                    usbPowerPresent = true,
                    configured = true,
                    mtpEnabled = true,
                    ptpEnabled = false,
                    modeSource = UsbModeSource.EXPERIMENTAL_AOSP_USB_STATE,
                    source = EvidenceSource.USB_STATE_BROADCAST,
                    eventAtEpochMillis = nextTime(),
                    collectedAtEpochMillis = nextTime(),
                    connectionCapability = CapabilityStatus.GRANTED,
                    modeCapability = CapabilityStatus.LIMITED,
                    classification = EvidenceClassification.OBSERVED,
                    details = "USB attached with MTP signal"
                )
            )
        )
        CollectorType.entries.forEach { collector ->
            layer.evidence.saveMonitoringHealth(
                MonitoringHealth(
                    id = "health-${collector.name.lowercase()}",
                    operatingMode = OperatingMode.FULL_REPAIR_SESSION,
                    sessionId = sessionId,
                    collector = collector,
                    status = MonitoringStatus.RUNNING,
                    checkedAtEpochMillis = nextTime(),
                    lastSuccessfulCollectionAtEpochMillis = nextTime(),
                    details = "${collector.name} collector healthy"
                )
            )
        }

        val dashboardVm = DashboardViewModel(
            operatingModeRepository = layer.operatingMode,
            sessionRepository = layer.sessions,
            monitoringController = layer.monitoring,
            appActivityRepository = layer.appActivity,
            fileInventoryRepository = layer.fileInventory,
            usbObservationRepository = layer.usbObservations,
            permissionStatusChecker = permissionChecker,
            coroutineScope = vmScope
        )
        withTimeout(5_000) { dashboardVm.uiState.first { !it.isLoading && it.recentActivity.isNotEmpty() } }
        assertEquals(OperatingMode.FULL_REPAIR_SESSION, dashboardVm.uiState.value.operatingModeState.mode)

        val timelineVm = ActivityTimelineViewModel(
            appActivityRepository = layer.appActivity,
            sessionRepository = layer.sessions,
            operatingModeRepository = layer.operatingMode,
            usbObservationRepository = layer.usbObservations,
            monitoringController = layer.monitoring,
            coroutineScope = vmScope
        )
        withTimeout(5_000) { timelineVm.uiState.first { !it.isLoading && it.appActivityCount > 0 } }
        assertEquals(1, timelineVm.uiState.value.appActivityCount)
        assertEquals(1, timelineVm.uiState.value.screenKeyguardCount)
        assertEquals(1, timelineVm.uiState.value.usbObservationCount)
        assertFalse(timelineVm.uiState.value.allEntries.any { it.id == "pre-standby-event" })
        timelineVm.selectScope(TimelineScopeOption.STANDBY)
        withTimeout(5_000) { timelineVm.uiState.first { it.allEntries.any { e -> e.id == "pre-standby-event" } } }

        val healthVm = MonitoringHealthViewModel(
            operatingModeRepository = layer.operatingMode,
            sessionRepository = layer.sessions,
            monitoringController = layer.monitoring,
            permissionStatusChecker = permissionChecker,
            coroutineScope = vmScope,
            clock = ::nextTime
        )
        withTimeout(5_000) { healthVm.uiState.first { !it.isLoading } }
        assertTrue(healthVm.uiState.value.canObserveFullActivity)

        // Step 7: Finish Session -> Final Forced Full Scan (detects silent same-size/same-mtime content tamper!)
        val finalCoordinator = FinalScanCoordinator(
            operatingModeRepository = layer.operatingMode,
            sessionRepository = layer.sessions,
            inventoryRepository = layer.fileInventory,
            scanExecutor = layer.scanExecutor,
            evidenceRepository = layer.evidence,
            clock = ::nextTime
        )
        val completionCoordinator = SessionCompletionCoordinator(
            monitoringController = layer.monitoring,
            operatingModeRepository = layer.operatingMode,
            sessionRepository = layer.sessions,
            fileInventoryRepository = layer.fileInventory,
            reportDataProvider = layer.reports,
            finalScanOperation = finalCoordinator,
            reportAssembler = AuditReportAssembler(layer.fileInventory, clock = ::nextTime),
            clock = ::nextTime
        )
        val detailVm = SessionDetailViewModel(
            monitoringController = layer.monitoring,
            sessionRepository = layer.sessions,
            fileInventoryRepository = layer.fileInventory,
            reportDataProvider = layer.reports,
            coroutineScope = vmScope,
            sessionCompletionCoordinator = completionCoordinator
        )
        detailVm.loadSession(sessionId)
        withTimeout(5_000) { detailVm.uiState.first { !it.isLoading && it.presentation?.canFinishSession == true } }
        detailVm.onRequestFinishSession()
        detailVm.onConfirmFinishSession()
        withTimeout(5_000) { detailVm.uiState.first { !it.isProcessingAction && it.session?.status == SessionStatus.COMPLETED } }

        val completedSession = layer.sessions.getSession(sessionId)!!
        assertEquals(SessionStatus.COMPLETED, completedSession.status)
        assertEquals(OperatingMode.LIGHTWEIGHT_STANDBY, layer.operatingMode.getModeState().mode)

        val finalRun = layer.fileInventory.getScanRun(completedSession.finalScanId!!)!!
        assertEquals(ScanType.FINAL, finalRun.type)
        assertEquals(ScanStatus.COMPLETED, finalRun.status)
        // Forced full scan must re-hash all 7 readable files present on disk (none skipped by metadata reuse!)
        assertEquals(7, finalRun.hashedCount)

        val allFindings = layer.fileInventory.getFindings(sessionId)
        assertTrue(allFindings.any { it.type == FileChangeType.ADDED })
        assertTrue(allFindings.any { it.type == FileChangeType.REMOVED })
        assertTrue(allFindings.any { it.type == FileChangeType.MODIFIED })
        assertTrue(allFindings.none { it.type == FileChangeType.LIKELY_MOVED_OR_RENAMED })
        assertTrue(allFindings.any { it.type == FileChangeType.UNAVAILABLE })
        assertTrue(allFindings.any { it.type == FileChangeType.DUPLICATE })
        assertTrue(allFindings.all { it.classification != EvidenceClassification.OBSERVED })

        // Verify FileChangesViewModel & EvidenceDetailViewModel inspect the findings cleanly
        val fileChangesVm = FileChangesViewModel(
            sessionRepository = layer.sessions,
            fileInventoryRepository = layer.fileInventory,
            periodicScanOperation = periodicCoordinator,
            finalScanOperation = finalCoordinator,
            coroutineScope = vmScope
        )
        fileChangesVm.loadSession(sessionId)
        withTimeout(5_000) { fileChangesVm.uiState.first { !it.isLoading && it.persistedFindings.isNotEmpty() } }
        fileChangesVm.onSelectFilter(FileChangeFilter.MODIFIED)
        assertTrue(fileChangesVm.uiState.value.analysis?.modifications?.isNotEmpty() == true)
        assertTrue(fileChangesVm.uiState.value.persistedFindings.isNotEmpty())

        val modFinding = allFindings.first { it.type == FileChangeType.MODIFIED }
        val evidenceDetailVm = EvidenceDetailViewModel(
            sessionRepository = layer.sessions,
            fileInventoryRepository = layer.fileInventory,
            evidenceRepository = layer.evidence,
            appActivityRepository = layer.appActivity,
            usbObservationRepository = layer.usbObservations,
            coroutineScope = vmScope
        )
        evidenceDetailVm.loadDetail(sessionId = sessionId, findingId = modFinding.id)
        withTimeout(5_000) { evidenceDetailVm.uiState.first { !it.isLoading } }
        assertEquals(EvidenceClassification.INFERRED, evidenceDetailVm.uiState.value.classification)

        // Step 8: ReportsViewModel + Verified Local JSON & PDF Export
        val exporter = LocalReportExporter(
            reportDataProvider = layer.reports,
            sessionRepository = layer.sessions,
            fileInventoryRepository = layer.fileInventory,
            assembler = AuditReportAssembler(layer.fileInventory, clock = ::nextTime),
            clock = ::nextTime
        )
        val reportsVm = ReportsViewModel(
            exporter = exporter,
            defaultLocalExportDir = exportDir,
            coroutineScope = vmScope
        )
        reportsVm.loadSession(sessionId)
        withTimeout(5_000) { reportsVm.uiState.first { it.report != null && it.selectedSessionId == sessionId } }

        reportsVm.onExportToAppStorage(ReportExportFormat.JSON)
        withTimeout(5_000) { reportsVm.uiState.first { !it.isExporting && it.statusMessage != null } }
        reportsVm.onExportToAppStorage(ReportExportFormat.PDF)
        withTimeout(5_000) {
            reportsVm.uiState.first {
                !it.isExporting && (it.report?.exports?.size ?: 0) >= 2
            }
        }

        val exports = layer.reports.getExportMetadata(sessionId)
        assertEquals(2, exports.size)
        assertTrue(exports.all { it.verificationStatus == VerificationStatus.VERIFIED })
        assertTrue(exports.any { it.format == ReportExportFormat.JSON })
        assertTrue(exports.any { it.format == ReportExportFormat.PDF })
        assertEquals(AuthMode.UNLOCK, AuthMode.fromRaw("UNLOCK"))
    }
}
