package com.alpha.repairaudit.core.repository

import com.alpha.repairaudit.core.model.*
import kotlinx.coroutines.flow.Flow

/** Stores ordinary-APK USB/experimental mode observations only; never file-transfer records. */
interface UsbObservationRepository {
    suspend fun saveObservations(observations: List<UsbConnectionObservation>)
    fun observeObservations(scope: RecordScope, range: TimeRange? = null): Flow<List<UsbConnectionObservation>>
    suspend fun getObservations(scope: RecordScope, range: TimeRange? = null): List<UsbConnectionObservation>
    suspend fun getObservation(id: String): UsbConnectionObservation?
    suspend fun deleteExpiredStandbyObservations(nowEpochMillis: Long): Int
}
