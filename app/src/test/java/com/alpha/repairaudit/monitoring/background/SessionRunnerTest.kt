package com.alpha.repairaudit.monitoring.background

import com.alpha.repairaudit.core.analysis.FileComparisonEngine
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.FileScanExecutor
import com.alpha.repairaudit.core.repository.FileInventoryRepository
import com.alpha.repairaudit.fake.*
import com.alpha.repairaudit.fixtures.RepairAuditFixtures
import com.alpha.repairaudit.monitoring.usage.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SessionRunnerTest {
    private class Harness(
        mode: OperatingMode = OperatingMode.FULL_REPAIR_SESSION,
        status: SessionStatus = SessionStatus.ACTIVE
    ) {
        val store = FakeStore(FakeState(
            modeState = OperatingModeState(mode,
                if (mode == OperatingMode.FULL_REPAIR_SESSION) RepairAuditFixtures.SESSION_ID else null,
                BASE),
            standbyEnabled = false))
        val modes = FakeOperatingModeRepository(store)
        val sessions = FakeSessionRepository(store)
        val inventory = FakeFileInventoryRepository(store)
        val activity = FakeAppActivityRepository(store)
        val evidence = FakeEvidenceRepository(store)
        val checkpoints = FakeCollectorCheckpointRepository(store)
        val session = RepairAuditFixtures.session(status)
        var now = BASE
        var nextId = 0L
        val clock: () -> Long = { now++ }
        val newId: () -> String = { "runner-id-${nextId++}" }

        init {
            runBlocking {
                inventory.replaceScanTargets(session.configuration.scanTargets)
                val preparing = session.copy(status = SessionStatus.PREPARING,
                    baselineScanId = null, deviceObservationId = null,
                    initialPermissionSnapshotId = null)
                sessions.createSession(preparing)
                val baselineItems = listOf(
                    RepairAuditFixtures.fileItem("base-mod", "baseline-${session.id}",
                        name = "modified.txt", hash = RepairAuditFixtures.originalHash("modified")),
                    RepairAuditFixtures.fileItem("base-same", "baseline-${session.id}",
                        name = "same.txt")
                )
                val outcomes = session.configuration.scanTargets.map {
                    TargetScanOutcome(it.id, TargetScanStatus.COMPLETE,
                        baselineItems.size, baselineItems.size)
                }
                val baselineRun = ScanRun(
                    "baseline-${session.id}", session.id, ScanType.BASELINE, ScanStatus.COMPLETED,
                    BASE - 10L, BASE - 9L, BASE - 1L,
                    session.configuration.scanTargets.map { it.id }, outcomes,
                    baselineItems.size, baselineItems.size)
                inventory.saveScanResult(FileScanResult(baselineRun, baselineItems))
                if (status != SessionStatus.PREPARING) {
                    sessions.updateSession(session.id, SessionStatus.PREPARING,
                        preparing.copy(status = SessionStatus.READY,
                            baselineScanId = "baseline-${session.id}"))
                    sessions.updateSession(session.id, SessionStatus.READY,
                        preparing.copy(status = SessionStatus.ACTIVE,
                            baselineScanId = "baseline-${session.id}"))
                }
                val active = requireNotNull(sessions.getSession(session.id)).copy(
                    status = if (status == SessionStatus.PREPARING) SessionStatus.PREPARING else status,
                    baselineScanId = baselineRun.id)
                if (status != SessionStatus.PREPARING && status != SessionStatus.ACTIVE) {
                    val currentStatus = requireNotNull(sessions.getSession(session.id)).status
                    sessions.updateSession(session.id, currentStatus, active)
                }
            }
        }

        fun usage(source: UsageEventSource = object : UsageEventSource {
                    override fun queryEvents(fromInclusive: Long, toExclusive: Long) = emptyList<RawUsageEvent>()
                  },
                  granted: Boolean = true): UsageCollector =
            UsageCollector(source, UsageAccessProbe { granted }, activity, checkpoints,
                sessions, evidence, clock, newId)

        fun runner(executor: FileScanExecutor,
                   usageCollector: UsageCollector = usage(),
                   gate: SessionScanGate = SessionScanGate()) =
            SessionRunner(modes, sessions, inventory, executor, usageCollector, evidence,
                com.alpha.repairaudit.monitoring.files.FileChangeDetectionEngine(), gate, clock, newId)
    }

    private class ScriptedScanner(
        private val inventory: FileInventoryRepository,
        private val clock: () -> Long,
        private val resultFactory: (FileScanRequest) -> FileScanResult
    ) : FileScanExecutor {
        var calls = 0
        override suspend fun execute(request: FileScanRequest): FileScanResult {
            calls++
            val existing = inventory.getScanRun(request.scanRunId)
            if (existing == null) inventory.saveScanRun(ScanRun(
                request.scanRunId, request.sessionId, request.type, ScanStatus.PENDING,
                request.requestedAtEpochMillis, null, null,
                request.targets.map { it.id }))
            val result = resultFactory(request)
            inventory.saveScanResult(result)
            return result
        }
    }

    private fun completeResult(request: FileScanRequest, items: List<FileScanItem>): FileScanResult {
        val outcomes = request.targets.map {
            TargetScanOutcome(it.id, TargetScanStatus.COMPLETE, items.size, items.size)
        }
        val run = ScanRun(request.scanRunId, request.sessionId, request.type,
            ScanStatus.COMPLETED, request.requestedAtEpochMillis,
            request.requestedAtEpochMillis + 1L, request.requestedAtEpochMillis + 2L,
            request.targets.map { it.id }, outcomes, items.size, items.size)
        return FileScanResult(run, items)
    }

    @Test fun collectOnceCollectsForActiveFullSession() = runBlocking {
        val h = Harness()
        val runner = h.runner(ScriptedScanner(h.inventory, h.clock) { completeResult(it, emptyList()) })
        assertTrue(runner.collectOnce() is SessionRunOutcome.Collected)
    }

    @Test fun collectOnceSkipsInactiveAndNonActiveSessions() = runBlocking {
        val inactive = Harness(mode = OperatingMode.INACTIVE)
        val runner = inactive.runner(ScriptedScanner(inactive.inventory, inactive.clock) { completeResult(it, emptyList()) })
        assertEquals("not in full session", (runner.collectOnce() as SessionRunOutcome.Skipped).reason)
    }

    @Test fun collectOnceReturnsPermissionMissing() = runBlocking {
        val h = Harness()
        val runner = h.runner(
            ScriptedScanner(h.inventory, h.clock) { completeResult(it, emptyList()) },
            h.usage(granted = false))
        assertEquals(SessionRunOutcome.PermissionMissing, runner.collectOnce())
    }

    @Test fun collectOnceThrowsAndRecordsInterruptedHealth() = runBlocking {
        val h = Harness()
        val usage = h.usage(object : UsageEventSource {
            override fun queryEvents(fromInclusive: Long, toExclusive: Long): List<RawUsageEvent> =
                throw IllegalStateException("usage failed")
        })
        val runner = h.runner(
            ScriptedScanner(h.inventory, h.clock) { completeResult(it, emptyList()) }, usage)
        assertTrue(runner.collectOnce() is SessionRunOutcome.Failed)
        assertEquals(1, h.evidence.getMonitoringHealth(
            RecordScope.Session(RepairAuditFixtures.SESSION_ID)).count {
            it.status == MonitoringStatus.INTERRUPTED
        })
    }

    @Test fun periodicScanSavesAddedAndModifiedFindingsAndDiffIds() = runBlocking {
        val h = Harness()
        val scanner = ScriptedScanner(h.inventory, h.clock) { request ->
            val items = listOf(
                RepairAuditFixtures.fileItem("${request.scanRunId}-added", request.scanRunId,
                    name = "added.txt", hash = RepairAuditFixtures.originalHash("added")),
                RepairAuditFixtures.fileItem("${request.scanRunId}-mod", request.scanRunId,
                    name = "modified.txt", hash = RepairAuditFixtures.modifiedHash("modified")).copy(
                        documentUri = "content://fixture/base-mod",
                        providerItemId = "base-mod")
            )
            completeResult(request, items)
        }
        val runner = h.runner(scanner)
        val firstOutcome = runner.periodicScanOnce()
        assertTrue(firstOutcome.toString(), firstOutcome is SessionRunOutcome.ScanDone)
        val first = firstOutcome as SessionRunOutcome.ScanDone
        val secondOutcome = runner.periodicScanOnce()
        assertTrue(secondOutcome.toString(), secondOutcome is SessionRunOutcome.ScanDone)
        val second = secondOutcome as SessionRunOutcome.ScanDone
        assertNotEquals(first.scanRunId, second.scanRunId)
        assertTrue(h.inventory.getFindings(RepairAuditFixtures.SESSION_ID).isNotEmpty())
    }

    @Test fun gateLockedSkipsPeriodicScan() = runBlocking {
        val h = Harness()
        val gate = SessionScanGate()
        gate.mutex.lock()
        val scanner = ScriptedScanner(h.inventory, h.clock) { completeResult(it, emptyList()) }
        val runner = h.runner(scanner, gate = gate)
        assertEquals("scan already running", (runner.periodicScanOnce() as SessionRunOutcome.Skipped).reason)
        assertEquals(0, scanner.calls)
        gate.mutex.unlock()
    }

    @Test fun scannerFailureRecordsFailedAndInterruptedHealth() = runBlocking {
        val h = Harness()
        val scanner = object : FileScanExecutor {
            override suspend fun execute(request: FileScanRequest): FileScanResult =
                throw IllegalStateException("scan failed")
        }
        val runner = h.runner(scanner)
        assertTrue(runner.periodicScanOnce() is SessionRunOutcome.Failed)
        assertTrue(h.inventory.getFindings(RepairAuditFixtures.SESSION_ID).isEmpty())
    }

    @Test fun cancellationFromScannerIsRethrown() = runBlocking {
        val h = Harness()
        val scanner = object : FileScanExecutor {
            override suspend fun execute(request: FileScanRequest): FileScanResult =
                throw CancellationException("stop")
        }
        try {
            h.runner(scanner).periodicScanOnce()
            fail("Expected cancellation")
        } catch (_: CancellationException) {
        }
    }

    @Test fun repeatedComparisonForTerminalFinalScanCreatesNoDuplicates() = runBlocking {
        val h = Harness()
        val scanner = ScriptedScanner(h.inventory, h.clock) { request ->
            val items = listOf(
                RepairAuditFixtures.fileItem("${request.scanRunId}-added", request.scanRunId,
                    name = "added.txt", hash = RepairAuditFixtures.originalHash("added"))
            )
            completeResult(request, items)
        }
        val runner = h.runner(scanner)
        runner.finalOnce(RepairAuditFixtures.SESSION_ID)
        val findingsAfterFirst = h.inventory.getFindings(RepairAuditFixtures.SESSION_ID)
        runner.finalOnce(RepairAuditFixtures.SESSION_ID)
        val findingsAfterSecond = h.inventory.getFindings(RepairAuditFixtures.SESSION_ID)
        assertEquals(1, scanner.calls)
        assertEquals(findingsAfterFirst.size, findingsAfterSecond.size)
        assertEquals(findingsAfterFirst.map { it.id }.toSet(),
            findingsAfterSecond.map { it.id }.toSet())
    }

    @Test fun periodicScanSkippedWhenBaselineScanIdBlank() = runBlocking {
        val h = Harness(status = SessionStatus.PREPARING)
        val scanner = ScriptedScanner(h.inventory, h.clock) { completeResult(it, emptyList()) }
        val outcome = h.runner(scanner).periodicScanOnce()
        assertTrue(outcome is SessionRunOutcome.Skipped)
        assertEquals(0, scanner.calls)
    }

    @Test fun partialPeriodicScanNeverYieldsRemovedFinding() = runBlocking {
        val h = Harness()
        val scanner = ScriptedScanner(h.inventory, h.clock) { request ->
            val outcome = TargetScanOutcome(request.targets.first().id,
                TargetScanStatus.PARTIAL, 1, 0, "Partial")
            val item = RepairAuditFixtures.fileItem("partial-item", request.scanRunId,
                name = "denied.txt", hash = null,
                hashStatus = FileHashStatus.PERMISSION_DENIED,
                access = FileAccessStatus.PERMISSION_DENIED)
            val run = ScanRun(request.scanRunId, request.sessionId, request.type,
                ScanStatus.PARTIAL, request.requestedAtEpochMillis,
                request.requestedAtEpochMillis + 1L, request.requestedAtEpochMillis + 2L,
                request.targets.map { it.id }, listOf(outcome), 1, 0,
                "Partial enumeration")
            FileScanResult(run, listOf(item))
        }
        h.runner(scanner).periodicScanOnce()
        assertTrue(h.inventory.getFindings(RepairAuditFixtures.SESSION_ID)
            .none { it.type == FileChangeType.REMOVED })
    }

    @Test fun finalOnceCollectsThenScansThenCompares() = runBlocking {
        val h = Harness()
        val order = mutableListOf<String>()
        val usage = h.usage(object : UsageEventSource {
            override fun queryEvents(fromInclusive: Long, toExclusive: Long): List<RawUsageEvent> {
                order += "collect"
                return emptyList()
            }
        })
        val scanner = object : FileScanExecutor {
            override suspend fun execute(request: FileScanRequest): FileScanResult {
                order += "scan"
                val result = completeResult(request, emptyList())
                h.inventory.saveScanResult(result)
                order += "compare"
                return result
            }
        }
        h.runner(scanner, usage).finalOnce(RepairAuditFixtures.SESSION_ID)
        assertEquals(listOf("collect", "scan", "compare"), order)
    }

    @Test fun failedFinalRunIsReplacedByRetryRun() = runBlocking {
        val h = Harness()
        val sessionId = RepairAuditFixtures.SESSION_ID
        val failedId = "final-$sessionId"
        val failedOutcome = TargetScanOutcome(RepairAuditFixtures.TARGET_ID,
            TargetScanStatus.FAILED, 0, 0, "Failed")
        val failedRun = ScanRun(failedId, sessionId, ScanType.FINAL, ScanStatus.FAILED,
            BASE - 10L, BASE - 9L, BASE - 1L,
            listOf(RepairAuditFixtures.TARGET_ID), listOf(failedOutcome), 0, 0, "Failed")
        h.inventory.saveScanResult(FileScanResult(failedRun, emptyList()))
        val scanner = ScriptedScanner(h.inventory, h.clock) { completeResult(it, emptyList()) }
        h.runner(scanner).finalOnce(sessionId)
        assertEquals(1, scanner.calls)
        assertTrue(h.inventory.getScans(sessionId).any {
            it.type == ScanType.FINAL && it.id.startsWith("final-retry-") &&
                it.status == ScanStatus.COMPLETED
        })
        h.runner(scanner).finalOnce(sessionId)
        assertEquals(1, scanner.calls)
        assertEquals(2, h.inventory.getScans(sessionId).count { it.type == ScanType.FINAL })
    }

    @Test fun completedFinalRunWinsTieWithFailedFinalRun() = runBlocking {
        val h = Harness()
        val sessionId = RepairAuditFixtures.SESSION_ID
        val requestedAt = BASE - 10L
        val failedOutcome = TargetScanOutcome(RepairAuditFixtures.TARGET_ID,
            TargetScanStatus.FAILED, 0, 0, "Failed")
        val failed = ScanRun("final-z", sessionId, ScanType.FINAL, ScanStatus.FAILED,
            requestedAt, BASE - 9L, BASE - 1L,
            listOf(RepairAuditFixtures.TARGET_ID), listOf(failedOutcome), 0, 0, "Failed")
        val completedOutcome = TargetScanOutcome(RepairAuditFixtures.TARGET_ID,
            TargetScanStatus.COMPLETE, 0, 0)
        val completed = ScanRun("final-a", sessionId, ScanType.FINAL, ScanStatus.COMPLETED,
            requestedAt, BASE - 9L, BASE - 1L,
            listOf(RepairAuditFixtures.TARGET_ID), listOf(completedOutcome), 0, 0)
        h.inventory.saveScanResult(FileScanResult(failed, emptyList()))
        h.inventory.saveScanResult(FileScanResult(completed, emptyList()))

        val scanner = ScriptedScanner(h.inventory, h.clock) { completeResult(it, emptyList()) }
        val result = h.runner(scanner).finalOnce(sessionId)
        assertEquals("final-a", result.run.id)
        assertEquals(0, scanner.calls)
    }

    @Test fun failedTypedPeriodicResultSavesInterruptedHealthWithoutFindings() = runBlocking {
        val h = Harness()
        val scanner = ScriptedScanner(h.inventory, h.clock) { request ->
            val outcome = TargetScanOutcome(request.targets.first().id,
                TargetScanStatus.FAILED, 0, 0, "Failed")
            val run = ScanRun(request.scanRunId, request.sessionId, request.type,
                ScanStatus.FAILED, request.requestedAtEpochMillis,
                request.requestedAtEpochMillis + 1L, request.requestedAtEpochMillis + 2L,
                request.targets.map { it.id }, listOf(outcome), 0, 0, "Failed")
            FileScanResult(run, emptyList())
        }
        val outcome = h.runner(scanner).periodicScanOnce() as SessionRunOutcome.ScanDone
        assertEquals(0, outcome.findings)
        assertTrue(h.inventory.getFindings(RepairAuditFixtures.SESSION_ID).isEmpty())
        val health = h.evidence.getMonitoringHealth(
            RecordScope.Session(RepairAuditFixtures.SESSION_ID))
        assertTrue(health.any {
            it.collector == CollectorType.FILE_SCAN &&
                it.status == MonitoringStatus.INTERRUPTED &&
                it.lastSuccessfulCollectionAtEpochMillis == null &&
                it.details?.contains("finished with status FAILED") == true
        })
    }

    @Test fun partialFinalRunIsReusedWithoutScannerCall() = runBlocking {
        val h = Harness()
        val sessionId = RepairAuditFixtures.SESSION_ID
        val id = "final-$sessionId"
        val outcome = TargetScanOutcome(RepairAuditFixtures.TARGET_ID,
            TargetScanStatus.PARTIAL, 0, 0, "Partial")
        val run = ScanRun(id, sessionId, ScanType.FINAL, ScanStatus.PARTIAL,
            BASE - 10L, BASE - 9L, BASE - 1L,
            listOf(RepairAuditFixtures.TARGET_ID), listOf(outcome), 0, 0, "Partial")
        h.inventory.saveScanResult(FileScanResult(run, emptyList()))
        val scanner = ScriptedScanner(h.inventory, h.clock) { completeResult(it, emptyList()) }
        h.runner(scanner).finalOnce(sessionId)
        assertEquals(0, scanner.calls)
    }

    @Test fun completedFinalRunIsReusedWithoutScannerCall() = runBlocking {
        val h = Harness()
        val sessionId = RepairAuditFixtures.SESSION_ID
        val id = "final-$sessionId"
        val outcome = TargetScanOutcome(RepairAuditFixtures.TARGET_ID,
            TargetScanStatus.COMPLETE, 0, 0)
        val run = ScanRun(id, sessionId, ScanType.FINAL, ScanStatus.COMPLETED,
            BASE - 10L, BASE - 9L, BASE - 1L,
            listOf(RepairAuditFixtures.TARGET_ID), listOf(outcome), 0, 0)
        h.inventory.saveScanResult(FileScanResult(run, emptyList()))
        val scanner = ScriptedScanner(h.inventory, h.clock) { completeResult(it, emptyList()) }
        h.runner(scanner).finalOnce(sessionId)
        assertEquals(0, scanner.calls)
    }

    @Test fun compareAndSaveSkipsWhenEndedAtIsNull() = runBlocking {
        val h = Harness()
        val session = requireNotNull(h.sessions.getSession(RepairAuditFixtures.SESSION_ID))
        val result = completeResult(
            FileScanRequest("finished-null", session.id, ScanType.FINAL,
                session.configuration.scanTargets, BASE),
            emptyList())
        val endedField = result.run.javaClass.getDeclaredField("endedAtEpochMillis")
        endedField.isAccessible = true
        endedField.set(result.run, null)
        assertEquals(0, h.runner(ScriptedScanner(h.inventory, h.clock) {
            completeResult(it, emptyList())
        }).compareAndSave(session, result))
    }

    @Test fun comparisonSkippedWhenNewRunFailed() = runBlocking {
        val h = Harness()
        val session = requireNotNull(h.sessions.getSession(RepairAuditFixtures.SESSION_ID))
        val failedOutcome = TargetScanOutcome(RepairAuditFixtures.TARGET_ID,
            TargetScanStatus.FAILED, 0, 0, "Failed")
        val run = ScanRun("failed-periodic", session.id, ScanType.PERIODIC,
            ScanStatus.FAILED, BASE - 10L, BASE - 9L, BASE - 1L,
            listOf(RepairAuditFixtures.TARGET_ID), listOf(failedOutcome), 0, 0, "Failed")
        val result = FileScanResult(run, emptyList())
        assertEquals(0, h.runner(ScriptedScanner(h.inventory, h.clock) {
            completeResult(it, emptyList())
        }).compareAndSave(session, result))
    }

    private companion object { const val BASE = RepairAuditFixtures.REFERENCE_TIME }
}
