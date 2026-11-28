package com.alpha.repairaudit.core.repository

import com.alpha.repairaudit.core.model.*
import kotlinx.coroutines.flow.Flow

/**
 * Session ownership, lifecycle state and initial/standby permission snapshots.
 * Implementations enforce one nonterminal session, atomic status compare-and-set,
 * valid transitions, reference ownership and scan/report consistency.
 */
interface SessionRepository {
    /** Atomically rejects creation if another nonterminal session exists. */
    suspend fun createSession(session: RepairSession)
    suspend fun getSession(sessionId: String): RepairSession?
    fun observeSession(sessionId: String): Flow<RepairSession?>
    fun observeSessions(): Flow<List<RepairSession>>
    suspend fun getCurrentSession(): RepairSession?
    fun observeCurrentSession(): Flow<RepairSession?>

    /** False means the stored status no longer matches expectedStatus (stale state). */
    suspend fun updateSession(sessionId: String, expectedStatus: SessionStatus, updated: RepairSession): Boolean

    /** Verifies AWAITING_FINAL_SCAN, final scan ownership/type and report ownership before completion. */
    suspend fun completeSession(
        sessionId: String,
        finalScanId: String,
        reportId: String,
        endedAtEpochMillis: Long
    ): RepairSession

    suspend fun saveDeviceObservation(observation: DeviceObservation)
    suspend fun getDeviceObservation(id: String): DeviceObservation?
    suspend fun savePermissionSnapshot(snapshot: PermissionSnapshot)
    suspend fun getPermissionSnapshots(sessionId: String): List<PermissionSnapshot>
}
