package com.alpha.repairaudit.core.model

/** Cursor of a collector. Standby and each session have independent cursors. */
data class CollectorCheckpoint(
    val collector: CollectorType,
    val scope: RecordScope,
    /** Exclusive end of the last fully processed query window. */
    val queriedUpToEpochMillis: Long,
    val updatedAtEpochMillis: Long
) {
    init {
        require(queriedUpToEpochMillis >= 0 && updatedAtEpochMillis >= 0)
    }
}

enum class StandbyRunOutcome { COMPLETED, PERMISSION_MISSING, FAILED, SKIPPED }

/** One Lightweight Standby worker execution. Null measurement = not measured. */
data class StandbyRun(
    val id: String,
    val scheduledAtEpochMillis: Long?,
    val startedAtEpochMillis: Long,
    val endedAtEpochMillis: Long,
    val outcome: StandbyRunOutcome,
    val windowFromEpochMillis: Long?,
    val windowToEpochMillis: Long?,
    val eventsCollected: Int,
    val delayMillis: Long?,
    val peakMemoryBytes: Long?,
    val cpuTimeMillis: Long?,
    val details: String? = null
) {
    init {
        require(id.isNotBlank())
        require(startedAtEpochMillis >= 0 && endedAtEpochMillis >= startedAtEpochMillis)
        require(eventsCollected >= 0)
        require(delayMillis == null || delayMillis >= 0)
        require(peakMemoryBytes == null || peakMemoryBytes >= 0)
        require(cpuTimeMillis == null || cpuTimeMillis >= 0)
        if (windowFromEpochMillis != null && windowToEpochMillis != null)
            require(windowFromEpochMillis <= windowToEpochMillis)
        if (outcome == StandbyRunOutcome.COMPLETED)
            require(windowFromEpochMillis != null && windowToEpochMillis != null) { "COMPLETED needs its query window" }
        else require(!details.isNullOrBlank()) { "$outcome requires details" }
    }
}

object StandbyDefaults {
    const val MIN_INTERVAL_MINUTES: Long = 15
    const val DEFAULT_INTERVAL_MINUTES: Long = 30
}
