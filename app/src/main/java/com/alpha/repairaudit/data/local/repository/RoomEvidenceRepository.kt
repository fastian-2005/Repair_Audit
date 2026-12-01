package com.alpha.repairaudit.data.local.repository

import androidx.room.withTransaction
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.EvidenceRepository
import com.alpha.repairaudit.data.local.AppDatabase
import com.alpha.repairaudit.data.local.entity.EvidenceReferenceEntity
import com.alpha.repairaudit.data.local.mapper.EntityMappers.referencesToEntities
import com.alpha.repairaudit.data.local.mapper.EntityMappers.toEntity
import com.alpha.repairaudit.data.local.mapper.EntityMappers.toModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class RoomEvidenceRepository(private val db: AppDatabase) : EvidenceRepository {
    override suspend fun saveEvidence(records: List<EvidenceRecord>) = db.withTransaction {
        records.forEach { record ->
            validateReference(record.sourceReference, record.sessionId)
            record.supportingReferences.forEach { validateReference(it, record.sessionId) }
            val prior = db.evidence().get(record.id)
            if (prior != null) require(prior.toModel() == record) { "Evidence ID cannot be reassigned or rewritten" }
            else {
                db.evidence().insert(record.toEntity())
                val refs = record.referencesToEntities()
                if (refs.isNotEmpty()) db.evidenceReferences().insertAll(refs)
            }
        }
    }

    override fun observeEvidence(scope: RecordScope, range: TimeRange?): Flow<List<EvidenceRecord>> {
        val source = when (scope) {
            RecordScope.Standby -> db.evidence().observeStandby(OperatingMode.LIGHTWEIGHT_STANDBY.name)
            is RecordScope.Session -> db.evidence().observeSession(OperatingMode.FULL_REPAIR_SESSION.name, scope.sessionId)
        }
        return source.map { rows -> rows.map { it.toModel() }.filter { record ->
            range == null || (record.eventAtEpochMillis ?: record.collectedAtEpochMillis) >= range.fromInclusiveEpochMillis &&
                (record.eventAtEpochMillis ?: record.collectedAtEpochMillis) < range.toExclusiveEpochMillis
        } }
    }
    override suspend fun getEvidence(scope: RecordScope, range: TimeRange?): List<EvidenceRecord> {
        val rows = when (scope) {
            RecordScope.Standby -> db.evidence().standby(OperatingMode.LIGHTWEIGHT_STANDBY.name, range?.fromInclusiveEpochMillis, range?.toExclusiveEpochMillis)
            is RecordScope.Session -> db.evidence().session(OperatingMode.FULL_REPAIR_SESSION.name, scope.sessionId,
                range?.fromInclusiveEpochMillis, range?.toExclusiveEpochMillis)
        }
        return rows.map { it.toModel() }
    }
    override suspend fun getEvidenceByReferences(scope: RecordScope, references: List<RecordReference>): List<EvidenceRecord> {
        val ids = references.flatMap { ref -> db.evidenceReferences().evidenceByReference(ref.type.name, ref.id) }.toSet()
        return ids.mapNotNull { db.evidence().get(it)?.toModel() }.filter { record -> when (scope) {
            RecordScope.Standby -> record.operatingMode == OperatingMode.LIGHTWEIGHT_STANDBY && record.sessionId == null
            is RecordScope.Session -> record.operatingMode == OperatingMode.FULL_REPAIR_SESSION && record.sessionId == scope.sessionId
        } }.sortedBy { it.eventAtEpochMillis ?: it.collectedAtEpochMillis }
    }
    override suspend fun getEvidenceById(id: String) = db.evidence().get(id)?.toModel()

    override suspend fun saveMonitoringHealth(health: MonitoringHealth) = db.withTransaction {
        require(health.operatingMode != OperatingMode.INACTIVE) { "INACTIVE health is runtime-only" }
        health.sessionId?.let { require(db.sessions().get(it) != null) }
        val existing = db.monitoringHealth().get(health.id)
        if (existing != null) require(existing.toModel() == health) else db.monitoringHealth().insert(health.toEntity())
    }
    override suspend fun saveMonitoringGap(gap: MonitoringGap) = db.withTransaction {
        gap.sessionId?.let { require(db.sessions().get(it) != null) }
        val existing = db.monitoringGaps().get(gap.id)
        if (existing != null) require(existing.toModel() == gap) else db.monitoringGaps().insert(gap.toEntity())
    }
    override fun observeMonitoringHealth(scope: RecordScope): Flow<List<MonitoringHealth>> = when (scope) {
        RecordScope.Standby -> db.monitoringHealth().observeStandby(OperatingMode.LIGHTWEIGHT_STANDBY.name).map { rows -> rows.map { it.toModel() } }
        is RecordScope.Session -> db.monitoringHealth().observeSession(OperatingMode.FULL_REPAIR_SESSION.name, scope.sessionId).map { rows -> rows.map { it.toModel() } }
    }
    override fun observeMonitoringGaps(scope: RecordScope): Flow<List<MonitoringGap>> = when (scope) {
        RecordScope.Standby -> db.monitoringGaps().observeStandby(OperatingMode.LIGHTWEIGHT_STANDBY.name).map { rows -> rows.map { it.toModel() } }
        is RecordScope.Session -> db.monitoringGaps().observeSession(OperatingMode.FULL_REPAIR_SESSION.name, scope.sessionId).map { rows -> rows.map { it.toModel() } }
    }
    override suspend fun getMonitoringHealth(scope: RecordScope): List<MonitoringHealth> = when (scope) {
        RecordScope.Standby -> db.monitoringHealth().standby(OperatingMode.LIGHTWEIGHT_STANDBY.name).map { it.toModel() }
        is RecordScope.Session -> db.monitoringHealth().session(OperatingMode.FULL_REPAIR_SESSION.name, scope.sessionId).map { it.toModel() }
    }
    override suspend fun getMonitoringGaps(scope: RecordScope): List<MonitoringGap> = when (scope) {
        RecordScope.Standby -> db.monitoringGaps().standby(OperatingMode.LIGHTWEIGHT_STANDBY.name).map { it.toModel() }
        is RecordScope.Session -> db.monitoringGaps().session(OperatingMode.FULL_REPAIR_SESSION.name, scope.sessionId).map { it.toModel() }
    }

    override suspend fun deleteExpiredStandbyEvidence(nowEpochMillis: Long): Int = db.withTransaction {
        val cutoff = RetentionPolicy.standbyCutoffMillis(nowEpochMillis)
        val expiredGaps = db.monitoringGaps().expired(cutoff).map { it.id }
        val expiredHealth = db.monitoringHealth().expired(cutoff).map { it.id }
        val expiredEvidence = db.evidence().expired(cutoff).map { it.id }
        val references = expiredGaps.map { SourceRecordType.MONITORING_GAP to it } +
            expiredHealth.map { SourceRecordType.MONITORING_HEALTH to it }
        val linkedEvidence = references.flatMap { (type, id) -> db.evidenceReferences().evidenceByReference(type.name, id) }
        val evidenceIds = (expiredEvidence + linkedEvidence).toSet()
        db.evidenceReferences().deleteForEvidenceBatched(evidenceIds.toList())
        val deletedEvidence = db.evidence().deleteIdsBatched(evidenceIds.toList())
        val deletedGaps = db.monitoringGaps().deleteIdsBatched(expiredGaps)
        val deletedHealth = db.monitoringHealth().deleteIdsBatched(expiredHealth)
        // Reference rows are cleanup work, not report evidence records; return the same public
        // count semantics as before (deleted evidence + source gap/health rows).
        deletedEvidence + deletedGaps + deletedHealth
    }

    private suspend fun validateReference(ref: RecordReference, expectedSessionId: String?) {
        val actualSessionId: String? = when (ref.type) {
            SourceRecordType.PACKAGE_CHANGE -> db.packages().event(ref.id)?.sessionId
            SourceRecordType.APP_ACTIVITY -> db.appActivity().get(ref.id)?.sessionIdOrNull()
            SourceRecordType.FILE_ITEM -> db.fileItems().get(ref.id)?.sessionId
            SourceRecordType.SCAN_RUN -> db.scanRuns().get(ref.id)?.sessionId
            SourceRecordType.FILE_CHANGE -> db.findings().get(ref.id)?.sessionId
            SourceRecordType.USB_OBSERVATION -> db.usbObservations().get(ref.id)?.sessionId
            SourceRecordType.MONITORING_GAP -> db.monitoringGaps().get(ref.id)?.sessionId
            SourceRecordType.MONITORING_HEALTH -> db.monitoringHealth().get(ref.id)?.sessionId
            SourceRecordType.PERMISSION_SNAPSHOT -> db.permissions().get(ref.id)?.sessionId
            SourceRecordType.DEVICE_OBSERVATION -> db.devices().get(ref.id)?.sessionId
            SourceRecordType.SESSION -> db.sessions().get(ref.id)?.id
            SourceRecordType.PRIVILEGED_MTP_TRANSFER -> null
        }
        val exists = when (ref.type) {
            SourceRecordType.PACKAGE_CHANGE -> db.packages().event(ref.id) != null
            SourceRecordType.APP_ACTIVITY -> db.appActivity().get(ref.id) != null
            SourceRecordType.FILE_ITEM -> db.fileItems().get(ref.id) != null
            SourceRecordType.SCAN_RUN -> db.scanRuns().get(ref.id) != null
            SourceRecordType.FILE_CHANGE -> db.findings().get(ref.id) != null
            SourceRecordType.USB_OBSERVATION -> db.usbObservations().get(ref.id) != null
            SourceRecordType.MONITORING_GAP -> db.monitoringGaps().get(ref.id) != null
            SourceRecordType.MONITORING_HEALTH -> db.monitoringHealth().get(ref.id) != null
            SourceRecordType.PERMISSION_SNAPSHOT -> db.permissions().get(ref.id) != null
            SourceRecordType.DEVICE_OBSERVATION -> db.devices().get(ref.id) != null
            SourceRecordType.SESSION -> db.sessions().get(ref.id) != null
            SourceRecordType.PRIVILEGED_MTP_TRANSFER -> false
        }
        require(exists) { "Evidence source ${ref.type}:${ref.id} does not exist" }
        require(actualSessionId == expectedSessionId) { "Evidence source ${ref.type}:${ref.id} has mismatched session ownership" }
    }

    // Entity fields are intentionally kept out of the public model layer.
    private fun com.alpha.repairaudit.data.local.entity.AppActivityEventEntity.sessionIdOrNull() = sessionId
}
