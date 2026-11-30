package com.alpha.repairaudit.database

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.data.local.AppDatabase
import com.alpha.repairaudit.data.local.entity.EvidenceChainEntity
import com.alpha.repairaudit.data.local.repository.RoomEvidenceRepository
import com.alpha.repairaudit.data.local.repository.RoomSessionRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class Step7RoomTest {
    private lateinit var db: AppDatabase

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java)
            .allowMainThreadQueries().build()
    }

    @After fun tearDown() { db.close() }

    @Test(expected = SQLiteConstraintException::class)
    fun chainForeignKeyRejectsUnknownSession() = runBlocking {
        db.integrityChain().insertAll(listOf(entry("orphan", 0, "evidence-1")))
    }

    @Test fun chainEnforcesUniqueEvidenceAndStandbyCleanupLeavesRows() = runBlocking {
        createSession()
        db.integrityChain().insertAll(listOf(entry(SESSION, 0, "evidence-1")))
        try {
            db.integrityChain().insertAll(listOf(entry(SESSION, 1, "evidence-1")))
            fail("Expected unique (sessionId, evidenceId) constraint")
        } catch (_: SQLiteConstraintException) {
            // Expected: an evidence record can occur only once in the session chain.
        }
        assertEquals(0, RoomEvidenceRepository(db).deleteExpiredStandbyEvidence(10L * 24 * 60 * 60 * 1000))
        assertEquals(1, db.integrityChain().bySession(SESSION).size)
    }

    private suspend fun createSession() {
        RoomSessionRepository(db).createSession(RepairSession(
            SESSION, SessionStatus.PREPARING, 1L, null, null,
            MonitoringConfiguration(emptyList(), listOf(ScanTarget(
                "target", ScanTargetType.SAF_FOLDER, "Docs", "content://test/tree")), null, false)))
    }

    private fun entry(sessionId: String, sequence: Int, evidenceId: String) =
        EvidenceChainEntity(sessionId, sequence, evidenceId, null, "a".repeat(64), 1)

    companion object { private const val SESSION = "session-step7-room" }
}
