package com.alpha.repairaudit.core.model

/** Half-open UTC epoch-millisecond range: [fromInclusive, toExclusive). */
data class TimeRange(
    val fromInclusiveEpochMillis: Long,
    val toExclusiveEpochMillis: Long
) {
    init {
        require(fromInclusiveEpochMillis >= 0)
        require(toExclusiveEpochMillis > fromInclusiveEpochMillis)
    }
}

object RetentionPolicy {
    const val STANDBY_RETENTION_DAYS: Long = 3
    const val STANDBY_RETENTION_MILLIS: Long = STANDBY_RETENTION_DAYS * 24L * 60L * 60L * 1000L
    fun standbyCutoffMillis(nowEpochMillis: Long): Long = nowEpochMillis - STANDBY_RETENTION_MILLIS
}
