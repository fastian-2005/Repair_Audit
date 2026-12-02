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
                        text = com.alpha.repairaudit.ui.components.consumerCopy(presentation.headline),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = contentColor
                    )
                }
                SessionStatusBadge(
                    label = com.alpha.repairaudit.ui.components.consumerCopy(presentation.badgeLabel),
                    tone = presentation.badgeTone
                )
            }

            Text(
                text = com.alpha.repairaudit.ui.components.consumerCopy(presentation.description),
                style = MaterialTheme.typography.bodySmall,
                color = contentColor
            )

            HorizontalDivider(color = contentColor.copy(alpha = 0.2f))

            Text(
                text = buildString {
                    appendLine("Started: ${SessionFormatters.formatTimestamp(session.startedAtEpochMillis ?: session.createdAtEpochMillis)}")
                    session.endedAtEpochMillis?.let {
                        appendLine("Finished: ${SessionFormatters.formatTimestamp(it)}")
                    }
                    modeState?.let {
                        append("Phone checks: ${com.alpha.repairaudit.ui.components.friendlyStatus(it.mode.name)}")
                    }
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
    com.alpha.repairaudit.ui.components.ReviewSection("Detailed check status") {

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
                text = "Check status (${latestPerCollector.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )

            if (latestPerCollector.isEmpty()) {
                Text(
                    text = "No check health snapshots recorded for this session yet.",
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
                                text = com.alpha.repairaudit.ui.components.consumerCopy(item.collector.displayName()),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = com.alpha.repairaudit.ui.components.friendlyStatus(item.status.name),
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
                    }
                    if (index < latestPerCollector.lastIndex) {
                        HorizontalDivider()
                    }
                }
            }
        }
    }
    }
}

@Composable
fun SessionMonitoringGapsCard(
    gaps: List<MonitoringGap>,
    modifier: Modifier = Modifier
) {
    com.alpha.repairaudit.ui.components.ReviewSection("Missed activity details") {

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
                text = "Recorded Missed activity (${sorted.size})",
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
                                text = "${com.alpha.repairaudit.ui.components.consumerCopy(gap.reason.displayName())} · ${com.alpha.repairaudit.ui.components.consumerCopy(gap.collector.displayName())}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = com.alpha.repairaudit.ui.components.friendlyStatus(gap.recoveryState.name),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        Text(
                            text = "Noticed: ${SessionFormatters.formatTimestamp(gap.detectedAtEpochMillis)} • ${com.alpha.repairaudit.ui.components.consumerCopy(gap.intervalKnowledge.displayName())}",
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
                    }
                    if (index < sorted.lastIndex) {
                        HorizontalDivider()
                    }
                }
            }
        }
    }
    }
}

@Composable
fun SessionScopeAndScansCard(
    session: RepairSession,
    scans: List<ScanRun>,
    reportSummary: ReportSummary?,
    modifier: Modifier = Modifier,
    periodicScanSchedule: com.alpha.repairaudit.monitoring.scheduling.WorkScheduleSummary? = null
) {
    com.alpha.repairaudit.ui.components.ReviewSection("Selected files and check history") {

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
                text = "Selected files and file checks",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )

            val periodicScheduleLine = when {
                session.configuration.periodicScanIntervalMinutes == null ->
                    "Starting check & Final only"
                session.status !in setOf(
                    com.alpha.repairaudit.core.model.SessionStatus.ACTIVE,
                    com.alpha.repairaudit.core.model.SessionStatus.INTERRUPTED
                ) ->
                    "Repeat check every ${session.configuration.periodicScanIntervalMinutes} minutes — stopped"
                periodicScanSchedule != null &&
                    periodicScanSchedule.isScheduled &&
                    (periodicScanSchedule.scheduledSessionId == null ||
                        periodicScanSchedule.scheduledSessionId == session.id) ->
                    "Repeat check every ${session.configuration.periodicScanIntervalMinutes} minutes"
                periodicScanSchedule != null ->
                    "Repeat check not running"
                else ->
                    "Repeat check every ${session.configuration.periodicScanIntervalMinutes} minutes"
            }

            Text(
                text = buildString {
                    appendLine("Folders and items (${session.configuration.scanTargets.size}): " +
                        session.configuration.scanTargets.joinToString {
                            com.alpha.repairaudit.ui.components.consumerCopy(it.displayName)
                        })
                    appendLine("Selected apps (${session.configuration.watchedApps.size}): " +
                        if (session.configuration.watchedApps.isEmpty()) "None"
                        else session.configuration.watchedApps.joinToString {
                            com.alpha.repairaudit.ui.components.friendlyAppName(it.appLabelSnapshot, it.packageName)
                        })
                    appendLine("Repeat check: $periodicScheduleLine")
                    append("Background checks before repair: " +
                        if (session.configuration.standbyEnabledBeforeSession) "On (paused during repair)" else "Off")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (reportSummary != null) {
                HorizontalDivider()
                Text(
                    text = "Report Summary (${com.alpha.repairaudit.ui.components.consumerCopy(reportSummary.coverage.displayName())})",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "File changes: ${reportSummary.fileChangeCount} • App activity: ${reportSummary.appActivityCount} • Missed checks: ${reportSummary.monitoringGapCount}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            HorizontalDivider()
            Text(
                text = "Recorded file checks (${orderedScans.size})",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )

            if (orderedScans.isEmpty()) {
                Text(
                    text = "No file checks recorded yet.",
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
                                text = run.type.displayName(),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = com.alpha.repairaudit.ui.components.friendlyStatus(run.status.name),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Text(
                            text = "Items checked: ${run.itemCount} • Checked: ${SessionFormatters.formatTimestamp(run.requestedAtEpochMillis)}",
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
                    text = "Finishing this repair check will stop activity recording and compare your selected files to prepare the report.",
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
                        "The app will finish checking your files and prepare the report. Background checks will then return to their earlier setting."
                    } else {
                        "The app will finish checking your files and prepare the report."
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
                Text("Finish repair check")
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
