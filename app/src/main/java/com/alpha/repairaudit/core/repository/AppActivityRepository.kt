package com.alpha.repairaudit.core.repository

import com.alpha.repairaudit.core.model.*
import kotlinx.coroutines.flow.Flow

interface AppActivityRepository {
    /** Idempotent by stable event ID; existing records must never be reassigned to another scope. */
    suspend fun saveEvents(events: List<AppActivityEvent>)
    fun observeEvents(scope: RecordScope, range: TimeRange? = null): Flow<List<AppActivityEvent>>
    suspend fun getEvents(scope: RecordScope, range: TimeRange? = null): List<AppActivityEvent>
    suspend fun getEvent(id: String): AppActivityEvent?
    fun observeWatchedApps(): Flow<List<WatchedApp>>
    suspend fun getWatchedApps(): List<WatchedApp>
    suspend fun replaceWatchedApps(apps: List<WatchedApp>)

    /** Deletes standby rows strictly older than the three-day cutoff; full-session rows are immutable to this cleanup. */
    suspend fun deleteExpiredStandbyEvents(nowEpochMillis: Long): Int
}
