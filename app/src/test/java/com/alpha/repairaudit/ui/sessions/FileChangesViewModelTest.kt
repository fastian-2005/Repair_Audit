package com.alpha.repairaudit.ui.sessions

import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileChangeFinding
import com.alpha.repairaudit.core.model.FileChangeType
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.FileScanItem
import com.alpha.repairaudit.core.model.FileScanResult
import com.alpha.repairaudit.core.model.ScanRun
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.model.TargetScanOutcome
import com.alpha.repairaudit.core.model.TargetScanStatus
import com.alpha.repairaudit.fake.FakeFileInventoryRepository
import com.alpha.repairaudit.fake.FakeSessionRepository
import com.alpha.repairaudit.fake.FakeStore
import com.alpha.repairaudit.fixtures.RepairAuditFixtures
import com.alpha.repairaudit.monitoring.files.FileAuditAnalysisResult
import com.alpha.repairaudit.monitoring.files.FileChangeDetectionEngine
import com.alpha.repairaudit.monitoring.files.FinalComparisonOutcome
import com.alpha.repairaudit.monitoring.files.FinalFileScanOperation
import com.alpha.repairaudit.monitoring.files.FinalScanOutcome
import com.alpha.repairaudit.monitoring.files.IncrementalScanStats
import com.alpha.repairaudit.monitoring.files.PeriodicFileScanOperation
import com.alpha.repairaudit.monitoring.files.PeriodicScanOutcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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

class FileChangesViewModelTest {

    private var now = RepairAuditFixtures.REFERENCE_TIME
    private lateinit var store: FakeStore
    private lateinit var sessions: FakeSessionRepository
    private lateinit var inventory: FakeFileInventoryRepository
    private lateinit var scope: CoroutineScope

    private val target = ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "Documents", RepairAuditFixtures.TARGET_URI)

    @Before
    fun setUp() {
        store = FakeStore()
        sessions = FakeSessionRepository(store)
        inventory = FakeFileInventoryRepository(store)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun loadSession_computesComparisonAndDuplicatesFromBaselineAndLatestScan() = runBlocking {
        val sessionId = "s-vm-1"
        val baselineId = "base-$sessionId"
        val periodicId = "per-$sessionId"

        val prep = RepairAuditFixtures.session(SessionStatus.PREPARING, sessionId).let {
            it.copy(configuration = it.configuration.copy(scanTargets = listOf(target)))
        }
        sessions.createSession(prep)

        val dupHash = "e".repeat(64)
        val baseItem = FileScanItem(
            id = "b1",
            scanRunId = baselineId,
            sessionId = sessionId,
            targetId = target.id,
            displayName = "orig.txt",
            documentUri = "uri://orig",
            mimeType = "text/plain",
            sizeBytes = 10L,
            createdAtEpochMillis = null,
            modifiedAtEpochMillis = 1_000L,
            sha256 = dupHash,
            hashStatus = FileHashStatus.SUCCESS,
            accessStatus = FileAccessStatus.READABLE,
            scannedAtEpochMillis = now,
            classification = EvidenceClassification.OBSERVED
        )
        val perItem1 = baseItem.copy(id = "p1", scanRunId = periodicId)
        val perItem2 = baseItem.copy(
            id = "p2",
            scanRunId = periodicId,
            displayName = "copy.txt",
            documentUri = "uri://copy"
        )

        inventory.saveScanResult(
            FileScanResult(
                run = ScanRun(
                    id = baselineId,
                    sessionId = sessionId,
                    type = ScanType.BASELINE,
                    status = ScanStatus.COMPLETED,
                    requestedAtEpochMillis = now,
                    startedAtEpochMillis = now + 1,
                    endedAtEpochMillis = now + 5,
                    targetIds = listOf(target.id),
                    targetOutcomes = listOf(TargetScanOutcome(target.id, TargetScanStatus.COMPLETE, 1, 1)),
                    itemCount = 1,
                    hashedCount = 1
                ),
                items = listOf(baseItem)
            )
        )
        val ready = prep.copy(
            status = SessionStatus.READY,
            startedAtEpochMillis = now,
            baselineScanId = baselineId
        )
        sessions.updateSession(sessionId, SessionStatus.PREPARING, ready)
        sessions.updateSession(sessionId, SessionStatus.READY, ready.copy(status = SessionStatus.ACTIVE))

        inventory.saveScanResult(
            FileScanResult(
                run = ScanRun(
                    id = periodicId,
                    sessionId = sessionId,
                    type = ScanType.PERIODIC,
                    status = ScanStatus.COMPLETED,
                    requestedAtEpochMillis = now + 100,
                    startedAtEpochMillis = now + 101,
                    endedAtEpochMillis = now + 110,
                    targetIds = listOf(target.id),
                    targetOutcomes = listOf(TargetScanOutcome(target.id, TargetScanStatus.COMPLETE, 2, 2)),
                    itemCount = 2,
                    hashedCount = 2
                ),
                items = listOf(perItem1, perItem2)
            )
        )

        val vm = FileChangesViewModel(
            sessionRepository = sessions,
            fileInventoryRepository = inventory,
            coroutineScope = scope
        )
        vm.loadSession(sessionId)

        val state = vm.uiState.value
        assertFalse(state.isLoading)
        val analysis = requireNotNull(state.analysis)
        assertEquals(1, analysis.additions.size)
        assertEquals(1, analysis.duplicateGroups.size)
        val dupEntries = analysis.duplicateGroups.single().entries
        assertEquals(listOf(1_000L, 1_000L), dupEntries.map { it.modifiedAtEpochMillis })
        assertEquals(listOf(now, now), dupEntries.map { it.scannedAtEpochMillis })
        assertTrue(state.canRunPeriodicScan)
    }

    @Test
    fun onRunPeriodicScanNow_updatesIncrementalStatsAndStatusMessage() = runBlocking {
        val sessionId = "s-vm-2"
        val baselineId = "base-$sessionId"
        val prep = RepairAuditFixtures.session(SessionStatus.PREPARING, sessionId).let {
            it.copy(configuration = it.configuration.copy(scanTargets = listOf(target)))
        }
        sessions.createSession(prep)
        inventory.saveScanResult(
            FileScanResult(
                run = ScanRun(
                    id = baselineId,
                    sessionId = sessionId,
                    type = ScanType.BASELINE,
                    status = ScanStatus.COMPLETED,
                    requestedAtEpochMillis = now,
                    startedAtEpochMillis = now + 1,
                    endedAtEpochMillis = now + 5,
                    targetIds = listOf(target.id),
                    targetOutcomes = listOf(TargetScanOutcome(target.id, TargetScanStatus.COMPLETE, 0, 0)),
                    itemCount = 0,
                    hashedCount = 0
                ),
                items = emptyList()
            )
        )
        val ready = prep.copy(
            status = SessionStatus.READY,
            startedAtEpochMillis = now,
            baselineScanId = baselineId
        )
        sessions.updateSession(sessionId, SessionStatus.PREPARING, ready)
        sessions.updateSession(sessionId, SessionStatus.READY, ready.copy(status = SessionStatus.ACTIVE))

        val fakeOp = object : PeriodicFileScanOperation {
            override suspend fun runPeriodicScan(
                sessionId: String,
                requestedScanRunId: String?
            ): PeriodicScanOutcome {
                val run = ScanRun(
                    id = "per-manual",
                    sessionId = sessionId,
                    type = ScanType.PERIODIC,
                    status = ScanStatus.COMPLETED,
                    requestedAtEpochMillis = now + 10,
                    startedAtEpochMillis = now + 11,
                    endedAtEpochMillis = now + 20,
                    targetIds = listOf(target.id),
                    targetOutcomes = listOf(TargetScanOutcome(target.id, TargetScanStatus.COMPLETE, 0, 0)),
                    itemCount = 0,
                    hashedCount = 0
                )
                return PeriodicScanOutcome.Executed(
                    scanResult = FileScanResult(run, emptyList()),
                    incrementalStats = IncrementalScanStats(
                        incrementalModeActive = true,
                        totalEvaluated = 3,
                        reusedHashCount = 2,
                        rehashedNewFileCount = 1,
                        rehashedMetadataOrTimestampChangedCount = 0,
                        retriedPriorFailureCount = 0,
                        fullScanHashedCount = 0
                    ),
                    analysis = FileAuditAnalysisResult(
                        sessionId = sessionId,
                        baselineScanId = baselineId,
                        previousScanId = null,
                        comparisonScanId = "per-manual",
                        comparisonScanType = ScanType.PERIODIC,
                        comparedAtEpochMillis = now + 20,
                        additions = emptyList(),
                        removals = emptyList(),
                        accessLostNotices = emptyList(),
                        modifications = emptyList(),
                        likelyMovesOrRenames = emptyList(),
                        duplicateGroups = emptyList(),
                        unavailableNotes = emptyList(),
                        repositoryFindings = emptyList()
                    ),
                    evidenceRecordId = "ev-1"
                )
            }
        }

        val vm = FileChangesViewModel(
            sessionRepository = sessions,
            fileInventoryRepository = inventory,
            periodicScanOperation = fakeOp,
            changeDetectionEngine = FileChangeDetectionEngine(),
            coroutineScope = scope
        )
        vm.loadSession(sessionId)
        vm.onRunPeriodicScanNow()

        val state = vm.uiState.value
        assertFalse(state.isRunningPeriodicScan)
        assertNotNull(state.lastIncrementalStats)
        assertEquals(2, state.lastIncrementalStats!!.reusedHashCount)
        assertTrue(state.statusMessage?.contains("Reused 2 unchanged hash(es)") == true)
    }

    @Test
    fun loadSession_surfacesLatestCancelledScanNoticeAndPreparesFinalComparison() = runBlocking {
        val sessionId = "s-vm-3"
        val baselineId = "base-$sessionId"
        val cancelledId = "per-cancel-$sessionId"
        val finalId = "final-$sessionId"

        val prep = RepairAuditFixtures.session(SessionStatus.PREPARING, sessionId).let {
            it.copy(configuration = it.configuration.copy(scanTargets = listOf(target)))
        }
        sessions.createSession(prep)
        inventory.saveScanResult(
            FileScanResult(
                run = ScanRun(
                    id = baselineId,
                    sessionId = sessionId,
                    type = ScanType.BASELINE,
                    status = ScanStatus.COMPLETED,
                    requestedAtEpochMillis = now,
                    startedAtEpochMillis = now + 1,
                    endedAtEpochMillis = now + 5,
                    targetIds = listOf(target.id),
                    targetOutcomes = listOf(TargetScanOutcome(target.id, TargetScanStatus.COMPLETE, 0, 0)),
                    itemCount = 0,
                    hashedCount = 0
                ),
                items = emptyList()
            )
        )
        val ready = prep.copy(status = SessionStatus.READY, startedAtEpochMillis = now, baselineScanId = baselineId)
        sessions.updateSession(sessionId, SessionStatus.PREPARING, ready)
        sessions.updateSession(sessionId, SessionStatus.READY, ready.copy(status = SessionStatus.ACTIVE))

        // Persist a cancelled periodic scan
        inventory.saveScanResult(
            FileScanResult(
                run = ScanRun(
                    id = cancelledId,
                    sessionId = sessionId,
                    type = ScanType.PERIODIC,
                    status = ScanStatus.CANCELLED,
                    requestedAtEpochMillis = now + 20,
                    startedAtEpochMillis = now + 21,
                    endedAtEpochMillis = now + 25,
                    targetIds = listOf(target.id),
                    targetOutcomes = listOf(TargetScanOutcome(target.id, TargetScanStatus.UNAVAILABLE, 0, 0, "Cancelled")),
                    itemCount = 0,
                    hashedCount = 0,
                    details = "Periodic scan cancelled by user"
                ),
                items = emptyList()
            )
        )

        var preparedFinalId: String? = null
        val fakeFinalOp = object : FinalFileScanOperation {
            override suspend fun runFinalScan(sessionId: String, requestedScanRunId: String?): FinalScanOutcome {
                return FinalScanOutcome.Skipped("Not called")
            }

            override suspend fun prepareBaselineComparison(sessionId: String, finalScanId: String): FinalComparisonOutcome {
                preparedFinalId = finalScanId
                return FinalComparisonOutcome.Prepared(
                    analysis = FileAuditAnalysisResult(
                        sessionId = sessionId,
                        baselineScanId = baselineId,
                        previousScanId = null,
                        comparisonScanId = finalScanId,
                        comparisonScanType = ScanType.FINAL,
                        comparedAtEpochMillis = now + 60,
                        additions = emptyList(),
                        removals = emptyList(),
                        accessLostNotices = emptyList(),
                        modifications = emptyList(),
                        likelyMovesOrRenames = emptyList(),
                        duplicateGroups = emptyList(),
                        unavailableNotes = emptyList(),
                        repositoryFindings = emptyList()
                    ),
                    savedFindingsCount = 0,
                    evidenceRecordId = "ev-final"
                )
            }
        }

        val vm = FileChangesViewModel(
            sessionRepository = sessions,
            fileInventoryRepository = inventory,
            periodicScanOperation = null,
            changeDetectionEngine = FileChangeDetectionEngine(),
            coroutineScope = scope,
            finalScanOperation = fakeFinalOp
        )
        vm.loadSession(sessionId)

        // Cancelled scan is surfaced, while baseline remains the latest valid analysis
        assertEquals(cancelledId, vm.uiState.value.latestCancelledScan?.id)
        assertEquals(baselineId, vm.uiState.value.latestScan?.id)

        // Now complete a FINAL scan -> triggers prepareBaselineComparison & clears latestCancelledScan
        inventory.saveScanResult(
            FileScanResult(
                run = ScanRun(
                    id = finalId,
                    sessionId = sessionId,
                    type = ScanType.FINAL,
                    status = ScanStatus.COMPLETED,
                    requestedAtEpochMillis = now + 50,
                    startedAtEpochMillis = now + 51,
                    endedAtEpochMillis = now + 60,
                    targetIds = listOf(target.id),
                    targetOutcomes = listOf(TargetScanOutcome(target.id, TargetScanStatus.COMPLETE, 0, 0)),
                    itemCount = 0,
                    hashedCount = 0
                ),
                items = emptyList()
            )
        )

        assertEquals(finalId, preparedFinalId)
        assertEquals(null, vm.uiState.value.latestCancelledScan)
        assertEquals(ScanType.FINAL, vm.uiState.value.analysis?.comparisonScanType)
    }

    @Test
    fun onSelectFilter_andPersistedFindings_updateUiState() = runBlocking {
        val sessionId = "s-vm-4"
        val baselineId = "base-$sessionId"
        val periodicId = "per-$sessionId"
        val prep = RepairAuditFixtures.session(SessionStatus.PREPARING, sessionId).let {
            it.copy(configuration = it.configuration.copy(scanTargets = listOf(target)))
        }
        sessions.createSession(prep)
        inventory.saveScanResult(
            FileScanResult(
                run = ScanRun(
                    id = baselineId,
                    sessionId = sessionId,
                    type = ScanType.BASELINE,
                    status = ScanStatus.COMPLETED,
                    requestedAtEpochMillis = now,
                    startedAtEpochMillis = now + 1,
                    endedAtEpochMillis = now + 5,
                    targetIds = listOf(target.id),
                    targetOutcomes = listOf(TargetScanOutcome(target.id, TargetScanStatus.COMPLETE, 0, 0)),
                    itemCount = 0,
                    hashedCount = 0
                ),
                items = emptyList()
            )
        )
        val ready = prep.copy(status = SessionStatus.READY, startedAtEpochMillis = now, baselineScanId = baselineId)
        sessions.updateSession(sessionId, SessionStatus.PREPARING, ready)
        sessions.updateSession(sessionId, SessionStatus.READY, ready.copy(status = SessionStatus.ACTIVE))

        val addedItem = FileScanItem(
            id = "item-1",
            scanRunId = periodicId,
            sessionId = sessionId,
            targetId = target.id,
            displayName = "invoice.pdf",
            documentUri = "uri://invoice.pdf",
            mimeType = "application/pdf",
            sizeBytes = 512L,
            createdAtEpochMillis = null,
            modifiedAtEpochMillis = now + 40,
            sha256 = "f".repeat(64),
            hashStatus = FileHashStatus.SUCCESS,
            accessStatus = FileAccessStatus.READABLE,
            scannedAtEpochMillis = now + 45,
            classification = EvidenceClassification.OBSERVED
        )
        inventory.saveScanResult(
            FileScanResult(
                run = ScanRun(
                    id = periodicId,
                    sessionId = sessionId,
                    type = ScanType.PERIODIC,
                    status = ScanStatus.COMPLETED,
                    requestedAtEpochMillis = now + 40,
                    startedAtEpochMillis = now + 41,
                    endedAtEpochMillis = now + 50,
                    targetIds = listOf(target.id),
                    targetOutcomes = listOf(TargetScanOutcome(target.id, TargetScanStatus.COMPLETE, 1, 1)),
                    itemCount = 1,
                    hashedCount = 1
                ),
                items = listOf(addedItem)
            )
        )

        inventory.saveFindings(
            listOf(
                FileChangeFinding(
                    id = "f-1",
                    sessionId = sessionId,
                    type = FileChangeType.ADDED,
                    baselineScanId = baselineId,
                    comparisonScanId = periodicId,
                    baselineItemIds = emptyList(),
                    comparisonItemIds = listOf("item-1"),
                    classification = EvidenceClassification.INFERRED,
                    explanation = "Added invoice.pdf",
                    comparedAtEpochMillis = now + 50
                )
            )
        )

        val vm = FileChangesViewModel(
            sessionRepository = sessions,
            fileInventoryRepository = inventory,
            coroutineScope = scope
        )
        vm.loadSession(sessionId)

        assertEquals(FileChangeFilter.ALL, vm.uiState.value.selectedFilter)
        assertEquals(1, vm.uiState.value.persistedFindings.size)
        assertEquals("f-1", vm.uiState.value.persistedFindings.single().id)

        vm.onSelectFilter(FileChangeFilter.DUPLICATES)
        assertEquals(FileChangeFilter.DUPLICATES, vm.uiState.value.selectedFilter)
    }
}
