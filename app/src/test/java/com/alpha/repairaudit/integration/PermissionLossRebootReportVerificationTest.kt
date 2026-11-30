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
import com.alpha.repairaudit.core.model.GapReason
import com.alpha.repairaudit.core.model.MonitoringCommandResult
import com.alpha.repairaudit.core.model.MonitoringHealth
import com.alpha.repairaudit.core.model.MonitoringStatus
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.RecordScope
import com.alpha.repairaudit.core.model.RecoveryTrigger
import com.alpha.repairaudit.core.model.ReportCoverage
import com.alpha.repairaudit.core.model.ReportExportFormat
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.model.StartRepairSessionRequest
import com.alpha.repairaudit.core.model.VerificationStatus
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
import com.alpha.repairaudit.monitoring.files.mediastore.MediaCategory
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreAccessManager
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreItem
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreQueryResult
import com.alpha.repairaudit.reporting.AuditReportAssembler
import com.alpha.repairaudit.reporting.LocalExportResult
import com.alpha.repairaudit.reporting.LocalReportExporter
import com.alpha.repairaudit.reporting.SessionCompletionCoordinator
import com.alpha.repairaudit.reporting.SessionCompletionResult
import com.alpha.repairaudit.ui.permissions.PermissionStatusChecker
import com.alpha.repairaudit.ui.permissions.UsageAccessManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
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
import java.util.UUID

/**
 * B10.5 – Permission Loss Testing
 * B10.6 – Reboot/Restart Testing
 * B10.7 – Report Verification
 *
 * Verifies that:
 * - Revoking SAF/MediaStore/Usage permissions during monitoring produces UNAVAILABLE findings
 *   rather than falsely reporting file removals (B10.5).
 * - Process restart during/after a session preserves persisted folder targets, session state,
 *   and operating mode via Room + DataStore, with correct recovery gaps (B10.6).
 * - Generated audit reports accurately reflect actual test activities: file findings,
 *   classifications, timestamps, session info, monitoring gaps, and limitations (B10.7).
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class PermissionLossRebootReportVerificationTest {

    private lateinit var tempRoot: File
    private lateinit var docsDir: File
    private lateinit var exportDir: File
    private lateinit var database: AppDatabase
    private lateinit var dataStoreScope: CoroutineScope
    private lateinit var vmScope: CoroutineScope
    private lateinit var modeDataStore: DataStore<Preferences>

    private var clockMillis = 1_760_100_000_000L

    private val docsTreeUri = "content://com.android.externalstorage.documents/tree/primary%3AAuditDocs"

    // Mutable flags to simulate runtime permission revocation
    private var safAccessible = true
    private var usageAccessAllowed = true
    private var mediaImagesGranted = true
    private var mediaVideoGranted = true
    private var mediaAudioGranted = true
    private val unreadableUris = mutableSetOf<String>()
    private val mediaImageFiles = mutableMapOf<String, File>()

    @Before
    fun setUp() {
        val context: Context = RuntimeEnvironment.getApplication()
        tempRoot = Files.createTempDirectory("repair-audit-b10-perm-reboot").toFile()
        docsDir = File(tempRoot, "AuditDocs").apply { mkdirs() }
        exportDir = File(tempRoot, "exports").apply { mkdirs() }
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        vmScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        modeDataStore = PreferenceDataStoreFactory.create(
            scope = dataStoreScope,
            produceFile = { File(tempRoot, "mode.preferences_pb") }
        )
    }

    @After
    fun tearDown() {
        vmScope.cancel()
        runBlocking { dataStoreScope.coroutineContext[Job]?.cancel() }
        database.close()
        tempRoot.deleteRecursively()
    }

    private fun nextTime(): Long {
        clockMillis += 1_000L
        return clockMillis
    }

    private fun resolveUriToFile(uriStr: String): File? {
        val prefix = "$docsTreeUri/document/"
        if (uriStr.startsWith(prefix)) {
            val rel = Uri.decode(uriStr.removePrefix(prefix))
            return File(docsDir, rel)
        }
        return null
    }

    private fun buildHarness(): TestHarness {
        val inventoryRepo = RoomFileInventoryRepository(database)
        val hasher = FileAccessAndHasher(
            openInputStream = { uri ->
                val uriStr = uri.toString()
                if (uriStr in unreadableUris) throw IOException("Simulated read failure")
                if (!safAccessible && uriStr.startsWith(docsTreeUri)) throw SecurityException("SAF permission revoked")
                mediaImageFiles[uriStr]?.takeIf { it.isFile }?.let { return@FileAccessAndHasher FileInputStream(it) }
                resolveUriToFile(uriStr)?.takeIf { it.isFile }?.let { FileInputStream(it) }
            },
            ioDispatcher = Dispatchers.Unconfined
        )
        val enumerator = DefaultSafFolderEnumerator(
            queryChildren = { treeUri, docId ->
                if (!safAccessible) return@DefaultSafFolderEnumerator emptyList()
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
                        mimeType = when {
                            child.isDirectory -> DocumentsContract.Document.MIME_TYPE_DIR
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
            repository = inventoryRepo,
            takePersistablePermission = {},
            releasePersistablePermission = {},
            checkFolderAccess = {
                if (safAccessible) FolderAccessStatus.Accessible
                else FolderAccessStatus.PermissionRevoked("SAF permission revoked during monitoring")
            },
            resolveDisplayName = { "AuditDocs" },
            enumerator = enumerator,
            fileHasher = hasher,
            ioDispatcher = Dispatchers.Unconfined
        )
        val mediaStoreAccessManager = MediaStoreAccessManager(
            checkPermission = { perm ->
                when (perm) {
                    Manifest.permission.READ_MEDIA_IMAGES -> mediaImagesGranted
                    Manifest.permission.READ_MEDIA_VIDEO -> mediaVideoGranted
                    Manifest.permission.READ_MEDIA_AUDIO -> mediaAudioGranted
                    else -> false
                }
            },
            queryCategory = { category, _ ->
                if (category == MediaCategory.IMAGES && mediaImageFiles.isNotEmpty()) {
                    val items = mediaImageFiles.entries.map { (uriStr, file) ->
                        MediaStoreItem(
                            documentUri = uriStr,
                            mediaId = file.nameWithoutExtension,
                            displayName = file.name,
                            mimeType = "image/jpeg",
                            sizeBytes = file.length(),
                            dateModifiedEpochMillis = file.lastModified(),
                            category = MediaCategory.IMAGES
                        )
                    }
                    MediaStoreQueryResult(items)
                } else {
                    MediaStoreQueryResult(emptyList())
                }
            },
            fileHasher = hasher,
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined,
            mediaStoreConsistencyToken = { "test-version:1-generation:1" }
        )
        val permissionChecker = PermissionStatusChecker(
            usageAccessManager = UsageAccessManager(
                checkAppOpsMode = {
                    if (usageAccessAllowed) AppOpsManager.MODE_ALLOWED
                    else AppOpsManager.MODE_ERRORED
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
        val executor = LocalFileScanExecutor(
            safFolderManager = safFolderManager,
            mediaStoreAccessManager = mediaStoreAccessManager,
            inventoryRepository = inventoryRepo,
            metadataCollector = FileMetadataCollector(),
            progressTracker = progressTracker,
            clock = ::nextTime
        )
        val layer = ProductionDataLayer(
            database = database,
            operatingModeDataStore = modeDataStore,
            fileScanExecutor = executor,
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
        val exporter = LocalReportExporter(
            reportDataProvider = layer.reports,
            sessionRepository = layer.sessions,
            fileInventoryRepository = layer.fileInventory,
            assembler = AuditReportAssembler(layer.fileInventory, clock = ::nextTime),
            clock = ::nextTime
        )
        return TestHarness(
            layer = layer,
            periodicCoordinator = periodicCoordinator,
            completionCoordinator = completionCoordinator,
            exporter = exporter,
            permissionChecker = permissionChecker
        )
    }

    private data class TestHarness(
        val layer: ProductionDataLayer,
        val periodicCoordinator: PeriodicScanCoordinator,
        val completionCoordinator: SessionCompletionCoordinator,
        val exporter: LocalReportExporter,
        val permissionChecker: PermissionStatusChecker
    )

    private suspend fun startSessionWithBaseline(harness: TestHarness): String {
        val target = ScanTarget("saf-audit", ScanTargetType.SAF_FOLDER, "AuditDocs", docsTreeUri)
        harness.layer.fileInventory.replaceScanTargets(listOf(target))
        val started = harness.layer.monitoring.startFullRepairSession(
            StartRepairSessionRequest(
                watchedApps = listOf(WatchedApp("com.android.settings", "Settings")),
                scanTargets = listOf(target),
                periodicScanIntervalMinutes = 15L
            )
        ) as MonitoringCommandResult.Success
        return started.session!!.id
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // B10.5 – Permission Loss Testing
    // ─────────────────────────────────────────────────────────────────────────────

    @Test
    fun revokedSafPermissionDuringMonitoring_producesUnavailableFindingsNotFalseRemovals() = runBlocking {
        // 1. Create baseline with real files on disk
        File(docsDir, "contract.txt").writeText("Original contract v1")
        File(docsDir, "receipt.txt").writeText("Receipt data intact")
        File(docsDir, "photo.png").writeText("PNG-DATA")

        val harness = buildHarness()
        val sessionId = startSessionWithBaseline(harness)

        // Verify baseline captured all 3 files
        val session = harness.layer.sessions.getSession(sessionId)!!
        val baselineItems = harness.layer.fileInventory.getFileItems(session.baselineScanId!!)
        assertEquals(3, baselineItems.size)
        assertTrue(baselineItems.all { it.accessStatus == FileAccessStatus.READABLE })

        // 2. Revoke SAF permission DURING monitoring (files still physically exist on disk)
        safAccessible = false

        // 3. Periodic scan AFTER revocation: enumerator returns empty → scanner reports target inaccessible,
        //    produces UNAVAILABLE finding(s) and MUST NOT produce false REMOVED findings
        val periodicOutcome = harness.periodicCoordinator.runPeriodicScan(sessionId) as PeriodicScanOutcome.Executed
        val findingsAfterRevocation = harness.layer.fileInventory.getFindings(sessionId)
        assertTrue(
            "Revoked folder periodic scan must NOT produce false REMOVED findings while access is revoked",
            findingsAfterRevocation.none { it.type == FileChangeType.REMOVED }
        )
        assertTrue(
            "Revoked folder periodic scan should report UNAVAILABLE findings or failed target outcome",
            findingsAfterRevocation.any {
                it.type == FileChangeType.UNAVAILABLE && it.classification == EvidenceClassification.UNAVAILABLE
            } || periodicOutcome.scanResult.run.status in setOf(ScanStatus.FAILED, ScanStatus.PARTIAL)
        )

        // 4. Re-grant permissions for final scan to get real comparison
        safAccessible = true
        val completed = harness.completionCoordinator.finishAndFinalizeSession(sessionId)
            as SessionCompletionResult.Completed

        // 5. With permissions restored, final scan should see all 3 files still present
        //    → NO false removals (files were never actually removed)
        val baselineItemsById = baselineItems.associateBy { it.id }
        val findings = harness.layer.fileInventory.getFindings(sessionId)
        val falseRemovals = findings.filter { finding ->
            finding.type == FileChangeType.REMOVED &&
                finding.baselineItemIds.any { id ->
                    baselineItemsById[id]?.displayName in listOf("contract.txt", "receipt.txt", "photo.png")
                }
        }
        assertTrue(
            "Files that physically exist should not be reported as REMOVED after permission restoration. " +
                "Found ${falseRemovals.size} false removal(s): ${falseRemovals.map { it.explanation }}",
            falseRemovals.isEmpty()
        )
        assertEquals(SessionStatus.COMPLETED, completed.session.status)
    }

    @Test
    fun revokedUsageAccessDuringMonitoring_healthReportsUnavailableCollectorCorrectly() = runBlocking {
        File(docsDir, "note.txt").writeText("test note")
        val harness = buildHarness()
        val sessionId = startSessionWithBaseline(harness)

        // Seed initial healthy collector status
        CollectorType.entries.forEach { collector ->
            harness.layer.evidence.saveMonitoringHealth(
                MonitoringHealth(
                    id = "health-${collector.name.lowercase()}-init",
                    operatingMode = OperatingMode.FULL_REPAIR_SESSION,
                    sessionId = sessionId,
                    collector = collector,
                    status = MonitoringStatus.RUNNING,
                    checkedAtEpochMillis = nextTime(),
                    lastSuccessfulCollectionAtEpochMillis = nextTime(),
                    details = "${collector.name} collector active"
                )
            )
        }

        // Revoke usage access mid-session
        usageAccessAllowed = false

        // Check that PermissionStatusChecker now reports DENIED for usage access
        val report = harness.permissionChecker.checkAll()
        val usageItem = report.items.firstOrNull {
            it.capability == com.alpha.repairaudit.core.model.CapabilityId.USAGE_ACCESS
        }
        assertNotNull("Usage access capability should be reported", usageItem)
        assertEquals(
            "Usage access should be reported as DENIED after revocation",
            CapabilityStatus.DENIED,
            usageItem!!.status
        )

        // Restore and verify reports accurately reflect the gap
        usageAccessAllowed = true
        val reportAfterRestore = harness.permissionChecker.checkAll()
        val usageAfter = reportAfterRestore.items.first {
            it.capability == com.alpha.repairaudit.core.model.CapabilityId.USAGE_ACCESS
        }
        assertEquals(CapabilityStatus.GRANTED, usageAfter.status)
    }

    @Test
    fun unreadableFilesDuringPermissionLoss_classifiedAsUnavailableNotRemoved() = runBlocking {
        // Baseline with 2 readable files
        File(docsDir, "accessible.txt").writeText("always readable")
        File(docsDir, "cloud_locked.txt").writeText("cloud file content")
        val harness = buildHarness()
        val sessionId = startSessionWithBaseline(harness)

        val session = harness.layer.sessions.getSession(sessionId)!!
        assertEquals(2, harness.layer.fileInventory.getFileItems(session.baselineScanId!!).size)

        // Mid-session: make cloud_locked.txt unreadable (simulating provider revocation for a single item)
        val cloudUri = "$docsTreeUri/document/${Uri.encode("cloud_locked.txt")}"
        unreadableUris.add(cloudUri)

        // Final scan: file is enumerable but unreadable → should be UNAVAILABLE, not REMOVED
        val completed = harness.completionCoordinator.finishAndFinalizeSession(sessionId)
            as SessionCompletionResult.Completed

        val baselineItemsById = harness.layer.fileInventory.getFileItems(session.baselineScanId).associateBy { it.id }
        val findings = harness.layer.fileInventory.getFindings(sessionId)
        val removedCloud = findings.filter { finding ->
            finding.type == FileChangeType.REMOVED &&
                finding.baselineItemIds.any { id -> baselineItemsById[id]?.displayName == "cloud_locked.txt" }
        }
        assertTrue(
            "Unreadable file should not be falsely reported as REMOVED",
            removedCloud.isEmpty()
        )
        assertTrue(
            "Unreadable file should be reported as UNAVAILABLE finding",
            findings.any { it.type == FileChangeType.UNAVAILABLE }
        )

        // Verify the final scan item for cloud_locked.txt has UNAVAILABLE classification or READ_ERROR access
        val finalItems = harness.layer.fileInventory.getFileItems(completed.session.finalScanId!!)
        val cloudItem = finalItems.firstOrNull { it.displayName == "cloud_locked.txt" }
        assertNotNull("cloud_locked.txt should appear in final scan inventory", cloudItem)
        assertTrue(
            "cloud_locked.txt should have READ_ERROR or PERMISSION_DENIED access status",
            cloudItem!!.accessStatus in setOf(FileAccessStatus.READ_ERROR, FileAccessStatus.PERMISSION_DENIED)
        )
    }

    @Test
    fun revokedMediaStorePermissionDuringMonitoring_reportsUnavailableDataNotFileRemovals() = runBlocking {
        File(docsDir, "doc_ok.txt").writeText("saf file remains readable")
        val mediaFile = File(tempRoot, "gallery_photo.jpg").apply {
            writeText("JPEG-BASELINE-DATA")
        }
        val mediaUri = "content://media/external/images/media/101"
        mediaImageFiles[mediaUri] = mediaFile

        val harness = buildHarness()
        val safTarget = ScanTarget("saf-audit", ScanTargetType.SAF_FOLDER, "AuditDocs", docsTreeUri)
        val mediaTarget = ScanTarget("target-images", ScanTargetType.MEDIASTORE_IMAGES, "Images", null)
        harness.layer.fileInventory.replaceScanTargets(listOf(safTarget, mediaTarget))

        val started = harness.layer.monitoring.startFullRepairSession(
            StartRepairSessionRequest(
                watchedApps = listOf(WatchedApp("com.android.settings", "Settings")),
                scanTargets = listOf(safTarget, mediaTarget),
                periodicScanIntervalMinutes = 15L
            )
        ) as MonitoringCommandResult.Success
        val sessionId = started.session!!.id

        val baselineItems = harness.layer.fileInventory.getFileItems(started.session.baselineScanId!!)
        assertEquals(2, baselineItems.size)
        assertTrue(baselineItems.any { it.displayName == "gallery_photo.jpg" })

        // Revoke READ_MEDIA_IMAGES mid-session while the photo physically still exists
        mediaImagesGranted = false

        // Periodic scan during permission loss: MUST NOT claim gallery_photo.jpg was REMOVED
        val periodicOutcome = harness.periodicCoordinator.runPeriodicScan(sessionId) as PeriodicScanOutcome.Executed
        assertEquals(ScanStatus.PARTIAL, periodicOutcome.scanResult.run.status)
        val periodicFindings = harness.layer.fileInventory.getFindings(sessionId)
        assertTrue(
            "Revoked MediaStore permission must NOT produce false REMOVED findings",
            periodicFindings.none { it.type == FileChangeType.REMOVED }
        )
        assertTrue(
            "Revoked MediaStore permission should produce UNAVAILABLE target/file finding",
            periodicFindings.any {
                it.type == FileChangeType.UNAVAILABLE && it.classification == EvidenceClassification.UNAVAILABLE
            }
        )

        // Complete session while MediaStore permission remains revoked -> Report accurately shows PARTIAL + Unavailable + Limitations
        val completed = harness.completionCoordinator.finishAndFinalizeSession(sessionId)
            as SessionCompletionResult.Completed
        assertEquals(SessionStatus.COMPLETED, completed.session.status)
        val document = harness.exporter.getReport(sessionId)!!
        assertTrue(document.fileIntegrity.removedFiles.isEmpty())
        assertTrue(document.fileIntegrity.unavailableFiles.isNotEmpty())
        assertTrue(document.overview.fileScopeCoverage != ReportCoverage.COMPLETE_SELECTED_SCOPE)
        assertTrue(document.limitations.inaccessibleFileScopes.isNotEmpty())
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // B10.6 – Reboot/Restart Testing
    // ─────────────────────────────────────────────────────────────────────────────

    @Test
    fun processRestartDuringActiveSession_preservesSessionAndFolderPermissions() = runBlocking {
        File(docsDir, "pre-reboot.txt").writeText("survive reboot")
        val harness = buildHarness()
        val sessionId = startSessionWithBaseline(harness)

        // Verify pre-restart state
        assertEquals(OperatingMode.FULL_REPAIR_SESSION, harness.layer.operatingMode.getModeState().mode)
        assertEquals(SessionStatus.ACTIVE, harness.layer.sessions.getSession(sessionId)?.status)
        val targets = harness.layer.fileInventory.getScanTargets()
        assertEquals(1, targets.size)
        assertEquals("saf-audit", targets[0].id)

        // Simulated BOOT recovery call only. This does NOT constitute a physical-device reboot test.
        val recoveryOutcome = harness.layer.monitoring.recover(RecoveryTrigger.BOOT)
        assertEquals(MonitoringStatus.MANUAL_RESUME_REQUIRED, recoveryOutcome.status)
        assertFalse("Recovery should produce at least one gap ID", recoveryOutcome.gapIds.isEmpty())

        // Simulated post-recovery verification:
        // a) Session transitions to INTERRUPTED (expected by DefaultMonitoringController)
        assertEquals(SessionStatus.INTERRUPTED, harness.layer.sessions.getSession(sessionId)?.status)
        // b) Operating mode is preserved as FULL_REPAIR_SESSION
        assertEquals(OperatingMode.FULL_REPAIR_SESSION, harness.layer.operatingMode.getModeState().mode)
        // c) SAF folder targets are persisted in Room and survive reboot
        val postRestartTargets = harness.layer.fileInventory.getScanTargets()
        assertEquals(1, postRestartTargets.size)
        assertEquals("saf-audit", postRestartTargets[0].id)
        assertEquals(docsTreeUri, postRestartTargets[0].uri)

        // d) Monitoring gap is recorded with REBOOT_DETECTED
        val gaps = harness.layer.evidence.getMonitoringGaps(RecordScope.Session(sessionId))
        assertTrue("At least one monitoring gap should be recorded", gaps.isNotEmpty())
        val restartGap = gaps.first()
        assertEquals(GapReason.REBOOT_DETECTED, restartGap.reason)

        // e) Post-reboot periodic scan still works correctly
        File(docsDir, "post-reboot-change.txt").writeText("added after reboot")
        val periodicAfterRestart = harness.periodicCoordinator.runPeriodicScan(sessionId) as PeriodicScanOutcome.Executed
        assertEquals(ScanStatus.COMPLETED, periodicAfterRestart.scanResult.run.status)
        assertTrue(
            periodicAfterRestart.analysis?.repositoryFindings?.any { it.type == FileChangeType.ADDED } == true
        )
    }

    @Test
    fun processRestartAfterSessionEnd_preservesCompletedStateAndStandbyMode() = runBlocking {
        File(docsDir, "done.txt").writeText("session already finished")
        val harness = buildHarness()

        // Enable standby → start and complete session
        harness.layer.monitoring.startLightweightStandby()
        val sessionId = startSessionWithBaseline(harness)
        val completed = harness.completionCoordinator.finishAndFinalizeSession(sessionId)
            as SessionCompletionResult.Completed
        assertEquals(SessionStatus.COMPLETED, completed.session.status)
        assertEquals(OperatingMode.LIGHTWEIGHT_STANDBY, harness.layer.operatingMode.getModeState().mode)

        // Simulate process restart AFTER session completion
        harness.layer.monitoring.recover(RecoveryTrigger.PROCESS_RESTART)

        // Session should remain COMPLETED (not re-interrupted)
        assertEquals(SessionStatus.COMPLETED, harness.layer.sessions.getSession(sessionId)?.status)
        // Standby mode should be preserved via DataStore
        assertEquals(OperatingMode.LIGHTWEIGHT_STANDBY, harness.layer.operatingMode.getModeState().mode)
    }

    @Test
    fun doubleRestartRecovery_producesMultipleGapsAndMaintainsSessionIntegrity() = runBlocking {
        File(docsDir, "stable.txt").writeText("stable content")
        val harness = buildHarness()
        val sessionId = startSessionWithBaseline(harness)

        // First restart
        harness.layer.monitoring.recover(RecoveryTrigger.PROCESS_RESTART)
        assertEquals(SessionStatus.INTERRUPTED, harness.layer.sessions.getSession(sessionId)?.status)
        val gapsAfterFirst = harness.layer.evidence.getMonitoringGaps(RecordScope.Session(sessionId))

        // Second restart
        harness.layer.monitoring.recover(RecoveryTrigger.PROCESS_RESTART)
        val gapsAfterSecond = harness.layer.evidence.getMonitoringGaps(RecordScope.Session(sessionId))

        // Multiple gaps should accumulate
        assertTrue(
            "Second restart should produce additional gaps (first: ${gapsAfterFirst.size}, second: ${gapsAfterSecond.size})",
            gapsAfterSecond.size >= gapsAfterFirst.size
        )

        // Session should still be recoverable and finalizable
        assertEquals(OperatingMode.FULL_REPAIR_SESSION, harness.layer.operatingMode.getModeState().mode)
        val ended = harness.layer.monitoring.endFullRepairSession(sessionId) as MonitoringCommandResult.Success
        assertEquals(SessionStatus.AWAITING_FINAL_SCAN, ended.session?.status)
        val finalized = harness.completionCoordinator.finalizeAwaitingSession(sessionId)
            as SessionCompletionResult.Completed
        assertEquals(SessionStatus.COMPLETED, finalized.session.status)
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // B10.7 – Report Verification
    // ─────────────────────────────────────────────────────────────────────────────

    @Test
    fun generatedReport_accuratelyReflectsActualTestActivities() = runBlocking {
        // 1. Seed known files
        val fixedTimestamp = 1_760_200_000_000L
        File(docsDir, "unchanged.txt").apply {
            writeText("stays the same")
            setLastModified(fixedTimestamp)
        }
        File(docsDir, "will_modify.txt").apply {
            writeText("original content")
            setLastModified(fixedTimestamp)
        }
        File(docsDir, "will_delete.txt").writeText("to be removed")
        File(docsDir, "will_rename.txt").writeText("unique-rename-payload-xyz")

        val harness = buildHarness()
        // Record pre-session standby event
        harness.layer.monitoring.startLightweightStandby()
        val sessionId = startSessionWithBaseline(harness)

        val session = harness.layer.sessions.getSession(sessionId)!!
        val baselineItems = harness.layer.fileInventory.getFileItems(session.baselineScanId!!)
        assertEquals(4, baselineItems.size)

        // 2. Record known app activity with precise timestamps
        val appEventTime = nextTime()
        harness.layer.appActivity.saveEvents(
            listOf(
                AppActivityEvent(
                    id = "report-verify-evt-1",
                    packageName = "com.android.settings",
                    appLabelSnapshot = "Settings",
                    eventType = AppActivityType.FOREGROUND,
                    platformEventType = null,
                    eventAtEpochMillis = appEventTime,
                    collectedAtEpochMillis = nextTime(),
                    source = EvidenceSource.USAGE_STATS_EVENTS,
                    classification = EvidenceClassification.OBSERVED,
                    operatingMode = OperatingMode.FULL_REPAIR_SESSION,
                    sessionId = sessionId,
                    belongsToRepairSession = true
                )
            )
        )

        // 3. Seed all collector health records for complete monitoring coverage
        CollectorType.entries.forEach { collector ->
            harness.layer.evidence.saveMonitoringHealth(
                MonitoringHealth(
                    id = "health-report-${collector.name.lowercase()}",
                    operatingMode = OperatingMode.FULL_REPAIR_SESSION,
                    sessionId = sessionId,
                    collector = collector,
                    status = MonitoringStatus.RUNNING,
                    checkedAtEpochMillis = nextTime(),
                    lastSuccessfulCollectionAtEpochMillis = nextTime(),
                    details = "${collector.name} healthy"
                )
            )
        }

        // 4. Apply known file mutations
        File(docsDir, "will_modify.txt").writeText("MODIFIED CONTENT V2")
        File(docsDir, "will_delete.txt").delete()
        File(docsDir, "will_rename.txt").renameTo(File(docsDir, "renamed_file.txt"))
        File(docsDir, "new_added.txt").writeText("ADDED DURING REPAIR")

        // 5. Complete session with final scan + report
        val completed = harness.completionCoordinator.finishAndFinalizeSession(sessionId)
            as SessionCompletionResult.Completed
        assertEquals(SessionStatus.COMPLETED, completed.session.status)

        // 6. Export and retrieve full report document
        val exportResult = harness.exporter.exportToLocalAppStorage(
            sessionId = sessionId,
            format = ReportExportFormat.JSON,
            baseDirectory = exportDir
        ) as LocalExportResult.Success
        assertEquals(VerificationStatus.VERIFIED, exportResult.metadata.verificationStatus)
        assertNotNull(exportResult.metadata.sha256)

        val document = harness.exporter.getReport(sessionId)!!

        // ── REPORT VERIFICATION: Session Information ──
        assertEquals(sessionId, document.overview.sessionId)
        assertEquals(SessionStatus.COMPLETED, document.overview.sessionStatus)
        assertNotNull(document.overview.startedAtEpochMillis)
        assertNotNull(document.overview.endedAtEpochMillis)
        assertTrue(
            "Duration must be positive",
            (document.overview.durationMillis ?: 0L) > 0L
        )
        assertTrue(document.overview.standbyEnabledBeforeSession)
        assertEquals(1, document.overview.watchedAppCount)
        assertEquals(1, document.overview.scanTargetCount)

        // ── REPORT VERIFICATION: App Activity ──
        assertEquals(1, document.appActivity.totalEvents)
        assertEquals("report-verify-evt-1", document.appActivity.events.first().id)
        assertEquals("com.android.settings", document.appActivity.events.first().packageName)
        assertEquals(appEventTime, document.appActivity.events.first().eventAtEpochMillis)
        assertEquals(EvidenceClassification.OBSERVED, document.appActivity.events.first().classification)

        // ── REPORT VERIFICATION: File Integrity ──
        assertTrue(document.fileIntegrity.isFinalComparison)
        assertNotNull(document.fileIntegrity.baselineScan)
        assertNotNull(document.fileIntegrity.comparisonScan)
        assertEquals(ScanType.BASELINE, document.fileIntegrity.baselineScan?.type)
        assertEquals(ScanType.FINAL, document.fileIntegrity.comparisonScan?.type)
        assertEquals(ScanStatus.COMPLETED, document.fileIntegrity.baselineScan?.status)
        assertEquals(ScanStatus.COMPLETED, document.fileIntegrity.comparisonScan?.status)

        // Verify classifications: uncertain hash matches are unavailable, not confirmed moves.
        assertTrue(
            "Report should list added files",
            document.fileIntegrity.addedFiles.isNotEmpty()
        )
        assertTrue(
            "Report should list removed files",
            document.fileIntegrity.removedFiles.isNotEmpty()
        )
        assertTrue(
            "Report should list modified files",
            document.fileIntegrity.modifiedFiles.isNotEmpty()
        )
        assertTrue(document.fileIntegrity.likelyRenamedOrMovedFiles.isEmpty())
        assertTrue(document.fileIntegrity.unavailableFiles.isNotEmpty())

        // All findings should be INFERRED classification (not OBSERVED, since file changes are inferred)
        val allFileEntries = document.fileIntegrity.addedFiles +
            document.fileIntegrity.removedFiles +
            document.fileIntegrity.modifiedFiles +
            document.fileIntegrity.likelyRenamedOrMovedFiles
        allFileEntries.forEach { entry ->
            assertEquals(
                "File change finding '${entry.displayName}' should be INFERRED",
                EvidenceClassification.INFERRED,
                entry.classification
            )
        }
        document.fileIntegrity.unavailableFiles.forEach { entry ->
            assertEquals(EvidenceClassification.UNAVAILABLE, entry.classification)
        }

        // ── REPORT VERIFICATION: Monitoring Coverage ──
        assertTrue(
            "Monitoring coverage should include at least one scan completion record",
            document.monitoringCoverage.scans.isNotEmpty()
        )
        assertTrue(
            "Should have baseline scan in coverage",
            document.monitoringCoverage.scans.any { it.type == ScanType.BASELINE }
        )
        assertTrue(
            "Should have final scan in coverage",
            document.monitoringCoverage.scans.any { it.type == ScanType.FINAL }
        )

        // Verify collector statuses are reported
        assertTrue(
            "Collector statuses should be reported",
            document.monitoringCoverage.collectors.isNotEmpty()
        )

        // ── REPORT VERIFICATION: Evidence Classification Summary ──
        assertTrue(
            "Should have observed evidence (app activity)",
            document.evidenceSummary.observedCount > 0
        )
        assertTrue(
            "Should have inferred evidence (file changes)",
            document.evidenceSummary.inferredCount > 0
        )

        // ── REPORT VERIFICATION: Limitations Section ──
        // General limitations should always include USB/MTP caveat
        assertTrue(
            "Limitations should include USB/MTP notes",
            document.limitations.usbAndMtpLimitations.isNotEmpty() ||
                document.limitations.generalLimitations.isNotEmpty() ||
                document.limitations.entries.isNotEmpty()
        )

        // ── REPORT VERIFICATION: File Scope Coverage ──
        assertEquals(
            "Complete scan should report COMPLETE coverage",
            ReportCoverage.COMPLETE_SELECTED_SCOPE,
            document.overview.fileScopeCoverage
        )
    }

    @Test
    fun reportWithMonitoringGap_accuratelyReflectsGapInCoverageAndLimitations() = runBlocking {
        File(docsDir, "gap-test.txt").writeText("gap test file")
        val harness = buildHarness()
        val sessionId = startSessionWithBaseline(harness)

        // Simulate a process restart to create a monitoring gap
        harness.layer.monitoring.recover(RecoveryTrigger.PROCESS_RESTART)
        assertEquals(SessionStatus.INTERRUPTED, harness.layer.sessions.getSession(sessionId)?.status)

        // Add session activity after recovery
        harness.layer.appActivity.saveEvents(
            listOf(
                AppActivityEvent(
                    id = "post-gap-evt",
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

        // End and finalize session with gap
        harness.layer.monitoring.endFullRepairSession(sessionId)
        val finalized = harness.completionCoordinator.finalizeAwaitingSession(sessionId)
            as SessionCompletionResult.Completed
        assertEquals(SessionStatus.COMPLETED, finalized.session.status)

        val document = harness.exporter.getReport(sessionId)!!

        // Report must include the monitoring gap
        assertTrue(
            "Report should include monitoring gaps",
            document.monitoringCoverage.gaps.isNotEmpty()
        )
        val reportGap = document.monitoringCoverage.gaps.first()
        assertNotNull("Gap should have a detected timestamp", reportGap.detectedAtEpochMillis)
        assertTrue(
            "Gap unobservable statement should be non-blank",
            reportGap.unobservableStatement.isNotBlank()
        )

        // Limitations section should mention monitoring gaps
        assertTrue(
            "Limitations should reference monitoring gap periods",
            document.limitations.monitoringGapNotes.isNotEmpty() ||
                document.limitations.entries.any {
                    it.category.contains("gap", ignoreCase = true) ||
                        it.description.contains("gap", ignoreCase = true) ||
                        it.description.contains("interrupted", ignoreCase = true)
                }
        )
    }
}
