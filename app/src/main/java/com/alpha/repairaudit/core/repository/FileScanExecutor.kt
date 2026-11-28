package com.alpha.repairaudit.core.repository

import com.alpha.repairaudit.core.model.FileScanRequest
import com.alpha.repairaudit.core.model.FileScanResult

/**
 * Contract owned by Member A; implementation owned by Member B. B uses the frozen target list,
 * enumerates selected accessible content, streams file bytes into SHA-256, atomically persists
 * the terminal result through FileInventoryRepository.saveScanResult, then returns it. Expected
 * access failures are represented as item/target statuses. Coroutine cancellation propagates.
 */
interface FileScanExecutor {
    suspend fun execute(request: FileScanRequest): FileScanResult
}
