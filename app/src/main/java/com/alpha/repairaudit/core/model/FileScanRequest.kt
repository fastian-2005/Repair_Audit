package com.alpha.repairaudit.core.model

/** scanRunId is also the idempotency key for retries of this one scan request. */
data class FileScanRequest(
    val scanRunId: String,
    val sessionId: String,
    val type: ScanType,
    val targets: List<ScanTarget>,
    val requestedAtEpochMillis: Long
) {
    init {
        require(scanRunId.isNotBlank() && sessionId.isNotBlank())
        require(targets.isNotEmpty())
        require(targets.map { it.id }.distinct().size == targets.size)
        require(requestedAtEpochMillis >= 0)
    }
}

/** Terminal scan response. Items are persisted atomically with the terminal run. */
data class FileScanResult(val run: ScanRun, val items: List<FileScanItem>) {
    init {
        require(run.status in setOf(ScanStatus.COMPLETED, ScanStatus.PARTIAL, ScanStatus.FAILED, ScanStatus.CANCELLED))
        require(items.map { it.id }.distinct().size == items.size)
        require(items.all { it.scanRunId == run.id && it.sessionId == run.sessionId && it.targetId in run.targetIds })
        require(run.itemCount == items.size)
        require(run.hashedCount == items.count { it.hashStatus == FileHashStatus.SUCCESS })
        require(run.targetOutcomes.all { outcome ->
            val targetItems = items.filter { it.targetId == outcome.targetId }
            outcome.enumeratedCount == targetItems.size &&
                outcome.hashedCount == targetItems.count { it.hashStatus == FileHashStatus.SUCCESS }
        })
        require(items.all { item -> run.targetOutcomes.any { it.targetId == item.targetId } })
    }
}
