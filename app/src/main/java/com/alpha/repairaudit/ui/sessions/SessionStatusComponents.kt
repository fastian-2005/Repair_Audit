package com.alpha.repairaudit.ui.sessions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.alpha.repairaudit.core.model.MonitoringGap
import com.alpha.repairaudit.core.model.MonitoringHealth
import com.alpha.repairaudit.core.model.OperatingModeState
import com.alpha.repairaudit.core.model.RepairSession
import com.alpha.repairaudit.core.model.ReportSummary
import com.alpha.repairaudit.core.model.ScanRun
import com.alpha.repairaudit.ui.sessions.SessionFormatters.displayName

/**
 * Reusable pill badge reflecting [SessionStatusPresentation] (B3.5).
 */
@Composable
fun SessionStatusBadge(
    label: String,
    tone: SessionBadgeTone,
    modifier: Modifier = Modifier
) {
    val (bg, fg) = badgeColors(tone)
    Surface(
        color = bg,
        shape = RoundedCornerShape(8.dp),
        modifier = modifier
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

/**
 * Reusable primary status banner card displaying active, completed, interrupted,
 * awaiting-manual-resume, preparing, or awaiting-final-scan state (B3.5).
 */
@Composable
fun SessionStatusBannerCard(
    session: RepairSession,
    presentation: SessionStatusPresentation,
    modeState: OperatingModeState?,
    modifier: Modifier = Modifier
) {
    val (containerColor, contentColor) = when (presentation.badgeTone) {
        SessionBadgeTone.ACTIVE ->
            MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        SessionBadgeTone.COMPLETED ->
            MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        SessionBadgeTone.WARNING ->
            MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        SessionBadgeTone.ERROR ->
            MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        SessionBadgeTone.NEUTRAL ->
            MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = statusIcon(presentation.badgeTone),
                        contentDescription = null,
                        tint = contentColor
                    )
                    Text(
                        text = presentation.headline,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = contentColor
                    )
                }
                SessionStatusBadge(
                    label = presentation.badgeLabel,
                    tone = presentation.badgeTone
                )
            }

            Text(
                text = presentation.description,
                style = MaterialTheme.typography.bodySmall,
                color = contentColor
            )

            HorizontalDivider(color = contentColor.copy(alpha = 0.2f))

            Text(
                text = buildString {
                    appendLine("Session ID: ${session.id}")
                    appendLine("Contract Status: ${session.status.name}")
                    if (modeState != null) {
                        appendLine("Operating Mode: ${modeState.mode.name}")
                    }
                    appendLine("Created: ${SessionFormatters.formatTimestamp(session.createdAtEpochMillis)}")
                    appendLine("Started: ${SessionFormatters.formatTimestamp(session.startedAtEpochMillis)}")
                    if (session.finalScanRequestedAtEpochMillis != null) {
                        appendLine(
                            "Final Scan Requested: ${SessionFormatters.formatTimestamp(session.finalScanRequestedAtEpochMillis)}"
                        )
                    }
                    if (session.endedAtEpochMillis != null) {
                        appendLine("Completed: ${SessionFormatters.formatTimestamp(session.endedAtEpochMillis)}")
                    }
                    appendLine("Baseline Scan: ${session.baselineScanId ?: "Not completed"}")
                    appendLine("Final Scan: ${session.finalScanId ?: "Not completed"}")
                    append("Report ID: ${session.reportId ?: "Pending"}")
                },
                style = MaterialTheme.typography.bodySmall,
                color = contentColor
            )
        }
    }
}

/**
 * Displays per-collector [MonitoringHealth] records for a repair session (B3.5).
 */
@Composable
fun SessionCollectorHealthCard(
    healthItems: List<MonitoringHealth>,
    modifier: Modifier = Modifier
) {
    val latestPerCollector = healthItems
        .groupBy { it.collector }
        .mapValues { (_, list) -> list.maxByOrNull { it.checkedAtEpochMillis }!! }
        .values
        .sortedBy { it.collector.ordinal }

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        ),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Collector Health (${latestPerCollector.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )

            if (latestPerCollector.isEmpty()) {
                Text(
                    text = "No collector health snapshots recorded for this session yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                latestPerCollector.forEachIndexed { index, item ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = item.collector.displayName(),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = item.status.name,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Text(
                            text = "Last checked: ${SessionFormatters.formatTimestamp(item.checkedAtEpochMillis)} • Last success: ${SessionFormatters.formatTimestamp(item.lastSuccessfulCollectionAtEpochMillis)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (!item.details.isNullOrBlank()) {
                            Text(
                                text = item.details,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (index < latestPerCollector.lastIndex) {
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

/**
 * Displays recorded [MonitoringGap] records for a repair session without hiding missing intervals (B3.5).
 */
@Composable
fun SessionMonitoringGapsCard(
    gaps: List<MonitoringGap>,
    modifier: Modifier = Modifier
) {
    val sorted = gaps.sortedByDescending { it.detectedAtEpochMillis }

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        ),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Recorded Monitoring Gaps (${sorted.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )

            if (sorted.isEmpty()) {
                Text(
                    text = "No monitoring gaps recorded for this session.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                sorted.forEachIndexed { index, gap ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${gap.reason.displayName()} (${gap.collector.displayName()})",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = gap.recoveryState.name,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        Text(
                            text = "Detected: ${SessionFormatters.formatTimestamp(gap.detectedAtEpochMillis)} • ${gap.intervalKnowledge.displayName()}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (gap.startedAtEpochMillis != null || gap.endedAtEpochMillis != null) {
                            Text(
                                text = "Window: ${SessionFormatters.formatTimestamp(gap.startedAtEpochMillis)} → ${SessionFormatters.formatTimestamp(gap.endedAtEpochMillis)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (!gap.details.isNullOrBlank()) {
                            Text(
                                text = gap.details,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (index < sorted.lastIndex) {
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

/**
 * Displays frozen session scope, standby handoff metadata, and recorded [ScanRun]s (B3.5, B3.6).
 */
@Composable
fun SessionScopeAndScansCard(
    session: RepairSession,
    scans: List<ScanRun>,
    reportSummary: ReportSummary?,
    modifier: Modifier = Modifier,
    periodicScanSchedule: com.alpha.repairaudit.monitoring.scheduling.WorkScheduleSummary? = null
) {
    val orderedScans = scans.sortedByDescending { it.requestedAtEpochMillis }

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        ),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Frozen Scope & Inventory Scans",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )

            val periodicScheduleLine = when {
                session.configuration.periodicScanIntervalMinutes == null ->
                    "Baseline & Final only"
                session.status !in setOf(
                    com.alpha.repairaudit.core.model.SessionStatus.ACTIVE,
                    com.alpha.repairaudit.core.model.SessionStatus.INTERRUPTED
                ) ->
                    "Configured every ${session.configuration.periodicScanIntervalMinutes} min — Stopped (session ${session.status.name})"
                periodicScanSchedule != null &&
                    periodicScanSchedule.isScheduled &&
                    (periodicScanSchedule.scheduledSessionId == null ||
                        periodicScanSchedule.scheduledSessionId == session.id) ->
                    "Scheduled via WorkManager every ${session.configuration.periodicScanIntervalMinutes} min (${periodicScanSchedule.stateLabel})"
                periodicScanSchedule != null ->
                    "Configured every ${session.configuration.periodicScanIntervalMinutes} min — NOT scheduled (${periodicScanSchedule.stateLabel})"
                else ->
                    "Configured every ${session.configuration.periodicScanIntervalMinutes} min"
            }

            Text(
                text = buildString {
                    appendLine("Targets (${session.configuration.scanTargets.size}): " +
                        session.configuration.scanTargets.joinToString { "${it.displayName} (${it.type.displayName()})" })
                    appendLine("Watched Apps (${session.configuration.watchedApps.size}): " +
                        if (session.configuration.watchedApps.isEmpty()) "None"
                        else session.configuration.watchedApps.joinToString { it.appLabelSnapshot ?: it.packageName })
                    appendLine("Periodic Check Interval: $periodicScheduleLine")
                    append("Standby Before Session: " +
                        if (session.configuration.standbyEnabledBeforeSession) "Enabled (auto-paused during session)" else "Disabled")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (reportSummary != null) {
                HorizontalDivider()
                Text(
                    text = "Report Summary (${reportSummary.coverage.displayName()})",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "File Changes: ${reportSummary.fileChangeCount} • App Events: ${reportSummary.appActivityCount} • Monitoring Gaps: ${reportSummary.monitoringGapCount}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            HorizontalDivider()
            Text(
                text = "Recorded Scans (${orderedScans.size})",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )

            if (orderedScans.isEmpty()) {
                Text(
                    text = "No scan runs recorded yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                orderedScans.forEach { run ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${run.type.displayName()} (${run.id})",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = run.status.name,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Text(
                            text = "Items: ${run.itemCount} • Hashed: ${run.hashedCount} • Requested: ${SessionFormatters.formatTimestamp(run.requestedAtEpochMillis)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (!run.details.isNullOrBlank()) {
                            Text(
                                text = run.details,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Explicit B3.6 completion confirmation dialog explaining that finishing stops collection
 * and triggers the final file scan and report generation workflow via Member A's controller.
 */
@Composable
fun FinishSessionConfirmationDialog(
    sessionId: String,
    isInterrupted: Boolean,
    standbyEnabledBeforeSession: Boolean,
    onConfirmFinish: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Finish Repair Session?",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Finishing session $sessionId will stop ongoing full-mode monitoring and request the final SHA-256 file scan across your frozen targets so comparison and audit report generation can run.",
                    style = MaterialTheme.typography.bodyMedium
                )
                if (isInterrupted) {
                    Text(
                        text = "Note: Because monitoring experienced an interruption, recorded monitoring gaps remain preserved in the final report.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                }
                Text(
                    text = if (standbyEnabledBeforeSession) {
                        "Full mode remains active during final scan and report processing; Lightweight Standby will be reconciled automatically once completion finishes."
                    } else {
                        "Full mode remains active during final scan and report processing until completion finishes."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirmFinish,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary
                )
            ) {
                Text("Finish & Run Final Scan")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Keep Monitoring")
            }
        }
    )
}

@Composable
private fun badgeColors(tone: SessionBadgeTone): Pair<Color, Color> = when (tone) {
    SessionBadgeTone.ACTIVE ->
        MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
    SessionBadgeTone.COMPLETED ->
        MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
    SessionBadgeTone.WARNING ->
        MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
    SessionBadgeTone.ERROR ->
        MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
    SessionBadgeTone.NEUTRAL ->
        MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
}

private fun statusIcon(tone: SessionBadgeTone): ImageVector = when (tone) {
    SessionBadgeTone.ACTIVE -> Icons.Default.PlayCircle
    SessionBadgeTone.COMPLETED -> Icons.Default.CheckCircle
    SessionBadgeTone.WARNING -> Icons.Default.WarningAmber
    SessionBadgeTone.ERROR -> Icons.Default.ErrorOutline
    SessionBadgeTone.NEUTRAL -> Icons.Default.HourglassTop
}
