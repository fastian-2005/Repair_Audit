package com.alpha.repairaudit.data.local.repository

import androidx.room.withTransaction
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.CollectorCheckpointRepository
import com.alpha.repairaudit.data.local.AppDatabase
import com.alpha.repairaudit.data.local.mapper.EntityMappers.toEntity
import com.alpha.repairaudit.data.local.mapper.EntityMappers.toModel
import com.alpha.repairaudit.data.local.mapper.EntityMappers.toScopeKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class RoomCollectorCheckpointRepository(private val db: AppDatabase) : CollectorCheckpointRepository {
    override suspend fun get(collector: CollectorType, scope: RecordScope): CollectorCheckpoint? =
        db.collectorCheckpoints().get(collector.name, scope.toScopeKey())?.toModel()

    override fun observe(collector: CollectorType, scope: RecordScope): Flow<CollectorCheckpoint?> =
        db.collectorCheckpoints().observe(collector.name, scope.toScopeKey()).map { it?.toModel() }

    override suspend fun advance(checkpoint: CollectorCheckpoint): Boolean = db.withTransaction {
        val scope = checkpoint.scope
        if (scope is RecordScope.Session) require(db.sessions().get(scope.sessionId) != null) {
            "Unknown session scope ${scope.sessionId}"
        }
        val row = checkpoint.toEntity()
        val stored = db.collectorCheckpoints().get(row.collector, row.scopeKey)
        if (stored != null && stored.queriedUpTo > row.queriedUpTo) return@withTransaction false
        db.collectorCheckpoints().upsert(row)
        true
    }
}
