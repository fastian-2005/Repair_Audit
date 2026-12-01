package com.alpha.repairaudit.data.local.dao

import androidx.room.*
import com.alpha.repairaudit.data.local.entity.*
import kotlinx.coroutines.flow.Flow

@Dao
interface PackageDao {
    @Query("SELECT * FROM package_change_events WHERE sessionId = :sessionId ORDER BY collectedAt, rowid")
    suspend fun events(sessionId: String): List<PackageChangeEventEntity>
    @Query("SELECT * FROM package_change_events WHERE sessionId = :sessionId ORDER BY collectedAt, rowid")
    fun observeEvents(sessionId: String): Flow<List<PackageChangeEventEntity>>
    @Query("SELECT * FROM package_change_events WHERE id = :id") suspend fun event(id: String): PackageChangeEventEntity?
    @Insert suspend fun insert(event: PackageChangeEventEntity)
    @Query("SELECT * FROM package_inventory_snapshots WHERE sessionId = :sessionId AND phase = :phase")
    suspend fun snapshot(sessionId: String, phase: String): PackageInventorySnapshotEntity?
    @Insert suspend fun insert(snapshot: PackageInventorySnapshotEntity)
}
