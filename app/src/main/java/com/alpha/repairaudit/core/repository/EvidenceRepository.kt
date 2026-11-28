package com.alpha.repairaudit.core.repository

import com.alpha.repairaudit.core.model.*
import kotlinx.coroutines.flow.Flow

/** Normalized evidence, collector health and monitoring gaps. Cryptographic sealing is implemented later. */
interface EvidenceRepository {
    /** Enforce source-reference existence, matching session scope and idempotency by ID. */
    suspend fun saveEvidence(records: List<EvidenceRecord>)
    fun observeEvidence(scope: RecordScope, range: TimeRange? = null): Flow<List<EvidenceRecord>>
    suspend fun getEvidence(scope: RecordScope, range: TimeRange? = null): List<EvidenceRecord>
    suspend fun getEvidenceByReferences(scope: RecordScope, references: List<RecordReference>): List<EvidenceRecord>
    suspend fun getEvidenceById(id: String): EvidenceRecord?

    /** INACTIVE health is runtime-only; do not persist it as a monitoring record. */
    suspend fun saveMonitoringHealth(health: MonitoringHealth)
    suspend fun saveMonitoringGap(gap: MonitoringGap)
    fun observeMonitoringHealth(scope: RecordScope): Flow<List<MonitoringHealth>>
    fun observeMonitoringGaps(scope: RecordScope): Flow<List<MonitoringGap>>
    suspend fun getMonitoringHealth(scope: RecordScope): List<MonitoringHealth>
    suspend fun getMonitoringGaps(scope: RecordScope): List<MonitoringGap>

    /** Deletes expired standby evidence/gaps/health only; linked-record cleanup must be transactional. */
    suspend fun deleteExpiredStandbyEvidence(nowEpochMillis: Long): Int
}
