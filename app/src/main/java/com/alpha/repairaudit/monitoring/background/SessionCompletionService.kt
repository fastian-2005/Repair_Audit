package com.alpha.repairaudit.monitoring.background

import com.alpha.repairaudit.core.analysis.ReportInputs
import com.alpha.repairaudit.core.analysis.ReportSummaryBuilder
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.*
import com.alpha.repairaudit.data.local.repository.DefaultMonitoringController

/**
 * Saved summaries are reused when retrying before completion is committed.
 * Failures after the session is committed as COMPLETED require controller.recover().
 */
class SessionCompletionService(
    private val modes: OperatingModeRepository,
    private val sessions: SessionRepository,
    private val inventory: FileInventoryRepository,
    private val appActivity: AppActivityRepository,
    private val usb: UsbObservationRepository,
    private val evidence: EvidenceRepository,
    private val reports: ReportDataProvider,
    private val controller: DefaultMonitoringController,
    private val clock: () -> Long
) : SessionCompletion {
    override suspend fun completeSessionWithReport(sessionId: String): MonitoringCommandResult {
        val mode = modes.getModeState()
        if (mode.mode != OperatingMode.FULL_REPAIR_SESSION || mode.sessionId != sessionId)
            return MonitoringCommandResult.Rejected(MonitoringRejectionReason.NO_ACTIVE_FULL_SESSION)
        val session = sessions.getSession(sessionId)
        if (session == null || session.status != SessionStatus.AWAITING_FINAL_SCAN)
            return MonitoringCommandResult.Rejected(MonitoringRejectionReason.INVALID_SESSION_STATE)
        val scans = inventory.getScans(sessionId)
        val finalScan = scans.filter {
            it.type == ScanType.FINAL && it.status in setOf(ScanStatus.COMPLETED, ScanStatus.PARTIAL)
        }.maxWithOrNull(compareBy<ScanRun> { it.requestedAtEpochMillis }.thenBy { it.id })
            ?: return MonitoringCommandResult.Rejected(MonitoringRejectionReason.INVALID_SESSION_STATE,
                message = "Final scan has not completed; end the session again to retry.")
        val existing = reports.getReportSummary(sessionId)
        val summary = existing ?: run {
            val scope = RecordScope.Session(sessionId)
            val inputs = ReportInputs(
                session = session,
                finalScan = finalScan,
                scans = scans,
                device = session.deviceObservationId?.let { sessions.getDeviceObservation(it) },
                permissionSnapshots = sessions.getPermissionSnapshots(sessionId),
                appActivity = appActivity.getEvents(scope),
                usbObservations = usb.getObservations(scope),
                findings = inventory.getFindings(sessionId),
                gaps = evidence.getMonitoringGaps(scope),
                health = evidence.getMonitoringHealth(scope),
                packageEvidence = evidence.getEvidence(scope).filter { it.type == EvidenceType.PACKAGE_CHANGE })
            ReportSummaryBuilder.build(inputs, clock()).also { reports.saveReportSummary(it) }
        }
        val endedAt = maxOf(clock(), session.finalScanRequestedAtEpochMillis ?: 0L)
        val completed = controller.finalizeAfterReport(
            sessionId, summary.finalScanId ?: finalScan.id, summary.id, endedAt)
        return MonitoringCommandResult.Success(modes.getModeState(), completed)
    }
}
