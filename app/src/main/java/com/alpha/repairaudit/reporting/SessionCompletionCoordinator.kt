package com.alpha.repairaudit.reporting

import com.alpha.repairaudit.core.model.MonitoringCommandResult
import com.alpha.repairaudit.core.model.MonitoringRejectionReason
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.RepairSession
import com.alpha.repairaudit.core.model.ReportCoverage
import com.alpha.repairaudit.core.model.ScanRun
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.repository.FileInventoryRepository
import com.alpha.repairaudit.core.repository.MonitoringController
import com.alpha.repairaudit.core.repository.OperatingModeRepository
import com.alpha.repairaudit.core.repository.ReportDataProvider
import com.alpha.repairaudit.core.repository.SessionRepository
import com.alpha.repairaudit.data.local.repository.DefaultMonitoringController
import com.alpha.repairaudit.monitoring.files.FinalComparisonOutcome
import com.alpha.repairaudit.monitoring.files.FinalFileScanOperation
import com.alpha.repairaudit.monitoring.files.FinalScanOutcome
import com.alpha.repairaudit.monitoring.scheduling.WorkScheduledMonitoringController

/**
 * Result of finishing and finalizing a repair session through Member A's completion pipeline
 * and Member B's final comparison + audit report generation (B10.1).
 */
sealed interface SessionCompletionResult {
    data class Completed(
        val session: RepairSession,
        val finalScanId: String,
        val reportId: String,
        val isPartialReport: Boolean
    ) : SessionCompletionResult

    data class AwaitingFinalScan(
        val session: RepairSession,
        val finalScanId: String?,
        val reason: String
    ) : SessionCompletionResult

    data class Rejected(
        val reason: MonitoringRejectionReason,
        val message: String?
    ) : SessionCompletionResult
}

/**
 * Bridges Member A's [MonitoringController.endFullRepairSession] (`AWAITING_FINAL_SCAN` + raw `FINAL` scan),
 * Member B's [FinalFileScanOperation.prepareBaselineComparison] (change analysis + findings + evidence),
 * [AuditReportAssembler] + [ReportDataProvider.saveReportSummary], and final completion
 * ([DefaultMonitoringController.finalizeAfterReport] or [SessionRepository.completeSession] +
 * [OperatingModeRepository.updateOperatingMode]).
 */
class SessionCompletionCoordinator(
    private val monitoringController: MonitoringController,
    private val operatingModeRepository: OperatingModeRepository,
    private val sessionRepository: SessionRepository,
    private val fileInventoryRepository: FileInventoryRepository,
    private val reportDataProvider: ReportDataProvider,
    private val finalScanOperation: FinalFileScanOperation,
    private val reportAssembler: AuditReportAssembler = AuditReportAssembler(fileInventoryRepository),
    private val clock: () -> Long = { System.currentTimeMillis() }
) {

    /**
     * Ends an `ACTIVE`/`INTERRUPTED` session (or resumes an `AWAITING_FINAL_SCAN` session),
     * compares baseline vs. final file state, persists [com.alpha.repairaudit.core.model.ReportSummary],
     * completes the session as `COMPLETED`, and restores [OperatingMode] (`LIGHTWEIGHT_STANDBY`
     * if standby was enabled before and remains enabled, otherwise `INACTIVE`).
     */
    suspend fun finishAndFinalizeSession(sessionId: String): SessionCompletionResult {
        val initialSession = sessionRepository.getSession(sessionId)
            ?: return SessionCompletionResult.Rejected(
                reason = MonitoringRejectionReason.NO_ACTIVE_FULL_SESSION,
                message = "Repair session '$sessionId' does not exist."
            )

        if (initialSession.status == SessionStatus.COMPLETED) {
            return SessionCompletionResult.Completed(
                session = initialSession,
                finalScanId = initialSession.finalScanId ?: "final-$sessionId",
                reportId = initialSession.reportId ?: "report-$sessionId",
                isPartialReport = false
            )
        }

        if (initialSession.status in setOf(SessionStatus.ACTIVE, SessionStatus.INTERRUPTED)) {
            when (val endResult = monitoringController.endFullRepairSession(sessionId)) {
                is MonitoringCommandResult.Rejected -> {
                    return SessionCompletionResult.Rejected(
                        reason = endResult.reason,
                        message = endResult.message
                    )
                }
                is MonitoringCommandResult.Success -> Unit
            }
        }

        return finalizeAwaitingSession(sessionId)
    }

    /**
     * Completes final comparison, report summary persistence, and mode/session finalization
     * for a session currently in [SessionStatus.AWAITING_FINAL_SCAN].
     */
    suspend fun finalizeAwaitingSession(sessionId: String): SessionCompletionResult {
        val session = sessionRepository.getSession(sessionId)
            ?: return SessionCompletionResult.Rejected(
                reason = MonitoringRejectionReason.NO_ACTIVE_FULL_SESSION,
                message = "Repair session '$sessionId' does not exist."
            )

        if (session.status == SessionStatus.COMPLETED) {
            return SessionCompletionResult.Completed(
                session = session,
                finalScanId = session.finalScanId ?: "final-$sessionId",
                reportId = session.reportId ?: "report-$sessionId",
                isPartialReport = false
            )
        }

        if (session.status != SessionStatus.AWAITING_FINAL_SCAN) {
            return SessionCompletionResult.Rejected(
                reason = MonitoringRejectionReason.INVALID_SESSION_STATE,
                message = "Session '$sessionId' is in state ${session.status.name} and cannot be finalized."
            )
        }

        var finalRun = resolveLatestFinalScan(sessionId)
        if (finalRun == null || finalRun.status in setOf(ScanStatus.PENDING, ScanStatus.RUNNING)) {
            when (val outcome = finalScanOperation.runFinalScan(sessionId, requestedScanRunId = finalRun?.id)) {
                is FinalScanOutcome.Executed -> finalRun = outcome.scanResult.run
                is FinalScanOutcome.Skipped -> {
                    return SessionCompletionResult.AwaitingFinalScan(
                        session = session,
                        finalScanId = finalRun?.id,
                        reason = outcome.reason
                    )
                }
            }
        }

        val resolvedFinal = finalRun

        if (resolvedFinal.status !in setOf(ScanStatus.COMPLETED, ScanStatus.PARTIAL)) {
            val comparison = finalScanOperation.prepareBaselineComparison(sessionId, resolvedFinal.id)
            val reason = when (comparison) {
                is FinalComparisonOutcome.Unavailable -> comparison.reason
                is FinalComparisonOutcome.Prepared ->
                    "Final scan reached ${resolvedFinal.status.name} and cannot finalize completion."
            }
            return SessionCompletionResult.AwaitingFinalScan(
                session = session,
                finalScanId = resolvedFinal.id,
                reason = reason
            )
        }

        when (val comparison = finalScanOperation.prepareBaselineComparison(sessionId, resolvedFinal.id)) {
            is FinalComparisonOutcome.Prepared -> Unit
            is FinalComparisonOutcome.Unavailable -> {
                return SessionCompletionResult.AwaitingFinalScan(
                    session = session,
                    finalScanId = resolvedFinal.id,
                    reason = comparison.reason
                )
            }
        }

        val reportData = reportDataProvider.getReportData(sessionId)
            ?: return SessionCompletionResult.AwaitingFinalScan(
                session = session,
                finalScanId = resolvedFinal.id,
                reason = "Report data for session '$sessionId' could not be loaded."
            )

        val existingSummary = reportDataProvider.getReportSummary(sessionId)
        val summary = if (existingSummary != null) {
            existingSummary
        } else {
            val doc = reportAssembler.assemble(reportData)
            reportAssembler.buildSummaryForPersistence(reportData, doc).also { generated ->
                reportDataProvider.saveReportSummary(generated)
            }
        }

        val endedAt = maxOf(
            clock(),
            resolvedFinal.endedAtEpochMillis ?: 0L,
            session.createdAtEpochMillis
        )

        val completedSession = when (monitoringController) {
            is WorkScheduledMonitoringController -> {
                monitoringController.finalizeAfterReport(
                    sessionId = sessionId,
                    finalScanId = resolvedFinal.id,
                    reportId = summary.id,
                    endedAtEpochMillis = endedAt
                )
            }
            is DefaultMonitoringController -> {
                monitoringController.finalizeAfterReport(
                    sessionId = sessionId,
                    finalScanId = resolvedFinal.id,
                    reportId = summary.id,
                    endedAtEpochMillis = endedAt
                )
            }
            else -> {
                val completed = sessionRepository.completeSession(
                    sessionId = sessionId,
                    finalScanId = resolvedFinal.id,
                    reportId = summary.id,
                    endedAtEpochMillis = endedAt
                )
                val restoreStandby = completed.configuration.standbyEnabledBeforeSession &&
                    operatingModeRepository.isStandbyEnabled()
                val nextMode = if (restoreStandby) {
                    OperatingMode.LIGHTWEIGHT_STANDBY
                } else {
                    OperatingMode.INACTIVE
                }
                operatingModeRepository.updateOperatingMode(
                    expectedMode = OperatingMode.FULL_REPAIR_SESSION,
                    expectedSessionId = sessionId,
                    newMode = nextMode,
                    newSessionId = null,
                    updatedAtEpochMillis = endedAt
                )
                completed
            }
        }

        return SessionCompletionResult.Completed(
            session = completedSession,
            finalScanId = resolvedFinal.id,
            reportId = summary.id,
            isPartialReport = resolvedFinal.status == ScanStatus.PARTIAL ||
                summary.coverage != ReportCoverage.COMPLETE_SELECTED_SCOPE
        )
    }

    private suspend fun resolveLatestFinalScan(sessionId: String): ScanRun? {
        return fileInventoryRepository.getScans(sessionId)
            .filter { it.type == ScanType.FINAL }
            .maxByOrNull { it.requestedAtEpochMillis }
    }
}
