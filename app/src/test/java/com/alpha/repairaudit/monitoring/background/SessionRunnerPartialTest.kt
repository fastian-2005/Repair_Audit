package com.alpha.repairaudit.monitoring.background

import com.alpha.repairaudit.core.analysis.FileComparisonEngine
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.fake.*
import com.alpha.repairaudit.fixtures.RepairAuditFixtures as Fixtures
import com.alpha.repairaudit.monitoring.usage.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SessionRunnerPartialTest {
    @Test fun partialBaselineKeepsAddedInCompleteTargetWithoutUnavailableTargetChangesOrRemovals() = runBlocking<Unit> {
        val baseline = scan("baseline", ScanType.BASELINE, ScanStatus.PARTIAL, setOf(A), listOf(
            item("base-same", "baseline", A, "same", "same"),
            item("base-removed", "baseline", A, "removed", "removed"),
            item("base-b-modified", "baseline", B, "b-shared", "old-b")))
        val final = scan("final", ScanType.FINAL, ScanStatus.COMPLETED, setOf(A, B), listOf(
            item("final-same", "final", A, "same", "same"),
            item("final-a-added", "final", A, "added-a", "new-a"),
            item("final-b-modified", "final", B, "b-shared", "new-b"),
            item("final-b-added", "final", B, "added-b", "new-only-b")))
        val h = Harness(baseline)
        h.inventory.saveScanResult(final)
        val count = h.runner.compareAndSave(h.session(), final)
        val findings = h.inventory.getFindings(SID)
        assertEquals(findings.size, count)
        val comparisonItems = final.items.associateBy { it.id }
        assertFalse(findings.any { finding ->
            finding.type in setOf(FileChangeType.ADDED, FileChangeType.MODIFIED) &&
                finding.comparisonItemIds.any { comparisonItems[it]?.targetId == B }
        })
        assertFalse(findings.any { it.type == FileChangeType.REMOVED })
        assertTrue("The fully scanned target A must retain its actual addition",
            findings.any { it.type == FileChangeType.ADDED && it.comparisonItemIds == listOf("final-a-added") })
    }

    @Test fun keepsUnavailableFindingsForIncompleteTargets() = runBlocking<Unit> {
        val baseline = scan("baseline", ScanType.BASELINE, ScanStatus.PARTIAL, setOf(A), emptyList())
        val final = scan("final", ScanType.FINAL, ScanStatus.COMPLETED, setOf(A, B),
            listOf(item("final-b", "final", B, "b", "b")))
        val h = Harness(baseline)
        h.inventory.saveScanResult(final)
        val expected = com.alpha.repairaudit.monitoring.files.FileChangeDetectionEngine().analyze(TARGETS, baseline, final, comparedAtEpochMillis = requireNotNull(final.run.endedAtEpochMillis)).repositoryFindings
            .filter { it.type == FileChangeType.UNAVAILABLE }
        h.runner.compareAndSave(h.session(), final)
        val actual = h.inventory.getFindings(SID).filter { it.type == FileChangeType.UNAVAILABLE }
        assertTrue(expected.isNotEmpty())
        assertEquals(expected, actual)
        assertTrue(actual.any { "final-b" in it.comparisonItemIds })
    }

    @Test fun keepsDuplicatesForACompleteComparisonTarget() = runBlocking<Unit> {
        val baseline = scan("baseline", ScanType.BASELINE, ScanStatus.PARTIAL, setOf(A), emptyList())
        val final = scan("final", ScanType.FINAL, ScanStatus.COMPLETED, setOf(A, B), listOf(
            item("duplicate-1", "final", A, "copy-1", "identical"),
            item("duplicate-2", "final", A, "copy-2", "identical")))
        val h = Harness(baseline)
        h.inventory.saveScanResult(final)
        val count = h.runner.compareAndSave(h.session(), final)
        val findings = h.inventory.getFindings(SID)
        assertEquals(findings.size, count)
        val duplicate = findings.single { it.type == FileChangeType.DUPLICATE }
        assertEquals(setOf("duplicate-1", "duplicate-2"), duplicate.comparisonItemIds.toSet())
        assertTrue(findings.any { it.type == FileChangeType.UNAVAILABLE })
    }

    @Test fun completeRunsKeepAllExistingComparisonFindingsAndDeterministicIds() = runBlocking<Unit> {
        val baseline = scan("baseline", ScanType.BASELINE, ScanStatus.COMPLETED, setOf(A, B), listOf(
            item("base-modified", "baseline", A, "same-id", "before"),
            item("base-moved", "baseline", A, "stable-moved", "moved-content").copy(displayName = "old-name.txt"),
            item("base-removed", "baseline", B, "removed", "removed-content")))
        val final = scan("final", ScanType.FINAL, ScanStatus.COMPLETED, setOf(A, B), listOf(
            item("final-modified", "final", A, "same-id", "after"),
            item("final-moved", "final", A, "stable-moved", "moved-content").copy(displayName = "new-name.txt"),
            item("final-added", "final", B, "new", "new-content"),
            item("duplicate-1", "final", B, "duplicate-1", "duplicate-content"),
            item("duplicate-2", "final", B, "duplicate-2", "duplicate-content")))
        val h = Harness(baseline)
        h.inventory.saveScanResult(final)
        val expected = com.alpha.repairaudit.monitoring.files.FileChangeDetectionEngine().analyze(TARGETS, baseline, final, comparedAtEpochMillis = requireNotNull(final.run.endedAtEpochMillis)).repositoryFindings
        assertEquals(setOf(FileChangeType.ADDED, FileChangeType.REMOVED, FileChangeType.MODIFIED,
            FileChangeType.LIKELY_MOVED_OR_RENAMED, FileChangeType.DUPLICATE), expected.map { it.type }.toSet())
        assertEquals(expected.size, h.runner.compareAndSave(h.session(), final))
        assertEquals(expected, h.inventory.getFindings(SID))
        assertEquals(expected.size, h.runner.compareAndSave(h.session(), final))
        assertEquals(expected, h.inventory.getFindings(SID))
    }

    @Test fun incompleteComparisonNeverSavesRemovedFindings() = runBlocking<Unit> {
        val baseline = scan("baseline", ScanType.BASELINE, ScanStatus.COMPLETED, setOf(A, B),
            listOf(item("base-a", "baseline", A, "missing-a", "a")))
        val final = scan("final", ScanType.FINAL, ScanStatus.PARTIAL, setOf(A), emptyList())
        val h = Harness(baseline)
        h.inventory.saveScanResult(final)
        val count = h.runner.compareAndSave(h.session(), final)
        val findings = h.inventory.getFindings(SID)
        assertEquals(findings.size, count)
        assertFalse(findings.any { it.type == FileChangeType.REMOVED })
        assertTrue(findings.any { it.type == FileChangeType.UNAVAILABLE })
    }

    @Test fun legacyPartialBaselineCannotRunCollectionOrPeriodicScans() = runBlocking<Unit> {
        val baseline = scan("baseline", ScanType.BASELINE, ScanStatus.PARTIAL, setOf(A), emptyList())
        val h = Harness(baseline)
        val legacy = h.session().copy(status = SessionStatus.ACTIVE)
        h.store.update { it.copy(sessions = it.sessions + (SID to legacy)) }
        assertEquals(SessionRunOutcome.Skipped("complete baseline required"), h.runner.collectOnce())
        assertEquals(SessionRunOutcome.Skipped("complete baseline required"), h.runner.periodicScanOnce())
        assertEquals(listOf(baseline.run), h.inventory.getScans(SID))
        assertTrue(h.inventory.getFindings(SID).isEmpty())
    }

    private class Harness(baseline: FileScanResult) {
        val store = FakeStore(FakeState(modeState = OperatingModeState(OperatingMode.FULL_REPAIR_SESSION, SID, BASE)))
        private val modes = FakeOperatingModeRepository(store)
        private val sessions = FakeSessionRepository(store)
        val inventory = FakeFileInventoryRepository(store)
        private val evidence = FakeEvidenceRepository(store)
        private var now = BASE
        private var nextId = 0
        private val clock = { now++ }
        private val newId = { "partial-run-${nextId++}" }
        private val scanner = FakeFileScanExecutor(inventory, clock)
        private val usage = UsageCollector(object : UsageEventSource {
            override fun queryEvents(fromInclusive: Long, toExclusive: Long) = emptyList<RawUsageEvent>()
        }, UsageAccessProbe { true }, FakeAppActivityRepository(store), FakeCollectorCheckpointRepository(store),
            sessions, evidence, clock, newId)
        val runner = SessionRunner(modes, sessions, inventory, scanner, usage, evidence,
            com.alpha.repairaudit.monitoring.files.FileChangeDetectionEngine(), SessionScanGate(), clock, newId)

        init {
            runBlocking {
                val preparing = RepairSession(SID, SessionStatus.PREPARING, BASE - 100L, BASE - 90L, null,
                    MonitoringConfiguration(Fixtures.watchedApps, TARGETS, null, false))
                sessions.createSession(preparing)
                inventory.replaceScanTargets(TARGETS)
                inventory.saveScanResult(baseline)
                if (baseline.run.isCompleteSelectedScope) {
                    val ready = preparing.copy(status = SessionStatus.READY, baselineScanId = baseline.run.id)
                    assertTrue(sessions.updateSession(SID, SessionStatus.PREPARING, ready))
                    assertTrue(sessions.updateSession(SID, SessionStatus.READY, ready.copy(status = SessionStatus.ACTIVE)))
                } else {
                    // Pure comparison of stored partial evidence never activates monitoring.
                    store.update { it.copy(sessions = it.sessions + (SID to preparing.copy(baselineScanId = baseline.run.id))) }
                }
            }
        }

        suspend fun session(): RepairSession = requireNotNull(sessions.getSession(SID))
    }

    companion object {
        private const val SID = Fixtures.SESSION_ID
        private const val BASE = Fixtures.REFERENCE_TIME
        private const val A = "target-a"
        private const val B = "target-b"
        private val TARGETS = listOf(
            ScanTarget(A, ScanTargetType.SAF_FOLDER, "A", "content://com.android.externalstorage.documents/tree/primary%3AA"),
            ScanTarget(B, ScanTargetType.SAF_FOLDER, "B", "content://com.android.externalstorage.documents/tree/primary%3AB"))

        private fun item(id: String, runId: String, targetId: String, identity: String, content: String): FileScanItem =
            Fixtures.fileItem(id, runId, targetId, name = "$identity.txt", hash = Fixtures.sha256(content)).copy(
                documentUri = "content://test/$targetId/$identity", providerItemId = identity,
                scannedAtEpochMillis = if (runId == "baseline") BASE - 48L else BASE + 12L)

        private fun scan(
            id: String, type: ScanType, status: ScanStatus, completeTargets: Set<String>, items: List<FileScanItem>
        ): FileScanResult {
            val requested = if (type == ScanType.BASELINE) BASE - 50L else BASE + 10L
            val outcomes = TARGETS.map { target ->
                val rows = items.filter { it.targetId == target.id }
                val targetStatus = if (target.id in completeTargets) TargetScanStatus.COMPLETE else TargetScanStatus.UNAVAILABLE
                TargetScanOutcome(target.id, targetStatus, rows.size, rows.count { it.hashStatus == FileHashStatus.SUCCESS },
                    if (targetStatus == TargetScanStatus.COMPLETE) null else "Target unavailable")
            }
            val run = ScanRun(id, SID, type, status, requested, requested + 1L, requested + 2L,
                TARGETS.map { it.id }, outcomes, items.size, items.count { it.hashStatus == FileHashStatus.SUCCESS },
                if (status == ScanStatus.COMPLETED) null else "Incomplete scan")
            return FileScanResult(run, items)
        }
    }
}
