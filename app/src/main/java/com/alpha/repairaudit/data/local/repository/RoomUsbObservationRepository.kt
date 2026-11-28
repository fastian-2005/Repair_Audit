package com.alpha.repairaudit.data.local.repository

import androidx.room.withTransaction
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.UsbObservationRepository
import com.alpha.repairaudit.data.local.AppDatabase
import com.alpha.repairaudit.data.local.mapper.EntityMappers.toEntity
import com.alpha.repairaudit.data.local.mapper.EntityMappers.toModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class RoomUsbObservationRepository(private val db: AppDatabase) : UsbObservationRepository {
    override suspend fun saveObservations(observations: List<UsbConnectionObservation>) = db.withTransaction {
        observations.forEach { observation ->
            observation.sessionId?.let { require(db.sessions().get(it) != null) }
            val existing = db.usbObservations().get(observation.id)
            if (existing != null) require(existing.toModel() == observation) { "USB observation is immutable" }
            else db.usbObservations().insert(observation.toEntity())
        }
    }
    private fun TimeRange?.from() = this?.fromInclusiveEpochMillis
    private fun TimeRange?.to() = this?.toExclusiveEpochMillis
    private fun List<com.alpha.repairaudit.data.local.entity.UsbObservationEntity>.models() = map { it.toModel() }
    override fun observeObservations(scope: RecordScope, range: TimeRange?): Flow<List<UsbConnectionObservation>> = when (scope) {
        RecordScope.Standby -> db.usbObservations().observeStandby(OperatingMode.LIGHTWEIGHT_STANDBY.name, range.from(), range.to()).map { it.models() }
        is RecordScope.Session -> db.usbObservations().observeSession(OperatingMode.FULL_REPAIR_SESSION.name, scope.sessionId, range.from(), range.to()).map { it.models() }
    }
    override suspend fun getObservations(scope: RecordScope, range: TimeRange?): List<UsbConnectionObservation> = when (scope) {
        RecordScope.Standby -> db.usbObservations().standby(OperatingMode.LIGHTWEIGHT_STANDBY.name, range.from(), range.to()).models()
        is RecordScope.Session -> db.usbObservations().session(OperatingMode.FULL_REPAIR_SESSION.name, scope.sessionId, range.from(), range.to()).models()
    }
    override suspend fun getObservation(id: String) = db.usbObservations().get(id)?.toModel()
    override suspend fun deleteExpiredStandbyObservations(nowEpochMillis: Long): Int = db.withTransaction {
        val expired = db.usbObservations().expired(RetentionPolicy.standbyCutoffMillis(nowEpochMillis))
        if (expired.isEmpty()) return@withTransaction 0
        RoomReferenceCleanup.deleteEvidenceFor(db, expired.map { SourceRecordType.USB_OBSERVATION to it.id })
        db.usbObservations().deleteIdsBatched(expired.map { it.id })
    }
}
