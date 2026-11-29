package com.alpha.repairaudit.monitoring.usage

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context

class AndroidUsageEventSource(context: Context) : UsageEventSource {
    private val manager = context.applicationContext.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager

    override fun queryEvents(fromInclusive: Long, toExclusive: Long): List<RawUsageEvent> {
        val usageEvents = manager?.queryEvents(fromInclusive, toExclusive) ?: return emptyList()
        val event = UsageEvents.Event()
        return buildList {
            while (usageEvents.getNextEvent(event)) {
                add(RawUsageEvent(event.packageName, event.className, event.timeStamp, event.eventType))
            }
        }
    }
}
