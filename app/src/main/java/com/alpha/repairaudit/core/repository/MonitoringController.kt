package com.alpha.repairaudit.core.repository

import com.alpha.repairaudit.core.model.*
import kotlinx.coroutines.flow.Flow

/**
 * Sole owner of mode transitions and repair-session orchestration. Expected refusals are
 * MonitoringCommandResult.Rejected; unexpected persistence/infrastructure failures throw.
 */
interface MonitoringController {
    /** Enables the standby preference and schedules lightweight work. Rejected during Full mode. */
    suspend fun startLightweightStandby(): MonitoringCommandResult

    /** Disables standby preference/scheduling, but does not interrupt an active Full session. */
    suspend fun stopLightweightStandby(): MonitoringCommandResult

    /** Creates session, snapshots pre-session standby preference, enters Full mode and schedules baseline. */
    suspend fun startFullRepairSession(request: StartRepairSessionRequest): MonitoringCommandResult

    /** Stops ongoing collection, requests final scan, and stays in Full mode until terminal processing finishes. */
    suspend fun endFullRepairSession(sessionId: String): MonitoringCommandResult

    /**
     * Retries an incomplete baseline only after the UI has obtained explicit owner confirmation.
     * Passing false must be rejected without starting another scan. This operation is public so
     * UI/ViewModels depend on this abstraction rather than a concrete monitoring controller.
     */
    suspend fun continuePartialBaselineAfterOwnerConfirmation(
        sessionId: String,
        ownerConfirmed: Boolean
    ): MonitoringCommandResult

    /** Owner explicitly accepts the incomplete baseline of a PREPARING session; the report will be marked PARTIAL. False is rejected without changes. */
    suspend fun acceptPartialBaselineAfterOwnerConfirmation(sessionId: String, ownerConfirmed: Boolean): MonitoringCommandResult
    /** Owner resumes collection of an INTERRUPTED session. Missed intervals stay recorded as gaps; nothing is reconstructed. */
    suspend fun resumeInterruptedSession(sessionId: String, ownerConfirmed: Boolean): MonitoringCommandResult

    /** Reconciles persisted state after process restart/reboot; never fabricates missed observations. */
    suspend fun recover(trigger: RecoveryTrigger): RecoveryOutcome

    fun observeModeState(): Flow<OperatingModeState>
    fun observeMonitoringHealth(scope: RecordScope): Flow<List<MonitoringHealth>>
    fun observeMonitoringGaps(scope: RecordScope): Flow<List<MonitoringGap>>
}
