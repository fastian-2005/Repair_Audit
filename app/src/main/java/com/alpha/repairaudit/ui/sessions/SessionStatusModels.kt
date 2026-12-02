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
                    badgeLabel = "Waiting for you",
                    badgeTone = SessionBadgeTone.WARNING,
                    headline = "Starting check stopped",
                    description = "The starting check stopped. Try again to check all selected files before recording activity.",
                    requiresManualResume = true,
                    canConfirmPartialBaseline = session.baselineScanId.isNullOrBlank(),
                    canReconcileRecovery = true,
                    canFinishSession = false,
                    canViewReport = false
                )
                session.baselineScanId.isNullOrBlank() && !isBaselineInFlight -> SessionStatusPresentation(
                    displayStatus = SessionDisplayStatus.PREPARING_INCOMPLETE_BASELINE,
                    badgeLabel = "Starting check incomplete",
                    badgeTone = SessionBadgeTone.WARNING,
                    headline = "Starting check incomplete",
                    description = "Some selected files could not be checked. Allow access and try again. Activity recording has not started.",
                    requiresManualResume = false,
                    canConfirmPartialBaseline = true,
                    canReconcileRecovery = false,
                    canFinishSession = false,
                    canViewReport = false
                )
                else -> SessionStatusPresentation(
                    displayStatus = SessionDisplayStatus.PREPARING_BASELINE,
                    badgeLabel = "Checking starting files",
                    badgeTone = SessionBadgeTone.NEUTRAL,
                    headline = "Checking your files before repair",
                    description = "Checking all selected files before repair. Activity recording has not started.",
                    requiresManualResume = false,
                    canConfirmPartialBaseline = false,
                    canReconcileRecovery = false,
                    canFinishSession = false,
                    canViewReport = false
                )
            }

            SessionStatus.READY -> SessionStatusPresentation(
                displayStatus = SessionDisplayStatus.READY,
                badgeLabel = "Starting check ready",
                badgeTone = SessionBadgeTone.ACTIVE,
                headline = "Your starting record is ready",
                description = "All selected files were checked. Your repair check is starting.",
                requiresManualResume = false,
                canConfirmPartialBaseline = false,
                canReconcileRecovery = false,
                canFinishSession = false,
                canViewReport = false
            )

            SessionStatus.ACTIVE -> if (manualResumeFlag || hasSystemIssueHealth) {
                SessionStatusPresentation(
                    displayStatus = SessionDisplayStatus.ACTIVE_ATTENTION_REQUIRED,
                    badgeLabel = "Needs attention",
                    badgeTone = SessionBadgeTone.WARNING,
                    headline = "Some checks need attention",
                    description = "Your repair check is running, but some checks may be paused. Review access and anything the app could not check.",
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
                    headline = "Repair check running",
                    description = "Your selected files and apps are being checked. Finish this check when your phone comes back.",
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
                    badgeLabel = "Waiting for you",
                    badgeTone = SessionBadgeTone.WARNING,
                    headline = "Waiting for you to continue",
                    description = "Checks stopped. Some activity may have been missed. Review checks to continue, or finish to compare your files.",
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
                    headline = "Checks stopped",
                    description = "Checks stopped during repair. Missed activity stays marked in your report. Review checks or finish to compare your files.",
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
                badgeLabel = "Checking final files",
                badgeTone = SessionBadgeTone.NEUTRAL,
                headline = "Preparing your report",
                description = "Activity recording has stopped. Your files are being checked again for your report.",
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
                headline = "Repair check finished",
                description = "Your report is saved. Background checks have returned to their earlier setting.",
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
                headline = "Repair check could not finish",
                description = "The repair check could not finish. Review access and try again.",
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
        CollectorType.USAGE -> "Apps opened"
        CollectorType.USB -> "Cable connections"
        CollectorType.FILE_SCAN -> "File checks"
        CollectorType.SESSION_CONTROLLER -> "Repair check"
    }

    fun ScanTargetType.displayName(): String = when (this) {
        ScanTargetType.SAF_FOLDER -> "Selected folder"
        ScanTargetType.MEDIASTORE_IMAGES -> "Photos"
        ScanTargetType.MEDIASTORE_VIDEO -> "Videos"
        ScanTargetType.MEDIASTORE_AUDIO -> "Audio"
        ScanTargetType.MEDIASTORE_FILES -> "Other files"
    }

    fun ScanType.displayName(): String = when (this) {
        ScanType.BASELINE -> "Starting file check"
        ScanType.PERIODIC -> "Repeat file check"
        ScanType.RECOVERY -> "File check after a pause"
        ScanType.FINAL -> "Final file check"
    }

    fun GapReason.displayName(): String = when (this) {
        GapReason.SYSTEM_DELAYED_WORK -> "Check ran late"
        GapReason.PROCESS_RESTART -> "App restarted"
        GapReason.PROCESS_KILLED -> "Phone closed the app"
        GapReason.REBOOT_DETECTED -> "Phone restarted"
        GapReason.FORCE_STOP_SUSPECTED -> "App may have been stopped"
        GapReason.PERMISSION_REVOKED -> "Access was removed"
        GapReason.PERMISSION_LOST -> "Access was lost"
        GapReason.FOREGROUND_SERVICE_NOT_ALLOWED -> "Phone paused checks"
        GapReason.STORAGE_ACCESS_LOST -> "Folder access was lost"
        GapReason.PROVIDER_UNAVAILABLE -> "Files were not available"
        GapReason.SYSTEM_RESTRICTION -> "Phone paused checks"
        GapReason.COLLECTOR_FAILURE -> "Check could not finish"
        GapReason.OWNER_STOPPED -> "Stopped by Owner"
        GapReason.UNKNOWN -> "Reason not known"
    }

    fun GapIntervalKnowledge.displayName(): String = when (this) {
        GapIntervalKnowledge.EXACT -> "Time known"
        GapIntervalKnowledge.ESTIMATED -> "Time is approximate"
        GapIntervalKnowledge.OPEN_OR_END_UNKNOWN -> "End time not known"
        GapIntervalKnowledge.UNKNOWN -> "Time not known"
    }

    fun ReportCoverage.displayName(): String = when (this) {
        ReportCoverage.COMPLETE_SELECTED_SCOPE -> "All selected items checked"
        ReportCoverage.PARTIAL -> "Some items could not be checked"
        ReportCoverage.UNAVAILABLE -> "Unavailable"
    }
}
