package com.alpha.repairaudit.repository

import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.fake.*
import com.alpha.repairaudit.fixtures.RepairAuditFixtures
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class Step1ContractsTest {
    private suspend fun expectIllegalArgument(block: suspend () -> Unit) {
        try {
            block()
        } catch (_: IllegalArgumentException) {
            return
        }
        fail("Expected IllegalArgumentException")
    }

    @Test fun checkpointAdvanceRejectsOlderAndAcceptsEqualCursors() = runBlocking {
        val repository = FakeCollectorCheckpointRepository(FakeStore())
        val initial = RepairAuditFixtures.collectorCheckpoint(queriedUpToEpochMillis = 100L, updatedAtEpochMillis = 110L)
        assertNull(repository.get(initial.collector, initial.scope))
        assertNull(repository.observe(initial.collector, initial.scope).first())
        assertTrue(repository.advance(initial))
        val newer = initial.copy(queriedUpToEpochMillis = 200L, updatedAtEpochMillis = 210L)
        assertTrue(repository.advance(newer))
        assertFalse(repository.advance(initial.copy(updatedAtEpochMillis = 300L)))
        assertEquals(newer, repository.get(initial.collector, initial.scope))
        val equalCursor = newer.copy(updatedAtEpochMillis = 220L)
        assertTrue(repository.advance(equalCursor))
        assertEquals(equalCursor, repository.observe(initial.collector, initial.scope).first())
    }

    @Test fun standbyAndSessionCheckpointsAreIndependent() = runBlocking {
        val store = FakeStore()
        val session = RepairAuditFixtures.session(SessionStatus.PREPARING)
        FakeSessionRepository(store).createSession(session)
        val repository = FakeCollectorCheckpointRepository(store)
        val standby = RepairAuditFixtures.collectorCheckpoint(queriedUpToEpochMillis = 200L)
        val scoped = RepairAuditFixtures.collectorCheckpoint(
            scope = RecordScope.Session(session.id), queriedUpToEpochMillis = 100L)
        assertTrue(repository.advance(standby))
        assertTrue(repository.advance(scoped))
        assertEquals(standby, repository.get(CollectorType.USAGE, RecordScope.Standby))
        assertEquals(scoped, repository.observe(CollectorType.USAGE, scoped.scope).first())
        val usb = standby.copy(collector = CollectorType.USB, queriedUpToEpochMillis = 50L)
        assertTrue(repository.advance(usb))
        assertEquals(usb, repository.get(CollectorType.USB, RecordScope.Standby))
        assertEquals(standby, repository.get(CollectorType.USAGE, RecordScope.Standby))
    }

    @Test fun unknownSessionCheckpointThrowsWithoutSaving() = runBlocking {
        val repository = FakeCollectorCheckpointRepository(FakeStore())
        val checkpoint = RepairAuditFixtures.collectorCheckpoint(scope = RecordScope.Session("missing"))
        expectIllegalArgument { repository.advance(checkpoint) }
        assertNull(repository.get(checkpoint.collector, checkpoint.scope))
    }

    @Test fun completedRunRequiresBothWindowBounds() = runBlocking {
        val run = RepairAuditFixtures.standbyRun()
        expectIllegalArgument { run.copy(windowFromEpochMillis = null) }
        expectIllegalArgument { run.copy(windowToEpochMillis = null) }
        expectIllegalArgument { run.copy(windowFromEpochMillis = null, windowToEpochMillis = null) }
    }

    @Test fun failedRunRequiresNonblankDetails() = runBlocking {
        val run = RepairAuditFixtures.failedStandbyRun
        assertEquals(StandbyRunOutcome.FAILED, run.outcome)
        expectIllegalArgument { run.copy(details = null) }
        expectIllegalArgument { run.copy(details = " ") }
    }

    @Test fun savingRunIsIdempotentAndConflictingContentThrows() = runBlocking {
        val repository = FakeStandbyRunRepository(FakeStore())
        val run = RepairAuditFixtures.standbyRun()
        repository.saveRun(run)
        repository.saveRun(run)
        expectIllegalArgument { repository.saveRun(run.copy(eventsCollected = run.eventsCollected + 1)) }
        assertEquals(listOf(run), repository.getRuns(10))
        assertEquals(listOf(run), repository.observeRuns(10).first())
    }

    @Test fun expiryUsesStrictCutoffAndLeavesAllCheckpoints() = runBlocking {
        val store = FakeStore()
        val session = RepairAuditFixtures.session(SessionStatus.PREPARING)
        FakeSessionRepository(store).createSession(session)
        val checkpoints = FakeCollectorCheckpointRepository(store)
        val now = RepairAuditFixtures.REFERENCE_TIME
        val cutoff = RetentionPolicy.standbyCutoffMillis(now)
        val standbyCheckpoint = RepairAuditFixtures.collectorCheckpoint(
            queriedUpToEpochMillis = cutoff - 10L, updatedAtEpochMillis = cutoff - 1L)
        val sessionCheckpoint = standbyCheckpoint.copy(scope = RecordScope.Session(session.id))
        checkpoints.advance(standbyCheckpoint)
        checkpoints.advance(sessionCheckpoint)
        val repository = FakeStandbyRunRepository(store)
        val old = RepairAuditFixtures.standbyRun(id = "old", startedAtEpochMillis = cutoff - 1L)
        val boundary = RepairAuditFixtures.standbyRun(id = "boundary", startedAtEpochMillis = cutoff)
        val recent = RepairAuditFixtures.standbyRun(id = "recent", startedAtEpochMillis = cutoff + 1L)
        listOf(old, boundary, recent).forEach { repository.saveRun(it) }
        assertEquals(1, repository.deleteExpiredRuns(now))
        assertEquals(listOf(recent, boundary), repository.getRuns(10))
        assertEquals(listOf(recent), repository.observeRuns(1).first())
        assertEquals(standbyCheckpoint, checkpoints.get(CollectorType.USAGE, RecordScope.Standby))
        assertEquals(sessionCheckpoint, checkpoints.get(CollectorType.USAGE, sessionCheckpoint.scope))
        assertEquals(0, repository.deleteExpiredRuns(now))
    }

    @Test fun latestCompletedRunIgnoresNewerFailedRuns() = runBlocking {
        val repository = FakeStandbyRunRepository(FakeStore())
        assertNull(repository.getLatestCompletedRun())
        val first = RepairAuditFixtures.standbyRun(id = "first")
        val second = RepairAuditFixtures.standbyRun(id = "second",
            startedAtEpochMillis = first.startedAtEpochMillis + 2_000L)
        val failed = RepairAuditFixtures.failedStandbyRun.copy(
            startedAtEpochMillis = second.startedAtEpochMillis + 2_000L,
            endedAtEpochMillis = second.endedAtEpochMillis + 2_000L)
        repository.saveRun(failed)
        assertNull(repository.getLatestCompletedRun())
        repository.saveRun(first)
        repository.saveRun(second)
        assertEquals(second, repository.getLatestCompletedRun())
        assertEquals(listOf(failed, second), repository.getRuns(2))
    }

    @Test fun settingsDefaultToThirtyAcceptFifteenAndRejectFourteen() = runBlocking {
        val repository = FakeStandbySettingsRepository(FakeStore())
        assertEquals(30L, repository.getIntervalMinutes())
        assertEquals(30L, repository.observeIntervalMinutes().first())
        repository.setIntervalMinutes(15L)
        assertEquals(15L, repository.getIntervalMinutes())
        expectIllegalArgument { repository.setIntervalMinutes(14L) }
        assertEquals(15L, repository.observeIntervalMinutes().first())
    }

    @Test fun fileItemAcceptsOptionalRelativePathAndTrashedFields() = runBlocking {
        val item = FileScanItem(
            id = "item", scanRunId = "scan", sessionId = "session", targetId = "target",
            displayName = "notes.txt", documentUri = null, mimeType = null, sizeBytes = null,
            createdAtEpochMillis = null, modifiedAtEpochMillis = null, sha256 = null,
            hashStatus = FileHashStatus.NOT_ATTEMPTED, accessStatus = FileAccessStatus.UNKNOWN,
            scannedAtEpochMillis = RepairAuditFixtures.REFERENCE_TIME,
            classification = EvidenceClassification.UNAVAILABLE,
            relativePath = "nested/notes.txt", isTrashed = true)
        assertEquals("nested/notes.txt", item.relativePath)
        assertEquals(true, item.isTrashed)
        val fixture = RepairAuditFixtures.fileItem("fixture-item", "fixture-scan", name = "folder/file.txt")
        assertEquals("folder/file.txt", fixture.relativePath)
        assertNull(fixture.isTrashed)
    }

    @Test fun screenAndKeyguardEventTypesConstructWithTheExistingPackageRequirement() = runBlocking {
        val event = RepairAuditFixtures.appEvent(mode = OperatingMode.LIGHTWEIGHT_STANDBY, sessionId = null)
        for (type in listOf(AppActivityType.SCREEN_INTERACTIVE, AppActivityType.SCREEN_NON_INTERACTIVE,
            AppActivityType.KEYGUARD_SHOWN, AppActivityType.KEYGUARD_HIDDEN)) {
            val screenEvent = event.copy(eventType = type, platformEventType = null)
            assertEquals(type, screenEvent.eventType)
            assertFalse(screenEvent.belongsToRepairSession)
            assertNull(screenEvent.sessionId)
        }
    }
}
