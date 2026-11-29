package com.alpha.repairaudit.core.repository

import com.alpha.repairaudit.core.model.*
import kotlinx.coroutines.flow.Flow

interface StandbySettingsRepository {
    fun observeIntervalMinutes(): Flow<Long>
    /** StandbyDefaults.DEFAULT_INTERVAL_MINUTES when never set. */
    suspend fun getIntervalMinutes(): Long
    /** Throws IllegalArgumentException when below StandbyDefaults.MIN_INTERVAL_MINUTES. */
    suspend fun setIntervalMinutes(minutes: Long)
}
