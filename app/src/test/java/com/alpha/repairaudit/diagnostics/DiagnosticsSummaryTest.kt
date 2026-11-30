package com.alpha.repairaudit.diagnostics

import com.alpha.repairaudit.core.model.StandbyRun
import com.alpha.repairaudit.core.model.StandbyRunOutcome
import com.alpha.repairaudit.fixtures.RepairAuditFixtures as Fixtures
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DiagnosticsSummaryTest {
    @Test fun emptyListHasZeroCountsAndNullMeasurements() = runBlocking<Unit> {
        val summary = summarize(emptyList())
        assertEquals(0, summary.totalRuns)
        assertEquals(StandbyRunOutcome.entries.associateWith { 0 }, summary.outcomeCounts)
        assertEquals(0L, summary.totalEventsCollected)
        assertNull(summary.avgDelayMillis)
        assertNull(summary.maxDelayMillis)
        assertNull(summary.avgDurationMillis)
        assertNull(summary.maxDurationMillis)
        assertNull(summary.avgCpuMillis)
        assertNull(summary.maxCpuMillis)
        assertNull(summary.maxPeakMemoryBytes)
        assertEquals(HEADER, runsToCsv(emptyList()))
    }

    @Test fun mixedOutcomesAreCountedIndependently() = runBlocking<Unit> {
        val runs = StandbyRunOutcome.entries.mapIndexed { index, outcome ->
            Fixtures.standbyRun(id = "run-$index", outcome = outcome, eventsCollected = index)
        }
        val summary = summarize(runs)
        assertEquals(4, summary.totalRuns)
        assertEquals(StandbyRunOutcome.entries.associateWith { 1 }, summary.outcomeCounts)
        assertEquals(6L, summary.totalEventsCollected)
    }

    @Test fun averagesAndMaximaIgnoreUnknownMeasurements() = runBlocking<Unit> {
        val base = Fixtures.REFERENCE_TIME
        val runs = listOf(
            measured("one", base, duration = 20L, delay = 10L, cpu = 2L, memory = 100L, events = 1),
            measured("two", base + 100L, duration = 40L, delay = null, cpu = null, memory = null, events = 2),
            measured("three", base + 200L, duration = 60L, delay = 30L, cpu = 6L, memory = 300L, events = 3)
        )
        val summary = summarize(runs)
        assertEquals(20L, summary.avgDelayMillis)
        assertEquals(30L, summary.maxDelayMillis)
        assertEquals(40L, summary.avgDurationMillis)
        assertEquals(60L, summary.maxDurationMillis)
        assertEquals(4L, summary.avgCpuMillis)
        assertEquals(6L, summary.maxCpuMillis)
        assertEquals(300L, summary.maxPeakMemoryBytes)
        assertEquals(6L, summary.totalEventsCollected)
    }

    @Test fun entirelyUnknownResourcesStayNullAndMeasuredZeroDurationStaysZero() = runBlocking<Unit> {
        val summary = summarize(listOf(measured("zero", Fixtures.REFERENCE_TIME,
            duration = 0L, delay = null, cpu = null, memory = null, events = 0)))
        assertNull(summary.avgDelayMillis)
        assertNull(summary.maxDelayMillis)
        assertNull(summary.avgCpuMillis)
        assertNull(summary.maxCpuMillis)
        assertNull(summary.maxPeakMemoryBytes)
        assertEquals(0L, summary.avgDurationMillis)
        assertEquals(0L, summary.maxDurationMillis)
    }

    @Test fun csvIncludesHeaderEmptyNullFieldsAndQuotedDetails() = runBlocking<Unit> {
        val run = Fixtures.standbyRun(
            id = "null-run", outcome = StandbyRunOutcome.FAILED,
            startedAtEpochMillis = Fixtures.REFERENCE_TIME,
            endedAtEpochMillis = Fixtures.REFERENCE_TIME + 10L,
            scheduledAtEpochMillis = null, windowFromEpochMillis = null, windowToEpochMillis = null,
            eventsCollected = 0, delayMillis = null, peakMemoryBytes = null, cpuTimeMillis = null,
            details = "needs details")
        assertEquals(HEADER + "\n" +
            "null-run,,1735689600000,1735689600010,FAILED,,,0,,,,\"needs details\"",
            runsToCsv(listOf(run)))
        val complete = Fixtures.standbyRun(id = "complete", details = null)
        assertTrue(runsToCsv(listOf(complete)).endsWith(","))
    }

    @Test fun csvDoublesQuotesPreservesNewlinesAndOrdersOldestFirst() = runBlocking<Unit> {
        val older = Fixtures.standbyRun(id = "older", startedAtEpochMillis = Fixtures.REFERENCE_TIME,
            details = "first, \"quoted\"\nline")
        val newer = Fixtures.standbyRun(id = "newer", startedAtEpochMillis = Fixtures.REFERENCE_TIME + 10_000L,
            details = "last")
        val csv = runsToCsv(listOf(newer, older))
        assertTrue(csv.startsWith(HEADER + "\nolder,"))
        assertTrue(csv.contains(",\"first, \"\"quoted\"\"\nline\""))
        assertTrue(csv.indexOf("\nolder,") < csv.indexOf("\nnewer,"))
        assertTrue(csv.endsWith(",\"last\""))
    }

    private fun measured(
        id: String, start: Long, duration: Long, delay: Long?, cpu: Long?, memory: Long?, events: Int
    ): StandbyRun = Fixtures.standbyRun(
        id = id, startedAtEpochMillis = start, endedAtEpochMillis = start + duration,
        delayMillis = delay, cpuTimeMillis = cpu, peakMemoryBytes = memory, eventsCollected = events)

    companion object {
        private const val HEADER = "id,scheduledAtEpochMillis,startedAtEpochMillis,endedAtEpochMillis,outcome," +
            "windowFromEpochMillis,windowToEpochMillis,eventsCollected,delayMillis,peakMemoryBytes,cpuTimeMillis,details"
    }
}
