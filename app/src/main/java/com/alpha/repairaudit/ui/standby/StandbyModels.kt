package com.alpha.repairaudit.ui.standby

import com.alpha.repairaudit.core.model.CollectorType
import com.alpha.repairaudit.core.model.GapIntervalKnowledge
import com.alpha.repairaudit.core.model.GapReason
import com.alpha.repairaudit.core.model.GapRecoveryState
import com.alpha.repairaudit.core.model.MonitoringStatus
import com.alpha.repairaudit.core.model.OperatingMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * High-level UI representation of Lightweight Standby state (B3.1, B3.2).
 */
enum class StandbyDisplayState {
    ENABLED,
    PAUSED,
    DISABLED
}

/**
 * Why Lightweight Standby is currently paused.
 */
enum class StandbyPauseReason {
    NONE,
    OWNER_PAUSED,
    SYSTEM_PAUSED,
    ACTIVE_FULL_SESSION
}

/**
 * Per-collector standby health summary for [StandbyStatusScreen].
 */
data class StandbyCollectorHealthItem(
    val collector: CollectorType,
    val status: MonitoringStatus,
    val checkedAtEpochMillis: Long,
    val lastSuccessfulCollectionAtEpochMillis: Long?,
    val observedDelayMillis: Long?,
    val details: String?
)

/**
 * Observed standby collection delay entry derived from health checks or delayed-work gaps.
 */
data class StandbyDelayObservation(
    val sourceLabel: String,
    val delayMillis: Long,
    val observedAtEpochMillis: Long
)

/**
 * Display model for a recorded standby [MonitoringGap].
 */
data class StandbyGapItem(
    val id: String,
    val collector: CollectorType,
    val reason: GapReason,
    val recoveryState: GapRecoveryState,
    val intervalKnowledge: GapIntervalKnowledge,
    val startedAtEpochMillis: Long?,
    val endedAtEpochMillis: Long?,
    val detectedAtEpochMillis: Long,
    val durationMillis: Long?,
    val details: String?
)

/**
 * Immutable UI state shared by Standby Settings (B3.1) and Standby Status (B3.2).
 */
data class StandbyUiState(
    val isLoading: Boolean = true,
    val isUpdating: Boolean = false,
    val displayState: StandbyDisplayState = StandbyDisplayState.DISABLED,
    val pauseReason: StandbyPauseReason = StandbyPauseReason.NONE,
    val operatingMode: OperatingMode = OperatingMode.INACTIVE,
    val standbyPreferenceEnabled: Boolean = false,
    val isOwnerPaused: Boolean = false,
    val activeFullSessionId: String? = null,
    val isWorkScheduled: Boolean? = null,
    val workScheduleLabel: String = "Not scheduled",
    val hasVerifiedCollection: Boolean = false,
    val latestSuccessfulCollectionAtEpochMillis: Long? = null,
    val latestHealthCheckAtEpochMillis: Long? = null,
    val currentLagSinceLastSuccessMillis: Long? = null,
    val maxRecordedDelayMillis: Long? = null,
    val delayObservations: List<StandbyDelayObservation> = emptyList(),
    val collectorHealthItems: List<StandbyCollectorHealthItem> = emptyList(),
    val gaps: List<StandbyGapItem> = emptyList(),
    val statusMessage: String? = null,
    val errorMessage: String? = null
)

internal object StandbyFormatters {
    private val timestampFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US)
            .withZone(ZoneId.systemDefault())

    fun formatTimestamp(epochMillis: Long?): String {
        if (epochMillis == null) return "Not recorded"
        return timestampFormatter.format(Instant.ofEpochMilli(epochMillis))
    }

    fun formatDuration(durationMillis: Long?): String {
        if (durationMillis == null || durationMillis < 0L) return "Unknown"
        val totalSeconds = durationMillis / 1_000L
        val days = totalSeconds / 86_400L
        val hours = (totalSeconds % 86_400L) / 3_600L
        val minutes = (totalSeconds % 3_600L) / 60L
        val seconds = totalSeconds % 60L
        return buildString {
            if (days > 0L) append("${days}d ")
            if (hours > 0L) append("${hours}h ")
            if (minutes > 0L) append("${minutes}m ")
            if (days == 0L && hours == 0L && (minutes == 0L || seconds > 0L)) {
                append("${seconds}s")
            }
        }.trim().ifBlank { "0s" }
    }

    fun CollectorType.displayName(): String = when (this) {
        CollectorType.USAGE -> "Usage Stats Collector"
        CollectorType.USB -> "USB Signal Collector"
        CollectorType.FILE_SCAN -> "File Scan Collector"
        CollectorType.SESSION_CONTROLLER -> "Monitoring Controller"
    }

    fun GapReason.displayName(): String = when (this) {
        GapReason.SYSTEM_DELAYED_WORK -> "WorkManager / System Delay"
        GapReason.PROCESS_RESTART -> "Process Restart"
        GapReason.PROCESS_KILLED -> "Process Killed by System"
        GapReason.REBOOT_DETECTED -> "Device Reboot Detected"
        GapReason.FORCE_STOP_SUSPECTED -> "Force-Stop Suspected"
        GapReason.PERMISSION_REVOKED -> "Permission Revoked"
        GapReason.PERMISSION_LOST -> "Permission Lost"
        GapReason.FOREGROUND_SERVICE_NOT_ALLOWED -> "Foreground Service Restricted"
        GapReason.STORAGE_ACCESS_LOST -> "Storage Access Lost"
        GapReason.PROVIDER_UNAVAILABLE -> "Provider Unavailable"
        GapReason.SYSTEM_RESTRICTION -> "System Background Restriction"
        GapReason.COLLECTOR_FAILURE -> "Collector Failure"
        GapReason.OWNER_STOPPED -> "Paused or Stopped by Owner"
        GapReason.UNKNOWN -> "Unknown Interruption"
    }
}
