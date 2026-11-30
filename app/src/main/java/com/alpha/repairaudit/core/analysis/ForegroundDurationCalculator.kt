package com.alpha.repairaudit.core.analysis

import com.alpha.repairaudit.core.model.AppActivityEvent
import com.alpha.repairaudit.core.model.AppActivityType
import com.alpha.repairaudit.monitoring.usage.ForegroundInterval

/**
 * Approximate foreground intervals derived from observed lifecycle events.
 * Missing or delayed events can leave intervals incomplete.
 */
fun intervals(events: List<AppActivityEvent>): List<ForegroundInterval> {
    val open = mutableMapOf<String, Long>()
    val result = mutableListOf<ForegroundInterval>()
    for (event in events.sortedWith(compareBy<AppActivityEvent> { it.eventAtEpochMillis }.thenBy { it.id })) {
        when (event.eventType) {
            AppActivityType.RESUMED -> {
                open.put(event.packageName, event.eventAtEpochMillis)?.let { previous ->
                    result += ForegroundInterval(event.packageName, previous, null, false)
                }
            }
            AppActivityType.PAUSED, AppActivityType.STOPPED -> {
                open.remove(event.packageName)?.let { start ->
                    result += ForegroundInterval(event.packageName, start, event.eventAtEpochMillis, true)
                }
            }
            else -> Unit
        }
    }
    open.forEach { (packageName, start) -> result += ForegroundInterval(packageName, start, null, false) }
    return result.sortedBy { it.startEpochMillis }
}

/** Approximate total duration in milliseconds from complete intervals only. */
fun totalForegroundMillis(intervals: List<ForegroundInterval>): Long =
    intervals.filter { it.complete }.sumOf {
        requireNotNull(it.endEpochMillis) { "A complete foreground interval requires an end timestamp" } -
            it.startEpochMillis
    }
