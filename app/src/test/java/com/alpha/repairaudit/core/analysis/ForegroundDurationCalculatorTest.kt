package com.alpha.repairaudit.core.analysis

import com.alpha.repairaudit.core.model.AppActivityEvent
import com.alpha.repairaudit.core.model.AppActivityType
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.fixtures.RepairAuditFixtures
import com.alpha.repairaudit.monitoring.usage.ForegroundInterval
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ForegroundDurationCalculatorTest {
    private fun event(
        id: String,
        type: AppActivityType,
        at: Long,
        packageName: String = "com.example.first"
    ): AppActivityEvent = RepairAuditFixtures.appEvent(
        id = id, mode = OperatingMode.LIGHTWEIGHT_STANDBY, sessionId = null,
        eventAt = at, packageName = packageName).copy(eventType = type, platformEventType = null)

    @Test fun resumedPausedPairIsSortedAndComplete() = runBlocking {
        val result = intervals(listOf(
            event("pause", AppActivityType.PAUSED, 5_000L),
            event("resume", AppActivityType.RESUMED, 1_000L)))
        assertEquals(listOf(ForegroundInterval("com.example.first", 1_000L, 5_000L, true)), result)
        assertEquals(4_000L, totalForegroundMillis(result))
    }

    @Test fun stoppedClosesTheOpenInterval() = runBlocking {
        val result = intervals(listOf(
            event("resume", AppActivityType.RESUMED, 1_000L),
            event("stop", AppActivityType.STOPPED, 2_000L),
            event("later-pause", AppActivityType.PAUSED, 3_000L)))
        assertEquals(listOf(ForegroundInterval("com.example.first", 1_000L, 2_000L, true)), result)
    }

    @Test fun doubleResumedLeavesTheEarlierIntervalIncomplete() = runBlocking {
        val result = intervals(listOf(
            event("first", AppActivityType.RESUMED, 1_000L),
            event("second", AppActivityType.RESUMED, 2_000L),
            event("pause", AppActivityType.PAUSED, 3_000L)))
        assertEquals(listOf(
            ForegroundInterval("com.example.first", 1_000L, null, false),
            ForegroundInterval("com.example.first", 2_000L, 3_000L, true)), result)
        assertEquals(1_000L, totalForegroundMillis(result))
    }

    @Test fun orphanPausedOrStoppedIsIgnored() = runBlocking {
        assertTrue(intervals(listOf(
            event("orphan-pause", AppActivityType.PAUSED, 1_000L),
            event("orphan-stop", AppActivityType.STOPPED, 2_000L))).isEmpty())
    }

    @Test fun anOpenIntervalAtTheEndRemainsIncomplete() = runBlocking {
        val result = intervals(listOf(event("resume", AppActivityType.RESUMED, 1_000L)))
        assertEquals(listOf(ForegroundInterval("com.example.first", 1_000L, null, false)), result)
        assertEquals(0L, totalForegroundMillis(result))
    }

    @Test fun interleavedPackagesHaveIndependentIntervals() = runBlocking {
        val result = intervals(listOf(
            event("first-resume", AppActivityType.RESUMED, 1_000L),
            event("second-resume", AppActivityType.RESUMED, 2_000L, "com.example.second"),
            event("second-pause", AppActivityType.PAUSED, 3_000L, "com.example.second"),
            event("first-pause", AppActivityType.PAUSED, 4_000L)))
        assertEquals(listOf(
            ForegroundInterval("com.example.first", 1_000L, 4_000L, true),
            ForegroundInterval("com.example.second", 2_000L, 3_000L, true)), result)
        assertEquals(4_000L, totalForegroundMillis(result))
    }

    @Test fun totalCountsCompleteIntervalsOnly() = runBlocking {
        val result = listOf(
            ForegroundInterval("com.example.first", 1_000L, 4_000L, true),
            ForegroundInterval("com.example.second", 2_000L, null, false),
            ForegroundInterval("com.example.third", 5_000L, 7_000L, true),
            ForegroundInterval("com.example.fourth", 8_000L, 9_000L, false))
        assertEquals(5_000L, totalForegroundMillis(result))
        assertEquals(0L, totalForegroundMillis(emptyList()))
    }

    @Test fun equalTimestampsAreOrderedByEventId() = runBlocking {
        val result = intervals(listOf(
            event("b-resume", AppActivityType.RESUMED, 1_000L),
            event("a-pause", AppActivityType.PAUSED, 1_000L)))
        assertEquals(listOf(ForegroundInterval("com.example.first", 1_000L, null, false)), result)
    }

    @Test fun otherEventTypesDoNotOpenOrCloseIntervals() = runBlocking {
        val ignored = AppActivityType.values().filter {
            it !in setOf(AppActivityType.RESUMED, AppActivityType.PAUSED, AppActivityType.STOPPED)
        }.mapIndexed { index, type -> event("ignored-$index", type, 2_000L + index) }
        val result = intervals(listOf(event("resume", AppActivityType.RESUMED, 1_000L)) +
            ignored + event("pause", AppActivityType.PAUSED, 3_000L))
        assertEquals(listOf(ForegroundInterval("com.example.first", 1_000L, 3_000L, true)), result)
    }
}
