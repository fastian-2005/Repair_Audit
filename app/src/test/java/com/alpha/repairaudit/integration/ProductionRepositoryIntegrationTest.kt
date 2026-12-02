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
import com.alpha.repairaudit.core.model.CapabilityId
import com.alpha.repairaudit.core.model.CapabilityRequest
import com.alpha.repairaudit.core.model.CapabilityStatus
import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.EvidenceSource
import com.alpha.repairaudit.core.model.FileChangeType
import com.alpha.repairaudit.core.model.MonitoringCommandResult
import com.alpha.repairaudit.core.model.MonitoringRejectionReason
import com.alpha.repairaudit.core.model.MonitoringStatus
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.OperatingModeState
import com.alpha.repairaudit.core.model.RecordScope
import com.alpha.repairaudit.core.model.RecoveryTrigger
import com.alpha.repairaudit.core.model.ReportCoverage
import com.alpha.repairaudit.core.model.ReportExportFormat
import com.alpha.repairaudit.core.model.RepairSession
import com.alpha.repairaudit.core.model.RecoveryOutcome
import com.alpha.repairaudit.core.model.ScanRun
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.model.StartRepairSessionRequest
import com.alpha.repairaudit.core.model.VerificationStatus
import com.alpha.repairaudit.core.model.WatchedApp
import com.alpha.repairaudit.data.local.AppDatabase
import com.alpha.repairaudit.data.local.ProductionDataLayer
import com.alpha.repairaudit.data.local.repository.RoomFileInventoryRepository
import com.alpha.repairaudit.monitoring.scheduling.MonitoringScheduleStatus
import com.alpha.repairaudit.monitoring.scheduling.MonitoringWorkScheduler
import com.alpha.repairaudit.monitoring.scheduling.RecoveryCheckpoint
import com.alpha.repairaudit.monitoring.scheduling.RecoveryCheckpointStore
import com.alpha.repairaudit.monitoring.scheduling.WorkScheduleSummary
import com.alpha.repairaudit.monitoring.scheduling.WorkScheduledMonitoringController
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
import com.alpha.repairaudit.reporting.AuditReportAssembler
import com.alpha.repairaudit.reporting.LocalExportResult
import com.alpha.repairaudit.reporting.LocalReportExporter
import com.alpha.repairaudit.reporting.SessionCompletionCoordinator
import com.alpha.repairaudit.reporting.SessionCompletionResult
import com.alpha.repairaudit.ui.permissions.PermissionStatusChecker
import com.alpha.repairaudit.ui.permissions.UsageAccessManager
import com.alpha.repairaudit.ui.sessions.FullSessionSetupViewModel
import com.alpha.repairaudit.ui.sessions.SessionDetailViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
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
import java.nio.file.Files
import java.util.UUID

/**
 * B10.1 – Production repository & controller integration tests backed by Member A's real
 * `AppDatabase` (Room in-memory), `DataStoreOperatingModeRepository`, `DefaultMonitoringController`,
 * and `ProductionDataLayer` wired to Member B's [PermissionStatusChecker], [LocalFileScanExecutor],
 * [PeriodicScanCoordinator], [FinalScanCoordinator], [SessionCompletionCoordinator], and
 * [AuditReportAssembler] / [LocalReportExporter].
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class ProductionRepositoryIntegrationTest {

    private lateinit var tempRoot: File
    private lateinit var docsDir: File
    private lateinit var exportDir: File
    private lateinit var database: AppDatabase
    private lateinit var dataStoreScope: CoroutineScope
    private lateinit var vmScope: CoroutineScope
    private lateinit var operatingModeDataStore: DataStore<Preferences>
    private var clockMillis = 1_750_000_000_000L

    private val docsTreeUri = "content://com.android.externalstorage.documents/tree/primary%3ADocs"
    private val revokedTreeUri = "content://com.android.externalstorage.documents/tree/primary%3ARevoked"

    @Before
    fun setUp() {
        val context: Context = RuntimeEnvironment.getApplication()
        tempRoot = Files.createTempDirectory("repair-audit-b10-prod").toFile()
        docsDir = File(tempRoot, "docs").apply { mkdirs() }
        exportDir = File(tempRoot, "exports").apply { mkdirs() }
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        vmScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        operatingModeDataStore = PreferenceDataStoreFactory.create(
            scope = dataStoreScope,
            produceFile = { File(tempRoot, "operating_mode.preferences_pb") }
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

    private fun buildFileMap(): Map<String, File> {
        val map = mutableMapOf<String, File>()
        docsDir.walkTopDown().filter { it.isFile }.forEach { file ->
            val rel = file.relativeTo(docsDir).invariantSeparatorsPath
            map["$docsTreeUri/document/${Uri.encode(rel)}"] = file
        }
        return map
    }

    private fun buildIntegrationHarness(
        safStatusByUri: Map<String, FolderAccessStatus> = mapOf(
            docsTreeUri to FolderAccessStatus.Accessible
        ),
        grantedMediaPermissions: Set<String> = setOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_AUDIO
        ),
        usageAccessAllowed: Boolean = true,
        failEnumeration: () -> Boolean = { false }
    ): Harness {
        val initialInventoryRepo = RoomFileInventoryRepository(database)
        val hasher = FileAccessAndHasher(
            openInputStream = { uri ->
                buildFileMap()[uri.toString()]?.let { FileInputStream(it) }
            },
            ioDispatcher = Dispatchers.Unconfined
        )
        val enumerator = DefaultSafFolderEnumerator(
            queryChildren = { treeUri, docId ->
                if (failEnumeration()) throw IllegalStateException("Simulated provider enumeration failure")
                val sub = if (docId.isBlank() || !docId.startsWith("dir:")) {
                    docsDir
                } else {
                    File(docsDir, docId.removePrefix("dir:"))
                }
                val children = sub.listFiles()?.sortedBy { it.name }.orEmpty()
                children.map { child ->
                    val rel = child.relativeTo(docsDir).invariantSeparatorsPath
                    val childUri = "$treeUri/document/${Uri.encode(rel)}"
                    EnumeratedFile(
                        documentUri = childUri,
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
            checkFolderAccess = { uri -> safStatusByUri[uri] ?: FolderAccessStatus.Accessible },
            resolveDisplayName = { "Documents" },
            enumerator = enumerator,
            fileHasher = hasher,
            ioDispatcher = Dispatchers.Unconfined
        )
        val mediaStoreAccessManager = MediaStoreAccessManager(
            checkPermission = { it in grantedMediaPermissions },
            queryCategory = { _, _ -> MediaStoreQueryResult(emptyList()) },
            fileHasher = hasher,
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined,
            mediaStoreConsistencyToken = { "test-version:1-generation:1" }
        )
        val permissionChecker = PermissionStatusChecker(
            usageAccessManager = UsageAccessManager(
                checkAppOpsMode = {
                    if (usageAccessAllowed) AppOpsManager.MODE_ALLOWED else AppOpsManager.MODE_ERRORED
                },
                checkManifestPermissionGranted = { usageAccessAllowed },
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
        val localExecutor = LocalFileScanExecutor(
            safFolderManager = safFolderManager,
            mediaStoreAccessManager = mediaStoreAccessManager,
            inventoryRepository = initialInventoryRepo,
            metadataCollector = FileMetadataCollector(),
            progressTracker = progressTracker,
            clock = ::nextTime
        )
        val layer = ProductionDataLayer(
            database = database,
            operatingModeDataStore = operatingModeDataStore,
            fileScanExecutor = localExecutor,
            capabilityProbe = permissionChecker,
            clock = ::nextTime,
            idFactory = { UUID.randomUUID().toString() },
            monitoringFactory = { integrationController(it, ::nextTime) }
        )
        val periodicCoordinator = PeriodicScanCoordinator(
            operatingModeRepository = layer.operatingMode,
            sessionRepository = layer.sessions,
            inventoryRepository = layer.fileInventory,
            scanExecutor = layer.scanExecutor,
            evidenceRepository = layer.evidence,
            clock = ::nextTime
        )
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
        return Harness(
            layer = layer,
            safFolderManager = safFolderManager,
            mediaStoreAccessManager = mediaStoreAccessManager,
            permissionChecker = permissionChecker,
            periodicCoordinator = periodicCoordinator,
            completionCoordinator = completionCoordinator
        )
    }

    private data class Harness(
        val layer: ProductionDataLayer,
        val safFolderManager: SafFolderManager,
        val mediaStoreAccessManager: MediaStoreAccessManager,
        val permissionChecker: PermissionStatusChecker,
        val periodicCoordinator: PeriodicScanCoordinator,
        val completionCoordinator: SessionCompletionCoordinator
    )

    @Test
    fun permissionStatusChecker_inspectRespectsSpecificTargetIdsAcrossProductionCapabilities() = runBlocking {
        val harness = buildIntegrationHarness(
            safStatusByUri = mapOf(
                docsTreeUri to FolderAccessStatus.Accessible,
                revokedTreeUri to FolderAccessStatus.PermissionRevoked("Revoked by owner")
            ),
            grantedMediaPermissions = setOf(Manifest.permission.READ_MEDIA_IMAGES)
        )
        val accessibleTarget = ScanTarget("saf-docs", ScanTargetType.SAF_FOLDER, "Docs", docsTreeUri)
        val revokedTarget = ScanTarget("saf-revoked", ScanTargetType.SAF_FOLDER, "Revoked", revokedTreeUri)
        harness.layer.fileInventory.replaceScanTargets(listOf(accessibleTarget, revokedTarget))

        val results = harness.layer.capabilities.checkAll(
            listOf(
                CapabilityRequest(CapabilityId.USAGE_ACCESS),
                CapabilityRequest(CapabilityId.SAF_FOLDER_ACCESS, "saf-docs"),
                CapabilityRequest(CapabilityId.SAF_FOLDER_ACCESS, "saf-revoked"),
                CapabilityRequest(CapabilityId.MEDIASTORE_ACCESS, "target-images"),
                CapabilityRequest(CapabilityId.MEDIASTORE_ACCESS, "target-video")
            )
        ).associateBy { it.capability to it.targetId }

        assertEquals(CapabilityStatus.GRANTED, results[CapabilityId.USAGE_ACCESS to null]?.status)
        assertEquals(CapabilityStatus.GRANTED, results[CapabilityId.SAF_FOLDER_ACCESS to "saf-docs"]?.status)
        assertEquals(CapabilityStatus.DENIED, results[CapabilityId.SAF_FOLDER_ACCESS to "saf-revoked"]?.status)
        assertEquals(CapabilityStatus.GRANTED, results[CapabilityId.MEDIASTORE_ACCESS to "target-images"]?.status)
        assertEquals(CapabilityStatus.DENIED, results[CapabilityId.MEDIASTORE_ACCESS to "target-video"]?.status)

        // Starting with revoked SAF target must be rejected cleanly by DefaultMonitoringController
        val rejected = harness.layer.monitoring.startFullRepairSession(
            StartRepairSessionRequest(
                watchedApps = emptyList(),
                scanTargets = listOf(revokedTarget)
            )
        ) as MonitoringCommandResult.Rejected
        assertEquals(MonitoringRejectionReason.MISSING_CAPABILITY, rejected.reason)
        assertTrue(CapabilityId.SAF_FOLDER_ACCESS in rejected.missingCapabilities)
    }

    @Test
    fun incompleteBaselineAndRetryKeepSessionPreparingAndDoNotScheduleSessionWork() = runBlocking {
        val harness = buildIntegrationHarness(failEnumeration = { true })
        val scheduler = RecordingMonitoringWorkScheduler()
        val controller = WorkScheduledMonitoringController(
            delegate = harness.layer.monitoring,
            modes = harness.layer.operatingMode,
            sessions = harness.layer.sessions,
            evidence = harness.layer.evidence,
            workScheduler = scheduler,
            checkpointStore = InMemoryRecoveryCheckpointStore(),
            clock = ::nextTime
        )
        val target = ScanTarget("saf-preparing", ScanTargetType.SAF_FOLDER, "Documents", docsTreeUri)
        harness.layer.fileInventory.replaceScanTargets(listOf(target))

        assertTrue(controller.startLightweightStandby() is MonitoringCommandResult.Success)
        val started = controller.startFullRepairSession(
            StartRepairSessionRequest(emptyList(), listOf(target), periodicScanIntervalMinutes = 15L)
        ) as MonitoringCommandResult.Success
        val sessionId = started.session!!.id

        assertEquals(OperatingMode.LIGHTWEIGHT_STANDBY, started.modeState.mode)
        assertEquals(SessionStatus.PREPARING, started.session?.status)
        assertEquals(null, started.session?.startedAtEpochMillis)
        assertTrue(scheduler.standbyScheduled)
        assertEquals(0, scheduler.periodicScheduleCalls)
        assertEquals(0, scheduler.cancelStandbyCalls)

        val retried = controller.continuePartialBaselineAfterOwnerConfirmation(sessionId, true)
            as MonitoringCommandResult.Success
        assertEquals(OperatingMode.LIGHTWEIGHT_STANDBY, retried.modeState.mode)
        assertEquals(SessionStatus.PREPARING, retried.session?.status)
        assertEquals(null, retried.session?.startedAtEpochMillis)
        assertTrue(scheduler.standbyScheduled)
        assertEquals(0, scheduler.periodicScheduleCalls)
        assertEquals(0, scheduler.cancelStandbyCalls)
        val baselineRuns = harness.layer.fileInventory.getScans(sessionId)
        assertTrue("No incomplete baseline may be complete: ${baselineRuns.map { it.status }}",
            baselineRuns.none { it.isCompleteSelectedScope })

        assertTrue(harness.layer.operatingMode.updateOperatingMode(
            OperatingMode.LIGHTWEIGHT_STANDBY,
            null,
            OperatingMode.FULL_REPAIR_SESSION,
            sessionId,
            nextTime()
        ))
        val recovery = controller.recover(RecoveryTrigger.PROCESS_RESTART)
        assertEquals(OperatingMode.LIGHTWEIGHT_STANDBY, recovery.modeState.mode)
        assertEquals(SessionStatus.PREPARING, harness.layer.sessions.getSession(sessionId)?.status)
        assertTrue(harness.layer.evidence.getMonitoringGaps(RecordScope.Session(sessionId)).isEmpty())
        assertEquals(0, scheduler.periodicScheduleCalls)
        assertTrue(scheduler.standbyScheduled)
    }

    @Test
    fun completeRetryActivatesOnlyAfterBaselineCompletesThenSchedulesSessionWork() = runBlocking {
        var failFirstEnumeration = true
        val harness = buildIntegrationHarness(
            failEnumeration = {
                if (failFirstEnumeration) {
                    failFirstEnumeration = false
                    true
                } else false
            }
        )
        val scheduler = RecordingMonitoringWorkScheduler()
        val controller = WorkScheduledMonitoringController(
            delegate = harness.layer.monitoring,
            modes = harness.layer.operatingMode,
            sessions = harness.layer.sessions,
            evidence = harness.layer.evidence,
            workScheduler = scheduler,
            checkpointStore = InMemoryRecoveryCheckpointStore(),
            clock = ::nextTime
        )
        val target = ScanTarget("saf-retry-complete", ScanTargetType.SAF_FOLDER, "Documents", docsTreeUri)
        harness.layer.fileInventory.replaceScanTargets(listOf(target))
        controller.startLightweightStandby()

        val started = controller.startFullRepairSession(
            StartRepairSessionRequest(emptyList(), listOf(target), periodicScanIntervalMinutes = 15L)
        ) as MonitoringCommandResult.Success
        assertEquals(OperatingMode.LIGHTWEIGHT_STANDBY, started.modeState.mode)
        assertEquals(SessionStatus.PREPARING, started.session?.status)
        assertEquals(0, scheduler.periodicScheduleCalls)

        val retried = controller.continuePartialBaselineAfterOwnerConfirmation(started.session!!.id, true)
            as MonitoringCommandResult.Success
        assertEquals(OperatingMode.FULL_REPAIR_SESSION, retried.modeState.mode)
        assertEquals(SessionStatus.ACTIVE, retried.session?.status)
        assertNotNull(retried.session?.startedAtEpochMillis)
        assertFalse(scheduler.standbyScheduled)
        assertEquals(1, scheduler.periodicScheduleCalls)
        assertEquals(started.session?.id, scheduler.periodicSessionId)
    }

    @Test
    fun fullProductionLifecycle_withRoomDataStoreAndCoordinators_completesAndExportsAccurately() = runBlocking {
        val harness = buildIntegrationHarness()

        // Seed real files on disk before baseline scan
        File(docsDir, "contract.txt").writeText("Original contract v1")
        File(docsDir, "receipt.txt").writeText("Technician note initial")
        File(docsDir, "photo_to_delete.png").writeText("PNGDATA-DELETE-ME")

        val docsTarget = ScanTarget("saf-docs", ScanTargetType.SAF_FOLDER, "Docs", docsTreeUri)
        harness.layer.fileInventory.replaceScanTargets(listOf(docsTarget))

        // 1. Enable Lightweight Standby and persist a Standby-only event (must stay excluded from repair report)
        val standbyStarted = harness.layer.monitoring.startLightweightStandby()
        assertTrue(standbyStarted is MonitoringCommandResult.Success)
        assertEquals(OperatingMode.LIGHTWEIGHT_STANDBY, harness.layer.operatingMode.getModeState().mode)

        harness.layer.appActivity.saveEvents(
            listOf(
                AppActivityEvent(
                    id = "standby-evt-1",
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

        // 2. Start Full Repair Session through FullSessionSetupViewModel connected to ProductionDataLayer
        val setupVm = FullSessionSetupViewModel(
            monitoringController = harness.layer.monitoring,
            operatingModeRepository = harness.layer.operatingMode,
            sessionRepository = harness.layer.sessions,
            appActivityRepository = harness.layer.appActivity,
            permissionStatusChecker = harness.permissionChecker,
            safFolderManager = harness.safFolderManager,
            mediaStoreAccessManager = harness.mediaStoreAccessManager,
            coroutineScope = vmScope,
            scanConfigurationManager = ScanConfigurationManager(harness.layer.fileInventory),
            clock = ::nextTime,
            appVersion = "1.0-test"
        )
        // Wait for async DataStore setup load to complete
        withTimeout(5_000) {
            setupVm.uiState.first { !it.isLoading && it.safFolders.isNotEmpty() }
        }
        // Folders are never pre-selected; the owner ticks each one explicitly.
        setupVm.uiState.value.safFolders.forEach { setupVm.onToggleSafTarget(it.target.id) }
        // Restrict selection to docsTarget only so MediaStore mock targets aren't mixed
        setupVm.uiState.value.mediaTargets.filter { it.isSelected }.forEach {
            setupVm.onToggleMediaTarget(it.category)
        }
        setupVm.onAcknowledgeSetupLimitationsChanged(true)
        setupVm.onRequestSessionConfirmation()
        assertTrue(setupVm.uiState.value.isConfirmationDialogVisible)
        setupVm.onConfirmStartFullSession()
        withTimeout(5_000) {
            setupVm.uiState.first { !it.isStarting && it.currentSession != null }
        }

        val createdSession = setupVm.uiState.value.currentSession
        assertNotNull(createdSession)
        val sessionId = createdSession!!.id
        assertEquals(SessionStatus.ACTIVE, createdSession.status)
        assertNotNull(createdSession.baselineScanId)
        assertNotNull(createdSession.deviceObservationId)
        assertNotNull(createdSession.initialPermissionSnapshotId)
        assertTrue(createdSession.configuration.standbyEnabledBeforeSession)
        assertEquals(OperatingMode.FULL_REPAIR_SESSION, harness.layer.operatingMode.getModeState().mode)

        val baselineItems = harness.layer.fileInventory.getFileItems(createdSession.baselineScanId!!)
        assertEquals(3, baselineItems.size)

        // 3. Record Full-session activity & mutate files on disk during repair
        harness.layer.appActivity.saveEvents(
            listOf(
                AppActivityEvent(
                    id = "session-evt-1",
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
                )
            )
        )

        // Modify contract, rename receipt -> receipt_renamed, delete photo_to_delete, add suspicious APK
        File(docsDir, "contract.txt").writeText("Modified contract v2")
        File(docsDir, "receipt.txt").renameTo(File(docsDir, "receipt_renamed.txt"))
        File(docsDir, "photo_to_delete.png").delete()
        File(docsDir, "remote_helper.apk").writeText("APK-BINARY-PAYLOAD")

        // Run periodic scan twice (verifies incremental stats + Room idempotency on repeated finding IDs)
        val periodic1 = harness.periodicCoordinator.runPeriodicScan(sessionId) as PeriodicScanOutcome.Executed
        assertEquals(ScanStatus.COMPLETED, periodic1.scanResult.run.status)
        assertEquals(3, periodic1.scanResult.items.size)
        val periodic2 = harness.periodicCoordinator.runPeriodicScan(sessionId) as PeriodicScanOutcome.Executed
        assertEquals(ScanStatus.COMPLETED, periodic2.scanResult.run.status)
        assertTrue((periodic2.incrementalStats?.reusedHashCount ?: 0) >= 3)

        // 4. Finish & finalize session through SessionDetailViewModel wired to SessionCompletionCoordinator
        val detailVm = SessionDetailViewModel(
            monitoringController = harness.layer.monitoring,
            sessionRepository = harness.layer.sessions,
            fileInventoryRepository = harness.layer.fileInventory,
            reportDataProvider = harness.layer.reports,
            coroutineScope = vmScope,
            sessionCompletionCoordinator = harness.completionCoordinator
        )
        detailVm.loadSession(sessionId)
        withTimeout(5_000) {
            detailVm.uiState.first { !it.isLoading && it.presentation?.canFinishSession == true }
        }
        detailVm.onRequestFinishSession()
        detailVm.onConfirmFinishSession()
        withTimeout(5_000) {
            detailVm.uiState.first { !it.isProcessingAction && it.session?.status == SessionStatus.COMPLETED }
        }

        val finishedSession = harness.layer.sessions.getSession(sessionId)!!
        assertEquals(SessionStatus.COMPLETED, finishedSession.status)
        assertNotNull(finishedSession.finalScanId)
        assertNotNull(finishedSession.reportId)
        assertEquals(OperatingMode.LIGHTWEIGHT_STANDBY, harness.layer.operatingMode.getModeState().mode)

        val findings = harness.layer.fileInventory.getFindings(sessionId)
        assertTrue(findings.any { it.type == FileChangeType.MODIFIED })
        assertTrue(findings.none { it.type == FileChangeType.LIKELY_MOVED_OR_RENAMED })
        assertTrue(findings.any { it.type == FileChangeType.UNAVAILABLE })
        assertTrue(findings.any { it.type == FileChangeType.REMOVED })
        assertTrue(findings.any { it.type == FileChangeType.ADDED })

        // 5. Assemble & export report via LocalReportExporter and verify strict Standby exclusion
        val exporter = LocalReportExporter(
            reportDataProvider = harness.layer.reports,
            sessionRepository = harness.layer.sessions,
            fileInventoryRepository = harness.layer.fileInventory,
            assembler = AuditReportAssembler(harness.layer.fileInventory, clock = ::nextTime),
            clock = ::nextTime
        )
        val exportResult = exporter.exportToLocalAppStorage(
            sessionId = sessionId,
            format = ReportExportFormat.JSON,
            baseDirectory = exportDir
        ) as LocalExportResult.Success

        val document = exporter.getReport(sessionId)!!
        assertEquals(VerificationStatus.VERIFIED, exportResult.metadata.verificationStatus)
        assertNotNull(exportResult.metadata.sha256)
        assertEquals(1, document.appActivity.totalEvents)
        assertEquals("session-evt-1", document.appActivity.events.single().id)
        assertEquals(ReportCoverage.COMPLETE_SELECTED_SCOPE, document.overview.fileScopeCoverage)
        assertNotNull(document.overview.deviceObservedAtEpochMillis)
        assertTrue(File(URI(exportResult.metadata.destinationUri!!)).exists())
    }

    @Test
    fun recoveryAndAwaitingFinalScanFinalization_recoverCleanlyOnProductionRepositories() = runBlocking {
        val harness = buildIntegrationHarness()
        File(docsDir, "notes.txt").writeText("baseline notes")
        val docsTarget = ScanTarget("saf-docs", ScanTargetType.SAF_FOLDER, "Docs", docsTreeUri)
        harness.layer.fileInventory.replaceScanTargets(listOf(docsTarget))

        val started = harness.layer.monitoring.startFullRepairSession(
            StartRepairSessionRequest(
                watchedApps = listOf(WatchedApp("com.android.settings", "Settings")),
                scanTargets = listOf(docsTarget)
            )
        ) as MonitoringCommandResult.Success
        val sessionId = started.session!!.id

        // Simulate process restart while ACTIVE -> INTERRUPTED + MonitoringGap
        val baselineId = started.session?.baselineScanId
        val recoveryOutcome = harness.layer.monitoring.recover(RecoveryTrigger.PROCESS_RESTART)
        val interrupted = harness.layer.sessions.getSession(sessionId)
        assertEquals(SessionStatus.INTERRUPTED, interrupted?.status)
        assertEquals(baselineId, interrupted?.baselineScanId)
        assertFalse(recoveryOutcome.gapIds.isEmpty())
        assertTrue(harness.layer.evidence.getMonitoringGaps(RecordScope.Session(sessionId))
            .single().details.orEmpty().contains("missed activity was not reconstructed"))

        // End session via MonitoringController (puts into AWAITING_FINAL_SCAN), then finalize later
        val ended = harness.layer.monitoring.endFullRepairSession(sessionId) as MonitoringCommandResult.Success
        assertEquals(SessionStatus.AWAITING_FINAL_SCAN, ended.session?.status)

        // Recovery while AWAITING_FINAL_SCAN preserves FULL_REPAIR_SESSION & awaiting state
        harness.layer.monitoring.recover(RecoveryTrigger.PROCESS_RESTART)
        assertEquals(SessionStatus.AWAITING_FINAL_SCAN, harness.layer.sessions.getSession(sessionId)?.status)
        assertEquals(OperatingMode.FULL_REPAIR_SESSION, harness.layer.operatingMode.getModeState().mode)

        // Owner finalizes pending report via SessionCompletionCoordinator
        val finalized = harness.completionCoordinator.finalizeAwaitingSession(sessionId)
            as SessionCompletionResult.Completed
        assertEquals(SessionStatus.COMPLETED, finalized.session.status)
        assertEquals(OperatingMode.INACTIVE, harness.layer.operatingMode.getModeState().mode)
        assertEquals(1, harness.layer.evidence.getMonitoringGaps(RecordScope.Session(sessionId)).size)
    }

    private class RecordingMonitoringWorkScheduler : MonitoringWorkScheduler {
        var standbyScheduled = false
            private set
        var periodicScheduleCalls = 0
            private set
        var cancelStandbyCalls = 0
            private set
        var periodicSessionId: String? = null
            private set

        override suspend fun scheduleStandby() {
            standbyScheduled = true
        }

        override suspend fun cancelStandby() {
            cancelStandbyCalls += 1
            standbyScheduled = false
        }

        override suspend fun schedulePeriodicFileScan(sessionId: String, intervalMinutes: Long) {
            periodicScheduleCalls += 1
            periodicSessionId = sessionId
        }

        override suspend fun cancelPeriodicFileScan() {
            periodicSessionId = null
        }

        override suspend fun syncWithState(
            modeState: OperatingModeState,
            currentSession: RepairSession?
        ) {
            when (modeState.mode) {
                OperatingMode.INACTIVE -> {
                    cancelStandby()
                    cancelPeriodicFileScan()
                }
                OperatingMode.LIGHTWEIGHT_STANDBY -> {
                    cancelPeriodicFileScan()
                    scheduleStandby()
                }
                OperatingMode.FULL_REPAIR_SESSION -> {
                    cancelStandby()
                    if (currentSession != null &&
                        currentSession.id == modeState.sessionId &&
                        currentSession.status in setOf(SessionStatus.ACTIVE, SessionStatus.INTERRUPTED)
                    ) {
                        currentSession.configuration.periodicScanIntervalMinutes?.let {
                            schedulePeriodicFileScan(currentSession.id, it)
                        } ?: cancelPeriodicFileScan()
                    } else {
                        cancelPeriodicFileScan()
                    }
                }
            }
        }

        override fun observeScheduleStatus(): Flow<MonitoringScheduleStatus> =
            flowOf(getSummary())

        override suspend fun getScheduleStatus(): MonitoringScheduleStatus = getSummary()

        private fun getSummary() = MonitoringScheduleStatus(
            standbyWork = WorkScheduleSummary(isScheduled = standbyScheduled),
            periodicFileScanWork = WorkScheduleSummary(
                isScheduled = periodicSessionId != null,
                scheduledSessionId = periodicSessionId
            )
        )
    }

    private class InMemoryRecoveryCheckpointStore : RecoveryCheckpointStore {
        private val checkpoint = MutableStateFlow(RecoveryCheckpoint())

        override fun observeCheckpoint(): Flow<RecoveryCheckpoint> = checkpoint.asStateFlow()
        override suspend fun getCheckpoint(): RecoveryCheckpoint = checkpoint.value
        override suspend fun recordObservedBootCount(bootCount: Int) {
            checkpoint.value = checkpoint.value.copy(lastObservedBootCount = bootCount)
        }
        override suspend fun recordSessionRecovered(
            sessionId: String,
            status: SessionStatus,
            bootCount: Int
        ) {
            checkpoint.value = checkpoint.value.copy(
                lastRecoveredSessionId = sessionId,
                lastRecoveredSessionStatus = status.name,
                lastRecoveredBootCount = bootCount
            )
        }
        override suspend fun clearSessionRecovery(sessionId: String) {
            if (checkpoint.value.lastRecoveredSessionId == sessionId) {
                checkpoint.value = checkpoint.value.copy(
                    lastRecoveredSessionId = null,
                    lastRecoveredSessionStatus = null,
                    lastRecoveredBootCount = -1
                )
            }
        }
        override suspend fun recordStandbyBootRecovered(bootCount: Int) {
            checkpoint.value = checkpoint.value.copy(lastStandbyBootCountRecovered = bootCount)
        }
        override suspend fun setScheduledPeriodicScanMetadata(sessionId: String, intervalMinutes: Long) {
            checkpoint.value = checkpoint.value.copy(
                scheduledPeriodicSessionId = sessionId,
                scheduledPeriodicIntervalMinutes = intervalMinutes
            )
        }
        override suspend fun clearScheduledPeriodicScanMetadata() {
            checkpoint.value = checkpoint.value.copy(
                scheduledPeriodicSessionId = null,
                scheduledPeriodicIntervalMinutes = null
            )
        }
    }

    private companion object {
        fun URI(raw: String): java.net.URI = java.net.URI.create(raw)
    }
}
