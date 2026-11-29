package com.alpha.repairaudit.core.repository

import com.alpha.repairaudit.core.model.MonitoringCommandResult

interface SessionCompletion {
    /**
     * For a session in AWAITING_FINAL_SCAN: builds and stores the immutable report summary (reusing it if one
     * already exists), completes the session and restores the pre-session mode. Retry-safe. Expected refusals are
     * MonitoringCommandResult.Rejected; unexpected failures throw.
     * Failures after the session is committed as COMPLETED require MonitoringController.recover().
     */
    suspend fun completeSessionWithReport(sessionId: String): MonitoringCommandResult
}
