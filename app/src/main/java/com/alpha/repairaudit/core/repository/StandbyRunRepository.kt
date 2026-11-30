package com.alpha.repairaudit.core.repository

import com.alpha.repairaudit.core.model.*
import kotlinx.coroutines.flow.Flow

interface StandbyRunRepository {
    /** Idempotent by id. Same id with different content throws IllegalArgumentException. */
    suspend fun saveRun(run: StandbyRun)
    /** Newest first by startedAtEpochMillis. */
    fun observeRuns(limit: Int): Flow<List<StandbyRun>>
    suspend fun getRuns(limit: Int): List<StandbyRun>
    suspend fun getLatestCompletedRun(): StandbyRun?
    /** Deletes runs with startedAt strictly older than RetentionPolicy.standbyCutoffMillis(now). Returns rows deleted. */
    suspend fun deleteExpiredRuns(nowEpochMillis: Long): Int
}
