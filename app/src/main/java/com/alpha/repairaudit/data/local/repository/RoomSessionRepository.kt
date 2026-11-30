package com.alpha.repairaudit.data.local.repository

import androidx.room.withTransaction
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.SessionRepository
import com.alpha.repairaudit.data.local.AppDatabase
import com.alpha.repairaudit.data.local.entity.CapabilityResultEntity
import com.alpha.repairaudit.data.local.mapper.EntityMappers
import com.alpha.repairaudit.data.local.mapper.EntityMappers.toEntity
import com.alpha.repairaudit.data.local.mapper.EntityMappers.toModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class RoomSessionRepository(private val db: AppDatabase) : SessionRepository {
    override suspend fun createSession(session: RepairSession) = db.withTransaction {
        require(session.status == SessionStatus.PREPARING) { "A new persisted repair session must start in PREPARING" }
        require(session.endedAtEpochMillis == null && session.deviceObservationId == null &&
            session.initialPermissionSnapshotId == null && session.baselineScanId == null &&
            session.finalScanId == null && session.reportId == null &&
            session.finalScanRequestedAtEpochMillis == null && session.failureReason == null) {
            "A new session cannot arrive with pre-existing lifecycle/evidence references"
        }
        require(db.sessions().countNonTerminal() == 0) { "A non-terminal repair session already exists" }
        db.sessions().insert(session.toEntity())
        db.sessionConfig().insertApps(session.configuration.watchedApps.map {
            com.alpha.repairaudit.data.local.entity.SessionWatchedAppEntity(session.id, it.packageName, it.appLabelSnapshot)
        })
        db.sessionConfig().insertTargets(session.configuration.scanTargets.map {
            com.alpha.repairaudit.data.local.entity.SessionScanTargetEntity(session.id, it.id, it.type.name, it.displayName, it.uri)
        })
    }
    override suspend fun getSession(sessionId: String) = db.sessions().get(sessionId)?.toModel()
    override fun observeSession(sessionId: String): Flow<RepairSession?> = db.sessions().observe(sessionId).map { it?.toModel() }
    override fun observeSessions(): Flow<List<RepairSession>> = db.sessions().observeAll().map { rows -> rows.map { it.toModel() } }
    override suspend fun getCurrentSession() = db.sessions().current()?.toModel()
    override fun observeCurrentSession(): Flow<RepairSession?> = db.sessions().observeCurrent().map { it?.toModel() }

    override suspend fun updateSession(sessionId: String, expectedStatus: SessionStatus, updated: RepairSession): Boolean = db.withTransaction {
        val current = db.sessions().get(sessionId)?.toModel() ?: return@withTransaction false
        if (current.status != expectedStatus) return@withTransaction false
        require(updated.id == sessionId && updated.createdAtEpochMillis == current.createdAtEpochMillis)
        require(updated.configuration == current.configuration) { "Frozen monitoring configuration cannot be overwritten" }
        require(current.startedAtEpochMillis == null || updated.startedAtEpochMillis == current.startedAtEpochMillis)
        require(current.baselineScanId == null || updated.baselineScanId == current.baselineScanId)
        if (current.partialBaselineAcceptedAtEpochMillis != null) {
            require(updated.partialBaselineAcceptedAtEpochMillis == current.partialBaselineAcceptedAtEpochMillis) {
                "Partial baseline acceptance is immutable"
            }
        } else if (updated.partialBaselineAcceptedAtEpochMillis != null) {
            require(false) { "New partial-baseline acceptance is prohibited; retry requires a complete baseline" }
        }
        require(current.deviceObservationId == null || updated.deviceObservationId == current.deviceObservationId)
        require(current.initialPermissionSnapshotId == null || updated.initialPermissionSnapshotId == current.initialPermissionSnapshotId)
        require(current.finalScanId == null || updated.finalScanId == current.finalScanId)
        require(current.reportId == null || updated.reportId == current.reportId)
        updated.deviceObservationId?.let { require(db.devices().get(it)?.sessionId == sessionId) }
        updated.initialPermissionSnapshotId?.let { require(db.permissions().get(it)?.sessionId == sessionId) }
        updated.baselineScanId?.let {
            val legacySafTargetIds = current.configuration.scanTargets
                .filter { target -> target.type == ScanTargetType.SAF_FOLDER }
                .mapTo(mutableSetOf()) { target -> target.id }
            val baseline = requireNotNull(db.scanRuns().get(it)) { "Baseline scan reference does not exist" }
                .toModel(legacySafTargetIds)
            require(baseline.sessionId == sessionId && baseline.type == ScanType.BASELINE)
            require(baseline.targetIds.toSet() == current.configuration.scanTargets.map { target -> target.id }.toSet()) {
                "Baseline scan must use the frozen session targets"
            }
            if (updated.status in setOf(SessionStatus.READY, SessionStatus.ACTIVE, SessionStatus.AWAITING_FINAL_SCAN, SessionStatus.COMPLETED))
                require(baseline.isCompleteSelectedScope) {
                    "A complete baseline is required before monitoring can activate"
                }
        }
        updated.finalScanId?.let {
            val legacySafTargetIds = current.configuration.scanTargets
                .filter { target -> target.type == ScanTargetType.SAF_FOLDER }
                .mapTo(mutableSetOf()) { target -> target.id }
            val final = requireNotNull(db.scanRuns().get(it)) { "Final scan reference does not exist" }
                .toModel(legacySafTargetIds)
            require(final.sessionId == sessionId && final.type == ScanType.FINAL)
            require(final.targetIds.toSet() == current.configuration.scanTargets.map { target -> target.id }.toSet()) {
                "Final scan must use the frozen session targets"
            }
        }
        updated.reportId?.let { require(db.reportSummaries().get(it)?.sessionId == sessionId) }
        require(updated.status in transitions.getValue(expectedStatus)) { "Invalid session transition $expectedStatus -> ${updated.status}" }
        db.sessions().compareAndSet(sessionId, expectedStatus.name, updated.status.name,
            updated.startedAtEpochMillis, updated.endedAtEpochMillis, updated.baselineScanId, updated.finalScanId,
            updated.reportId, updated.failureReason, updated.finalScanRequestedAtEpochMillis,
            updated.deviceObservationId, updated.initialPermissionSnapshotId, updated.partialBaselineAcceptedAtEpochMillis) == 1
    }

    override suspend fun completeSession(sessionId: String, finalScanId: String, reportId: String,
        endedAtEpochMillis: Long): RepairSession = db.withTransaction {
        val session = requireNotNull(db.sessions().get(sessionId)?.toModel()) { "Unknown repair session" }
        require(session.status == SessionStatus.AWAITING_FINAL_SCAN)
        val legacySafTargetIds = session.configuration.scanTargets
            .filter { target -> target.type == ScanTargetType.SAF_FOLDER }
            .mapTo(mutableSetOf()) { target -> target.id }
        val finalRun = requireNotNull(db.scanRuns().get(finalScanId)) { "Final scan does not exist" }
            .toModel(legacySafTargetIds)
        require(finalRun.sessionId == sessionId && finalRun.type == ScanType.FINAL)
        require(finalRun.targetIds.toSet() == session.configuration.scanTargets.map { it.id }.toSet())
        require(finalRun.status in setOf(ScanStatus.COMPLETED, ScanStatus.PARTIAL))
        val reportRow = requireNotNull(db.reportSummaries().get(reportId)) { "Report summary must exist before completion" }
        require(reportRow.sessionId == sessionId)
        val updated = session.copy(status = SessionStatus.COMPLETED, finalScanId = finalScanId,
            reportId = reportId, endedAtEpochMillis = endedAtEpochMillis)
        val changed = db.sessions().compareAndSet(sessionId, SessionStatus.AWAITING_FINAL_SCAN.name,
            SessionStatus.COMPLETED.name, updated.startedAtEpochMillis, endedAtEpochMillis,
            updated.baselineScanId, finalScanId, reportId, null, updated.finalScanRequestedAtEpochMillis,
            updated.deviceObservationId, updated.initialPermissionSnapshotId, session.partialBaselineAcceptedAtEpochMillis)
        check(changed == 1) { "Session changed concurrently" }
        updated
    }

    override suspend fun saveDeviceObservation(observation: DeviceObservation) = db.withTransaction {
        val session = requireNotNull(db.sessions().get(observation.sessionId))
        require(session.deviceObservationId == null || session.deviceObservationId == observation.id) { "Device observation reference is immutable" }
        val dao = db.devices(); val existing = dao.get(observation.id)
        if (existing != null) require(existing.toModel() == observation) else dao.insert(observation.toEntity())
        db.sessions().setDeviceObservation(observation.sessionId, observation.id)
        Unit
    }
    override suspend fun getDeviceObservation(id: String) = db.devices().get(id)?.toModel()

    override suspend fun savePermissionSnapshot(snapshot: PermissionSnapshot) = db.withTransaction {
        snapshot.sessionId?.let { sessionId ->
            val session = requireNotNull(db.sessions().get(sessionId))
            require(session.initialPermissionSnapshotId == null || session.initialPermissionSnapshotId == snapshot.id) {
                "Initial permission snapshot reference is immutable"
            }
        }
        val dao = db.permissions(); val existing = dao.get(snapshot.id)
        if (existing != null) require(existing.toModel() == snapshot) else {
            dao.insert(snapshot.toEntity())
            if (snapshot.results.isNotEmpty()) db.capabilityResults().insertAll(snapshot.results.map {
                CapabilityResultEntity(snapshot.id, it.capability.name, it.targetId ?: "<none>", it.targetId,
                    it.status.name, it.checkedAtEpochMillis, it.details)
            })
        }
        snapshot.sessionId?.let { db.sessions().setInitialPermissionSnapshot(it, snapshot.id) }
        Unit
    }
    override suspend fun getPermissionSnapshots(sessionId: String) = db.permissions().bySession(sessionId).map { it.toModel() }

    companion object {
        private val transitions = mapOf(
            SessionStatus.PREPARING to setOf(SessionStatus.READY, SessionStatus.FAILED),
            SessionStatus.READY to setOf(SessionStatus.ACTIVE, SessionStatus.INTERRUPTED, SessionStatus.FAILED),
            SessionStatus.ACTIVE to setOf(SessionStatus.INTERRUPTED, SessionStatus.AWAITING_FINAL_SCAN, SessionStatus.FAILED),
            SessionStatus.INTERRUPTED to setOf(SessionStatus.ACTIVE, SessionStatus.AWAITING_FINAL_SCAN, SessionStatus.FAILED),
            SessionStatus.AWAITING_FINAL_SCAN to setOf(SessionStatus.COMPLETED, SessionStatus.FAILED),
            SessionStatus.COMPLETED to emptySet(), SessionStatus.FAILED to emptySet()
        )
    }
}

class RoomAppActivityRepository(private val db: AppDatabase) : com.alpha.repairaudit.core.repository.AppActivityRepository {
    override suspend fun saveEvents(events: List<AppActivityEvent>) = db.withTransaction {
        events.forEach { event ->
            if (event.sessionId != null) require(db.sessions().get(event.sessionId) != null)
            val existing = db.appActivity().get(event.id)
            if (existing != null) require(existing.toModel() == event) { "Event ID cannot change ownership or contents" }
            else db.appActivity().insert(event.toEntity())
        }
    }
    private fun List<com.alpha.repairaudit.data.local.entity.AppActivityEventEntity>.models() = map { it.toModel() }
    private fun TimeRange?.from() = this?.fromInclusiveEpochMillis
    private fun TimeRange?.to() = this?.toExclusiveEpochMillis
    override fun observeEvents(scope: RecordScope, range: TimeRange?): Flow<List<AppActivityEvent>> = when (scope) {
        RecordScope.Standby -> db.appActivity().observeStandby(OperatingMode.LIGHTWEIGHT_STANDBY.name, range.from(), range.to()).map { it.models() }
        is RecordScope.Session -> db.appActivity().observeSession(OperatingMode.FULL_REPAIR_SESSION.name, scope.sessionId, range.from(), range.to()).map { it.models() }
    }
    override suspend fun getEvents(scope: RecordScope, range: TimeRange?): List<AppActivityEvent> = when (scope) {
        RecordScope.Standby -> db.appActivity().standby(OperatingMode.LIGHTWEIGHT_STANDBY.name, range.from(), range.to()).models()
        is RecordScope.Session -> db.appActivity().session(OperatingMode.FULL_REPAIR_SESSION.name, scope.sessionId, range.from(), range.to()).models()
    }
    override suspend fun getEvent(id: String) = db.appActivity().get(id)?.toModel()
    override fun observeWatchedApps(): Flow<List<WatchedApp>> = db.watchedApps().observeAll().map { rows -> rows.map { WatchedApp(it.packageName, it.appLabelSnapshot) } }
    override suspend fun getWatchedApps() = db.watchedApps().getAll().map { WatchedApp(it.packageName, it.appLabelSnapshot) }
    override suspend fun replaceWatchedApps(apps: List<WatchedApp>) = db.withTransaction {
        require(apps.map { it.packageName }.distinct().size == apps.size)
        db.watchedApps().clear()
        if (apps.isNotEmpty()) db.watchedApps().insertAll(apps.map { com.alpha.repairaudit.data.local.entity.WatchedAppEntity(it.packageName, it.appLabelSnapshot) })
    }
    override suspend fun deleteExpiredStandbyEvents(nowEpochMillis: Long): Int = db.withTransaction {
        val expired = db.appActivity().expiredStandby(RetentionPolicy.standbyCutoffMillis(nowEpochMillis))
        if (expired.isEmpty()) return@withTransaction 0
        RoomReferenceCleanup.deleteEvidenceFor(db, expired.map { SourceRecordType.APP_ACTIVITY to it.id })
        db.appActivity().deleteIdsBatched(expired.map { it.id })
    }
}
