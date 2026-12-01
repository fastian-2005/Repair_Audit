package com.alpha.repairaudit.data.local.entity

import androidx.room.*

@Entity(tableName = "package_change_events",
    foreignKeys = [ForeignKey(entity = SessionEntity::class, parentColumns = ["id"], childColumns = ["sessionId"], onDelete = ForeignKey.RESTRICT)],
    indices = [Index("sessionId")])
data class PackageChangeEventEntity(@PrimaryKey val id: String, val sessionId: String, val collectedAt: Long, val payload: String)

@Entity(tableName = "package_inventory_snapshots",
    foreignKeys = [ForeignKey(entity = SessionEntity::class, parentColumns = ["id"], childColumns = ["sessionId"], onDelete = ForeignKey.RESTRICT)],
    indices = [Index(value = ["sessionId", "phase"], unique = true)])
data class PackageInventorySnapshotEntity(@PrimaryKey val id: String, val sessionId: String, val phase: String, val capturedAt: Long, val payload: String)
