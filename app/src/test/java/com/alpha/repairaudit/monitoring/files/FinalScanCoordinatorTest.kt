package com.alpha.repairaudit.monitoring.files

import android.Manifest
import android.net.TestUri
import android.os.Build
import com.alpha.repairaudit.core.model.CapabilityRequest
import com.alpha.repairaudit.core.model.CapabilityResult
import com.alpha.repairaudit.core.model.CapabilityStatus
import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.EvidenceType
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileChangeType
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.FileScanItem
import com.alpha.repairaudit.core.model.FileScanRequest
import com.alpha.repairaudit.core.model.FileScanResult
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.PermissionSnapshot
import com.alpha.repairaudit.core.model.ReportCoverage
import com.alpha.repairaudit.core.model.ScanRun
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.model.TargetScanOutcome
import com.alpha.repairaudit.core.model.TargetScanStatus
import com.alpha.repairaudit.core.repository.CapabilityChecker
import com.alpha.repairaudit.data.local.repository.DefaultMonitoringController
import com.alpha.repairaudit.fake.FakeAppActivityRepository
import com.alpha.repairaudit.fake.FakeEvidenceRepository
import com.alpha.repairaudit.fake.FakeFileInventoryRepository
import com.alpha.repairaudit.fake.FakeOperatingModeRepository
import com.alpha.repairaudit.fake.FakeReportDataProvider
import com.alpha.repairaudit.fake.FakeSessionRepository
import com.alpha.repairaudit.fake.FakeStore
import com.alpha.repairaudit.fake.FakeUsbObservationRepository
import com.alpha.repairaudit.fixtures.RepairAuditFixtures
import com.alpha.repairaudit.monitoring.files.mediastore.MediaCategory
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreAccessManager
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreQueryResult
import com.alpha.repairaudit.reporting.AuditReportAssembler
import com.alpha.repairaudit.reporting.SessionCompletionCoordinator
import com.alpha.repairaudit.reporting.SessionCompletionResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicInteger

class FinalScanCoordinatorTest {

    private var now = RepairAuditFixtures.REFERENCE_TIME
    private lateinit var store: FakeStore
    private lateinit var modes: FakeOperatingModeRepository
    private lateinit var sessions: FakeSessionRepository
    private lateinit var inventory: FakeFileInventoryRepository
    private lateinit var evidence: FakeEvidenceRepository
    private lateinit var appActivity: FakeAppActivityRepository
    private lateinit var usb: FakeUsbObservationRepository
    private lateinit var reportProvider: FakeReportDataProvider

    private val safTree = "content://com.android.externalstorage.documents/tree/primary%3ADocuments"
    private val safTree2 = "content://com.android.externalstorage.documents/tree/primary%3ADownload"
    private val safTarget = ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "Documents", safTree)
    private val safTarget2 = ScanTarget("saf-2", ScanTargetType.SAF_FOLDER, "Download", safTree2)
    private val mediaImagesTarget = ScanTarget("media-img", ScanTargetType.MEDIASTORE_IMAGES, "Images")

    @Before
    fun setUp() {
        store = FakeStore()
        modes = FakeOperatingModeRepository(store)
        sessions = FakeSessionRepository(store)
        inventory = FakeFileInventoryRepository(store)
        evidence = FakeEvidenceRepository(store)
        appActivity = FakeAppActivityRepository(store)
        usb = FakeUsbObservationRepository(store)
        reportProvider = FakeReportDataProvider(
            store = store,
            appRepo = appActivity,
            inventoryRepo = inventory,
            evidenceRepo = evidence,
            usbRepo = usb,
            sessionRepo = sessions
        )
    }

    private fun buildExecutor(
        safFilesProvider: (String) -> List<EnumeratedFile> = { emptyList() },
        safQueryProvider: ((String, String) -> DirectoryQueryResult)? = null,
        folderAccessProvider: (String) -> FolderAccessStatus = { FolderAccessStatus.Accessible },
        mediaPermissionProvider: (String) -> Boolean = { it == Manifest.permission.READ_MEDIA_IMAGES },
        mediaQueryProvider: (MediaCategory, Int) -> MediaStoreQueryResult = { _, _ -> MediaStoreQueryResult(emptyList()) },
        bytesMap: MutableMap<String, ByteArray> = mutableMapOf(),
        openCount: AtomicInteger = AtomicInteger(0)
    ): LocalFileScanExecutor {
        val hasher = FileAccessAndHasher(
            openInputStream = { uri ->
                openCount.incrementAndGet()
                bytesMap[uri.toString()]?.let { ByteArrayInputStream(it) }
            },
            parseUri = { TestUri(it) },
            ioDispatcher = Dispatchers.Unconfined
        )
        val enumerator = DefaultSafFolderEnumerator(
            queryChildrenWithDiagnostics = { treeUri, parentDocId ->
                if (safQueryProvider != null) {
                    safQueryProvider(treeUri.toString(), parentDocId)
                } else {
                    val list = safFilesProvider(treeUri.toString())
                    DirectoryQueryResult(
                        items = if (list.any { it.documentId == parentDocId }) emptyList() else list
                    )
                }
            },
            ioDispatcher = Dispatchers.Unconfined,
            diagnosticMarker = true
        )
        val safManager = SafFolderManager(
            repository = inventory,
            takePersistablePermission = {},
            checkFolderAccess = folderAccessProvider,
            resolveDisplayName = { uri ->
                if (uri.toString() == safTree2) "Download" else "Documents"
            },
            enumerator = enumerator,
            fileHasher = hasher,
            parseUri = { TestUri(it) },
            ioDispatcher = Dispatchers.Unconfined
        )
        val mediaManager = MediaStoreAccessManager(
            checkPermission = mediaPermissionProvider,
            queryCategory = mediaQueryProvider,
            fileHasher = hasher,
            parseUri = { TestUri(it) },
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined,
            mediaStoreConsistencyToken = { "test-version:1-generation:1" }
        )
        return LocalFileScanExecutor(
            safFolderManager = safManager,
            mediaStoreAccessManager = mediaManager,
            inventoryRepository = inventory,
            clock = { now++ }
        )
    }

    private suspend fun setupActiveSession(
        sessionId: String,
        targets: List<ScanTarget> = listOf(safTarget)
    ): com.alpha.repairaudit.core.model.RepairSession {
        val prep = RepairAuditFixtures.session(SessionStatus.PREPARING, sessionId).let {
            it.copy(configuration = it.configuration.copy(scanTargets = targets))
        }
        sessions.createSession(prep)
        inventory.replaceScanTargets(targets)
        modes.updateOperatingMode(
            expectedMode = OperatingMode.INACTIVE,
            expectedSessionId = null,
            newMode = OperatingMode.FULL_REPAIR_SESSION,
            newSessionId = sessionId,
            updatedAtEpochMillis = now
        )
        return prep
    }

    private suspend fun promoteToActive(
        prep: com.alpha.repairaudit.core.model.RepairSession,
        baselineId: String
    ): com.alpha.repairaudit.core.model.RepairSession {
        val ready = prep.copy(status = SessionStatus.READY, startedAtEpochMillis = now, baselineScanId = baselineId)
        sessions.updateSession(prep.id, SessionStatus.PREPARING, ready)
        val active = ready.copy(status = SessionStatus.ACTIVE)
        sessions.updateSession(prep.id, SessionStatus.READY, active)
        return active
    }

    private fun buildCompletionCoordinator(
        executor: LocalFileScanExecutor,
        finalCoordinator: FinalScanCoordinator,
        capabilityStatus: CapabilityStatus = CapabilityStatus.GRANTED
    ): SessionCompletionCoordinator {
        val capabilities = object : CapabilityChecker {
            override suspend fun check(request: CapabilityRequest) = CapabilityResult(
                capability = request.capability,
                status = capabilityStatus,
                checkedAtEpochMillis = now++,
                targetId = request.targetId
            )

            override suspend fun checkAll(requests: List<CapabilityRequest>) = requests.map { check(it) }

            override suspend fun captureSnapshot(
                sessionId: String?,
                requests: List<CapabilityRequest>
            ): PermissionSnapshot {
                val results = checkAll(requests)
                return PermissionSnapshot("perm-${sessionId ?: "standby"}-${now++}", sessionId, now++, results)
            }
        }
        val controller = com.alpha.repairaudit.integration.integrationController(
            modes = modes,
            sessions = sessions,
            inventory = inventory,
            scanner = executor,
            capabilities = capabilities,
            evidence = evidence,
            clock = { now++ },
            newId = { "id-${now++}" },
            appActivity = appActivity,
            checkpoints = com.alpha.repairaudit.fake.FakeCollectorCheckpointRepository(store),
            settings = com.alpha.repairaudit.fake.FakeStandbySettingsRepository(store),
            runs = com.alpha.repairaudit.fake.FakeStandbyRunRepository(store)
        )
        return SessionCompletionCoordinator(
            monitoringController = controller,
            operatingModeRepository = modes,
            sessionRepository = sessions,
            fileInventoryRepository = inventory,
            reportDataProvider = reportProvider,
            finalScanOperation = finalCoordinator,
            reportAssembler = AuditReportAssembler(inventory, clock = { now++ }),
            clock = { now++ }
        )
    }

    @Test
    fun runFinalScan_skipsInvalidStatesAndRunsFullCryptoVerificationEvenWhenTimestampUnchanged() = runBlocking {
        val coordinatorBeforeStart = FinalScanCoordinator(
            operatingModeRepository = modes,
            sessionRepository = sessions,
            inventoryRepository = inventory,
            scanExecutor = buildExecutor(),
            evidenceRepository = evidence,
            clock = { now++ }
        )
        assertTrue(coordinatorBeforeStart.runFinalScan("missing-session") is FinalScanOutcome.Skipped)

        val sessionId = "s-final-1"
        val baselineId = "baseline-$sessionId"
        val prep = setupActiveSession(sessionId)

        val doc1Uri = "$safTree/document/doc1"
        val doc2Uri = "$safTree/document/doc2"
        val bytesMap = mutableMapOf(
            doc1Uri to "AAAA".toByteArray(),
            doc2Uri to "BBBB".toByteArray()
        )
        var currentFiles = listOf(
            EnumeratedFile(doc1Uri, "doc1", "doc1.txt", "text/plain", 4L, 1_000L, false, "doc1.txt"),
            EnumeratedFile(doc2Uri, "doc2", "doc2.txt", "text/plain", 4L, 1_000L, false, "doc2.txt")
        )
        val openCount = AtomicInteger(0)
        val executor = buildExecutor(safFilesProvider = { currentFiles }, bytesMap = bytesMap, openCount = openCount)

        executor.execute(
            FileScanRequest(baselineId, sessionId, ScanType.BASELINE, listOf(safTarget), now++)
        )
        val active = promoteToActive(prep, baselineId)

        // Tamper doc1 bytes WITHOUT changing size (4L) or timestamp (1_000L), and delete doc2 + add doc3
        val doc3Uri = "$safTree/document/doc3"
        bytesMap[doc1Uri] = "ZZZZ".toByteArray()
        bytesMap[doc3Uri] = "CCCC".toByteArray()
        currentFiles = listOf(
            EnumeratedFile(doc1Uri, "doc1", "doc1.txt", "text/plain", 4L, 1_000L, false, "doc1.txt"),
            EnumeratedFile(doc3Uri, "doc3", "Screenshot_final.png", "image/png", 4L, 2_000L, false, "Screenshot_final.png")
        )

        sessions.updateSession(
            sessionId,
            SessionStatus.ACTIVE,
            active.copy(status = SessionStatus.AWAITING_FINAL_SCAN, finalScanRequestedAtEpochMillis = now++)
        )

        openCount.set(0)
        val coordinator = FinalScanCoordinator(
            operatingModeRepository = modes,
            sessionRepository = sessions,
            inventoryRepository = inventory,
            scanExecutor = executor,
            evidenceRepository = evidence,
            clock = { now++ },
            idGenerator = { "fin1" }
        )

        val outcome = coordinator.runFinalScan(sessionId)
        assertTrue(outcome is FinalScanOutcome.Executed)
        val executed = outcome as FinalScanOutcome.Executed

        // Both doc1 and doc3 MUST have been hashed from stream (not reused incrementally!)
        assertEquals(2, openCount.get())
        assertEquals(ScanType.FINAL, executed.scanResult.run.type)
        assertEquals(ScanStatus.COMPLETED, executed.scanResult.run.status)
        assertEquals(FinalScanValidationCategory.COMPLETED_WITH_FILES, executed.validation?.category)
        assertTrue(executed.validation?.isValidForComparison == true)
        assertTrue(executed.validation?.isCompleteSelectedScope == true)

        val analysis = requireNotNull(executed.analysis)
        assertEquals(1, analysis.modifications.size)
        assertEquals("doc1.txt", analysis.modifications.single().afterItem.displayName)
        assertEquals(1, analysis.likelyRemovedCount)
        assertEquals(1, analysis.additions.size)
        assertEquals(1, analysis.screenshotOrRecordingFindings.size)

        val findings = inventory.getFindings(sessionId)
        assertTrue(findings.any { it.type == FileChangeType.MODIFIED && it.classification == EvidenceClassification.INFERRED })
        assertTrue(findings.any { it.type == FileChangeType.REMOVED && it.classification == EvidenceClassification.INFERRED })
        assertTrue(findings.any { it.type == FileChangeType.ADDED && it.classification == EvidenceClassification.INFERRED })

        val ev = evidence.getEvidenceById(requireNotNull(executed.evidenceRecordId))
        assertNotNull(ev)
        assertEquals(EvidenceType.FILE_SCAN, ev!!.type)
        assertEquals(EvidenceClassification.OBSERVED, ev.classification)
        assertEquals("FINAL", ev.details["scanType"])
        assertEquals("COMPLETED_WITH_FILES", ev.details["validationCategory"])

        // Idempotency check when prepareBaselineComparison is invoked again on same finalScanId
        val secondPrep = coordinator.prepareBaselineComparison(sessionId, executed.scanResult.run.id)
        assertTrue(secondPrep is FinalComparisonOutcome.Prepared)
        assertEquals(0, (secondPrep as FinalComparisonOutcome.Prepared).savedFindingsCount)
    }

    @Test
    fun runFinalScan_genuinelyEmptyAccessibleFolder_isAcceptedAsValidAndCompletesReport() = runBlocking {
        val sessionId = "s-final-empty-1"
        val baselineId = "baseline-$sessionId"
        val prep = setupActiveSession(sessionId, listOf(safTarget))

        val executor = buildExecutor(safFilesProvider = { emptyList() })
        executor.execute(
            FileScanRequest(baselineId, sessionId, ScanType.BASELINE, listOf(safTarget), now++)
        )
        promoteToActive(prep, baselineId)

        val coordinator = FinalScanCoordinator(
            operatingModeRepository = modes,
            sessionRepository = sessions,
            inventoryRepository = inventory,
            scanExecutor = executor,
            evidenceRepository = evidence,
            clock = { now++ },
            idGenerator = { "fin-empty" }
        )

        val completionCoordinator = buildCompletionCoordinator(executor, coordinator)
        val completion = completionCoordinator.finishAndFinalizeSession(sessionId)
        assertTrue(completion is SessionCompletionResult.Completed)
        val completed = completion as SessionCompletionResult.Completed
        assertFalse(completed.isPartialReport)
        assertEquals(SessionStatus.COMPLETED, completed.session.status)

        val finalResult = inventory.getScanResult(completed.finalScanId)!!
        assertEquals(ScanStatus.COMPLETED, finalResult.run.status)
        assertEquals(0, finalResult.run.itemCount)
        assertTrue(finalResult.run.isCompleteSelectedScope)

        val validation = coordinator.validateFinalScan(completed.session, finalResult)
        assertEquals(FinalScanValidationCategory.COMPLETED_EMPTY_ACCESSIBLE_TARGETS, validation.category)
        assertTrue(validation.isValidForComparison)
        assertTrue(validation.isCompleteSelectedScope)
        assertTrue(validation.isEmptyInventory)
        assertEquals(setOf(safTarget.id), validation.emptyAccessibleTargetIds)

        val comparison = coordinator.prepareBaselineComparison(sessionId, completed.finalScanId)
        assertTrue(comparison is FinalComparisonOutcome.Prepared)
        val prepared = comparison as FinalComparisonOutcome.Prepared
        assertEquals(0, prepared.analysis.totalIssueCount)

        val ev = evidence.getEvidenceById(requireNotNull(prepared.evidenceRecordId))!!
        assertEquals(EvidenceClassification.OBSERVED, ev.classification)
        assertEquals("COMPLETED_EMPTY_ACCESSIBLE_TARGETS", ev.details["validationCategory"])
        assertEquals("true", ev.details["isEmptyAccessibleInventory"])

        val summary = reportProvider.getReportSummary(sessionId)!!
        assertEquals(ReportCoverage.COMPLETE_SELECTED_SCOPE, summary.coverage)
    }

    @Test
    fun runFinalScan_emptyAccessibleFolderAfterNonEmptyBaseline_accuratelyDetectsRemovals() = runBlocking {
        val sessionId = "s-final-emptied-1"
        val baselineId = "baseline-$sessionId"
        val prep = setupActiveSession(sessionId, listOf(safTarget))

        val doc1Uri = "$safTree/document/doc1"
        val bytesMap = mutableMapOf(doc1Uri to "IMPORTANT-DATA".toByteArray())
        var currentFiles = listOf(
            EnumeratedFile(doc1Uri, "doc1", "important.txt", "text/plain", 14L, 1_000L, false, "important.txt")
        )
        val executor = buildExecutor(safFilesProvider = { currentFiles }, bytesMap = bytesMap)
        executor.execute(
            FileScanRequest(baselineId, sessionId, ScanType.BASELINE, listOf(safTarget), now++)
        )
        promoteToActive(prep, baselineId)

        // All files deleted while folder stays accessible
        currentFiles = emptyList()

        val coordinator = FinalScanCoordinator(
            operatingModeRepository = modes,
            sessionRepository = sessions,
            inventoryRepository = inventory,
            scanExecutor = executor,
            evidenceRepository = evidence,
            clock = { now++ },
            idGenerator = { "fin-emptied" }
        )

        val completion = buildCompletionCoordinator(executor, coordinator).finishAndFinalizeSession(sessionId)
        assertTrue(completion is SessionCompletionResult.Completed)
        val completed = completion as SessionCompletionResult.Completed
        assertFalse(completed.isPartialReport)

        val findings = inventory.getFindings(sessionId)
        assertEquals(1, findings.count { it.type == FileChangeType.REMOVED })
        assertTrue(findings.single().classification == EvidenceClassification.INFERRED)

        val summary = reportProvider.getReportSummary(sessionId)!!
        assertEquals(ReportCoverage.COMPLETE_SELECTED_SCOPE, summary.coverage)
    }

    @Test
    fun runFinalScan_multipleEmptyAccessibleTargets_isAcceptedAsValidCompleteScope() = runBlocking {
        val targets = listOf(safTarget, safTarget2, mediaImagesTarget)
        val sessionId = "s-final-multi-empty"
        val baselineId = "baseline-$sessionId"
        val prep = setupActiveSession(sessionId, targets)

        val executor = buildExecutor(
            safFilesProvider = { emptyList() },
            mediaPermissionProvider = { it == Manifest.permission.READ_MEDIA_IMAGES },
            mediaQueryProvider = { _, _ -> MediaStoreQueryResult(emptyList()) }
        )
        executor.execute(
            FileScanRequest(baselineId, sessionId, ScanType.BASELINE, targets, now++)
        )
        val active = promoteToActive(prep, baselineId)
        sessions.updateSession(
            sessionId,
            SessionStatus.ACTIVE,
            active.copy(status = SessionStatus.AWAITING_FINAL_SCAN, finalScanRequestedAtEpochMillis = now++)
        )

        val coordinator = FinalScanCoordinator(
            operatingModeRepository = modes,
            sessionRepository = sessions,
            inventoryRepository = inventory,
            scanExecutor = executor,
            evidenceRepository = evidence,
            clock = { now++ },
            idGenerator = { "fin-multi-empty" }
        )

        val outcome = coordinator.runFinalScan(sessionId) as FinalScanOutcome.Executed
        assertEquals(ScanStatus.COMPLETED, outcome.scanResult.run.status)
        assertEquals(0, outcome.scanResult.run.itemCount)
        assertTrue(outcome.scanResult.run.isCompleteSelectedScope)
        assertNotNull(outcome.analysis)
        assertNull(outcome.comparisonUnavailableReason)

        val validation = requireNotNull(outcome.validation)
        assertEquals(FinalScanValidationCategory.COMPLETED_EMPTY_ACCESSIBLE_TARGETS, validation.category)
        assertTrue(validation.isValidForComparison)
        assertTrue(validation.isCompleteSelectedScope)
        assertTrue(validation.isEmptyInventory)
        assertEquals(targets.map { it.id }.toSet(), validation.accessibleTargetIds)
        assertEquals(targets.map { it.id }.toSet(), validation.emptyAccessibleTargetIds)
        assertTrue(validation.inaccessibleTargetIds.isEmpty())
        assertTrue(validation.incompleteEnumerationTargetIds.isEmpty())

        val ev = evidence.getEvidenceById(requireNotNull(outcome.evidenceRecordId))!!
        assertEquals(EvidenceClassification.OBSERVED, ev.classification)
        assertEquals("3", ev.details["accessibleTargetCount"])
    }

    @Test
    fun runFinalScan_allTargetsInaccessible_isRejectedNotTreatedAsEmptyAndBlocksCompleteReport() = runBlocking {
        val targets = listOf(safTarget, mediaImagesTarget)
        val sessionId = "s-final-inaccessible"
        val baselineId = "baseline-$sessionId"
        val prep = setupActiveSession(sessionId, targets)

        val doc1Uri = "$safTree/document/doc1"
        val bytesMap = mutableMapOf(doc1Uri to "SAFE-DOC".toByteArray())
        var safAccessible = true
        var mediaGranted = true

        val executor = buildExecutor(
            safFilesProvider = {
                listOf(EnumeratedFile(doc1Uri, "doc1", "doc1.txt", "text/plain", 8L, 1_000L, false, "doc1.txt"))
            },
            folderAccessProvider = {
                if (safAccessible) FolderAccessStatus.Accessible
                else FolderAccessStatus.PermissionRevoked("SAF permission revoked")
            },
            mediaPermissionProvider = { perm ->
                mediaGranted && perm == Manifest.permission.READ_MEDIA_IMAGES
            },
            bytesMap = bytesMap
        )

        executor.execute(
            FileScanRequest(baselineId, sessionId, ScanType.BASELINE, targets, now++)
        )
        promoteToActive(prep, baselineId)

        // Revoke access to ALL targets before final scan
        safAccessible = false
        mediaGranted = false

        val coordinator = FinalScanCoordinator(
            operatingModeRepository = modes,
            sessionRepository = sessions,
            inventoryRepository = inventory,
            scanExecutor = executor,
            evidenceRepository = evidence,
            clock = { now++ },
            idGenerator = { "fin-inacc" }
        )

        val completion = buildCompletionCoordinator(executor, coordinator).finishAndFinalizeSession(sessionId)
        assertTrue(completion is SessionCompletionResult.AwaitingFinalScan)
        val awaiting = completion as SessionCompletionResult.AwaitingFinalScan
        assertNotNull(awaiting.finalScanId)

        // Session must NOT be marked COMPLETED and no report summary should be saved
        assertEquals(SessionStatus.AWAITING_FINAL_SCAN, sessions.getSession(sessionId)?.status)
        assertNull(reportProvider.getReportSummary(sessionId))
        assertTrue(inventory.getFindings(sessionId).none { it.type == FileChangeType.REMOVED })

        val finalResult = inventory.getScanResult(awaiting.finalScanId!!)!!
        val validation = coordinator.validateFinalScan(sessions.getSession(sessionId)!!, finalResult)
        assertEquals(FinalScanValidationCategory.INACCESSIBLE_TARGETS, validation.category)
        assertFalse(validation.isValidForComparison)
        assertFalse(validation.isCompleteSelectedScope)
        assertEquals(targets.map { it.id }.toSet(), validation.inaccessibleTargetIds)

        val comparison = coordinator.prepareBaselineComparison(sessionId, awaiting.finalScanId)
        assertTrue(comparison is FinalComparisonOutcome.Unavailable)
        val ev = evidence.getEvidenceById(requireNotNull((comparison as FinalComparisonOutcome.Unavailable).evidenceRecordId))!!
        assertEquals(EvidenceClassification.UNAVAILABLE, ev.classification)
    }

    @Test
    fun runFinalScan_mixedEmptyAccessibleAndInaccessibleTarget_preservesUnavailableAndNeverCreatesCompleteReport() = runBlocking {
        val targets = listOf(safTarget, safTarget2)
        val sessionId = "s-final-mixed-empty-inacc"
        val baselineId = "baseline-$sessionId"
        val prep = setupActiveSession(sessionId, targets)

        val doc2Uri = "$safTree2/document/doc2"
        val bytesMap = mutableMapOf(doc2Uri to "LOCKED-DOC".toByteArray())
        var saf2Accessible = true

        val executor = buildExecutor(
            safFilesProvider = { tree ->
                if (tree == safTree2) {
                    listOf(EnumeratedFile(doc2Uri, "doc2", "secret.txt", "text/plain", 10L, 1_000L, false, "secret.txt"))
                } else {
                    emptyList()
                }
            },
            folderAccessProvider = { tree ->
                if (tree == safTree2 && !saf2Accessible) {
                    FolderAccessStatus.PermissionRevoked("Download permission revoked")
                } else {
                    FolderAccessStatus.Accessible
                }
            },
            bytesMap = bytesMap
        )

        executor.execute(
            FileScanRequest(baselineId, sessionId, ScanType.BASELINE, targets, now++)
        )
        promoteToActive(prep, baselineId)

        // Revoke only safTarget2; safTarget1 remains genuinely accessible and empty
        saf2Accessible = false

        val coordinator = FinalScanCoordinator(
            operatingModeRepository = modes,
            sessionRepository = sessions,
            inventoryRepository = inventory,
            scanExecutor = executor,
            evidenceRepository = evidence,
            clock = { now++ },
            idGenerator = { "fin-mixed" }
        )

        val completion = buildCompletionCoordinator(executor, coordinator).finishAndFinalizeSession(sessionId)
        assertTrue(completion is SessionCompletionResult.Completed)
        val completed = completion as SessionCompletionResult.Completed
        // Must NEVER be marked as a complete report
        assertTrue(completed.isPartialReport)
        val summary = reportProvider.getReportSummary(sessionId)!!
        assertEquals(ReportCoverage.PARTIAL, summary.coverage)

        val finalResult = inventory.getScanResult(completed.finalScanId)!!
        val validation = coordinator.validateFinalScan(completed.session, finalResult)
        assertEquals(FinalScanValidationCategory.PARTIAL_WITH_MIXED_TARGET_COVERAGE, validation.category)
        assertFalse(validation.isCompleteSelectedScope)
        assertEquals(setOf(safTarget.id), validation.emptyAccessibleTargetIds)
        assertEquals(setOf(safTarget2.id), validation.inaccessibleTargetIds)

        // Inaccessible target must produce UNAVAILABLE findings, NEVER false REMOVED
        val findings = inventory.getFindings(sessionId)
        assertTrue(findings.none { it.type == FileChangeType.REMOVED })
        assertTrue(findings.any { it.type == FileChangeType.UNAVAILABLE && it.classification == EvidenceClassification.UNAVAILABLE })
    }

    @Test
    fun runFinalScan_enumerationErrorAtRootOrSubfolder_isRejectedAndNeverTreatedAsEmptyOrComplete() = runBlocking {
        // Case A: Fatal root enumeration error returning 0 files (e.g., null cursor / provider EXTRA_ERROR)
        val sessionIdRootErr = "s-final-enum-root-err"
        val baselineIdRootErr = "baseline-$sessionIdRootErr"
        val prepRootErr = setupActiveSession(sessionIdRootErr, listOf(safTarget))

        val doc1Uri = "$safTree/document/doc1"
        val bytesMap = mutableMapOf(doc1Uri to "FILE-ONE".toByteArray())
        var simulateRootNullCursor = false

        val executorRootErr = buildExecutor(
            safQueryProvider = { _, parentDocId ->
                if (simulateRootNullCursor) {
                    DirectoryQueryResult(
                        items = emptyList(),
                        errors = listOf(
                            EnumerationError(
                                uri = safTree,
                                displayName = null,
                                reason = "Storage provider returned null cursor for directory query",
                                isFatal = true
                            )
                        )
                    )
                } else if (parentDocId == "doc1") {
                    DirectoryQueryResult(emptyList())
                } else {
                    DirectoryQueryResult(
                        items = listOf(
                            EnumeratedFile(doc1Uri, "doc1", "doc1.txt", "text/plain", 8L, 1_000L, false, "doc1.txt")
                        )
                    )
                }
            },
            bytesMap = bytesMap
        )

        executorRootErr.execute(
            FileScanRequest(baselineIdRootErr, sessionIdRootErr, ScanType.BASELINE, listOf(safTarget), now++)
        )
        promoteToActive(prepRootErr, baselineIdRootErr)

        simulateRootNullCursor = true
        val coordinatorRootErr = FinalScanCoordinator(
            operatingModeRepository = modes,
            sessionRepository = sessions,
            inventoryRepository = inventory,
            scanExecutor = executorRootErr,
            evidenceRepository = evidence,
            clock = { now++ },
            idGenerator = { "fin-root-err" }
        )

        val completionRootErr = buildCompletionCoordinator(executorRootErr, coordinatorRootErr)
            .finishAndFinalizeSession(sessionIdRootErr)
        assertTrue(completionRootErr is SessionCompletionResult.AwaitingFinalScan)
        val awaitingRootErr = completionRootErr as SessionCompletionResult.AwaitingFinalScan
        assertEquals(SessionStatus.AWAITING_FINAL_SCAN, sessions.getSession(sessionIdRootErr)?.status)
        assertNull(reportProvider.getReportSummary(sessionIdRootErr))
        assertTrue(inventory.getFindings(sessionIdRootErr).none { it.type == FileChangeType.REMOVED })

        val rootErrScan = inventory.getScanResult(awaitingRootErr.finalScanId!!)!!
        val rootErrValidation = coordinatorRootErr.validateFinalScan(sessions.getSession(sessionIdRootErr)!!, rootErrScan)
        assertEquals(FinalScanValidationCategory.ENUMERATION_FAILED_OR_INCOMPLETE, rootErrValidation.category)
        assertFalse(rootErrValidation.isValidForComparison)
        assertFalse(rootErrValidation.isCompleteSelectedScope)

        val rootErrPrep = coordinatorRootErr.prepareBaselineComparison(sessionIdRootErr, awaitingRootErr.finalScanId)
        assertTrue(rootErrPrep is FinalComparisonOutcome.Unavailable)
        val rootErrEv = evidence.getEvidenceById(requireNotNull((rootErrPrep as FinalComparisonOutcome.Unavailable).evidenceRecordId))!!
        assertEquals(EvidenceClassification.UNAVAILABLE, rootErrEv.classification)
    }

    @Test
    fun runFinalScan_partialSubfolderEnumerationErrorOnOnlyTarget_isRejectedAndDoesNotCompleteReport() = runBlocking {
        // Partial enumeration on the only target (enumerated 1 file, then subfolder listing failed)
        // Must STILL be rejected because no target completed full enumeration
        val sessionIdPartial = "s-final-enum-partial"
        val baselineIdPartial = "baseline-$sessionIdPartial"
        val prepPartial = setupActiveSession(sessionIdPartial, listOf(safTarget))

        val doc1Uri = "$safTree/document/doc1"
        val subDirUri = "$safTree/document/subdir"
        val bytesMap = mutableMapOf(doc1Uri to "FILE-ONE".toByteArray())
        var simulateSubdirError = false
        val executorPartial = buildExecutor(
            safQueryProvider = { _, parentDocId ->
                when (parentDocId) {
                    "subdir" -> if (simulateSubdirError) {
                        DirectoryQueryResult(
                            items = emptyList(),
                            errors = listOf(EnumerationError(subDirUri, "subdir", "I/O error listing subdir", isFatal = true))
                        )
                    } else {
                        DirectoryQueryResult(emptyList())
                    }
                    "doc1" -> DirectoryQueryResult(emptyList())
                    else -> DirectoryQueryResult(
                        items = listOf(
                            EnumeratedFile(doc1Uri, "doc1", "doc1.txt", "text/plain", 8L, 1_000L, false, "doc1.txt"),
                            EnumeratedFile(subDirUri, "subdir", "subdir", "vnd.android.document/directory", null, 1_000L, true, "subdir")
                        )
                    )
                }
            },
            bytesMap = bytesMap
        )

        executorPartial.execute(
            FileScanRequest(baselineIdPartial, sessionIdPartial, ScanType.BASELINE, listOf(safTarget), now++)
        )
        promoteToActive(prepPartial, baselineIdPartial)

        simulateSubdirError = true
        val coordinatorPartial = FinalScanCoordinator(
            operatingModeRepository = modes,
            sessionRepository = sessions,
            inventoryRepository = inventory,
            scanExecutor = executorPartial,
            evidenceRepository = evidence,
            clock = { now++ },
            idGenerator = { "fin-sub-err" }
        )

        val completionPartial = buildCompletionCoordinator(executorPartial, coordinatorPartial)
            .finishAndFinalizeSession(sessionIdPartial)
        assertTrue(completionPartial is SessionCompletionResult.AwaitingFinalScan)
        assertEquals(SessionStatus.AWAITING_FINAL_SCAN, sessions.getSession(sessionIdPartial)?.status)
        assertNull(reportProvider.getReportSummary(sessionIdPartial))
        assertTrue(inventory.getFindings(sessionIdPartial).none { it.type == FileChangeType.REMOVED })

        val partialScanId = (completionPartial as SessionCompletionResult.AwaitingFinalScan).finalScanId!!
        val partialResult = inventory.getScanResult(partialScanId)!!
        assertEquals(ScanStatus.PARTIAL, partialResult.run.status)
        assertEquals(1, partialResult.run.itemCount)

        val partialValidation = coordinatorPartial.validateFinalScan(sessions.getSession(sessionIdPartial)!!, partialResult)
        assertEquals(FinalScanValidationCategory.ENUMERATION_FAILED_OR_INCOMPLETE, partialValidation.category)
        assertFalse(partialValidation.isValidForComparison)
    }

    @Test
    fun prepareBaselineComparison_rejectsCancelledFailedUnhashedAndNonTerminalScans() = runBlocking {
        val sessionId = "s-final-invalid-cases"
        val baselineId = "baseline-$sessionId"
        val prep = setupActiveSession(sessionId)

        val executor = buildExecutor()
        executor.execute(
            FileScanRequest(baselineId, sessionId, ScanType.BASELINE, listOf(safTarget), now++)
        )
        val active = promoteToActive(prep, baselineId)
        sessions.updateSession(
            sessionId,
            SessionStatus.ACTIVE,
            active.copy(status = SessionStatus.AWAITING_FINAL_SCAN, finalScanRequestedAtEpochMillis = now++)
        )

        val coordinator = FinalScanCoordinator(
            operatingModeRepository = modes,
            sessionRepository = sessions,
            inventoryRepository = inventory,
            scanExecutor = executor,
            evidenceRepository = evidence,
            clock = { now++ }
        )

        // 7a. Missing / never executed scan
        val missingOutcome = coordinator.prepareBaselineComparison(sessionId, "nonexistent-final")
        assertTrue(missingOutcome is FinalComparisonOutcome.Unavailable)
        assertEquals(
            FinalScanValidationCategory.NOT_EXECUTED_OR_INVALID,
            (missingOutcome as FinalComparisonOutcome.Unavailable).validation?.category
        )
        assertNull(missingOutcome.evidenceRecordId)

        // 7b. Non-terminal PENDING scan (must reject AND must not poison evidence ID for later completion)
        val pendingFinalId = "final-$sessionId-pending"
        inventory.saveScanRun(
            ScanRun(
                id = pendingFinalId,
                sessionId = sessionId,
                type = ScanType.FINAL,
                status = ScanStatus.PENDING,
                requestedAtEpochMillis = now + 5,
                startedAtEpochMillis = null,
                endedAtEpochMillis = null,
                targetIds = listOf(safTarget.id)
            )
        )
        val pendingOutcome = coordinator.prepareBaselineComparison(sessionId, pendingFinalId)
        assertTrue(pendingOutcome is FinalComparisonOutcome.Unavailable)
        assertEquals(
            FinalScanValidationCategory.NOT_EXECUTED_OR_INVALID,
            (pendingOutcome as FinalComparisonOutcome.Unavailable).validation?.category
        )
        assertNull(pendingOutcome.evidenceRecordId)

        // 6. Cancelled scan
        val cancelledFinalId = "final-$sessionId-cancelled"
        inventory.saveScanResult(
            FileScanResult(
                run = ScanRun(
                    id = cancelledFinalId,
                    sessionId = sessionId,
                    type = ScanType.FINAL,
                    status = ScanStatus.CANCELLED,
                    requestedAtEpochMillis = now + 10,
                    startedAtEpochMillis = now + 11,
                    endedAtEpochMillis = now + 15,
                    targetIds = listOf(safTarget.id),
                    targetOutcomes = listOf(
                        TargetScanOutcome(
                            targetId = safTarget.id,
                            status = TargetScanStatus.UNAVAILABLE,
                            enumeratedCount = 0,
                            hashedCount = 0,
                            details = "Cancelled by owner"
                        )
                    ),
                    itemCount = 0,
                    hashedCount = 0,
                    details = "Final scan cancelled before completion."
                ),
                items = emptyList()
            )
        )
        val cancelledOutcome = coordinator.prepareBaselineComparison(sessionId, cancelledFinalId)
        assertTrue(cancelledOutcome is FinalComparisonOutcome.Unavailable)
        val unavail = cancelledOutcome as FinalComparisonOutcome.Unavailable
        assertEquals(FinalScanValidationCategory.CANCELLED, unavail.validation?.category)
        assertTrue(unavail.reason.contains("cancelled", ignoreCase = true))

        val ev = evidence.getEvidenceById(requireNotNull(unavail.evidenceRecordId))
        assertNotNull(ev)
        assertEquals(EvidenceClassification.UNAVAILABLE, ev!!.classification)
        assertEquals("CANCELLED", ev.details["validationCategory"])
        assertEquals(0, inventory.getFindings(sessionId).size)

        // 5b. FAILED scan even when itemCount > 0
        val failedWithItemsId = "final-$sessionId-failed-items"
        inventory.saveScanResult(
            FileScanResult(
                run = ScanRun(
                    id = failedWithItemsId,
                    sessionId = sessionId,
                    type = ScanType.FINAL,
                    status = ScanStatus.FAILED,
                    requestedAtEpochMillis = now + 20,
                    startedAtEpochMillis = now + 21,
                    endedAtEpochMillis = now + 25,
                    targetIds = listOf(safTarget.id),
                    targetOutcomes = listOf(
                        TargetScanOutcome(
                            targetId = safTarget.id,
                            status = TargetScanStatus.FAILED,
                            enumeratedCount = 1,
                            hashedCount = 0,
                            details = "Provider crashed mid-scan"
                        )
                    ),
                    itemCount = 1,
                    hashedCount = 0,
                    details = "Final scan failed after partial read."
                ),
                items = listOf(
                    FileScanItem(
                        id = "failed-item-1",
                        scanRunId = failedWithItemsId,
                        sessionId = sessionId,
                        targetId = safTarget.id,
                        displayName = "partial.txt",
                        documentUri = "$safTree/document/partial",
                        mimeType = "text/plain",
                        sizeBytes = 10L,
                        createdAtEpochMillis = null,
                        modifiedAtEpochMillis = now + 20,
                        sha256 = null,
                        hashStatus = FileHashStatus.READ_ERROR,
                        accessStatus = FileAccessStatus.READ_ERROR,
                        scannedAtEpochMillis = now + 22,
                        classification = EvidenceClassification.UNAVAILABLE
                    )
                )
            )
        )
        val failedWithItemsOutcome = coordinator.prepareBaselineComparison(sessionId, failedWithItemsId)
        assertTrue(failedWithItemsOutcome is FinalComparisonOutcome.Unavailable)
        assertEquals(
            FinalScanValidationCategory.ENUMERATION_FAILED_OR_INCOMPLETE,
            (failedWithItemsOutcome as FinalComparisonOutcome.Unavailable).validation?.category
        )

        // 5c. Accessible file lacking SHA-256 verification (must require fresh SHA-256 verification)
        val unhashedFinalId = "final-$sessionId-unhashed"
        inventory.saveScanResult(
            FileScanResult(
                run = ScanRun(
                    id = unhashedFinalId,
                    sessionId = sessionId,
                    type = ScanType.FINAL,
                    status = ScanStatus.COMPLETED,
                    requestedAtEpochMillis = now + 30,
                    startedAtEpochMillis = now + 31,
                    endedAtEpochMillis = now + 35,
                    targetIds = listOf(safTarget.id),
                    targetOutcomes = listOf(
                        TargetScanOutcome(
                            targetId = safTarget.id,
                            status = TargetScanStatus.COMPLETE,
                            enumeratedCount = 1,
                            hashedCount = 0
                        )
                    ),
                    itemCount = 1,
                    hashedCount = 0
                ),
                items = listOf(
                    FileScanItem(
                        id = "unhashed-item-1",
                        scanRunId = unhashedFinalId,
                        sessionId = sessionId,
                        targetId = safTarget.id,
                        displayName = "skipped_hash.txt",
                        documentUri = "$safTree/document/skipped",
                        mimeType = "text/plain",
                        sizeBytes = 10L,
                        createdAtEpochMillis = null,
                        modifiedAtEpochMillis = now + 30,
                        sha256 = null,
                        hashStatus = FileHashStatus.NOT_ATTEMPTED,
                        accessStatus = FileAccessStatus.READABLE,
                        scannedAtEpochMillis = now + 32,
                        classification = EvidenceClassification.OBSERVED
                    )
                )
            )
        )
        val unhashedOutcome = coordinator.prepareBaselineComparison(sessionId, unhashedFinalId)
        assertTrue(unhashedOutcome is FinalComparisonOutcome.Unavailable)
        assertEquals(
            FinalScanValidationCategory.ENUMERATION_FAILED_OR_INCOMPLETE,
            (unhashedOutcome as FinalComparisonOutcome.Unavailable).validation?.category
        )
        assertTrue(unhashedOutcome.reason.contains("SHA-256", ignoreCase = true))

        // SessionCompletionCoordinator must NOT complete or generate a report for the cancelled final scan
        val completionCoordinator = buildCompletionCoordinator(executor, coordinator)
        val completionForCancelled = completionCoordinator.finishAndFinalizeSession(sessionId)
        assertTrue(completionForCancelled is SessionCompletionResult.AwaitingFinalScan)
    }
}
