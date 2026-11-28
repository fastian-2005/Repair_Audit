package com.alpha.repaireaudit.data.local.repository

import kotlinx.coroutines.runBlocking

fun main() = runBlocking {
    val ids = (0 until 1_207).map { "id-$it" } + listOf("id-7", "id-1200", "id-7")
    val batches = mutableListOf<List<String>>()
    val affected = ids.deleteInSqliteBatches { batch ->
        batches += batch
        batch.size
    }
    val distinctIds = ids.distinct()
    check(batches.size == 3) { "Expected 3 bounded batches, got ${batches.size}" }
    check(batches.all { it.size in 1..SQLITE_ID_BATCH_SIZE })
    check(batches.flatten() == distinctIds) { "Batching must preserve first-seen order and collapse duplicates" }
    check(affected == distinctIds.size) { "Delete counts must combine across batches" }

    val available = distinctIds.filterIndexed { index, _ -> index % 3 != 1 }.toSet()
    val queryBatches = mutableListOf<List<String>>()
    val matching = ids.matchingIdsInSqliteBatches { batch ->
        queryBatches += batch
        batch.filter { it in available }
    }
    check(queryBatches.size == 3) { "Expected three SELECT batches, got ${queryBatches.size}" }
    check(queryBatches.all { it.size in 1..SQLITE_ID_BATCH_SIZE })
    check(matching == distinctIds.filter { it in available }) {
        "Matching IDs must be combined and returned in first-seen request order"
    }
    check(matching.distinct().size == matching.size) { "Matching IDs must not duplicate across batches" }
    println("PASS: 1,207+ ID SELECT/DELETE batching uses 500-ID chunks, restores first-seen order, removes duplicate bind IDs and sums delete counts")
}
