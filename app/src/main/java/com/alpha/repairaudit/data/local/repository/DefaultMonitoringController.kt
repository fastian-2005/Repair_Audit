package com.alpha.repairaudit.data.local.repository

import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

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
    private val newId: () -> String
) : MonitoringController {
    private val mutex = Mutex()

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
        MonitoringCommandResult.Success(modes.getModeState())
    }

    override suspend fun stopLightweightStandby(): MonitoringCommandResult = mutex.withLock {
        modes.setStandbyEnabled(false)
        val current = modes.getModeState()
        if (current.mode == OperatingMode.LIGHTWEIGHT_STANDBY && !modes.updateOperatingMode(
                current.mode, null, OperatingMode.INACTIVE, null, clock())) {
            return@withLock MonitoringCommandResult.Rejected(MonitoringRejectionReason.INVALID_SESSION_STATE,
                message = "Operating mode changed concurrently; preference is disabled.")
        }
        // Full Repair mode is deliberately left untouched; only the standby preference changes.
        MonitoringCommandResult.Success(modes.getModeState())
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
        val session = RepairSession(sessionId, SessionStatus.PREPARING, now, null, null, configuration)
        sessions.createSession(session)

        val baselineId = "baseline-$sessionId"
        inventory.saveScanRun(ScanRun(baselineId, sessionId, ScanType.BASELINE, ScanStatus.PENDING,
            now, null, null, request.scanTargets.map { it.id }))
        try {
            val result = scanner.execute(FileScanRequest(baselineId, sessionId, ScanType.BASELINE,
                request.scanTargets, now))
            require(result.run.id == baselineId && result.run.sessionId == sessionId &&
                result.run.type == ScanType.BASELINE &&
                result.run.targetIds.toSet() == request.scanTargets.map { it.id }.toSet()) {
                "Scanner returned a result outside the requested baseline/session scope"
            }
            // An incomplete baseline is retained as PREPARING. It is never silently promoted to READY.
            if (result.run.isCompleteSelectedScope) {
                currentCoroutineContext().ensureActive()
                if (!activateAfterCompleteBaseline(session, baselineId)) {
                    return@withLock MonitoringCommandResult.Rejected(
                        MonitoringRejectionReason.INVALID_SESSION_STATE,
                        message = "A complete baseline was saved, but the session could not be activated. It remains safely outside ongoing monitoring."
                    )
                }
            }
            MonitoringCommandResult.Success(modes.getModeState(), sessions.getSession(sessionId))
        } catch (cancelled: CancellationException) {
            // Cancellation is not a collection failure. Preparation leaves the prior mode intact.
            throw cancelled
        } catch (failure: Exception) {
            val current = sessions.getSession(sessionId)
            if (current?.status == SessionStatus.PREPARING) {
                sessions.updateSession(sessionId, SessionStatus.PREPARING, current.copy(status = SessionStatus.FAILED,
                    endedAtEpochMillis = maxOf(clock(), current.startedAtEpochMillis ?: now),
                    failureReason = "Baseline execution failed: ${failure::class.java.simpleName}"))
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
        val session = sessions.getSession(sessionId) ?: return@withLock MonitoringCommandResult.Rejected(
            MonitoringRejectionReason.NO_ACTIVE_FULL_SESSION)
        if (session.status != SessionStatus.PREPARING)
            return@withLock MonitoringCommandResult.Rejected(MonitoringRejectionReason.INVALID_SESSION_STATE,
                message = "Only a PREPARING session can continue its baseline.")

        var mode = modes.getModeState()
        if (mode.mode == OperatingMode.FULL_REPAIR_SESSION && mode.sessionId == sessionId) {
            restorePreparingMode(session, mode)
            mode = modes.getModeState()
        }
        if (mode.mode == OperatingMode.FULL_REPAIR_SESSION)
            return@withLock MonitoringCommandResult.Rejected(MonitoringRejectionReason.NO_ACTIVE_FULL_SESSION)

        // A crash may occur after a complete baseline is persisted but before the session CAS.
        // Reconcile that existing scan rather than doing unnecessary repeated enumeration.
        val existingBaseline = inventory.getBaselineScan(sessionId)
        val completeBaselineId = if (existingBaseline?.isCompleteSelectedScope == true) {
            existingBaseline.id
        } else {
            val now = clock()
            val requestedAt = existingBaseline?.let {
                maxOf(now, it.requestedAtEpochMillis + 1)
            } ?: now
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
        currentCoroutineContext().ensureActive()
        if (!activateAfterCompleteBaseline(session, completeBaselineId))
            return@withLock MonitoringCommandResult.Rejected(MonitoringRejectionReason.INVALID_SESSION_STATE,
                message = "A complete baseline is available, but session activation could not be completed. The session remains PREPARING.")
        MonitoringCommandResult.Success(modes.getModeState(), sessions.getSession(sessionId))
    }

    private suspend fun activateAfterCompleteBaseline(
        session: RepairSession,
        baselineScanId: String
    ): Boolean = withContext(NonCancellable) {
        val previousMode = modes.getModeState()
        if (previousMode.mode == OperatingMode.FULL_REPAIR_SESSION) return@withContext false
        if (!modes.updateOperatingMode(previousMode.mode, previousMode.sessionId,
                OperatingMode.FULL_REPAIR_SESSION, session.id, clock())) {
            return@withContext false
        }

        val ready = session.copy(
            status = SessionStatus.READY,
            startedAtEpochMillis = session.startedAtEpochMillis
                ?: maxOf(clock(), session.createdAtEpochMillis),
            baselineScanId = baselineScanId
        )
        if (!sessions.updateSession(session.id, SessionStatus.PREPARING, ready)) {
            modes.updateOperatingMode(OperatingMode.FULL_REPAIR_SESSION, session.id,
                previousMode.mode, previousMode.sessionId, clock())
            return@withContext false
        }
        sessions.updateSession(session.id, SessionStatus.READY, ready.copy(status = SessionStatus.ACTIVE))
        sessions.getSession(session.id)?.status == SessionStatus.ACTIVE
    }

    private suspend fun restorePreparingMode(
        session: RepairSession,
        fullMode: OperatingModeState
    ) {
        val restoreStandby = session.configuration.standbyEnabledBeforeSession && modes.isStandbyEnabled()
        modes.updateOperatingMode(
            expectedMode = OperatingMode.FULL_REPAIR_SESSION,
            expectedSessionId = fullMode.sessionId,
            newMode = if (restoreStandby) OperatingMode.LIGHTWEIGHT_STANDBY else OperatingMode.INACTIVE,
            newSessionId = null,
            updatedAtEpochMillis = clock()
        )
    }

    override suspend fun endFullRepairSession(sessionId: String): MonitoringCommandResult = mutex.withLock {
        val currentMode = modes.getModeState()
        if (currentMode.mode != OperatingMode.FULL_REPAIR_SESSION || currentMode.sessionId != sessionId)
            return@withLock MonitoringCommandResult.Rejected(MonitoringRejectionReason.NO_ACTIVE_FULL_SESSION)
        val session = sessions.getSession(sessionId) ?: return@withLock MonitoringCommandResult.Rejected(
            MonitoringRejectionReason.NO_ACTIVE_FULL_SESSION)
        if (session.status !in setOf(SessionStatus.ACTIVE, SessionStatus.INTERRUPTED))
            return@withLock MonitoringCommandResult.Rejected(MonitoringRejectionReason.INVALID_SESSION_STATE)
        if (session.baselineScanId.isNullOrBlank()) return@withLock MonitoringCommandResult.Rejected(
            MonitoringRejectionReason.INVALID_SESSION_STATE, message = "A baseline is required before a final scan.")
        val requestedAt = clock()
        val awaiting = session.copy(status = SessionStatus.AWAITING_FINAL_SCAN,
            finalScanRequestedAtEpochMillis = requestedAt)
        if (!sessions.updateSession(sessionId, session.status, awaiting)) return@withLock MonitoringCommandResult.Rejected(
            MonitoringRejectionReason.INVALID_SESSION_STATE, message = "Session changed concurrently.")
        val finalId = "final-$sessionId"
        inventory.saveScanRun(ScanRun(finalId, sessionId, ScanType.FINAL, ScanStatus.PENDING,
            requestedAt, null, null, session.configuration.scanTargets.map { it.id }))
        // Session remains AWAITING_FINAL_SCAN until final processing and report generation finish.
        val finalResult = scanner.execute(FileScanRequest(finalId, sessionId, ScanType.FINAL,
            session.configuration.scanTargets, requestedAt))
        require(finalResult.run.id == finalId && finalResult.run.sessionId == sessionId &&
            finalResult.run.type == ScanType.FINAL &&
            finalResult.run.targetIds.toSet() == session.configuration.scanTargets.map { it.id }.toSet()) {
            "Scanner returned a result outside the requested final/session scope"
        }
        MonitoringCommandResult.Success(modes.getModeState(), sessions.getSession(sessionId))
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
        completed
    }

    override suspend fun recover(trigger: RecoveryTrigger): RecoveryOutcome = mutex.withLock {
        val now = clock()
        var state = modes.getModeState()
        var session = sessions.getCurrentSession()

        // A FULL/PREPARING state can be left by older versions or a crash during activation.
        // Preparation is not monitoring, so restore the pre-session mode without recording a
        // session monitoring gap; the complete-baseline retry can reconcile a saved scan.
        if (state.mode == OperatingMode.FULL_REPAIR_SESSION &&
            session?.status == SessionStatus.PREPARING &&
            state.sessionId == session.id
        ) {
            restorePreparingMode(session, state)
            state = modes.getModeState()
        }

        // Room creation before the mode CAS is expected during baseline preparation. Only
        // sessions that had reached the monitoring lifecycle may be reconciled into FULL mode.
        if (state.mode != OperatingMode.FULL_REPAIR_SESSION &&
            session != null && session.status != SessionStatus.PREPARING
        ) {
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
                var activationRecovered = false
                val gapReason = when (trigger) {
                    RecoveryTrigger.BOOT -> GapReason.REBOOT_DETECTED
                    RecoveryTrigger.PROCESS_RESTART -> GapReason.PROCESS_RESTART
                    RecoveryTrigger.MANUAL -> GapReason.UNKNOWN
                }
                when (session.status) {
                    SessionStatus.READY -> {
                        // READY is persisted only after the complete baseline. A crash in this
                        // short activation window did not interrupt active monitoring.
                        activationRecovered = sessions.updateSession(
                            session.id,
                            SessionStatus.READY,
                            session.copy(status = SessionStatus.ACTIVE)
                        )
                    }
                    SessionStatus.ACTIVE -> {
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
                    SessionStatus.PREPARING -> Unit
                    SessionStatus.AWAITING_FINAL_SCAN -> {
                        // Collection was already stopped by the owner. Preserve FULL until final
                        // scan/report processing is explicitly completed; this is not a collection gap.
                    }
                    SessionStatus.COMPLETED, SessionStatus.FAILED -> Unit
                }
                gap?.let { evidence.saveMonitoringGap(it) }
                resultStatus = if (activationRecovered) MonitoringStatus.RECOVERED
                    else MonitoringStatus.MANUAL_RESUME_REQUIRED
            }
        } else {
            if (state.mode == OperatingMode.LIGHTWEIGHT_STANDBY) {
                val standbyGap = MonitoringGap(newId(), OperatingMode.LIGHTWEIGHT_STANDBY, null,
                    CollectorType.SESSION_CONTROLLER, null, null, now,
                    when (trigger) {
                        RecoveryTrigger.BOOT -> GapReason.REBOOT_DETECTED
                        RecoveryTrigger.PROCESS_RESTART -> GapReason.PROCESS_RESTART
                        RecoveryTrigger.MANUAL -> GapReason.UNKNOWN
                    }, EvidenceSource.MONITORING_SCHEDULER, GapRecoveryState.RECOVERED,
                    GapIntervalKnowledge.UNKNOWN,
                    "Standby recovery boundary observed; the interruption interval is unknown.")
                gap = standbyGap
                evidence.saveMonitoringGap(standbyGap)
                resultStatus = MonitoringStatus.RECOVERED
            } else {
                resultStatus = MonitoringStatus.NOT_RUNNING
            }
        }
        RecoveryOutcome(trigger, state, resultStatus, now, listOfNotNull(gap?.id),
            "Recovery reconciles persistent mode/session state but never fabricates missed observations.")
    }

    override fun observeModeState() = modes.observeModeState()
    override fun observeMonitoringHealth(scope: RecordScope) = evidence.observeMonitoringHealth(scope)
    override fun observeMonitoringGaps(scope: RecordScope) = evidence.observeMonitoringGaps(scope)
}
