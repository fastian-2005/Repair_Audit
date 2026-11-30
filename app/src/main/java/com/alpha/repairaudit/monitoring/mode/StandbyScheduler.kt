package com.alpha.repairaudit.monitoring.mode

interface StandbyScheduler {
    /** Idempotent: schedules or updates the single periodic standby job. */
    fun schedule(intervalMinutes: Long)
    /** Idempotent: cancels the standby job if present. */
    fun cancel()
}
