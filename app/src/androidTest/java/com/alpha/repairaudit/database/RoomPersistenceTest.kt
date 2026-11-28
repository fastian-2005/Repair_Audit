package com.alpha.repairaudit.database

import android.content.Context
import android.util.Log
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.data.local.AppDatabase
import com.alpha.repairaudit.data.local.entity.FileScanItemEntity
import com.alpha.repairaudit.data.local.entity.FileChangeFindingItemEntity
import com.alpha.repairaudit.data.local.entity.ScanRunTargetEntity
import com.alpha.repairaudit.data.local.repository.RoomAppActivityRepository
import com.alpha.repairaudit.data.local.repository.RoomFileInventoryRepository
import com.alpha.repairaudit.data.local.repository.RoomEvidenceRepository
import com.alpha.repairaudit.data.local.repository.RoomSessionRepository
import com.alpha.repairaudit.data.local.repository.RoomReportDataProvider
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RoomPersistenceTest {
    private lateinit var db: AppDatabase
    private lateinit var sessions: RoomSessionRepository
    private lateinit var inventory: RoomFileInventoryRepository
    private lateinit var events: RoomAppActivityRepository
    private lateinit var evidence: RoomEvidenceRepository

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        sessions = RoomSessionRepository(db)
        inventory = RoomFileInventoryRepository(db)
        events = RoomAppActivityRepository(db)
        evidence = RoomEvidenceRepository(db)
    }
    @After fun tearDown() { db.close() }

    private fun target() = ScanTarget("target", ScanTargetType.SAF_FOLDER, "Docs", "content://test/tree")
    private suspend fun createActiveSession(id: String = "session") {
        val preparing = RepairSession(id, SessionStatus.PREPARING, 1L, 2L, null,
            MonitoringConfiguration(listOf(WatchedApp("com.example.app", "Example")), listOf(target()), 30L, false))
        sessions.createSession(preparing)
        val baselineId = "baseline-$id"
        val baseline = ScanRun(baselineId, id, ScanType.BASELINE, ScanStatus.COMPLETED, 2L, 2L, 3L,
            listOf("target"), listOf(TargetScanOutcome("target", TargetScanStatus.COMPLETE, 0, 0)), 0, 0)
        inventory.saveScanResult(FileScanResult(baseline, emptyList()))
        val ready = preparing.copy(status = SessionStatus.READY, baselineScanId = baselineId)
        assertTrue(sessions.updateSession(id, SessionStatus.PREPARING, ready))
        assertTrue(sessions.updateSession(id, SessionStatus.READY, ready.copy(status = SessionStatus.ACTIVE)))
    }
    private fun item(id: String, scanId: String, sessionId: String, hash: String?, status: FileHashStatus) = FileScanItem(
        id, scanId, sessionId, "target", "$id.txt", "content://test/$id", "text/plain", 10L, 1L, 2L,
        hash, status, if (status == FileHashStatus.SUCCESS) FileAccessStatus.READABLE else FileAccessStatus.READ_ERROR,
        3L, classification = if (status == FileHashStatus.SUCCESS) EvidenceClassification.OBSERVED else EvidenceClassification.UNAVAILABLE,
        details = if (status == FileHashStatus.SUCCESS) null else "hash unavailable")

    @Test fun foreignKeyRejectsOrphanFileItem() = runBlocking {
        try {
            db.fileItems().insertAll(listOf(FileScanItemEntity("orphan", "missing-run", "missing-session", "target",
                "content://test", "x", null, FileHashStatus.READ_ERROR.name, FileAccessStatus.READ_ERROR.name,
                1L, "{}")))
            fail("Expected foreign-key enforcement")
        } catch (_: Exception) { }
    }

    @Test fun compareAndSetSessionTransitionPreservesFrozenMembershipRows() = runBlocking {
        val preparing = RepairSession("session", SessionStatus.PREPARING, 1L, 2L, null,
            MonitoringConfiguration(listOf(WatchedApp("com.example.app", "Example")), listOf(target()), null, false))
        sessions.createSession(preparing)
        // A baseline run and session link are created first so READY can be valid in the domain model.
        val baselineRun = ScanRun("baseline-session", "session", ScanType.BASELINE, ScanStatus.COMPLETED,
            2L, 2L, 3L, listOf("target"), listOf(TargetScanOutcome("target", TargetScanStatus.COMPLETE, 0, 0)), 0, 0)
        inventory.saveScanResult(FileScanResult(baselineRun, emptyList()))
        val ready = preparing.copy(status = SessionStatus.READY, baselineScanId = baselineRun.id)
        assertTrue(sessions.updateSession("session", SessionStatus.PREPARING, ready))
        assertTrue(sessions.updateSession("session", SessionStatus.READY, ready.copy(status = SessionStatus.ACTIVE)))
        assertEquals(1, db.sessionConfig().apps("session").size)
        assertEquals(1, db.sessionConfig().targets("session").size)
    }

    @Test fun scanRunTargetMustBelongToFrozenSessionTargetSet() = runBlocking {
        createActiveSession()
        try {
            db.scanRunTargets().insertAll(listOf(ScanRunTargetEntity(
                "baseline-session", "not-selected", "session", TargetScanStatus.COMPLETE.name,
                0, 0, null)))
            fail("A run must not register targets outside the immutable session selection")
        } catch (_: Exception) { }
    }

    @Test fun oneHundredEnumeratedNinetyEightHashedIsCompletedAndKeepsAllItems() = runBlocking {
        createActiveSession()
        val rows = (0 until 100).map { i ->
            if (i < 98) item("item-$i", "scan", "session", "a".repeat(64), FileHashStatus.SUCCESS)
            else item("item-$i", "scan", "session", null, FileHashStatus.READ_ERROR)
        }
        val run = ScanRun("scan", "session", ScanType.FINAL, ScanStatus.COMPLETED, 10L, 11L, 12L,
            listOf("target"), listOf(TargetScanOutcome("target", TargetScanStatus.COMPLETE, 100, 98)), 100, 98)
        inventory.saveScanResult(FileScanResult(run, rows))
        assertEquals(100, inventory.getFileItems("scan").size)
        assertEquals(ScanStatus.COMPLETED, inventory.getScanRun("scan")?.status)
    }

    @Test fun scanResultTransactionRollsBackWhenUniqueItemIdConflicts() = runBlocking {
        createActiveSession()
        val first = ScanRun("scan-one", "session", ScanType.BASELINE, ScanStatus.COMPLETED, 1L, 1L, 2L,
            listOf("target"), listOf(TargetScanOutcome("target", TargetScanStatus.COMPLETE, 1, 1)), 1, 1)
        inventory.saveScanResult(FileScanResult(first, listOf(item("shared-item", "scan-one", "session", "b".repeat(64), FileHashStatus.SUCCESS))))
        val pending = ScanRun("scan-two", "session", ScanType.FINAL, ScanStatus.PENDING, 5L, null, null, listOf("target"))
        inventory.saveScanRun(pending)
        val terminal = ScanRun("scan-two", "session", ScanType.FINAL, ScanStatus.COMPLETED, 5L, 6L, 7L,
            listOf("target"), listOf(TargetScanOutcome("target", TargetScanStatus.COMPLETE, 1, 1)), 1, 1)
        try {
            inventory.saveScanResult(FileScanResult(terminal,
                listOf(item("shared-item", "scan-two", "session", "c".repeat(64), FileHashStatus.SUCCESS))))
            fail("Expected duplicate primary-key failure")
        } catch (_: Exception) { }
        assertEquals(ScanStatus.PENDING, inventory.getScanRun("scan-two")?.status)
        assertTrue(db.scanRunTargets().byRun("scan-two").isEmpty())
    }

    @Test fun strictStandbyRetentionLeavesExactCutoffAndFullSessionRows() = runBlocking {
        createActiveSession()
        val now = 1_000_000_000L
        val cutoff = RetentionPolicy.standbyCutoffMillis(now)
        fun event(id: String, mode: OperatingMode, sessionId: String?, at: Long) = AppActivityEvent(
            id, "com.example.app", "Example", AppActivityType.FOREGROUND, null, at, at,
            operatingMode = mode, sessionId = sessionId,
            belongsToRepairSession = mode == OperatingMode.FULL_REPAIR_SESSION)
        events.saveEvents(listOf(
            event("old", OperatingMode.LIGHTWEIGHT_STANDBY, null, cutoff - 1),
            event("boundary", OperatingMode.LIGHTWEIGHT_STANDBY, null, cutoff),
            event("full", OperatingMode.FULL_REPAIR_SESSION, "session", cutoff - 10)
        ))
        assertEquals(1, events.deleteExpiredStandbyEvents(now))
        assertNull(events.getEvent("old"))
        assertNotNull(events.getEvent("boundary"))
        assertNotNull(events.getEvent("full"))
    }
    @Test fun permissionSnapshotReferencedBySessionSurvivesStandbyRetention() = runBlocking {
        createActiveSession()
        val snapshot = PermissionSnapshot("session-permissions", "session", 1_000_000_000L,
            listOf(CapabilityResult(CapabilityId.USAGE_ACCESS, CapabilityStatus.GRANTED, 1_000_000_000L)))
        sessions.savePermissionSnapshot(snapshot)
        val oldStandby = AppActivityEvent("old-standby", "com.example.app", "Example", AppActivityType.FOREGROUND,
            null, 1L, 1L, operatingMode = OperatingMode.LIGHTWEIGHT_STANDBY,
            sessionId = null, belongsToRepairSession = false)
        events.saveEvents(listOf(oldStandby))
        events.deleteExpiredStandbyEvents(1_000_000_000L)
        assertEquals(listOf(snapshot), sessions.getPermissionSnapshots("session"))
    }

    @Test fun standbySourceCleanupAlsoDeletesLinkedEvidence() = runBlocking {
        createActiveSession()
        val cutoff = RetentionPolicy.standbyCutoffMillis(1_000_000_000L)
        val standbyEvent = AppActivityEvent("expired-standby", "com.example.app", "Example",
            AppActivityType.FOREGROUND, null, cutoff - 1, cutoff,
            operatingMode = OperatingMode.LIGHTWEIGHT_STANDBY, sessionId = null,
            belongsToRepairSession = false)
        events.saveEvents(listOf(standbyEvent))
        val record = EvidenceRecord("standby-evidence", null, standbyEvent.eventAtEpochMillis,
            standbyEvent.collectedAtEpochMillis, EvidenceSource.USAGE_STATS_EVENTS, EvidenceType.APP_ACTIVITY,
            OperatingMode.LIGHTWEIGHT_STANDBY, false, EvidenceClassification.OBSERVED,
            RecordReference(SourceRecordType.APP_ACTIVITY, standbyEvent.id))
        evidence.saveEvidence(listOf(record))
        assertNotNull(evidence.getEvidenceById(record.id))
        events.deleteExpiredStandbyEvents(1_000_000_000L)
        assertNull(evidence.getEvidenceById(record.id))
    }

    @Test fun findingItemReferenceMustPointToAnExistingInventoryItem() = runBlocking {
        createActiveSession()
        val base = ScanRun("finding-base", "session", ScanType.BASELINE, ScanStatus.COMPLETED,
            10L, 11L, 12L, listOf("target"),
            listOf(TargetScanOutcome("target", TargetScanStatus.COMPLETE, 0, 0)), 0, 0)
        val comparisonItem = item("finding-item", "finding-final", "session", "d".repeat(64), FileHashStatus.SUCCESS)
        val final = ScanRun("finding-final", "session", ScanType.FINAL, ScanStatus.COMPLETED,
            20L, 21L, 22L, listOf("target"),
            listOf(TargetScanOutcome("target", TargetScanStatus.COMPLETE, 1, 1)), 1, 1)
        inventory.saveScanResult(FileScanResult(base, emptyList()))
        inventory.saveScanResult(FileScanResult(final, listOf(comparisonItem)))
        val finding = FileChangeFinding("finding-added", "session", FileChangeType.ADDED,
            "finding-base", "finding-final", emptyList(), listOf(comparisonItem.id),
            EvidenceClassification.INFERRED, "Synthetic added inventory item", 23L)
        inventory.saveFindings(listOf(finding))
        assertEquals(finding, inventory.getFinding(finding.id))
        try {
            db.findingItems().insertAll(listOf(FileChangeFindingItemEntity(
                finding.id, "COMPARISON", "missing-file-item")))
            fail("Expected foreign-key enforcement for finding item")
        } catch (_: Exception) { }
    }

    @Test fun largeInventoryIsInsertedInBatchesAndReadThroughKeysetPages() = runBlocking {
        createActiveSession()
        for (count in listOf(5_000, 50_000)) {
            val scanId = "large-$count"
            val hash = "a".repeat(64)
            val rows = (0 until count).map { i ->
                item("$scanId-item-$i", scanId, "session", hash, FileHashStatus.SUCCESS)
            }
            val run = ScanRun(scanId, "session", ScanType.FINAL, ScanStatus.COMPLETED,
                100L, 101L, 102L, listOf("target"),
                listOf(TargetScanOutcome("target", TargetScanStatus.COMPLETE, count, count)), count, count)
            val insertStart = System.nanoTime()
            inventory.saveScanResult(FileScanResult(run, rows))
            val insertMillis = (System.nanoTime() - insertStart) / 1_000_000
            val readStart = System.nanoTime()
            val loaded = inventory.getFileItems(scanId)
            val readMillis = (System.nanoTime() - readStart) / 1_000_000
            assertEquals(count, loaded.size)
            Log.i("RepairAuditDBBench", "count=$count insertMs=$insertMillis readMs=$readMillis")
        }
    }

    @Test fun reportFlowReemitsWhenFileFindingIsInserted() = runBlocking {
        createActiveSession()
        val finalItem = item("report-final-item", "report-final", "session", "f".repeat(64), FileHashStatus.SUCCESS)
        val finalRun = ScanRun("report-final", "session", ScanType.FINAL, ScanStatus.COMPLETED,
            20L, 21L, 22L, listOf("target"),
            listOf(TargetScanOutcome("target", TargetScanStatus.COMPLETE, 1, 1)), 1, 1)
        inventory.saveScanResult(FileScanResult(finalRun, listOf(finalItem)))

        val provider = RoomReportDataProvider(db)
        val emissions = Channel<ReportData?>(Channel.UNLIMITED)
        val observer = launch(start = CoroutineStart.UNDISPATCHED) {
            provider.observeReportData("session").collect { emissions.send(it) }
        }
        try {
            val initial = withTimeout(5_000L) { emissions.receive() }
            assertNotNull(initial)
            assertTrue(initial!!.fileChanges.isEmpty())

            val finding = FileChangeFinding("report-flow-finding", "session", FileChangeType.ADDED,
                "baseline-session", "report-final", emptyList(), listOf(finalItem.id),
                EvidenceClassification.INFERRED, "Synthetic regression finding", 23L)
            inventory.saveFindings(listOf(finding))

            val updated = withTimeout(5_000L) { emissions.receive() }
            assertEquals(listOf(finding), updated?.fileChanges)
        } finally {
            observer.cancel()
            emissions.close()
        }
    }

    @Test fun findingValidationBatchesMoreThan999IdsAndKeepsRequestedOrder() = runBlocking {
        createActiveSession()
        val count = 1_205
        val finalItems = (0 until count).map { index ->
            item("batch-item-$index", "batch-final", "session", "a".repeat(64), FileHashStatus.SUCCESS)
        }
        val finalRun = ScanRun("batch-final", "session", ScanType.FINAL, ScanStatus.COMPLETED,
            30L, 31L, 32L, listOf("target"),
            listOf(TargetScanOutcome("target", TargetScanStatus.COMPLETE, count, count)), count, count)
        inventory.saveScanResult(FileScanResult(finalRun, finalItems))

        // Reverse order makes ordering observable; more than 999 IDs forces multiple SQL batches.
        val requestedIds = finalItems.asReversed().map { it.id }
        val finding = FileChangeFinding("batch-finding", "session", FileChangeType.ADDED,
            "baseline-session", "batch-final", emptyList(), requestedIds,
            EvidenceClassification.INFERRED, "Large deterministic finding", 33L)
        inventory.saveFindings(listOf(finding))

        assertEquals(requestedIds, inventory.getFinding(finding.id)?.comparisonItemIds)
        assertEquals(count, inventory.getFindings("session").single().comparisonItemIds.size)
    }

    @Test fun standbyDeletionBatchesMoreThan999ExpiredEventIds() = runBlocking {
        createActiveSession()
        val now = 1_000_000_000L
        val cutoff = RetentionPolicy.standbyCutoffMillis(now)
        val expired = (0 until 1_105).map { index ->
            AppActivityEvent("expired-$index", "com.example.app", "Example", AppActivityType.FOREGROUND,
                null, cutoff - 1, cutoff - 1, operatingMode = OperatingMode.LIGHTWEIGHT_STANDBY,
                sessionId = null, belongsToRepairSession = false)
        }
        events.saveEvents(expired)
        assertEquals(1_105, events.deleteExpiredStandbyEvents(now))
        assertTrue(events.getEvents(RecordScope.Standby).isEmpty())
    }

}
