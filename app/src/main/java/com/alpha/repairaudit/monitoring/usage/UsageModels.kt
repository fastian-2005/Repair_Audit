package com.alpha.repairaudit.monitoring.usage

import com.alpha.repairaudit.core.model.SessionStatus

data class RawUsageEvent(
    val packageName: String,
    val className: String?,
    val timestampEpochMillis: Long,
    val platformType: Int
)

interface UsageEventSource {
    /** Events with begin <= time < end, any order. */
    fun queryEvents(fromInclusive: Long, toExclusive: Long): List<RawUsageEvent>
}

fun interface UsageAccessProbe {
    fun isGranted(): Boolean
}

sealed interface UsageCollectionResult {
    data class Collected(
        val newEvents: Int,
        val windowFromEpochMillis: Long,
        val windowToEpochMillis: Long
    ) : UsageCollectionResult

    /** Checkpoint set but nothing queried (first standby run, or empty/inverted window). */
    data class NoWindow(val reason: String) : UsageCollectionResult
    object PermissionMissing : UsageCollectionResult
    data class SessionNotCollecting(val status: SessionStatus?) : UsageCollectionResult
}

data class ForegroundInterval(
    val packageName: String,
    val startEpochMillis: Long,
    val endEpochMillis: Long?,
    val complete: Boolean
)
