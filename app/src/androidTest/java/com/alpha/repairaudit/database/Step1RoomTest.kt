package com.alpha.repairaudit.database

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.data.local.AppDatabase
import com.alpha.repairaudit.data.local.mapper.EntityMappers.toEntity
import com.alpha.repairaudit.data.local.mapper.EntityMappers.toModel
import com.alpha.repairaudit.data.local.repository.DataStoreStandbySettingsRepository
import com.alpha.repairaudit.data.local.repository.RoomCollectorCheckpointRepository
import com.alpha.repairaudit.data.local.repository.RoomFileInventoryRepository
import com.alpha.repairaudit.data.local.repository.RoomSessionRepository
import com.alpha.repairaudit.data.local.repository.RoomStandbyRunRepository
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Step1RoomTest {
    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var checkpoints: RoomCollectorCheckpointRepository
    private lateinit var runs: RoomStandbyRunRepository

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        checkpoints = RoomCollectorCheckpointRepository(db)
        runs = RoomStandbyRunRepository(db)
    }

    @After fun tearDown() { db.close() }

    private suspend fun expectIllegalArgument(block: suspend () -> Unit) {
        try {
            block()
        } catch (_: IllegalArgumentException) {
            return
        }
        fail("Expected IllegalArgumentException")
    }

    private fun target() = ScanTarget("target", ScanTargetType.SAF_FOLDER, "Docs", "content://test/tree")

    private suspend fun createSession() {
        RoomSessionRepository(db).createSession(RepairSession(
            "session:step1", SessionStatus.PREPARING, 1L, null, null,
            MonitoringConfiguration(emptyList(), listOf(target()), null, false)))
    }

    private fun run(id: String, at: Long, outcome: StandbyRunOutcome = StandbyRunOutcome.COMPLETED) = StandbyRun(
        id = id, scheduledAtEpochMillis = null, startedAtEpochMillis = at, endedAtEpochMillis = at + 1L,
        outcome = outcome,
        windowFromEpochMillis = if (outcome == StandbyRunOutcome.COMPLETED) at - 1_800_000L else null,
        windowToEpochMillis = if (outcome == StandbyRunOutcome.COMPLETED) at else null,
        eventsCollected = if (outcome == StandbyRunOutcome.COMPLETED) 3 else 0,
        delayMillis = null, peakMemoryBytes = null, cpuTimeMillis = null,
        details = if (outcome == StandbyRunOutcome.COMPLETED) null else "Synthetic collection failure")

    private fun item(id: String, relativePath: String?, isTrashed: Boolean?) = FileScanItem(
        id = id, scanRunId = "step1-scan", sessionId = "session:step1", targetId = "target",
        displayName = "$id.txt", documentUri = "content://test/$id", mimeType = "text/plain",
        sizeBytes = 10L, createdAtEpochMillis = 1L, modifiedAtEpochMillis = 2L,
        sha256 = "a".repeat(64), hashStatus = FileHashStatus.SUCCESS, accessStatus = FileAccessStatus.READABLE,
        scannedAtEpochMillis = 12L, classification = EvidenceClassification.OBSERVED,
        relativePath = relativePath, isTrashed = isTrashed)

    @Test fun checkpointRoundTripAndMonotonicRuleKeepScopesIndependent() = runBlocking {
        createSession()
        val standby = CollectorCheckpoint(CollectorType.USAGE, RecordScope.Standby, 100L, 110L)
        assertNull(checkpoints.get(standby.collector, standby.scope))
        assertTrue(checkpoints.advance(standby))
        assertEquals(standby, checkpoints.observe(standby.collector, standby.scope).first())
        val newer = standby.copy(queriedUpToEpochMillis = 200L, updatedAtEpochMillis = 210L)
        assertTrue(checkpoints.advance(newer))
        assertFalse(checkpoints.advance(standby.copy(updatedAtEpochMillis = 300L)))
        assertEquals(newer, checkpoints.get(standby.collector, standby.scope))
        val equalCursor = newer.copy(updatedAtEpochMillis = 220L)
        assertTrue(checkpoints.advance(equalCursor))
        val session = standby.copy(scope = RecordScope.Session("session:step1"), queriedUpToEpochMillis = 50L)
        assertTrue(checkpoints.advance(session))
        assertEquals(equalCursor, checkpoints.get(CollectorType.USAGE, RecordScope.Standby))
        assertEquals(session, checkpoints.get(CollectorType.USAGE, session.scope))
        assertNull(db.collectorCheckpoints().get("USAGE", "STANDBY")?.sessionId)
        assertEquals("session:step1", db.collectorCheckpoints().get("USAGE", "SESSION:session:step1")?.sessionId)
    }

    @Test fun missingSessionCheckpointThrowsAndIsNotStored() = runBlocking {
        val checkpoint = CollectorCheckpoint(CollectorType.USAGE, RecordScope.Session("missing"), 1L, 2L)
        expectIllegalArgument { checkpoints.advance(checkpoint) }
        assertNull(checkpoints.get(checkpoint.collector, checkpoint.scope))
    }

    @Test fun standbyRunRoundTripIsImmutableAndExpiryUsesStrictCutoff() = runBlocking {
        val now = 1_000_000_000L
        val cutoff = RetentionPolicy.standbyCutoffMillis(now)
        val checkpoint = CollectorCheckpoint(CollectorType.USAGE, RecordScope.Standby, cutoff - 10L, cutoff - 1L)
        checkpoints.advance(checkpoint)
        val old = run("old", cutoff - 1L).copy(delayMillis = 7L, peakMemoryBytes = 4_096L, cpuTimeMillis = 2L)
        val boundary = run("boundary", cutoff)
        val failed = run("failed", cutoff + 1L, StandbyRunOutcome.FAILED)
        assertNull(runs.getLatestCompletedRun())
        listOf(old, boundary, failed).forEach { runs.saveRun(it) }
        runs.saveRun(old)
        expectIllegalArgument { runs.saveRun(old.copy(eventsCollected = 99)) }
        assertEquals(listOf(failed, boundary, old), runs.getRuns(10))
        assertEquals(listOf(failed), runs.observeRuns(1).first())
        assertEquals(boundary, runs.getLatestCompletedRun())
        assertEquals(1, runs.deleteExpiredRuns(now))
        assertNull(db.standbyRuns().get(old.id))
        assertEquals(listOf(failed, boundary), runs.getRuns(10))
        assertEquals(checkpoint, checkpoints.get(checkpoint.collector, checkpoint.scope))
        assertEquals(0, runs.deleteExpiredRuns(now))
    }

    @Test fun fileItemPayloadAndRelativePathColumnRoundTrip() = runBlocking {
        createSession()
        val items = listOf(
            item("item-0", null, null),
            item("item-1", "nested/trashed.txt", true),
            item("item-2", "nested/kept.txt", false))
        val scan = ScanRun("step1-scan", "session:step1", ScanType.BASELINE, ScanStatus.COMPLETED,
            10L, 11L, 12L, listOf("target"),
            listOf(TargetScanOutcome("target", TargetScanStatus.COMPLETE, items.size, items.size)),
            items.size, items.size)
        val inventory = RoomFileInventoryRepository(db)
        inventory.saveScanResult(FileScanResult(scan, items))
        assertEquals(items, inventory.getFileItems(scan.id))
        for (expected in items) {
            val row = db.fileItems().get(expected.id)
            assertNotNull(row)
            assertEquals(expected.relativePath, row?.relativePath)
        }
    }

    @Test fun oldFileItemPayloadWithoutNewKeysDecodesThemAsNull() = runBlocking {
        val original = item("legacy", "nested/legacy.txt", true)
        val entity = original.toEntity()
        val oldPayload = JSONObject(entity.payload).apply {
            remove("relativePath")
            remove("isTrashed")
        }.toString()
        val restored = entity.copy(payload = oldPayload, relativePath = null).toModel()
        assertEquals(original.copy(relativePath = null, isTrashed = null), restored)
    }

    @Test fun dataStoreSettingsDefaultSetAndMinimum() = runBlocking {
        val preferencesFile = File.createTempFile("step1-standby-", ".preferences_pb", context.cacheDir)
        check(preferencesFile.delete())
        val job = SupervisorJob()
        val dataStore = PreferenceDataStoreFactory.create(
            scope = CoroutineScope(job + Dispatchers.IO),
            produceFile = { preferencesFile })
        try {
            val settings = DataStoreStandbySettingsRepository(dataStore)
            assertEquals(30L, settings.getIntervalMinutes())
            assertEquals(30L, settings.observeIntervalMinutes().first())
            settings.setIntervalMinutes(15L)
            assertEquals(15L, settings.getIntervalMinutes())
            expectIllegalArgument { settings.setIntervalMinutes(14L) }
            assertEquals(15L, settings.observeIntervalMinutes().first())
            assertEquals(15L, DataStoreStandbySettingsRepository(dataStore).getIntervalMinutes())
        } finally {
            job.cancelAndJoin()
            preferencesFile.delete()
        }
    }
}
