package com.alpha.repairaudit.core.model

data class ScanTarget(
    val id: String,
    val type: ScanTargetType,
    val displayName: String,
    /** SAF tree URI for SAF_FOLDER; omitted for a MediaStore collection target. */
    val uri: String? = null
) {
    init {
        require(id.isNotBlank() && displayName.isNotBlank())
        if (type == ScanTargetType.SAF_FOLDER) require(!uri.isNullOrBlank())
    }
}

data class TargetScanOutcome(
    val targetId: String,
    val status: TargetScanStatus,
    val enumeratedCount: Int,
    val hashedCount: Int,
    val details: String? = null,
    val accessCoverage: TargetAccessCoverage = TargetAccessCoverage.COMPLETE
) {
    init {
        require(targetId.isNotBlank() && enumeratedCount >= 0 && hashedCount in 0..enumeratedCount)
        // COMPLETE means the provider enumeration finished. Per-item hash failures are
        // recorded on FileScanItem and do not make enumeration incomplete.
        if (status != TargetScanStatus.COMPLETE) require(!details.isNullOrBlank())
    }
}

data class ScanRun(
    val id: String,
    val sessionId: String,
    val type: ScanType,
    val status: ScanStatus,
    val requestedAtEpochMillis: Long,
    val startedAtEpochMillis: Long?,
    val endedAtEpochMillis: Long?,
    val targetIds: List<String>,
    val targetOutcomes: List<TargetScanOutcome> = emptyList(),
    val itemCount: Int = 0,
    val hashedCount: Int = 0,
    val details: String? = null
) {
    val isCompleteSelectedScope: Boolean
        get() = status == ScanStatus.COMPLETED &&
            targetOutcomes.all {
                it.status == TargetScanStatus.COMPLETE &&
                    it.accessCoverage == TargetAccessCoverage.COMPLETE
            }

    init {
        require(id.isNotBlank() && sessionId.isNotBlank())
        require(targetIds.isNotEmpty()) { "A scan run needs at least one selected target" }
        require(targetIds.all { it.isNotBlank() } && targetIds.distinct().size == targetIds.size)
        require(requestedAtEpochMillis >= 0)
        require(itemCount >= 0 && hashedCount in 0..itemCount)
        require(startedAtEpochMillis == null || startedAtEpochMillis >= requestedAtEpochMillis)
        require(endedAtEpochMillis == null || endedAtEpochMillis >= (startedAtEpochMillis ?: requestedAtEpochMillis))
        require(targetOutcomes.map { it.targetId }.distinct().size == targetOutcomes.size)
        require(targetOutcomes.all { it.targetId in targetIds })
        require(itemCount == targetOutcomes.sumOf { it.enumeratedCount })
        require(hashedCount == targetOutcomes.sumOf { it.hashedCount })
        val terminal = status in setOf(ScanStatus.COMPLETED, ScanStatus.PARTIAL, ScanStatus.FAILED, ScanStatus.CANCELLED)
        require(terminal == (endedAtEpochMillis != null))
        if (status in setOf(ScanStatus.RUNNING, ScanStatus.COMPLETED, ScanStatus.PARTIAL)) require(startedAtEpochMillis != null)
        if (status == ScanStatus.PENDING) require(startedAtEpochMillis == null && targetOutcomes.isEmpty())
        if (terminal) {
            require(targetOutcomes.map { it.targetId }.toSet() == targetIds.toSet()) {
                "Every target needs an explicit terminal outcome, including unvisited targets"
            }
        }
        if (status == ScanStatus.COMPLETED) {
            require(targetOutcomes.all { it.status == TargetScanStatus.COMPLETE })
        }
        if (status in setOf(ScanStatus.PARTIAL, ScanStatus.FAILED, ScanStatus.CANCELLED)) require(!details.isNullOrBlank())
    }
}
