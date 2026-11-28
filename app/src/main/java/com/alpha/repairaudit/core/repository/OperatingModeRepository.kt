package com.alpha.repairaudit.core.repository

import com.alpha.repairaudit.core.model.*
import kotlinx.coroutines.flow.Flow

/** Actual mode transitions are owned by MonitoringController; standbyEnabled is a separate preference. */
interface OperatingModeRepository {
    fun observeModeState(): Flow<OperatingModeState>
    suspend fun getModeState(): OperatingModeState
    fun observeStandbyEnabled(): Flow<Boolean>
    suspend fun isStandbyEnabled(): Boolean

    /** Preference write only. This does not directly change the actual operating mode. */
    suspend fun setStandbyEnabled(enabled: Boolean)

    /** Controller-only atomic compare-and-set for the actual mode state. */
    suspend fun updateOperatingMode(
        expectedMode: OperatingMode,
        expectedSessionId: String?,
        newMode: OperatingMode,
        newSessionId: String?,
        updatedAtEpochMillis: Long
    ): Boolean
}
