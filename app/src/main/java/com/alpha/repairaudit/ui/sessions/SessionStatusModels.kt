package com.alpha.repairaudit.ui.sessions

import com.alpha.repairaudit.core.model.CollectorType
import com.alpha.repairaudit.core.model.GapIntervalKnowledge
import com.alpha.repairaudit.core.model.GapReason
import com.alpha.repairaudit.core.model.GapRecoveryState
import com.alpha.repairaudit.core.model.MonitoringGap
import com.alpha.repairaudit.core.model.MonitoringHealth
import com.alpha.repairaudit.core.model.MonitoringStatus
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.OperatingModeState
import com.alpha.repairaudit.core.model.RepairSession
import com.alpha.repairaudit.core.model.ReportCoverage
import com.alpha.repairaudit.core.model.ScanRun
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.SessionStatus
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * UI-friendly display classification derived from Member A's [SessionStatus],
 * [MonitoringHealth], and [MonitoringGap] models (B3.5).
 */
enum class SessionDisplayStatus {
    PREPARING_BASELINE,
    PREPARING_INCOMPLETE_BASELINE,
    PREPARING_AWAITING_MANUAL_RESUME,
    READY,
    ACTIVE,
    ACTIVE_ATTENTION_REQUIRED,
    INTERRUPTED,
    AWAITING_MANUAL_RESUME,
    AWAITING_FINAL_SCAN,
    COMPLETED,
    FAILED
}

enum class SessionBadgeTone {
    ACTIVE,
    COMPLETED,
    WARNING,
    ERROR,
    NEUTRAL
}

/**
 * Resolved presentation metadata for a [RepairSession].
 */
data class SessionStatusPresentation(
    val displayStatus: SessionDisplayStatus,
    val badgeLabel: String,
    val badgeTone: SessionBadgeTone,
    val headline: String,
    val description: String,
    val requiresManualResume: Boolean,
    val canConfirmPartialBaseline: Boolean,
    val canReconcileRecovery: Boolean,
    val canFinishSession: Boolean,
    val canViewReport: Boolean
)

/**
 * Summary item used in the Repair Sessions list screen (B3.5).
 */
data class SessionListItemUiModel(
    val session: RepairSession,
    val presentation: SessionStatusPresentation
)

internal object SessionStatusMapper {

    fun present(
        session: RepairSession,
        modeState: OperatingModeState?,
        healthList: List<MonitoringHealth> = emptyList(),
        gapsList: List<MonitoringGap> = emptyList(),
        scansList: List<ScanRun> = emptyList()
    ): SessionStatusPresentation {
        val latestHealthPerCollector = healthList
            .groupBy { it.collector }
            .mapValues { (_, items) -> items.maxByOrNull { it.checkedAtEpochMillis }!! }

        val hasManualResumeHealth = latestHealthPerCollector.values.any {
            it.status == MonitoringStatus.MANUAL_RESUME_REQUIRED
        }
        val hasManualResumeGap = gapsList.any {
            it.recoveryState == GapRecoveryState.MANUAL_RESUME_REQUIRED
        }
        val hasSystemIssueHealth = latestHealthPerCollector.values.any {
            it.status == MonitoringStatus.INTERRUPTED ||
                it.status == MonitoringStatus.PAUSED_BY_SYSTEM ||
                it.status == MonitoringStatus.RECOVERY_PENDING
        }

        val manualResumeFlag = hasManualResumeHealth || hasManualResumeGap

        val latestBaseline = scansList
            .filter { it.type == ScanType.BASELINE }
            .maxByOrNull { it.requestedAtEpochMillis }
        val isBaselineInFlight = latestBaseline != null &&
            latestBaseline.status in setOf(ScanStatus.PENDING, ScanStatus.RUNNING)

        return when (session.status) {
            SessionStatus.PREPARING -> when {
                manualResumeFlag -> SessionStatusPresentation(
                    displayStatus = SessionDisplayStatus.PREPARING_AWAITING_MANUAL_RESUME,
                    badgeLabel = "Awaiting Manual Resume",
                    badgeTone = SessionBadgeTone.WARNING,
                    headline = "Baseline Interrupted — Owner Action Required",
                    description = "Baseline preparation was interrupted before finishing. Confirm to retry baseline capture so the session can become active.",
                    requiresManualResume = true,
                    canConfirmPartialBaseline = session.baselineScanId.isNullOrBlank(),
                    canReconcileRecovery = true,
                    canFinishSession = false,
                    canViewReport = false
                )
                session.baselineScanId.isNullOrBlank() && !isBaselineInFlight -> SessionStatusPresentation(
                    displayStatus = SessionDisplayStatus.PREPARING_INCOMPLETE_BASELINE,
                    badgeLabel = "Baseline Incomplete",
                    badgeTone = SessionBadgeTone.WARNING,
                    headline = "Incomplete Baseline Scan",
                    description = "The initial baseline scan did not finish across all selected targets. Explicit owner confirmation is required to retry baseline capture.",
                    requiresManualResume = false,
                    canConfirmPartialBaseline = true,
                    canReconcileRecovery = false,
                    canFinishSession = false,
                    canViewReport = false
                )
                else -> SessionStatusPresentation(
                    displayStatus = SessionDisplayStatus.PREPARING_BASELINE,
                    badgeLabel = "Preparing Baseline",
                    badgeTone = SessionBadgeTone.NEUTRAL,
                    headline = "Preparing Repair Session Baseline",
                    description = "Capturing initial SHA-256 baseline file inventory across your selected monitoring scope.",
                    requiresManualResume = false,
                    canConfirmPartialBaseline = false,
                    canReconcileRecovery = false,
                    canFinishSession = false,
                    canViewReport = false
                )
            }

            SessionStatus.READY -> SessionStatusPresentation(
                displayStatus = SessionDisplayStatus.READY,
                badgeLabel = "Baseline Ready",
                badgeTone = SessionBadgeTone.ACTIVE,
                headline = "Baseline Captured — Ready",
                description = "Baseline scan is complete and the session is transitioning into active full-mode monitoring.",
                requiresManualResume = false,
                canConfirmPartialBaseline = false,
                canReconcileRecovery = false,
                canFinishSession = false,
                canViewReport = false
            )

            SessionStatus.ACTIVE -> if (manualResumeFlag || hasSystemIssueHealth) {
                SessionStatusPresentation(
                    displayStatus = SessionDisplayStatus.ACTIVE_ATTENTION_REQUIRED,
                    badgeLabel = "Active (Attention)",
                    badgeTone = SessionBadgeTone.WARNING,
                    headline = "Active With Collector Warning",
                    description = "The repair session is active, but one or more collectors reported a system pause, interruption, or manual-resume notice.",
                    requiresManualResume = manualResumeFlag,
                    canConfirmPartialBaseline = false,
                    canReconcileRecovery = false,
                    canFinishSession = modeState == null ||
                        (modeState.mode == OperatingMode.FULL_REPAIR_SESSION && modeState.sessionId == session.id),
                    canViewReport = false
                )
            } else {
                SessionStatusPresentation(
                    displayStatus = SessionDisplayStatus.ACTIVE,
                    badgeLabel = "Active",
                    badgeTone = SessionBadgeTone.ACTIVE,
                    headline = "Repair Session Active",
                    description = "Full-mode monitoring is active for this session's frozen targets and watched apps. Finish the session after the device returns from repair.",
                    requiresManualResume = false,
                    canConfirmPartialBaseline = false,
                    canReconcileRecovery = false,
                    canFinishSession = modeState == null ||
                        (modeState.mode == OperatingMode.FULL_REPAIR_SESSION && modeState.sessionId == session.id),
                    canViewReport = false
                )
            }

            SessionStatus.INTERRUPTED -> if (manualResumeFlag) {
                SessionStatusPresentation(
                    displayStatus = SessionDisplayStatus.AWAITING_MANUAL_RESUME,
                    badgeLabel = "Awaiting Manual Resume",
                    badgeTone = SessionBadgeTone.WARNING,
                    headline = "Interrupted — Awaiting Manual Resume",
                    description = "Monitoring was interrupted (for example by process restart, device reboot, or system restriction). Unrecorded intervals are never fabricated. Reconcile recovery or finish the session to run the final scan.",
                    requiresManualResume = true,
                    canConfirmPartialBaseline = false,
                    canReconcileRecovery = true,
                    canFinishSession = modeState == null ||
                        (modeState.mode == OperatingMode.FULL_REPAIR_SESSION && modeState.sessionId == session.id),
                    canViewReport = false
                )
            } else {
                SessionStatusPresentation(
                    displayStatus = SessionDisplayStatus.INTERRUPTED,
                    badgeLabel = "Interrupted",
                    badgeTone = SessionBadgeTone.WARNING,
                    headline = "Monitoring Interrupted",
                    description = "Monitoring was interrupted during the repair session. Recorded gaps remain preserved; reconcile recovery or finish the session to trigger the final scan.",
                    requiresManualResume = true,
                    canConfirmPartialBaseline = false,
                    canReconcileRecovery = true,
                    canFinishSession = modeState == null ||
                        (modeState.mode == OperatingMode.FULL_REPAIR_SESSION && modeState.sessionId == session.id),
                    canViewReport = false
                )
            }

            SessionStatus.AWAITING_FINAL_SCAN -> SessionStatusPresentation(
                displayStatus = SessionDisplayStatus.AWAITING_FINAL_SCAN,
                badgeLabel = "Awaiting Final Scan",
                badgeTone = SessionBadgeTone.NEUTRAL,
                headline = "Awaiting Final Scan & Report",
                description = "Ongoing collection has stopped. Full mode remains held until the final file scan and report generation finish.",
                requiresManualResume = false,
                canConfirmPartialBaseline = false,
                canReconcileRecovery = false,
                canFinishSession = false,
                canViewReport = false
            )

            SessionStatus.COMPLETED -> SessionStatusPresentation(
                displayStatus = SessionDisplayStatus.COMPLETED,
                badgeLabel = "Completed",
                badgeTone = SessionBadgeTone.COMPLETED,
                headline = "Repair Session Completed",
                description = "Final inventory scan and audit report are saved. Pre-session Lightweight Standby preferences have been reconciled.",
                requiresManualResume = false,
                canConfirmPartialBaseline = false,
                canReconcileRecovery = false,
                canFinishSession = false,
                canViewReport = !session.reportId.isNullOrBlank()
            )

            SessionStatus.FAILED -> SessionStatusPresentation(
                displayStatus = SessionDisplayStatus.FAILED,
                badgeLabel = "Failed",
                badgeTone = SessionBadgeTone.ERROR,
                headline = "Repair Session Failed",
                description = session.failureReason ?: "The repair session failed before reaching completion.",
                requiresManualResume = false,
                canConfirmPartialBaseline = false,
                canReconcileRecovery = false,
                canFinishSession = false,
                canViewReport = false
            )
        }
    }
}

internal object SessionFormatters {
    private val timestampFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US)
            .withZone(ZoneId.systemDefault())

    fun formatTimestamp(epochMillis: Long?): String {
        if (epochMillis == null) return "Not recorded"
        return timestampFormatter.format(Instant.ofEpochMilli(epochMillis))
    }

    fun CollectorType.displayName(): String = when (this) {
        CollectorType.USAGE -> "Usage Stats Collector"
        CollectorType.USB -> "USB Signal Collector"
        CollectorType.FILE_SCAN -> "File Scan Collector"
        CollectorType.SESSION_CONTROLLER -> "Monitoring Controller"
    }

    fun ScanTargetType.displayName(): String = when (this) {
        ScanTargetType.SAF_FOLDER -> "SAF Folder"
        ScanTargetType.MEDIASTORE_IMAGES -> "MediaStore Images"
        ScanTargetType.MEDIASTORE_VIDEO -> "MediaStore Video"
        ScanTargetType.MEDIASTORE_AUDIO -> "MediaStore Audio"
        ScanTargetType.MEDIASTORE_FILES -> "MediaStore Files"
    }

    fun ScanType.displayName(): String = when (this) {
        ScanType.BASELINE -> "Baseline Scan"
        ScanType.PERIODIC -> "Periodic Scan"
        ScanType.RECOVERY -> "Recovery Scan"
        ScanType.FINAL -> "Final Scan"
    }

    fun GapReason.displayName(): String = when (this) {
        GapReason.SYSTEM_DELAYED_WORK -> "System Delayed Work"
        GapReason.PROCESS_RESTART -> "Process Restart"
        GapReason.PROCESS_KILLED -> "Process Killed by System"
        GapReason.REBOOT_DETECTED -> "Device Reboot Detected"
        GapReason.FORCE_STOP_SUSPECTED -> "Force-Stop Suspected"
        GapReason.PERMISSION_REVOKED -> "Permission Revoked"
        GapReason.PERMISSION_LOST -> "Permission Lost"
        GapReason.FOREGROUND_SERVICE_NOT_ALLOWED -> "Foreground Service Restricted"
        GapReason.STORAGE_ACCESS_LOST -> "Storage Access Lost"
        GapReason.PROVIDER_UNAVAILABLE -> "Provider Unavailable"
        GapReason.SYSTEM_RESTRICTION -> "System Restriction"
        GapReason.COLLECTOR_FAILURE -> "Collector Failure"
        GapReason.OWNER_STOPPED -> "Stopped by Owner"
        GapReason.UNKNOWN -> "Unknown Interruption"
    }

    fun GapIntervalKnowledge.displayName(): String = when (this) {
        GapIntervalKnowledge.EXACT -> "Exact interval known"
        GapIntervalKnowledge.ESTIMATED -> "Estimated interval"
        GapIntervalKnowledge.OPEN_OR_END_UNKNOWN -> "Open / end unknown"
        GapIntervalKnowledge.UNKNOWN -> "Interval unknown (not reconstructed)"
    }

    fun ReportCoverage.displayName(): String = when (this) {
        ReportCoverage.COMPLETE_SELECTED_SCOPE -> "Complete Selected Scope"
        ReportCoverage.PARTIAL -> "Partial Coverage"
        ReportCoverage.UNAVAILABLE -> "Unavailable"
    }
}
