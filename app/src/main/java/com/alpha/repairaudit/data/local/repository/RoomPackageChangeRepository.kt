package com.alpha.repairaudit.data.local.repository

import androidx.room.withTransaction
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.PackageChangeRepository
import com.alpha.repairaudit.data.local.AppDatabase
import com.alpha.repairaudit.data.local.entity.*
import com.alpha.repairaudit.data.local.mapper.PackageMappers
import kotlinx.coroutines.flow.map

class RoomPackageChangeRepository(private val db: AppDatabase) : PackageChangeRepository {
    override suspend fun events(sessionId: String) = db.packages().events(sessionId).map { PackageMappers.event(it.payload) }
    override fun observeEvents(sessionId: String) = db.packages().observeEvents(sessionId).map { rows -> rows.map { PackageMappers.event(it.payload) } }
    override suspend fun snapshot(sessionId: String, phase: PackageSnapshotPhase) =
        db.packages().snapshot(sessionId, phase.name)?.let {
            PackageInventorySnapshot(it.id, it.sessionId, phase, it.capturedAt, PackageMappers.inventory(it.payload))
        }
    override suspend fun saveSnapshot(snapshot: PackageInventorySnapshot) = db.withTransaction {
        val prior = snapshot(snapshot.sessionId, snapshot.phase)
        if (prior != null) require(prior == snapshot) else db.packages().insert(PackageInventorySnapshotEntity(
            snapshot.id, snapshot.sessionId, snapshot.phase.name, snapshot.capturedAtEpochMillis, PackageMappers.encode(snapshot)))
    }
    override suspend fun saveEvent(event: PackageChangeEvent) = db.withTransaction {
        val prior = db.packages().event(event.id)
        if (prior != null) require(PackageMappers.event(prior.payload) == event) else {
            db.packages().insert(PackageChangeEventEntity(event.id, event.sessionId, event.collectedAtEpochMillis, PackageMappers.encode(event)))
        }
        RoomEvidenceRepository(db).saveEvidence(listOf(EvidenceRecord(
            id = "package-evidence:${event.id}", sessionId = event.sessionId,
            eventAtEpochMillis = event.eventAtEpochMillis, collectedAtEpochMillis = event.collectedAtEpochMillis,
            source = EvidenceSource.PACKAGE_MONITOR, type = EvidenceType.PACKAGE_CHANGE,
            operatingMode = OperatingMode.FULL_REPAIR_SESSION, belongsToRepairSession = true,
            classification = event.classification, sourceReference = RecordReference(SourceRecordType.PACKAGE_CHANGE, event.id),
            details = mapOf("packageName" to event.packageName, "eventType" to event.type.name,
                "eventTimeStatus" to if (event.eventAtEpochMillis == null) "UNKNOWN" else "RECEIVED_AT")
        )))
    }
}
