package com.alpha.repairaudit.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.data.local.AppDatabase
import com.alpha.repairaudit.data.local.mapper.EntityMappers.toEntity
import com.alpha.repairaudit.data.local.repository.RoomFileInventoryRepository
import com.alpha.repairaudit.data.local.repository.RoomSessionRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Step5bRoomTest {
    private lateinit var db: AppDatabase
    private lateinit var sessions: RoomSessionRepository
    private lateinit var inventory: RoomFileInventoryRepository

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java)
            .allowMainThreadQueries().build()
        sessions = RoomSessionRepository(db)
        inventory = RoomFileInventoryRepository(db)
    }

    @After fun tearDown() { db.close() }

    @Test fun acceptanceColumnRoundTripsNullAndLegacyTimestamp() = runBlocking<Unit> {
        val preparing = createSession()
        assertNull(sessions.getSession(SID)?.partialBaselineAcceptedAtEpochMillis)
        assertNull(db.sessions().get(SID)?.partialBaselineAcceptedAt)
        val run = saveBaseline(ScanStatus.COMPLETED)
        val readyWithoutAcceptance = preparing.copy(status = SessionStatus.READY, baselineScanId = run.id)
        assertTrue(sessions.updateSession(SID, SessionStatus.PREPARING, readyWithoutAcceptance))
        // Simulate an old stored value; new acceptance writes are prohibited by the repository.
        db.openHelper.writableDatabase.execSQL("UPDATE sessions SET partialBaselineAcceptedAt=4 WHERE id=?", arrayOf(SID))
        val ready = requireNotNull(sessions.getSession(SID))
        assertEquals(ready, sessions.getSession(SID))
        assertEquals(4L, db.sessions().get(SID)?.partialBaselineAcceptedAt)
        assertTrue(sessions.updateSession(SID, SessionStatus.READY, ready.copy(status = SessionStatus.ACTIVE)))
        assertEquals(4L, sessions.getSession(SID)?.partialBaselineAcceptedAtEpochMillis)
    }

    @Test fun acceptedTimestampCannotBeChangedOrCleared() = runBlocking<Unit> {
        val preparing = createSession()
        val run = saveBaseline(ScanStatus.COMPLETED)
        val readyWithoutAcceptance = preparing.copy(status = SessionStatus.READY, baselineScanId = run.id)
        assertTrue(sessions.updateSession(SID, SessionStatus.PREPARING, readyWithoutAcceptance))
        // Seed historical metadata directly; production rejects every new acceptance value.
        db.openHelper.writableDatabase.execSQL("UPDATE sessions SET partialBaselineAcceptedAt=4 WHERE id=?", arrayOf(SID))
        val ready = requireNotNull(sessions.getSession(SID))
        for (timestamp in listOf(null, 5L)) {
            expectFailure<IllegalArgumentException> {
                sessions.updateSession(SID, SessionStatus.READY,
                    ready.copy(status = SessionStatus.ACTIVE, partialBaselineAcceptedAtEpochMillis = timestamp))
            }
            assertEquals(ready, sessions.getSession(SID))
            assertEquals(4L, db.sessions().get(SID)?.partialBaselineAcceptedAt)
        }
    }

    @Test fun partialBaselinePromotionIsRejectedEvenWithAcceptance() = runBlocking<Unit> {
        val preparing = createSession()
        val run = saveBaseline()
        val ready = preparing.copy(status = SessionStatus.READY, baselineScanId = run.id)
        expectFailure<IllegalArgumentException> { sessions.updateSession(SID, SessionStatus.PREPARING, ready) }
        assertEquals(preparing, sessions.getSession(SID))
        expectFailure<IllegalArgumentException> {
            sessions.updateSession(SID, SessionStatus.PREPARING, ready.copy(partialBaselineAcceptedAtEpochMillis = 4L))
        }
        assertEquals(preparing, sessions.getSession(SID))
    }

    @Test fun firstAcceptanceIsRejectedOutsidePreparingToReady() = runBlocking<Unit> {
        val preparing = createSession()
        val run = saveBaseline(ScanStatus.COMPLETED)
        val ready = preparing.copy(status = SessionStatus.READY, baselineScanId = run.id)
        assertTrue(sessions.updateSession(SID, SessionStatus.PREPARING, ready))
        expectFailure<IllegalArgumentException> {
            sessions.updateSession(SID, SessionStatus.READY,
                ready.copy(status = SessionStatus.ACTIVE, partialBaselineAcceptedAtEpochMillis = 4L))
        }
        assertEquals(ready, sessions.getSession(SID))
    }

    @Test fun failedBaselineCannotBePromotedEvenWithAcceptance() = runBlocking<Unit> {
        val preparing = createSession()
        val run = saveBaseline(ScanStatus.FAILED)
        expectFailure<IllegalArgumentException> {
            sessions.updateSession(SID, SessionStatus.PREPARING,
                preparing.copy(status = SessionStatus.READY, baselineScanId = run.id, partialBaselineAcceptedAtEpochMillis = 4L))
        }
        assertEquals(preparing, sessions.getSession(SID))
    }

    @Test fun completeSessionPreservesTheStoredAcceptanceTimestamp() = runBlocking<Unit> {
        val preparing = createSession()
        val run = saveBaseline(ScanStatus.COMPLETED)
        val readyWithoutAcceptance = preparing.copy(status = SessionStatus.READY, baselineScanId = run.id)
        assertTrue(sessions.updateSession(SID, SessionStatus.PREPARING, readyWithoutAcceptance))
        // Seed historical metadata directly; production rejects every new acceptance value.
        db.openHelper.writableDatabase.execSQL("UPDATE sessions SET partialBaselineAcceptedAt=4 WHERE id=?", arrayOf(SID))
        val ready = requireNotNull(sessions.getSession(SID))
        val active = ready.copy(status = SessionStatus.ACTIVE)
        assertTrue(sessions.updateSession(SID, SessionStatus.READY, active))
        val awaiting = active.copy(status = SessionStatus.AWAITING_FINAL_SCAN, finalScanRequestedAtEpochMillis = 10L)
        assertTrue(sessions.updateSession(SID, SessionStatus.ACTIVE, awaiting))
        val final = ScanRun("final", SID, ScanType.FINAL, ScanStatus.COMPLETED, 10L, 11L, 12L,
            TARGETS.map { it.id }, TARGETS.map { TargetScanOutcome(it.id, TargetScanStatus.COMPLETE, 0, 0) }, 0, 0)
        inventory.saveScanResult(FileScanResult(final, emptyList()))
        val report = ReportSummary("report", SID, 13L, preparing.configuration, run.id, final.id,
            ReportCoverage.PARTIAL, 0, 0, 0, emptyMap(), listOf("Historical acceptance metadata is retained."))
        db.reportSummaries().insert(report.toEntity())
        val completed = sessions.completeSession(SID, final.id, report.id, 14L)
        assertEquals(SessionStatus.COMPLETED, completed.status)
        assertEquals(4L, completed.partialBaselineAcceptedAtEpochMillis)
        assertEquals(4L, db.sessions().get(SID)?.partialBaselineAcceptedAt)
        assertEquals(completed, sessions.getSession(SID))
    }

    private suspend fun createSession(): RepairSession {
        val session = RepairSession(SID, SessionStatus.PREPARING, 1L, 2L, null,
            MonitoringConfiguration(emptyList(), TARGETS, null, false))
        sessions.createSession(session)
        return session
    }

    private suspend fun saveBaseline(status: ScanStatus = ScanStatus.PARTIAL): ScanRun {
        val outcomes = TARGETS.mapIndexed { index, target ->
            val targetStatus = when {
                status == ScanStatus.COMPLETED -> TargetScanStatus.COMPLETE
                status == ScanStatus.FAILED -> TargetScanStatus.FAILED
                index == 0 -> TargetScanStatus.COMPLETE
                else -> TargetScanStatus.UNAVAILABLE
            }
            TargetScanOutcome(target.id, targetStatus, 0, 0,
                if (targetStatus == TargetScanStatus.COMPLETE) null else "Target unavailable")
        }
        val run = ScanRun("baseline", SID, ScanType.BASELINE, status, 2L, 2L, 3L,
            TARGETS.map { it.id }, outcomes, 0, 0, if (status == ScanStatus.COMPLETED) null else "Incomplete baseline")
        inventory.saveScanResult(FileScanResult(run, emptyList()))
        return run
    }

    private suspend inline fun <reified T : Throwable> expectFailure(block: suspend () -> Unit): T {
        try { block() } catch (failure: Throwable) {
            if (failure is T) return failure
            throw failure
        }
        throw AssertionError("Expected ${T::class.java.simpleName}")
    }

    companion object {
        private const val SID = "session"
        private val TARGETS = listOf(
            ScanTarget("target-a", ScanTargetType.SAF_FOLDER, "A", "content://test/tree/a"),
            ScanTarget("target-b", ScanTargetType.SAF_FOLDER, "B", "content://test/tree/b"))
    }
}
