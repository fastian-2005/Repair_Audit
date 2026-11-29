package com.alpha.repairaudit.data.local.repository

import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.*
import com.alpha.repairaudit.monitoring.background.SessionRunner
import com.alpha.repairaudit.monitoring.mode.SessionScheduler
import com.alpha.repairaudit.monitoring.mode.StandbyScheduler
import com.alpha.repairaudit.platform.device.SessionBaselineCapturer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Process-level orchestration for the shared contracts. Room and DataStore cannot share one SQLite
 * transaction; the order and recoverable intermediate states are deliberately explicit.
 */
class DefaultMonitoringController(
    private val modes: OperatingModeRepository,
    private val sessions: SessionRepository,
    private val inventory: FileInventoryRepository,
    private val scanner: FileScanExecutor,
    private val capabilities: CapabilityChecker,
    private val evidence: EvidenceRepository,
    private val clock: () -> Long,
    private val newId: () -> String,
    private val standbyScheduler: StandbyScheduler,
    private val standbySettings: StandbySettingsRepository,
    private val standbyRuns: StandbyRunRepository,
    private val sessionScheduler: SessionScheduler,
    private val baselineCapturer: SessionBaselineCapturer,
    private val sessionRunner: SessionRunner
) : MonitoringController {
    private val mutex = Mutex()

    private suspend fun syncScheduler(state: OperatingModeState) {
        when (state.mode) {
            OperatingMode.LIGHTWEIGHT_STANDBY -> {
                standbyScheduler.schedule(standbySettings.getIntervalMinutes())
                sessionScheduler.cancel()
            }
            OperatingMode.FULL_REPAIR_SESSION -> {
                standbyScheduler.cancel()
                val sessionId = state.sessionId
                val session = sessionId?.let { sessions.getSession(it) }
                if (session?.status == SessionStatus.ACTIVE) {
                    sessionScheduler.schedule(session.configuration.periodicScanIntervalMinutes)
                } else {
                    sessionScheduler.cancel()
                }
            }
            OperatingMode.INACTIVE -> {
                standbyScheduler.cancel()
                sessionScheduler.cancel()
            }
        }
    }

    override suspend fun startLightweightStandby(): MonitoringCommandResult = mutex.withLock {
        val current = modes.getModeState()
        if (current.mode == OperatingMode.FULL_REPAIR_SESSION) return@withLock MonitoringCommandResult.Rejected(
            MonitoringRejectionReason.FULL_SESSION_ACTIVE, message = "Standby cannot run during a full repair session.")
        modes.setStandbyEnabled(true)
        if (current.mode == OperatingMode.INACTIVE && !modes.updateOperatingMode(
                OperatingMode.INACTIVE, null, OperatingMode.LIGHTWEIGHT_STANDBY, null, clock())) {
            return@withLock MonitoringCommandResult.Rejected(MonitoringRejectionReason.INVALID_SESSION_STATE,
                message = "Operating mode changed concurrently; retry the request.")
        }
        val state = modes.getModeState()
        syncScheduler(state)
        MonitoringCommandResult.Success(state)
    }

    override suspend fun stopLightweightStandby(): MonitoringCommandResult = mutex.withLock {
        standbyScheduler.cancel()
        modes.setStandbyEnabled(false)
        val current = modes.getModeState()
        if (current.mode == OperatingMode.LIGHTWEIGHT_STANDBY && !modes.updateOperatingMode(
                current.mode, null, OperatingMode.INACTIVE, null, clock())) {
            return@withLock MonitoringCommandResult.Rejected(MonitoringRejectionReason.INVALID_SESSION_STATE,
                message = "Operating mode changed concurrently; preference is disabled.")
        }
        // Full Repair mode is deliberately left untouched; only the standby preference changes.
        val state = modes.getModeState()
        syncScheduler(state)
        MonitoringCommandResult.Success(state)
    }

    override suspend fun startFullRepairSession(request: StartRepairSessionRequest): MonitoringCommandResult = mutex.withLock {
        val currentMode = modes.getModeState()
        if (currentMode.mode == OperatingMode.FULL_REPAIR_SESSION) return@withLock MonitoringCommandResult.Rejected(
            MonitoringRejectionReason.FULL_SESSION_ALREADY_ACTIVE)
        if (request.scanTargets.isEmpty()) return@withLock MonitoringCommandResult.Rejected(
            MonitoringRejectionReason.INVALID_CONFIGURATION,
            message = "The Point 1 FileScanRequest requires at least one selected scan target.")
        val requests = buildList {
            add(CapabilityRequest(CapabilityId.USAGE_ACCESS))
            request.scanTargets.forEach { target -> add(CapabilityRequest(
                if (target.type == ScanTargetType.SAF_FOLDER) CapabilityId.SAF_FOLDER_ACCESS else CapabilityId.MEDIASTORE_ACCESS,
                target.id)) }
        }
        val missing = capabilities.checkAll(requests).filter {
            it.status !in setOf(CapabilityStatus.GRANTED, CapabilityStatus.LIMITED)
        }.map { it.capability }.distinct()
        if (missing.isNotEmpty()) return@withLock MonitoringCommandResult.Rejected(
            MonitoringRejectionReason.MISSING_CAPABILITY, missing,
            "Required capabilities are denied or unavailable; no repair session was started.")

        val now = clock()
        val sessionId = newId()
        val wasStandbyEnabled = modes.isStandbyEnabled()
        val configuration = MonitoringConfiguration(request.watchedApps.toList(), request.scanTargets.toList(),
            request.periodicScanIntervalMinutes, wasStandbyEnabled)
        val session = RepairSession(sessionId, SessionStatus.PREPARING, now, now, null, configuration)
        sessions.createSession(session)
        if (!modes.updateOperatingMode(currentMode.mode, currentMode.sessionId,
                OperatingMode.FULL_REPAIR_SESSION, sessionId, now)) {
            sessions.updateSession(sessionId, SessionStatus.PREPARING,
                session.copy(status = SessionStatus.FAILED, endedAtEpochMillis = now, failureReason = "Mode compare-and-set failed"))
            return@withLock MonitoringCommandResult.Rejected(MonitoringRejectionReason.INVALID_SESSION_STATE,
                message = "Operating mode changed concurrently; the provisional session was marked failed.")
        }
        standbyScheduler.cancel()

        try {
            baselineCapturer.capture(sessionId)
            var fresh = requireNotNull(sessions.getSession(sessionId))

            val baselineId = "baseline-$sessionId"
            inventory.saveScanRun(ScanRun(baselineId, sessionId, ScanType.BASELINE, ScanStatus.PENDING,
                now, null, null, request.scanTargets.map { it.id }))
            val result = scanner.execute(FileScanRequest(baselineId, sessionId, ScanType.BASELINE,
                request.scanTargets, now))
            require(result.run.id == baselineId && result.run.sessionId == sessionId &&
                result.run.type == ScanType.BASELINE &&
                result.run.targetIds.toSet() == request.scanTargets.map { it.id }.toSet()) {
                "Scanner returned a result outside the requested baseline/session scope"
            }
            // An incomplete baseline is retained as PREPARING. It is never silently promoted to READY.
            if (result.run.isCompleteSelectedScope) {
                val ready = fresh.copy(status = SessionStatus.READY, baselineScanId = baselineId)
                if (sessions.updateSession(sessionId, SessionStatus.PREPARING, ready)) {
                    sessions.updateSession(sessionId, SessionStatus.READY, ready.copy(status = SessionStatus.ACTIVE))
                    fresh = requireNotNull(sessions.getSession(sessionId))
                }
            }
            fresh = requireNotNull(sessions.getSession(sessionId))
            if (fresh.status == SessionStatus.ACTIVE) syncScheduler(modes.getModeState())
            MonitoringCommandResult.Success(modes.getModeState(), sessions.getSession(sessionId))
        } catch (cancelled: CancellationException) {
            // Cancellation is not a collection failure. Leave PREPARING + FULL mode for recovery.
            throw cancelled
        } catch (failure: Exception) {
            val current = sessions.getSession(sessionId)
            if (current?.status == SessionStatus.PREPARING) {
                sessions.updateSession(sessionId, SessionStatus.PREPARING, current.copy(status = SessionStatus.FAILED,
                    endedAtEpochMillis = maxOf(clock(), current.startedAtEpochMillis ?: now),
                    failureReason = "Baseline execution failed: ${failure::class.java.simpleName}"))
            }
            val restoreStandby = configuration.standbyEnabledBeforeSession && modes.isStandbyEnabled()
            modes.updateOperatingMode(OperatingMode.FULL_REPAIR_SESSION, sessionId,
                if (restoreStandby) OperatingMode.LIGHTWEIGHT_STANDBY else OperatingMode.INACTIVE, null, clock())
            try {
                syncScheduler(modes.getModeState())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (syncFailure: Exception) {
                failure.addSuppressed(syncFailure)
            }
            throw failure
        }
    }

    /** Owner-authorized retry; a partial baseline is never promoted to READY/ACTIVE. */
    override suspend fun continuePartialBaselineAfterOwnerConfirmation(
        sessionId: String,
        ownerConfirmed: Boolean
    ): MonitoringCommandResult = mutex.withLock {
        if (!ownerConfirmed) return@withLock MonitoringCommandResult.Rejected(
            MonitoringRejectionReason.INVALID_SESSION_STATE,
            message = "Owner confirmation is required before continuing an incomplete baseline.")
        val mode = modes.getModeState()
        if (mode.mode != OperatingMode.FULL_REPAIR_SESSION || mode.sessionId != sessionId)
            return@withLock MonitoringCommandResult.Rejected(MonitoringRejectionReason.NO_ACTIVE_FULL_SESSION)
        val session = sessions.getSession(sessionId) ?: return@withLock MonitoringCommandResult.Rejected(
            MonitoringRejectionReason.NO_ACTIVE_FULL_SESSION)
        if (session.status != SessionStatus.PREPARING)
            return@withLock MonitoringCommandResult.Rejected(MonitoringRejectionReason.INVALID_SESSION_STATE,
                message = "Only a PREPARING session can continue its baseline.")

        // A crash may occur after a complete baseline is persisted but before the session CAS.
        // Reconcile that existing scan rather than doing unnecessary repeated enumeration.
        val existingBaseline = inventory.getBaselineScan(sessionId)
        val completeBaselineId = if (existingBaseline?.isCompleteSelectedScope == true) {
            existingBaseline.id
        } else {
            val requestedAt = clock()
            val retryId = "baseline-retry-${newId()}"
            inventory.saveScanRun(ScanRun(retryId, sessionId, ScanType.BASELINE, ScanStatus.PENDING,
                requestedAt, null, null, session.configuration.scanTargets.map { it.id }))
            val result = scanner.execute(FileScanRequest(retryId, sessionId, ScanType.BASELINE,
                session.configuration.scanTargets, requestedAt))
            require(result.run.id == retryId && result.run.sessionId == sessionId &&
                result.run.type == ScanType.BASELINE &&
                result.run.targetIds.toSet() == session.configuration.scanTargets.map { it.id }.toSet()) {
                "Scanner returned a result for a different baseline request or selected scope"
            }
            if (result.run.isCompleteSelectedScope) retryId else null
        }

        if (completeBaselineId == null) return@withLock MonitoringCommandResult.Success(
            modes.getModeState(), sessions.getSession(sessionId))
        val ready = session.copy(status = SessionStatus.READY, baselineScanId = completeBaselineId)
        if (!sessions.updateSession(sessionId, SessionStatus.PREPARING, ready))
            return@withLock MonitoringCommandResult.Rejected(MonitoringRejectionReason.INVALID_SESSION_STATE,
                message = "Session changed while the baseline was being reconciled.")
        val active = ready.copy(status = SessionStatus.ACTIVE)
        if (!sessions.updateSession(sessionId, SessionStatus.READY, active))
            return@withLock MonitoringCommandResult.Rejected(MonitoringRejectionReason.INVALID_SESSION_STATE,
                message = "Baseline is ready, but the session could not transition to ACTIVE.")
        syncScheduler(modes.getModeState())
        MonitoringCommandResult.Success(modes.getModeState(), sessions.getSession(sessionId))
    }

    override suspend fun acceptPartialBaselineAfterOwnerConfirmation(
        sessionId: String,
        ownerConfirmed: Boolean
    ): MonitoringCommandResult = mutex.withLock {
        if (!ownerConfirmed) return@withLock MonitoringCommandResult.Rejected(
            MonitoringRejectionReason.INVALID_SESSION_STATE,
            message = "Owner confirmation is required to accept an incomplete baseline.")
        val mode = modes.getModeState()
        if (mode.mode != OperatingMode.FULL_REPAIR_SESSION || mode.sessionId != sessionId)
            return@withLock MonitoringCommandResult.Rejected(MonitoringRejectionReason.NO_ACTIVE_FULL_SESSION)
        val session = sessions.getSession(sessionId)
        if (session == null || session.status != SessionStatus.PREPARING)
            return@withLock MonitoringCommandResult.Rejected(MonitoringRejectionReason.INVALID_SESSION_STATE,
                message = "Only an existing PREPARING session can accept an incomplete baseline.")
        val baseline = inventory.getBaselineScan(sessionId)
            ?: return@withLock MonitoringCommandResult.Rejected(MonitoringRejectionReason.INVALID_SESSION_STATE,
                message = "Baseline scan is missing.")
        if (baseline.status != ScanStatus.PARTIAL)
            return@withLock MonitoringCommandResult.Rejected(MonitoringRejectionReason.INVALID_SESSION_STATE,
                message = "Baseline scan is not PARTIAL.")
        if (baseline.targetOutcomes.none { it.status == TargetScanStatus.COMPLETE })
            return@withLock MonitoringCommandResult.Rejected(MonitoringRejectionReason.INVALID_SESSION_STATE,
                message = "No baseline target was fully scanned.")

        val fresh = sessions.getSession(sessionId)
        if (fresh == null || fresh.status != SessionStatus.PREPARING)
            return@withLock MonitoringCommandResult.Rejected(MonitoringRejectionReason.INVALID_SESSION_STATE,
                message = "Session changed concurrently before baseline acceptance.")
        val ready = fresh.copy(status = SessionStatus.READY, baselineScanId = baseline.id,
            partialBaselineAcceptedAtEpochMillis = clock())
        if (!sessions.updateSession(sessionId, SessionStatus.PREPARING, ready))
            return@withLock MonitoringCommandResult.Rejected(MonitoringRejectionReason.INVALID_SESSION_STATE,
                message = "Session changed concurrently while accepting the incomplete baseline.")
        val freshReady = sessions.getSession(sessionId)
        if (freshReady == null || freshReady.status != SessionStatus.READY)
            return@withLock MonitoringCommandResult.Rejected(MonitoringRejectionReason.INVALID_SESSION_STATE,
                message = "Accepted baseline session changed before becoming ACTIVE.")
        if (!sessions.updateSession(sessionId, SessionStatus.READY, freshReady.copy(status = SessionStatus.ACTIVE)))
            return@withLock MonitoringCommandResult.Rejected(MonitoringRejectionReason.INVALID_SESSION_STATE,
                message = "Baseline was accepted, but the session could not transition to ACTIVE.")
        syncScheduler(modes.getModeState())
        MonitoringCommandResult.Success(modes.getModeState(), sessions.getSession(sessionId))
    }

    override suspend fun resumeInterruptedSession(
        sessionId: String,
        ownerConfirmed: Boolean
    ): MonitoringCommandResult = mutex.withLock {
        if (!ownerConfirmed) return@withLock MonitoringCommandResult.Rejected(
            MonitoringRejectionReason.INVALID_SESSION_STATE,
            message = "Owner confirmation is required to resume an interrupted session.")
        val mode = modes.getModeState()
        if (mode.mode != OperatingMode.FULL_REPAIR_SESSION || mode.sessionId != sessionId)
            return@withLock MonitoringCommandResult.Rejected(MonitoringRejectionReason.NO_ACTIVE_FULL_SESSION)
        val fresh = sessions.getSession(sessionId)
        if (fresh == null || fresh.status != SessionStatus.INTERRUPTED || fresh.baselineScanId.isNullOrBlank())
            return@withLock MonitoringCommandResult.Rejected(MonitoringRejectionReason.INVALID_SESSION_STATE,
                message = "Only an INTERRUPTED session with a baseline can resume.")
        if (!sessions.updateSession(sessionId, SessionStatus.INTERRUPTED, fresh.copy(status = SessionStatus.ACTIVE)))
            return@withLock MonitoringCommandResult.Rejected(MonitoringRejectionReason.INVALID_SESSION_STATE,
                message = "Session changed concurrently before collection could resume.")
        syncScheduler(modes.getModeState())
        MonitoringCommandResult.Success(modes.getModeState(), sessions.getSession(sessionId))
    }

    override suspend fun endFullRepairSession(sessionId: String): MonitoringCommandResult {
        var validationFailure: MonitoringCommandResult? = null
        mutex.withLock {
            val currentMode = modes.getModeState()
            if (currentMode.mode != OperatingMode.FULL_REPAIR_SESSION || currentMode.sessionId != sessionId) {
                validationFailure = MonitoringCommandResult.Rejected(MonitoringRejectionReason.NO_ACTIVE_FULL_SESSION)
                return@withLock
            }
            val session = sessions.getSession(sessionId)
            if (session == null) {
                validationFailure = MonitoringCommandResult.Rejected(MonitoringRejectionReason.NO_ACTIVE_FULL_SESSION)
                return@withLock
            }
            if (session.status !in setOf(SessionStatus.ACTIVE, SessionStatus.INTERRUPTED, SessionStatus.AWAITING_FINAL_SCAN)) {
                validationFailure = MonitoringCommandResult.Rejected(MonitoringRejectionReason.INVALID_SESSION_STATE)
                return@withLock
            }
            if (session.baselineScanId.isNullOrBlank()) {
                validationFailure = MonitoringCommandResult.Rejected(
                    MonitoringRejectionReason.INVALID_SESSION_STATE,
                    message = "A baseline is required before a final scan.")
                return@withLock
            }
            if (session.status != SessionStatus.AWAITING_FINAL_SCAN) {
                val requestedAt = clock()
                val awaiting = session.copy(status = SessionStatus.AWAITING_FINAL_SCAN,
                    finalScanRequestedAtEpochMillis = requestedAt)
                if (!sessions.updateSession(sessionId, session.status, awaiting)) {
                    validationFailure = MonitoringCommandResult.Rejected(
                        MonitoringRejectionReason.INVALID_SESSION_STATE,
                        message = "Session changed concurrently.")
                    return@withLock
                }
            }
            sessionScheduler.cancel()
        }
        validationFailure?.let { return it }

        try {
            sessionRunner.finalOnce(sessionId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            val message = "Final scan failed: ${failure::class.java.simpleName}: ${failure.message ?: "no message"}"
            try {
                evidence.saveMonitoringHealth(MonitoringHealth(
                    newId(), OperatingMode.FULL_REPAIR_SESSION, sessionId, CollectorType.FILE_SCAN,
                    MonitoringStatus.INTERRUPTED, clock(), null, message))
            } catch (healthFailure: Exception) {
                if (healthFailure is CancellationException) throw healthFailure
                failure.addSuppressed(healthFailure)
            }
            throw failure
        }
        return MonitoringCommandResult.Success(modes.getModeState(), sessions.getSession(sessionId))
    }

    /** Called by the report pipeline after a summary is persisted. */
    suspend fun finalizeAfterReport(sessionId: String, finalScanId: String, reportId: String,
                                    endedAtEpochMillis: Long): RepairSession = mutex.withLock {
        val mode = modes.getModeState()
        require(mode.mode == OperatingMode.FULL_REPAIR_SESSION && mode.sessionId == sessionId)
        val completed = sessions.completeSession(sessionId, finalScanId, reportId, endedAtEpochMillis)
        val restoreStandby = completed.configuration.standbyEnabledBeforeSession && modes.isStandbyEnabled()
        val next = if (restoreStandby) OperatingMode.LIGHTWEIGHT_STANDBY else OperatingMode.INACTIVE
        check(modes.updateOperatingMode(OperatingMode.FULL_REPAIR_SESSION, sessionId, next, null, endedAtEpochMillis)) {
            "Session completed, but operating-mode compare-and-set failed; recovery is required"
        }
        syncScheduler(modes.getModeState())
        completed
    }

    override suspend fun recover(trigger: RecoveryTrigger): RecoveryOutcome = mutex.withLock {
        val now = clock()
        var state = modes.getModeState()
        var session = sessions.getCurrentSession()

        // Reconcile the cross-store crash window: Room session creation can commit just before
        // the DataStore mode CAS. A persisted non-terminal session takes precedence over a stale
        // INACTIVE/STANDBY mode, so the controller restores FULL mode and requires owner action.
        if (state.mode != OperatingMode.FULL_REPAIR_SESSION && session != null) {
            modes.updateOperatingMode(state.mode, state.sessionId, OperatingMode.FULL_REPAIR_SESSION,
                session.id, now)
            state = modes.getModeState()
        }

        var gap: MonitoringGap? = null
        var resultStatus: MonitoringStatus
        if (state.mode == OperatingMode.FULL_REPAIR_SESSION) {
            val sessionId = state.sessionId
            session = sessionId?.let { sessions.getSession(it) }
            if (session == null || session.status in setOf(SessionStatus.COMPLETED, SessionStatus.FAILED)) {
                // A terminal/missing Room session must not leave DataStore stuck in FULL forever.
                val restoreStandby = if (session != null) {
                    session.configuration.standbyEnabledBeforeSession && modes.isStandbyEnabled()
                } else modes.isStandbyEnabled()
                modes.updateOperatingMode(OperatingMode.FULL_REPAIR_SESSION, state.sessionId,
                    if (restoreStandby) OperatingMode.LIGHTWEIGHT_STANDBY else OperatingMode.INACTIVE, null, now)
                state = modes.getModeState()
                resultStatus = if (state.mode == OperatingMode.LIGHTWEIGHT_STANDBY)
                    MonitoringStatus.RECOVERED else MonitoringStatus.NOT_RUNNING
            } else {
                val gapReason = when (trigger) {
                    RecoveryTrigger.BOOT -> GapReason.REBOOT_DETECTED
                    RecoveryTrigger.PROCESS_RESTART -> GapReason.PROCESS_RESTART
                    RecoveryTrigger.MANUAL -> GapReason.UNKNOWN
                }
                when (session.status) {
                    SessionStatus.READY, SessionStatus.ACTIVE -> {
                        sessions.updateSession(session.id, session.status, session.copy(status = SessionStatus.INTERRUPTED))
                        gap = MonitoringGap(newId(), OperatingMode.FULL_REPAIR_SESSION, session.id,
                            CollectorType.SESSION_CONTROLLER, null, null, now, gapReason,
                            EvidenceSource.MONITORING_SCHEDULER, GapRecoveryState.MANUAL_RESUME_REQUIRED,
                            GapIntervalKnowledge.UNKNOWN,
                            "Recovery found a monitoring interruption; its interval is unknown and missed activity was not reconstructed.")
                    }
                    SessionStatus.INTERRUPTED -> {
                        gap = MonitoringGap(newId(), OperatingMode.FULL_REPAIR_SESSION, session.id,
                            CollectorType.SESSION_CONTROLLER, null, null, now, gapReason,
                            EvidenceSource.MONITORING_SCHEDULER, GapRecoveryState.MANUAL_RESUME_REQUIRED,
                            GapIntervalKnowledge.UNKNOWN,
                            "Recovery re-confirmed an interrupted session; the missing interval remains unknown.")
                    }
                    SessionStatus.PREPARING -> {
                        gap = MonitoringGap(newId(), OperatingMode.FULL_REPAIR_SESSION, session.id,
                            CollectorType.SESSION_CONTROLLER, null, null, now, gapReason,
                            EvidenceSource.MONITORING_SCHEDULER, GapRecoveryState.MANUAL_RESUME_REQUIRED,
                            GapIntervalKnowledge.UNKNOWN,
                            "Baseline preparation was interrupted. The session remains PREPARING until the owner confirms a baseline retry.")
                    }
                    SessionStatus.AWAITING_FINAL_SCAN -> {
                        // Collection was already stopped by the owner. Preserve FULL until final
                        // scan/report processing is explicitly completed; this is not a collection gap.
                        gap = null
                    }
                    SessionStatus.COMPLETED, SessionStatus.FAILED -> Unit
                }
                gap?.let { evidence.saveMonitoringGap(it) }
                resultStatus = MonitoringStatus.MANUAL_RESUME_REQUIRED
            }
        } else {
            if (state.mode == OperatingMode.LIGHTWEIGHT_STANDBY) {
                if (trigger == RecoveryTrigger.BOOT) {
                    val last = standbyRuns.getRuns(1).firstOrNull()
                    val standbyGap = if (last != null && last.endedAtEpochMillis <= now) {
                        MonitoringGap(newId(), OperatingMode.LIGHTWEIGHT_STANDBY, null,
                            CollectorType.SESSION_CONTROLLER, last.endedAtEpochMillis, now, now,
                            GapReason.REBOOT_DETECTED, EvidenceSource.MONITORING_SCHEDULER,
                            GapRecoveryState.RECOVERED, GapIntervalKnowledge.ESTIMATED,
                            "Device restart observed; the interval since the last standby run is estimated and the powered-off period inside it is unknown. Events the system retained are collected by the next run.")
                    } else {
                        MonitoringGap(newId(), OperatingMode.LIGHTWEIGHT_STANDBY, null,
                            CollectorType.SESSION_CONTROLLER, null, null, now, GapReason.REBOOT_DETECTED,
                            EvidenceSource.MONITORING_SCHEDULER, GapRecoveryState.RECOVERED,
                            GapIntervalKnowledge.UNKNOWN,
                            "Standby recovery boundary observed; the interruption interval is unknown.")
                    }
                    gap = standbyGap
                    evidence.saveMonitoringGap(standbyGap)
                    resultStatus = MonitoringStatus.RECOVERED
                } else {
                    resultStatus = MonitoringStatus.RUNNING
                }
            } else {
                resultStatus = MonitoringStatus.NOT_RUNNING
            }
        }
        syncScheduler(state)
        val recoveryDetails = if (state.mode == OperatingMode.FULL_REPAIR_SESSION &&
            state.sessionId?.let { sessions.getSession(it) }?.status == SessionStatus.AWAITING_FINAL_SCAN) {
            "Final scan not confirmed complete; the owner can retry by ending the session again. " +
                "Recovery reconciles persistent mode/session state but never starts a scan."
        } else {
            "Recovery reconciles persistent mode/session state but never fabricates missed observations."
        }
        RecoveryOutcome(trigger, state, resultStatus, now, listOfNotNull(gap?.id),
            recoveryDetails)
    }

    override fun observeModeState() = modes.observeModeState()
    override fun observeMonitoringHealth(scope: RecordScope) = evidence.observeMonitoringHealth(scope)
    override fun observeMonitoringGaps(scope: RecordScope) = evidence.observeMonitoringGaps(scope)
}
