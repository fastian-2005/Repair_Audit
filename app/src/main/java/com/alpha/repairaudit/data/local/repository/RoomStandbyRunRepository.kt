package com.alpha.repairaudit.data.local.repository

import androidx.room.withTransaction
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.StandbyRunRepository
import com.alpha.repairaudit.data.local.AppDatabase
import com.alpha.repairaudit.data.local.mapper.EntityMappers.toEntity
import com.alpha.repairaudit.data.local.mapper.EntityMappers.toModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class RoomStandbyRunRepository(private val db: AppDatabase) : StandbyRunRepository {
    override suspend fun saveRun(run: StandbyRun) = db.withTransaction {
        val existing = db.standbyRuns().get(run.id)?.toModel()
        if (existing != null) require(existing == run) { "Standby run ID cannot change contents" }
        else db.standbyRuns().insert(run.toEntity())
    }

    override fun observeRuns(limit: Int): Flow<List<StandbyRun>> =
        db.standbyRuns().observeNewest(limit).map { rows -> rows.map { it.toModel() } }

    override suspend fun getRuns(limit: Int): List<StandbyRun> =
        db.standbyRuns().newest(limit).map { it.toModel() }

    override suspend fun getLatestCompletedRun(): StandbyRun? = db.standbyRuns().latestCompleted()?.toModel()

    override suspend fun deleteExpiredRuns(nowEpochMillis: Long): Int = db.withTransaction {
        val expiredIds = db.standbyRuns().expired(RetentionPolicy.standbyCutoffMillis(nowEpochMillis)).map { it.id }
        expiredIds.deleteInSqliteBatches { ids -> db.standbyRuns().deleteIds(ids) }
    }
}
