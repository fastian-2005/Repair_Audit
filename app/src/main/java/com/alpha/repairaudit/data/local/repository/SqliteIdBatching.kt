package com.alpha.repairaudit.data.local.repository

/**
 * Keep expanded ID lists below SQLite's common 999-variable limit. A batch of 500 also leaves
 * room for fixed bind parameters in queries that combine IDs with a session/run identifier.
 */
internal const val SQLITE_ID_BATCH_SIZE: Int = 500

/** Execute a bulk `IN (:ids)` operation in bounded chunks; duplicate IDs have SQL set semantics. */
internal suspend fun List<String>.deleteInSqliteBatches(
    deleteBatch: suspend (List<String>) -> Int
): Int {
    var affectedRows = 0
    distinct().chunked(SQLITE_ID_BATCH_SIZE).forEach { batch ->
        affectedRows += deleteBatch(batch)
    }
    return affectedRows
}

/**
 * Execute an ID-membership lookup in bounded chunks and restore first-seen request order.
 * Each matching database row is returned once, matching SQL `IN` membership semantics for
 * primary-key IDs even when the caller supplies duplicates or IDs span several chunks.
 */
internal suspend fun List<String>.matchingIdsInSqliteBatches(
    matchingBatch: suspend (List<String>) -> Collection<String>
): List<String> {
    if (isEmpty()) return emptyList()
    val distinctIds = distinct()
    val matchedIds = HashSet<String>()
    distinctIds.chunked(SQLITE_ID_BATCH_SIZE).forEach { batch ->
        matchedIds.addAll(matchingBatch(batch))
    }
    return distinctIds.filter { it in matchedIds }
}
