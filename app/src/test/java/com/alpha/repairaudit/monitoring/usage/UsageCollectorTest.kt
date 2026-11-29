package com.alpha.repairaudit.monitoring.usage

import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.AppActivityRepository
import com.alpha.repairaudit.fake.*
import com.alpha.repairaudit.fixtures.RepairAuditFixtures
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class UsageCollectorTest {
    private class FakeSource : UsageEventSource {
        var events: List<RawUsageEvent> = emptyList()
        val queries = mutableListOf<Pair<Long, Long>>()
        override fun queryEvents(fromInclusive: Long, toExclusive: Long): List<RawUsageEvent> {
            queries += fromInclusive to toExclusive
            return events.filter { it.timestampEpochMillis >= fromInclusive && it.timestampEpochMillis < toExclusive }
        }
    }

    private class Harness(
        session: RepairSession? = null,
        watched: List<WatchedApp> = listOf(WatchedApp(WATCHED, "Watched"))
    ) {
        val store = FakeStore(FakeState(
            sessions = if (session == null) emptyMap() else mapOf(session.id to session),
            watchedApps = watched))
        val source = FakeSource()
        val activity = FakeAppActivityRepository(store)
        val checkpoints = FakeCollectorCheckpointRepository(store)
        val sessions = FakeSessionRepository(store)
        val evidence = FakeEvidenceRepository(store)
        var granted = true
        var nextNow = BASE
        private var nextId = 0L

        fun collector(activityRepository: AppActivityRepository = activity) = UsageCollector(
            source, UsageAccessProbe { granted }, activityRepository, checkpoints, sessions, evidence,
            clock = { nextNow++ }, newId = { "health-${nextId++}" })
    }

    private fun raw(at: Long, packageName: String = WATCHED, type: Int = 1) =
        RawUsageEvent(packageName, "MainActivity", at, type)

    private fun activeSession(
        watched: List<WatchedApp> = listOf(WatchedApp(WATCHED, "Watched")),
        start: Long = BASE - 60_000L
    ): RepairSession {
        val session = RepairAuditFixtures.session(SessionStatus.ACTIVE)
        return session.copy(startedAtEpochMillis = start,
            configuration = session.configuration.copy(watchedApps = watched))
    }

    @Test fun firstStandbyRunSetsCheckpointWithoutQueryingOrSavingEvents() = runBlocking {
        val h = Harness()
        h.source.events = listOf(raw(BASE - 1L))
        val result = h.collector().collect(RecordScope.Standby)
        assertEquals(UsageCollectionResult.NoWindow("first standby run"), result)
        assertTrue(h.source.queries.isEmpty())
        assertTrue(h.activity.getEvents(RecordScope.Standby).isEmpty())
        assertEquals(CollectorCheckpoint(CollectorType.USAGE, RecordScope.Standby, BASE, BASE),
            h.checkpoints.get(CollectorType.USAGE, RecordScope.Standby))
        val health = h.evidence.getMonitoringHealth(RecordScope.Standby).single()
        assertEquals(MonitoringStatus.RUNNING, health.status)
        assertNull(health.sessionId)
        assertNull(health.lastSuccessfulCollectionAtEpochMillis)
        assertEquals("First standby run; no history before enabling is collected", health.details)
        assertTrue(h.evidence.getEvidence(RecordScope.Standby).isEmpty())
        assertTrue(h.evidence.getMonitoringGaps(RecordScope.Standby).isEmpty())
    }

    @Test fun nextStandbyRunSavesEventsAdvancesCheckpointAndRecordsHealth() = runBlocking {
        val h = Harness()
        val collector = h.collector()
        collector.collect(RecordScope.Standby)
        h.nextNow = BASE + 60_000L
        h.source.events = listOf(raw(BASE + 20L), raw(BASE + 10L, type = 19))
        val result = collector.collect(RecordScope.Standby)
        assertEquals(UsageCollectionResult.Collected(2, BASE - 120_000L, BASE + 60_000L), result)
        assertEquals(listOf(BASE - 120_000L to BASE + 60_000L), h.source.queries)
        assertEquals(CollectorCheckpoint(CollectorType.USAGE, RecordScope.Standby,
            BASE + 60_000L, BASE + 60_000L), h.checkpoints.get(CollectorType.USAGE, RecordScope.Standby))
        val events = h.activity.getEvents(RecordScope.Standby)
        assertEquals(2, events.size)
        assertEquals(setOf(1, 19), events.map { it.platformEventType }.toSet())
        events.forEach {
            assertEquals(BASE + 60_000L, it.collectedAtEpochMillis)
            assertEquals("Watched", it.appLabelSnapshot)
            assertEquals(EvidenceSource.USAGE_STATS_EVENTS, it.source)
            assertEquals(EvidenceClassification.OBSERVED, it.classification)
            assertEquals(OperatingMode.LIGHTWEIGHT_STANDBY, it.operatingMode)
            assertNull(it.sessionId)
            assertFalse(it.belongsToRepairSession)
            assertTrue(it.wasWatched)
        }
        val health = h.evidence.getMonitoringHealth(RecordScope.Standby).last()
        assertEquals(BASE + 60_000L, health.lastSuccessfulCollectionAtEpochMillis)
        assertEquals("Collected 2 new events", health.details)
    }

    @Test fun overlapDeduplicatesInsideTheBatchAndAgainstStoredIds() = runBlocking {
        val h = Harness()
        val collector = h.collector()
        collector.collect(RecordScope.Standby)
        h.nextNow = BASE + 1_000L
        val event = raw(BASE + 10L)
        h.source.events = listOf(event, event)
        assertEquals(1, (collector.collect(RecordScope.Standby) as UsageCollectionResult.Collected).newEvents)
        val saved = h.activity.getEvents(RecordScope.Standby).single()
        h.nextNow = BASE + 2_000L
        val replay = collector.collect(RecordScope.Standby)
        assertEquals(UsageCollectionResult.Collected(0, BASE + 1_000L - 120_000L, BASE + 2_000L), replay)
        assertEquals(listOf(saved), h.activity.getEvents(RecordScope.Standby))
        assertEquals(BASE + 1_000L, saved.collectedAtEpochMillis)
    }

    @Test fun unwatchedPackagesAreDroppedAndEverySystemEventIsKept() = runBlocking {
        val h = Harness()
        val collector = h.collector()
        collector.collect(RecordScope.Standby)
        h.nextNow = BASE + 1_000L
        h.source.events = listOf(
            raw(BASE + 1L, "com.unwatched"),
            raw(BASE + 2L, WATCHED, 3),
            raw(BASE + 3L, WATCHED),
            raw(BASE + 4L, "android", 15),
            raw(BASE + 5L, "com.other.system", 16),
            raw(BASE + 6L, "android", 17),
            raw(BASE + 7L, WATCHED, 18))
        val result = collector.collect(RecordScope.Standby) as UsageCollectionResult.Collected
        assertEquals(5, result.newEvents)
        val saved = h.activity.getEvents(RecordScope.Standby)
        assertTrue(saved.none { it.packageName == "com.unwatched" })
        val system = saved.filter { it.platformEventType in 15..18 }
        assertEquals(setOf(15, 16, 17, 18), system.map { it.platformEventType }.toSet())
        system.forEach { assertFalse(it.wasWatched); assertNull(it.appLabelSnapshot) }
        assertTrue(saved.single { it.platformEventType == 1 }.wasWatched)
    }

    @Test fun theSameRawEventHasSeparateStandbyAndSessionIds() = runBlocking {
        val session = activeSession()
        val h = Harness(session)
        val collector = h.collector()
        collector.collect(RecordScope.Standby)
        h.nextNow = BASE + 1_000L
        h.source.events = listOf(raw(BASE + 10L))
        collector.collect(RecordScope.Standby)
        val scope = RecordScope.Session(session.id)
        collector.collect(scope)
        val standby = h.activity.getEvents(RecordScope.Standby).single()
        val full = h.activity.getEvents(scope).single()
        assertNotEquals(standby.id, full.id)
        assertTrue(standby.id.matches(Regex("ue-[0-9a-f]{32}")))
        assertTrue(full.id.matches(Regex("ue-[0-9a-f]{32}")))
        assertEquals(OperatingMode.FULL_REPAIR_SESSION, full.operatingMode)
        assertEquals(session.id, full.sessionId)
        assertTrue(full.belongsToRepairSession)
        assertEquals(2, h.store.state.value.appEvents.size)
    }

    @Test fun sessionUsesFrozenWatchlistAndNeverQueriesBeforeItsStart() = runBlocking {
        val session = activeSession(listOf(WatchedApp("com.frozen", "Frozen label")))
        val start = requireNotNull(session.startedAtEpochMillis)
        val h = Harness(session, listOf(WatchedApp("com.current", "Current label")))
        h.source.events = listOf(
            raw(start - 1L, "com.frozen"), raw(start + 10L, "com.frozen"),
            raw(start + 20L, "com.current"))
        val collector = h.collector()
        val scope = RecordScope.Session(session.id)
        assertEquals(UsageCollectionResult.Collected(1, start, BASE), collector.collect(scope))
        val saved = h.activity.getEvents(scope).single()
        assertEquals("com.frozen", saved.packageName)
        assertEquals("Frozen label", saved.appLabelSnapshot)
        assertEquals(start + 10L, saved.eventAtEpochMillis)
        collector.collect(scope)
        assertEquals(start, h.source.queries[0].first)
        assertEquals(start, h.source.queries[1].first)
        assertEquals(1, h.activity.getEvents(scope).size)
    }

    @Test fun missingPermissionRetainsCheckpointAndRecordsInterruptedHealth() = runBlocking {
        val h = Harness()
        val checkpoint = CollectorCheckpoint(CollectorType.USAGE, RecordScope.Standby,
            BASE - 1_000L, BASE - 500L)
        h.checkpoints.advance(checkpoint)
        h.granted = false
        assertEquals(UsageCollectionResult.PermissionMissing, h.collector().collect(RecordScope.Standby))
        assertTrue(h.source.queries.isEmpty())
        assertTrue(h.activity.getEvents(RecordScope.Standby).isEmpty())
        assertEquals(checkpoint, h.checkpoints.get(CollectorType.USAGE, RecordScope.Standby))
        val health = h.evidence.getMonitoringHealth(RecordScope.Standby).single()
        assertEquals(MonitoringStatus.INTERRUPTED, health.status)
        assertEquals(CollectorType.USAGE, health.collector)
        assertEquals(BASE, health.checkedAtEpochMillis)
        assertEquals(checkpoint.updatedAtEpochMillis, health.lastSuccessfulCollectionAtEpochMillis)
        assertEquals("Usage Access is not granted", health.details)
    }

    @Test fun missingPermissionDoesNotInitializeTheFirstStandbyCheckpoint() = runBlocking {
        val h = Harness()
        h.granted = false
        assertEquals(UsageCollectionResult.PermissionMissing, h.collector().collect(RecordScope.Standby))
        assertNull(h.checkpoints.get(CollectorType.USAGE, RecordScope.Standby))
        assertNull(h.evidence.getMonitoringHealth(RecordScope.Standby).single().lastSuccessfulCollectionAtEpochMillis)
        assertTrue(h.source.queries.isEmpty())
    }

    @Test fun failedSecondBatchLeavesCheckpointAndRetryDeduplicatesTheSavedBatch() = runBlocking {
        val h = Harness()
        h.collector().collect(RecordScope.Standby)
        val checkpoint = h.checkpoints.get(CollectorType.USAGE, RecordScope.Standby)
        h.nextNow = BASE + 5_000L
        h.source.events = (0 until 1_001).map { raw(BASE + it + 1L) }
        val failure = IllegalStateException("Synthetic save failure")
        var failSecondBatch = true
        val batchSizes = mutableListOf<Int>()
        val failing = object : AppActivityRepository by h.activity {
            override suspend fun saveEvents(events: List<AppActivityEvent>) {
                batchSizes += events.size
                if (failSecondBatch && batchSizes.size == 2) throw failure
                h.activity.saveEvents(events)
            }
        }
        val collector = h.collector(failing)
        try {
            collector.collect(RecordScope.Standby)
            fail("Expected save failure")
        } catch (actual: IllegalStateException) {
            assertSame(failure, actual)
        }
        assertEquals(listOf(500, 500), batchSizes)
        assertEquals(500, h.activity.getEvents(RecordScope.Standby).size)
        assertEquals(checkpoint, h.checkpoints.get(CollectorType.USAGE, RecordScope.Standby))
        assertEquals(1, h.evidence.getMonitoringHealth(RecordScope.Standby).size)
        failSecondBatch = false
        val retried = collector.collect(RecordScope.Standby) as UsageCollectionResult.Collected
        assertEquals(501, retried.newEvents)
        assertEquals(listOf(500, 500, 500, 1), batchSizes)
        assertEquals(1_001, h.activity.getEvents(RecordScope.Standby).size)
        assertEquals(BASE + 5_001L,
            h.checkpoints.get(CollectorType.USAGE, RecordScope.Standby)?.queriedUpToEpochMillis)
    }

    @Test fun terminalAndPreparingSessionsDoNotCollect() = runBlocking {
        for (status in listOf(SessionStatus.PREPARING, SessionStatus.COMPLETED, SessionStatus.FAILED)) {
            val session = RepairAuditFixtures.session(status)
            val h = Harness(session)
            val before = h.store.state.value
            assertEquals(UsageCollectionResult.SessionNotCollecting(status),
                h.collector().collect(RecordScope.Session(session.id)))
            assertTrue(h.source.queries.isEmpty())
            assertEquals(before, h.store.state.value)
        }
    }

    @Test fun unknownSessionThrowsWithoutChangingState() = runBlocking {
        val h = Harness()
        val before = h.store.state.value
        try {
            h.collector().collect(RecordScope.Session("missing"))
            fail("Expected unknown-session rejection")
        } catch (_: IllegalArgumentException) { }
        assertTrue(h.source.queries.isEmpty())
        assertEquals(before, h.store.state.value)
    }

    @Test fun emptyOrInvertedWindowsLeaveStateUnchanged() = runBlocking {
        for (start in listOf(BASE, BASE + 1L)) {
            val session = activeSession(start = start)
            val h = Harness(session)
            val before = h.store.state.value
            assertEquals(UsageCollectionResult.NoWindow("empty window"),
                h.collector().collect(RecordScope.Session(session.id)))
            assertTrue(h.source.queries.isEmpty())
            assertEquals(before, h.store.state.value)
        }
        val h = Harness()
        h.checkpoints.advance(CollectorCheckpoint(CollectorType.USAGE, RecordScope.Standby,
            BASE + UsageCollector.OVERLAP_MILLIS, BASE))
        val before = h.store.state.value
        assertEquals(UsageCollectionResult.NoWindow("empty window"), h.collector().collect(RecordScope.Standby))
        assertTrue(h.source.queries.isEmpty())
        assertEquals(before, h.store.state.value)
    }

    private companion object {
        const val WATCHED = "com.example.watched"
        const val BASE = RepairAuditFixtures.REFERENCE_TIME
    }
}
