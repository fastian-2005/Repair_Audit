package com.alpha.repairaudit.monitoring.mode

interface SessionScheduler {
    /** Idempotent: schedules/updates the session collection job and the periodic scan job. */
    fun schedule(scanIntervalMinutes: Long?)

    /** Idempotent: cancels both session jobs. */
    fun cancel()
}
