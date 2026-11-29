package com.alpha.repairaudit.monitoring.background

import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.*
import com.alpha.repairaudit.fake.*
import com.alpha.repairaudit.fixtures.RepairAuditFixtures
import com.alpha.repairaudit.monitoring.usage.*
import java.util.ArrayDeque
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class StandbyCollectionRunnerTest {
    private class FakeSource : UsageEventSource {
        var events: List<RawUsageEvent> = emptyList()
        var failure: Exception? = null
        val queries = mutableListOf<Pair<Long, Long>>()
        override fun queryEvents(fromInclusive: Long, toExclusive: Long): List<RawUsageEvent> {
            queries += fromInclusive to toExclusive
            failure?.let { throw it }
            return events.filter { it.timestampEpochMillis >= fromInclusive && it.timestampEpochMillis < toExclusive }
        }
    }

    private class Resources : RunResourceProbe {
        var cpuSamples = ArrayDeque(listOf(100L, 125L))
        var memorySamples = ArrayDeque(listOf(2_048L, 1_024L))
        override fun cpuTimeMillis(): Long = cpuSamples.removeFirst()
        override fun memoryBytes(): Long = memorySamples.removeFirst()
    }

    private class Harness(
        mode: OperatingMode = OperatingMode.LIGHTWEIGHT_STANDBY,
        enabled: Boolean = true,
        session: RepairSession? = null
    ) {
        private val storedSession = session ?: if (mode == OperatingMode.FULL_REPAIR_SESSION)
            RepairAuditFixtures.session(SessionStatus.ACTIVE) else null
        val store = FakeStore(FakeState(
            sessions = storedSession?.let { mapOf(it.id to it) } ?: emptyMap(),
            modeState = OperatingModeState(mode,
                if (mode == OperatingMode.FULL_REPAIR_SESSION) requireNotNull(storedSession).id else null, BASE - 1L),
            standbyEnabled = enabled, watchedApps = listOf(WatchedApp(WATCHED, "Watched"))))
        val activity = FakeAppActivityRepository(store)
        val usb = FakeUsbObservationRepository(store)
        val evidence = FakeEvidenceRepository(store)
        val runs = FakeStandbyRunRepository(store)
        val checkpoints = FakeCollectorCheckpointRepository(store)
        val modes = FakeOperatingModeRepository(store)
        val settings = FakeStandbySettingsRepository(store)
        val sessions = FakeSessionRepository(store)
        val source = FakeSource()
        val resources = Resources()
        var granted = true
        var now = BASE
        private var nextId = 0L
        val clock: () -> Long = { now++ }
        private val newId: () -> String = { "id-${nextId++}" }
        val cleanupCalls = mutableListOf<String>()
        var cleanupFailure: Exception? = null
        private val cleaner = StandbyRetentionCleaner(
            object : AppActivityRepository by activity {
                override suspend fun deleteExpiredStandbyEvents(nowEpochMillis: Long): Int {
                    cleanupCalls += "app"
                    cleanupFailure?.let { throw it }
                    return activity.deleteExpiredStandbyEvents(nowEpochMillis)
                }
            },
            object : UsbObservationRepository by usb {
                override suspend fun deleteExpiredStandbyObservations(nowEpochMillis: Long): Int {
                    cleanupCalls += "usb"
                    return usb.deleteExpiredStandbyObservations(nowEpochMillis)
                }
            },
            object : EvidenceRepository by evidence {
                override suspend fun deleteExpiredStandbyEvidence(nowEpochMillis: Long): Int {
                    cleanupCalls += "evidence"
                    return evidence.deleteExpiredStandbyEvidence(nowEpochMillis)
                }
            },
            object : StandbyRunRepository by runs {
                override suspend fun deleteExpiredRuns(nowEpochMillis: Long): Int {
                    cleanupCalls += "runs"
                    return runs.deleteExpiredRuns(nowEpochMillis)
                }
            })

        fun runner(runRepository: StandbyRunRepository = runs): StandbyCollectionRunner {
            val collector = UsageCollector(source, UsageAccessProbe { granted },
                activity, checkpoints, sessions, evidence, clock, newId)
            return StandbyCollectionRunner(modes, settings, collector, runRepository, evidence,
                cleaner, resources, clock, newId)
        }

        suspend fun seedCheckpoint(): CollectorCheckpoint {
            val checkpoint = CollectorCheckpoint(CollectorType.USAGE, RecordScope.Standby, BASE - 30_000L, BASE - 20_000L)
            checkpoints.advance(checkpoint)
            return checkpoint
        }
    }

    @Test fun firstActiveRunIsSavedAsSkippedAndSetsCheckpointWithoutQuery() = runBlocking {
        val h = Harness()
        val run = h.runner().runOnce()
        assertEquals(StandbyRunOutcome.SKIPPED, run.outcome)
        assertEquals("first standby run", run.details)
        assertEquals(0, run.eventsCollected)
        assertNull(run.windowFromEpochMillis)
        assertNull(run.windowToEpochMillis)
        assertNull(run.scheduledAtEpochMillis)
        assertNull(run.delayMillis)
        assertEquals(listOf(run), h.runs.getRuns(10))
        assertEquals(CollectorCheckpoint(CollectorType.USAGE, RecordScope.Standby, BASE + 1L, BASE + 1L),
            h.checkpoints.get(CollectorType.USAGE, RecordScope.Standby))
        assertTrue(h.source.queries.isEmpty())
        assertEquals(listOf("app", "usb", "evidence", "runs"), h.cleanupCalls)
    }

    @Test fun secondRunCompletesWithWindowExpectedTimeAndResourceSamples() = runBlocking {
        val h = Harness()
        val runner = h.runner()
        val first = runner.runOnce()
        val checkpoint = requireNotNull(h.checkpoints.get(CollectorType.USAGE, RecordScope.Standby))
        val interval = StandbyDefaults.DEFAULT_INTERVAL_MINUTES * 60_000L
        val nextStart = first.startedAtEpochMillis + interval + 40L
        h.now = nextStart
        h.resources.cpuSamples = ArrayDeque(listOf(800L, 830L))
        h.resources.memorySamples = ArrayDeque(listOf(3_000L, 2_000L))
        h.source.events = listOf(RawUsageEvent(WATCHED, "Activity", nextStart - 1L, 1))
        val run = runner.runOnce()
        assertEquals(StandbyRunOutcome.COMPLETED, run.outcome)
        assertEquals(1, run.eventsCollected)
        assertEquals(checkpoint.queriedUpToEpochMillis - UsageCollector.OVERLAP_MILLIS, run.windowFromEpochMillis)
        assertEquals(nextStart + 1L, run.windowToEpochMillis)
        assertEquals(first.startedAtEpochMillis + interval, run.scheduledAtEpochMillis)
        assertEquals(40L, run.delayMillis)
        assertEquals(30L, run.cpuTimeMillis)
        assertEquals(3_000L, run.peakMemoryBytes)
        assertTrue(run.endedAtEpochMillis >= run.startedAtEpochMillis)
        assertEquals(run, h.runs.getRuns(1).single())
        assertTrue(h.evidence.getMonitoringGaps(RecordScope.Standby).isEmpty())
    }

    @Test fun inactiveFullOrDisabledStandbySkipsCollectionAndCleanup() = runBlocking {
        for ((mode, enabled) in listOf(
            OperatingMode.INACTIVE to true,
            OperatingMode.FULL_REPAIR_SESSION to true,
            OperatingMode.LIGHTWEIGHT_STANDBY to false)) {
            val h = Harness(mode, enabled)
            val checkpoint = h.seedCheckpoint()
            val run = h.runner().runOnce()
            assertEquals(StandbyRunOutcome.SKIPPED, run.outcome)
            assertEquals("Standby not active (mode=$mode, enabled=$enabled)", run.details)
            assertEquals(0, run.eventsCollected)
            assertNull(run.windowFromEpochMillis)
            assertNull(run.windowToEpochMillis)
            assertTrue(h.source.queries.isEmpty())
            assertTrue(h.cleanupCalls.isEmpty())
            assertEquals(checkpoint, h.checkpoints.get(CollectorType.USAGE, RecordScope.Standby))
            assertTrue(h.evidence.getMonitoringHealth(RecordScope.Standby).isEmpty())
            assertEquals(listOf(run), h.runs.getRuns(10))
        }
    }

    @Test fun missingPermissionIsRecordedWithoutChangingCheckpointOrCleaning() = runBlocking {
        val h = Harness()
        val checkpoint = h.seedCheckpoint()
        h.granted = false
        val run = h.runner().runOnce()
        assertEquals(StandbyRunOutcome.PERMISSION_MISSING, run.outcome)
        assertEquals("Usage Access is not granted", run.details)
        assertNull(run.windowFromEpochMillis)
        assertNull(run.windowToEpochMillis)
        assertEquals(checkpoint, h.checkpoints.get(CollectorType.USAGE, RecordScope.Standby))
        assertTrue(h.source.queries.isEmpty())
        assertTrue(h.cleanupCalls.isEmpty())
        assertEquals(listOf(run), h.runs.getRuns(10))
    }

    @Test fun collectionExceptionBecomesFailedRunWithoutChangingCheckpoint() = runBlocking {
        val h = Harness()
        val checkpoint = h.seedCheckpoint()
        h.source.failure = IllegalStateException("Synthetic query failure")
        val run = h.runner().runOnce()
        assertEquals(StandbyRunOutcome.FAILED, run.outcome)
        assertEquals("IllegalStateException: Synthetic query failure", run.details)
        assertEquals(0, run.eventsCollected)
        assertNull(run.windowFromEpochMillis)
        assertNull(run.windowToEpochMillis)
        assertEquals(checkpoint, h.checkpoints.get(CollectorType.USAGE, RecordScope.Standby))
        assertEquals(listOf(run), h.runs.getRuns(10))
        assertTrue(h.cleanupCalls.isEmpty())
    }

    @Test fun collectionCancellationPropagatesWithoutSavingRun() = runBlocking {
        val h = Harness()
        val checkpoint = h.seedCheckpoint()
        val cancellation = CancellationException("Cancelled query")
        h.source.failure = cancellation
        try {
            h.runner().runOnce()
            fail("Expected cancellation")
        } catch (actual: CancellationException) {
            assertSame(cancellation, actual)
        }
        assertTrue(h.runs.getRuns(10).isEmpty())
        assertEquals(checkpoint, h.checkpoints.get(CollectorType.USAGE, RecordScope.Standby))
        assertTrue(h.cleanupCalls.isEmpty())
    }

    @Test fun onlyDelayGreaterThanOneIntervalRecordsEstimatedMissedPeriodGap() = runBlocking {
        val interval = StandbyDefaults.DEFAULT_INTERVAL_MINUTES * 60_000L
        for ((age, expectedGaps) in listOf(interval to 0, 2L * interval to 0, 3L * interval to 1)) {
            val h = Harness()
            val previous = RepairAuditFixtures.standbyRun(id = "previous",
                startedAtEpochMillis = BASE - age, endedAtEpochMillis = BASE - age + 1_000L)
            h.runs.saveRun(previous)
            val current = h.runner().runOnce()
            val gaps = h.evidence.getMonitoringGaps(RecordScope.Standby)
            assertEquals(expectedGaps, gaps.size)
            assertEquals(maxOf(0L, age - interval), current.delayMillis)
            if (expectedGaps == 1) {
                val gap = gaps.single()
                assertEquals(GapReason.SYSTEM_DELAYED_WORK, gap.reason)
                assertEquals(GapIntervalKnowledge.ESTIMATED, gap.intervalKnowledge)
                assertEquals(CollectorType.USAGE, gap.collector)
                assertEquals(previous.endedAtEpochMillis, gap.startedAtEpochMillis)
                assertEquals(BASE, gap.endedAtEpochMillis)
                assertEquals(BASE, gap.detectedAtEpochMillis)
                assertEquals(GapRecoveryState.RECOVERED, gap.recoveryState)
                assertNull(gap.sessionId)
            }
        }
    }

    @Test fun cleanupDeletesOnlyExpiredStandbyRowsAndPreservesCheckpoints() = runBlocking {
        val session = RepairAuditFixtures.session(SessionStatus.COMPLETED)
        val h = Harness(session = session)
        val cutoff = RetentionPolicy.standbyCutoffMillis(BASE + 2L)
        val old = RepairAuditFixtures.appEvent("old-standby", OperatingMode.LIGHTWEIGHT_STANDBY, null, cutoff - 1L)
        val boundary = RepairAuditFixtures.appEvent("boundary-standby", OperatingMode.LIGHTWEIGHT_STANDBY, null, cutoff)
        val full = RepairAuditFixtures.appEvent("old-session", OperatingMode.FULL_REPAIR_SESSION, session.id, cutoff - 1L)
        h.activity.saveEvents(listOf(old, boundary, full))
        val sessionCheckpoint = CollectorCheckpoint(CollectorType.USAGE, RecordScope.Session(session.id), cutoff - 5L, cutoff - 1L)
        val usbCheckpoint = CollectorCheckpoint(CollectorType.USB, RecordScope.Standby, cutoff - 5L, cutoff - 1L)
        h.checkpoints.advance(sessionCheckpoint)
        h.checkpoints.advance(usbCheckpoint)
        val oldRun = RepairAuditFixtures.standbyRun(id = "old-run",
            startedAtEpochMillis = cutoff - 1L, endedAtEpochMillis = cutoff)
        val boundaryRun = RepairAuditFixtures.standbyRun(id = "boundary-run",
            startedAtEpochMillis = cutoff, endedAtEpochMillis = cutoff + 1L)
        h.runs.saveRun(oldRun)
        h.runs.saveRun(boundaryRun)
        val run = h.runner().runOnce()
        assertNull(h.activity.getEvent(old.id))
        assertEquals(boundary, h.activity.getEvent(boundary.id))
        assertEquals(full, h.activity.getEvent(full.id))
        assertEquals(setOf(run.id, boundaryRun.id), h.runs.getRuns(10).map { it.id }.toSet())
        assertEquals(sessionCheckpoint, h.checkpoints.get(CollectorType.USAGE, sessionCheckpoint.scope))
        assertEquals(usbCheckpoint, h.checkpoints.get(CollectorType.USB, RecordScope.Standby))
        assertNotNull(h.checkpoints.get(CollectorType.USAGE, RecordScope.Standby))
        assertEquals(listOf("app", "usb", "evidence", "runs"), h.cleanupCalls)
    }

    @Test fun cleanupFailureLeavesCompletedRunWithDiagnosticDetails() = runBlocking {
        val h = Harness()
        h.seedCheckpoint()
        h.source.events = listOf(RawUsageEvent(WATCHED, "Activity", BASE - 1L, 1))
        h.cleanupFailure = IllegalStateException("Synthetic cleanup failure")
        val run = h.runner().runOnce()
        assertEquals(StandbyRunOutcome.COMPLETED, run.outcome)
        assertEquals(1, run.eventsCollected)
        assertEquals("Cleanup failed: IllegalStateException: Synthetic cleanup failure", run.details)
        assertEquals(listOf(run), h.runs.getRuns(10))
        assertEquals(listOf("app"), h.cleanupCalls)
    }

    @Test fun cleanupCancellationPropagatesWithoutSavingRun() = runBlocking {
        val h = Harness()
        h.seedCheckpoint()
        val cancellation = CancellationException("Cancelled cleanup")
        h.cleanupFailure = cancellation
        try {
            h.runner().runOnce()
            fail("Expected cancellation")
        } catch (actual: CancellationException) {
            assertSame(cancellation, actual)
        }
        assertTrue(h.runs.getRuns(10).isEmpty())
    }

    @Test fun runSaveFailurePropagates() = runBlocking {
        val h = Harness()
        val failure = IllegalStateException("Synthetic run save failure")
        val failingRuns = object : StandbyRunRepository by h.runs {
            override suspend fun saveRun(run: StandbyRun) { throw failure }
        }
        try {
            h.runner(failingRuns).runOnce()
            fail("Expected save failure")
        } catch (actual: IllegalStateException) {
            assertSame(failure, actual)
        }
        assertTrue(h.runs.getRuns(10).isEmpty())
    }

    @Test fun retentionCleanerUsesTheSpecifiedOrderAndSumsResults() = runBlocking {
        val h = Harness()
        val calls = mutableListOf<String>()
        val cleaner = StandbyRetentionCleaner(
            object : AppActivityRepository by h.activity {
                override suspend fun deleteExpiredStandbyEvents(nowEpochMillis: Long): Int {
                    assertEquals(BASE, nowEpochMillis)
                    calls += "app"
                    return 1
                }
            },
            object : UsbObservationRepository by h.usb {
                override suspend fun deleteExpiredStandbyObservations(nowEpochMillis: Long): Int {
                    calls += "usb"
                    return 2
                }
            },
            object : EvidenceRepository by h.evidence {
                override suspend fun deleteExpiredStandbyEvidence(nowEpochMillis: Long): Int {
                    calls += "evidence"
                    return 3
                }
            },
            object : StandbyRunRepository by h.runs {
                override suspend fun deleteExpiredRuns(nowEpochMillis: Long): Int {
                    calls += "runs"
                    return 4
                }
            })
        assertEquals(10, cleaner.clean(BASE))
        assertEquals(listOf("app", "usb", "evidence", "runs"), calls)
    }

    private companion object {
        const val BASE = RepairAuditFixtures.REFERENCE_TIME
        const val WATCHED = "com.example.watched"
    }
}
