package com.alpha.repairaudit.monitoring.scheduling

import com.alpha.repairaudit.core.model.CollectorType
import com.alpha.repairaudit.core.model.GapReason
import com.alpha.repairaudit.core.model.MonitoringCommandResult
import com.alpha.repairaudit.core.model.MonitoringGap
import com.alpha.repairaudit.core.model.MonitoringHealth
import com.alpha.repairaudit.core.model.MonitoringStatus
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.OperatingModeState
import com.alpha.repairaudit.core.model.RecordScope
import com.alpha.repairaudit.core.model.RecoveryOutcome
import com.alpha.repairaudit.core.model.RecoveryTrigger
import com.alpha.repairaudit.core.model.RepairSession
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.model.StartRepairSessionRequest
import com.alpha.repairaudit.core.repository.EvidenceRepository
import com.alpha.repairaudit.core.repository.MonitoringController
import com.alpha.repairaudit.core.repository.OperatingModeRepository
import com.alpha.repairaudit.core.repository.SessionRepository
import com.alpha.repairaudit.data.local.repository.DefaultMonitoringController
import com.alpha.repairaudit.security.pin.PinRetryState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Decorates Member A's [DefaultMonitoringController] to:
 * 1. Keep WorkManager schedules ([StandbyMonitoringWorker] and [PeriodicFileScanWorker]) strictly
 *    synchronized with operating mode, session status, and configured scan interval.
 * 2. Enforce idempotent boot and process-restart recovery without creating duplicate gaps.
 */
class WorkScheduledMonitoringController(
    private val delegate: DefaultMonitoringController,
    private val modes: OperatingModeRepository,
    private val sessions: SessionRepository,
    private val evidence: EvidenceRepository,
    private val workScheduler: MonitoringWorkScheduler,
    private val checkpointStore: RecoveryCheckpointStore,
    private val bootCountProvider: () -> Int = { PinRetryState.NO_BOOT_COUNT },
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val onBaselineReady: suspend (String) -> Unit = { }
) : MonitoringController {

    private val recoverMutex = Mutex()
    @Volatile
    private var standbyBootRecoveredInProcess = false

    override suspend fun startLightweightStandby(): MonitoringCommandResult {
        val result = delegate.startLightweightStandby()
        if (result is MonitoringCommandResult.Success) {
            workScheduler.syncWithState(result.modeState, null)
        }
        return result
    }

    override suspend fun stopLightweightStandby(): MonitoringCommandResult {
        val result = delegate.stopLightweightStandby()
        if (result is MonitoringCommandResult.Success) {
            workScheduler.syncWithState(result.modeState, sessions.getCurrentSession())
        }
        return result
    }

    override suspend fun startFullRepairSession(
        request: StartRepairSessionRequest
    ): MonitoringCommandResult {
        return try {
            val result = delegate.startFullRepairSession(request)
            if (result is MonitoringCommandResult.Success) {
                if (result.session?.status == SessionStatus.ACTIVE) {
                    checkpointStore.clearSessionRecovery(result.session.id)
                issueReceipt(result.session.id)
                    issueReceipt(result.session.id)
                }
                workScheduler.syncWithState(result.modeState, result.session)
            } else {
                syncCurrentSchedules()
            }
            result
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            runCatching { syncCurrentSchedules() }
            throw ex
        }
    }

    override suspend fun continuePartialBaselineAfterOwnerConfirmation(
        sessionId: String,
        ownerConfirmed: Boolean
    ): MonitoringCommandResult {
        val result = delegate.continuePartialBaselineAfterOwnerConfirmation(sessionId, ownerConfirmed)
        if (result is MonitoringCommandResult.Success) {
            if (result.session?.status == SessionStatus.ACTIVE) {
                checkpointStore.clearSessionRecovery(result.session.id)
            }
            workScheduler.syncWithState(result.modeState, result.session)
        }
        return result
    }

    override suspend fun acceptPartialBaselineAfterOwnerConfirmation(
        sessionId: String, ownerConfirmed: Boolean
    ): MonitoringCommandResult = delegate.acceptPartialBaselineAfterOwnerConfirmation(sessionId, ownerConfirmed)

    override suspend fun resumeInterruptedSession(
        sessionId: String, ownerConfirmed: Boolean
    ): MonitoringCommandResult {
        val result = delegate.resumeInterruptedSession(sessionId, ownerConfirmed)
        if (result is MonitoringCommandResult.Success) {
            checkpointStore.clearSessionRecovery(sessionId)
            workScheduler.syncWithState(result.modeState, result.session)
        }
        return result
    }

    private suspend fun issueReceipt(sessionId: String) {
        try {
            onBaselineReady(sessionId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The integrity service retries a missing receipt when sealing the session.
        }
    }

    override suspend fun endFullRepairSession(sessionId: String): MonitoringCommandResult {
        // Cancel periodic scans immediately so no background worker overlaps final scan
        workScheduler.cancelPeriodicFileScan()
        val result = delegate.endFullRepairSession(sessionId)
        val refreshedSession = sessions.getSession(sessionId)
        workScheduler.syncWithState(modes.getModeState(), refreshedSession)
        return result
    }

    /**
     * Delegates final completion to [DefaultMonitoringController.finalizeAfterReport] and
     * immediately reconciles WorkManager schedules (cancels periodic scan, restores standby if enabled).
     */
    suspend fun finalizeAfterReport(
        sessionId: String,
        finalScanId: String,
        reportId: String,
        endedAtEpochMillis: Long
    ): RepairSession {
        workScheduler.cancelPeriodicFileScan()
        val completed = delegate.finalizeAfterReport(
            sessionId = sessionId,
            finalScanId = finalScanId,
            reportId = reportId,
            endedAtEpochMillis = endedAtEpochMillis
        )
        checkpointStore.clearSessionRecovery(sessionId)
        workScheduler.syncWithState(modes.getModeState(), null)
        return completed
    }

    override suspend fun recover(trigger: RecoveryTrigger): RecoveryOutcome = recoverMutex.withLock {
        val now = clock()
        val currentBootCount = bootCountProvider()
        val checkpoint = checkpointStore.getCheckpoint()

        var state = modes.getModeState()
        var currentSession = sessions.getCurrentSession()

        // PREPARING means the baseline has not opened the monitoring window. Do not reconcile it
        // into FULL mode; DefaultMonitoringController restores any legacy FULL/PREPARING state.
        if (state.mode != OperatingMode.FULL_REPAIR_SESSION &&
            currentSession != null && currentSession.status != SessionStatus.PREPARING
        ) {
            modes.updateOperatingMode(
                expectedMode = state.mode,
                expectedSessionId = state.sessionId,
                newMode = OperatingMode.FULL_REPAIR_SESSION,
                newSessionId = currentSession.id,
                updatedAtEpochMillis = now
            )
            state = modes.getModeState()
        }

        if (state.mode == OperatingMode.FULL_REPAIR_SESSION) {
            val sessionId = state.sessionId
            currentSession = sessionId?.let { sessions.getSession(it) }
            if (currentSession == null ||
                currentSession.status in setOf(SessionStatus.COMPLETED, SessionStatus.FAILED)
            ) {
                val outcome = delegate.recover(trigger)
                if (sessionId != null) checkpointStore.clearSessionRecovery(sessionId)
                workScheduler.syncWithState(outcome.modeState, null)
                return@withLock outcome
            }

            return@withLock when (currentSession.status) {
                SessionStatus.ACTIVE,
                SessionStatus.READY -> {
                    val outcome = delegate.recover(trigger)
                    val updatedSession = sessions.getSession(currentSession.id)
                    checkpointStore.recordSessionRecovered(
                        sessionId = currentSession.id,
                        status = updatedSession?.status ?: SessionStatus.INTERRUPTED,
                        bootCount = currentBootCount
                    )
                    workScheduler.syncWithState(outcome.modeState, updatedSession)
                    outcome
                }

                SessionStatus.INTERRUPTED -> {
                    val existingGaps = evidence.getMonitoringGaps(RecordScope.Session(currentSession.id))
                    val alreadyRecorded = (checkpoint.lastRecoveredSessionId == currentSession.id &&
                        checkpoint.lastRecoveredSessionStatus == SessionStatus.INTERRUPTED.name) ||
                        existingGaps.any {
                            it.collector == CollectorType.SESSION_CONTROLLER &&
                                it.reason in setOf(
                                    GapReason.REBOOT_DETECTED,
                                    GapReason.PROCESS_RESTART,
                                    GapReason.UNKNOWN
                                )
                        }

                    if (alreadyRecorded && trigger != RecoveryTrigger.MANUAL) {
                        workScheduler.syncWithState(state, currentSession)
                        RecoveryOutcome(
                            trigger = trigger,
                            modeState = state,
                            status = MonitoringStatus.MANUAL_RESUME_REQUIRED,
                            attemptedAtEpochMillis = now,
                            gapIds = emptyList(),
                            details = "Session '${currentSession.id}' is already INTERRUPTED; idempotent recovery skipped duplicate gap."
                        )
                    } else if (!alreadyRecorded) {
                        val outcome = delegate.recover(trigger)
                        checkpointStore.recordSessionRecovered(
                            sessionId = currentSession.id,
                            status = SessionStatus.INTERRUPTED,
                            bootCount = currentBootCount
                        )
                        workScheduler.syncWithState(outcome.modeState, currentSession)
                        outcome
                    } else {
                        // Manual recovery on an already interrupted session preserves gaps without adding noise
                        workScheduler.syncWithState(state, currentSession)
                        RecoveryOutcome(
                            trigger = trigger,
                            modeState = state,
                            status = MonitoringStatus.MANUAL_RESUME_REQUIRED,
                            attemptedAtEpochMillis = now,
                            gapIds = emptyList(),
                            details = "Session '${currentSession.id}' remains INTERRUPTED awaiting owner completion or action."
                        )
                    }
                }

                SessionStatus.PREPARING -> {
                    val outcome = delegate.recover(trigger)
                    workScheduler.syncWithState(outcome.modeState, currentSession)
                    outcome
                }

                SessionStatus.AWAITING_FINAL_SCAN -> {
                    workScheduler.cancelPeriodicFileScan()
                    val outcome = delegate.recover(trigger)
                    outcome
                }

                SessionStatus.COMPLETED,
                SessionStatus.FAILED -> {
                    workScheduler.syncWithState(state, currentSession)
                    delegate.recover(trigger)
                }
            }
        }

        if (state.mode == OperatingMode.LIGHTWEIGHT_STANDBY) {
            return@withLock when (trigger) {
                RecoveryTrigger.BOOT -> {
                    val bootAlreadyRecovered = (currentBootCount >= 0 &&
                        checkpoint.lastStandbyBootCountRecovered == currentBootCount) ||
                        (currentBootCount < 0 && standbyBootRecoveredInProcess)

                    if (bootAlreadyRecovered) {
                        workScheduler.syncWithState(state, null)
                        RecoveryOutcome(
                            trigger = trigger,
                            modeState = state,
                            status = MonitoringStatus.RECOVERED,
                            attemptedAtEpochMillis = now,
                            gapIds = emptyList(),
                            details = "Standby boot recovery already recorded for boot count $currentBootCount; schedule synced."
                        )
                    } else {
                        val outcome = delegate.recover(RecoveryTrigger.BOOT)
                        standbyBootRecoveredInProcess = true
                        if (currentBootCount >= 0) {
                            checkpointStore.recordStandbyBootRecovered(currentBootCount)
                        }
                        workScheduler.syncWithState(state, null)
                        outcome
                    }
                }

                RecoveryTrigger.PROCESS_RESTART -> {
                    // Standby is periodic WorkManager execution; process launches do not interrupt
                    // a running foreground session, so avoid false PROCESS_RESTART gap spam.
                    workScheduler.syncWithState(state, null)
                    RecoveryOutcome(
                        trigger = trigger,
                        modeState = state,
                        status = MonitoringStatus.RECOVERED,
                        attemptedAtEpochMillis = now,
                        gapIds = emptyList(),
                        details = "Lightweight standby WorkManager schedule verified on process startup."
                    )
                }

                RecoveryTrigger.MANUAL -> {
                    workScheduler.syncWithState(state, null)
                    RecoveryOutcome(
                        trigger = trigger,
                        modeState = state,
                        status = MonitoringStatus.RECOVERED,
                        attemptedAtEpochMillis = now,
                        gapIds = emptyList(),
                        details = "Lightweight standby WorkManager schedule verified."
                    )
                }
            }
        }

        workScheduler.syncWithState(state, null)
        RecoveryOutcome(
            trigger = trigger,
            modeState = state,
            status = MonitoringStatus.NOT_RUNNING,
            attemptedAtEpochMillis = now,
            gapIds = emptyList(),
            details = "Monitoring is INACTIVE; no background schedules needed."
        )
    }

    suspend fun syncCurrentSchedules() {
        workScheduler.syncWithState(modes.getModeState(), sessions.getCurrentSession())
    }

    override fun observeModeState(): Flow<OperatingModeState> = delegate.observeModeState()

    override fun observeMonitoringHealth(scope: RecordScope): Flow<List<MonitoringHealth>> =
        delegate.observeMonitoringHealth(scope)

    override fun observeMonitoringGaps(scope: RecordScope): Flow<List<MonitoringGap>> =
        delegate.observeMonitoringGaps(scope)
}
