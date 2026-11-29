package com.alpha.repairaudit.core.repository

import com.alpha.repairaudit.core.model.*
import kotlinx.coroutines.flow.Flow

interface CollectorCheckpointRepository {
    suspend fun get(collector: CollectorType, scope: RecordScope): CollectorCheckpoint?
    fun observe(collector: CollectorType, scope: RecordScope): Flow<CollectorCheckpoint?>
    /** Stores the checkpoint only if queriedUpTo >= the stored value. Returns false if it was older (stale). Session scope requires an existing session. */
    suspend fun advance(checkpoint: CollectorCheckpoint): Boolean
}
