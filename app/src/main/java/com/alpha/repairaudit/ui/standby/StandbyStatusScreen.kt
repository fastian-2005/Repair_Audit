package com.alpha.repairaudit.ui.standby

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.alpha.repairaudit.core.model.CollectorType
import com.alpha.repairaudit.core.model.GapIntervalKnowledge
import com.alpha.repairaudit.core.model.GapReason
import com.alpha.repairaudit.core.model.GapRecoveryState
import com.alpha.repairaudit.core.model.MonitoringStatus
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.ui.standby.StandbyFormatters.displayName
import com.alpha.repairaudit.ui.theme.RepairAuditTheme

/**
 * Stateful Standby Status screen (B3.2).
 */
@Composable
fun StandbyStatusScreen(
    viewModel: StandbyViewModel,
    onOpenStandbySettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsState()

    StandbyStatusContent(
        uiState = uiState,
        onOpenStandbySettings = onOpenStandbySettings,
        modifier = modifier
    )
}

/**
 * Stateless Standby Status UI (B3.2) displaying enabled/paused/disabled state, latest successful
 * collection time, actual collection delays, recorded monitoring gaps, and non-real-time disclosures.
 */
@Composable
fun StandbyStatusContent(
    uiState: StandbyUiState,
    onOpenStandbySettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "Lightweight Standby Status",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )

        StandbyStateSummaryCard(uiState = uiState)

        // Explicit non-real-time disclosure required by B3.2
        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top
            ) {
                Icon(
                    imageVector = Icons.Default.WarningAmber,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Periodic Background Execution — Not Real-Time",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Text(
                        text = "Lightweight standby relies on periodic WorkManager scheduling rather than continuous real-time tracking. Doze mode, battery optimization, and OEM restrictions can delay runs or create unrecorded intervals.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }
        }

        // Latest successful collection time & current lag
        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Schedule,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Latest Successful Collection",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                if (uiState.latestSuccessfulCollectionAtEpochMillis != null) {
                    Text(
                        text = StandbyFormatters.formatTimestamp(uiState.latestSuccessfulCollectionAtEpochMillis),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium
                    )
                    if (uiState.currentLagSinceLastSuccessMillis != null) {
                        Text(
                            text = "Time elapsed since last success: ${StandbyFormatters.formatDuration(uiState.currentLagSinceLastSuccessMillis)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    Text(
                        text = "No successful standby collection recorded yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (uiState.latestHealthCheckAtEpochMillis != null) {
                    Text(
                        text = "Last health check: ${StandbyFormatters.formatTimestamp(uiState.latestHealthCheckAtEpochMillis)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Actual collection delays
        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Actual Collection Delays",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                if (uiState.delayObservations.isEmpty()) {
                    Text(
                        text = "No collection delays recorded yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Text(
                        text = "Max observed delay: ${StandbyFormatters.formatDuration(uiState.maxRecordedDelayMillis)}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    uiState.delayObservations.take(5).forEach { delayItem ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = delayItem.sourceLabel,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = StandbyFormatters.formatDuration(delayItem.delayMillis),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }

        // Collector health breakdown
        if (uiState.collectorHealthItems.isNotEmpty()) {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Collector Health",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    uiState.collectorHealthItems.forEachIndexed { index, item ->
                        if (index > 0) HorizontalDivider()
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = item.collector.displayName(),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = item.status.name,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Text(
                                text = "Last success: ${StandbyFormatters.formatTimestamp(item.lastSuccessfulCollectionAtEpochMillis)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (item.observedDelayMillis != null) {
                                Text(
                                    text = "Delay at check: ${StandbyFormatters.formatDuration(item.observedDelayMillis)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (!item.details.isNullOrBlank()) {
                                Text(
                                    text = item.details,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }

        // Recorded monitoring gaps
        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Recorded Monitoring Gaps (${uiState.gaps.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                if (uiState.gaps.isEmpty()) {
                    Text(
                        text = "No standby monitoring gaps have been recorded.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    uiState.gaps.forEachIndexed { index, gap ->
                        if (index > 0) HorizontalDivider()
                        StandbyGapRow(gap = gap)
                    }
                }
            }
        }

        Button(
            onClick = onOpenStandbySettings,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Manage Standby Settings")
        }
    }
}

@Composable
private fun StandbyGapRow(gap: StandbyGapItem) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = gap.reason.displayName(),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            Surface(
                color = MaterialTheme.colorScheme.tertiaryContainer,
                shape = RoundedCornerShape(6.dp)
            ) {
                Text(
                    text = gap.recoveryState.name,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                )
            }
        }
        Text(
            text = "${gap.collector.displayName()} • Detected ${StandbyFormatters.formatTimestamp(gap.detectedAtEpochMillis)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        val intervalLine = when (gap.intervalKnowledge) {
            GapIntervalKnowledge.EXACT,
            GapIntervalKnowledge.ESTIMATED ->
                "${gap.intervalKnowledge.name}: ${StandbyFormatters.formatTimestamp(gap.startedAtEpochMillis)} → ${StandbyFormatters.formatTimestamp(gap.endedAtEpochMillis)} (Duration: ${StandbyFormatters.formatDuration(gap.durationMillis)})"
            GapIntervalKnowledge.OPEN_OR_END_UNKNOWN ->
                "Open / end unknown since ${StandbyFormatters.formatTimestamp(gap.startedAtEpochMillis)}"
            GapIntervalKnowledge.UNKNOWN ->
                "Interruption interval unknown (missed observations are never fabricated)"
        }
        Text(
            text = intervalLine,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (!gap.details.isNullOrBlank()) {
            Text(
                text = gap.details,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun StandbyStatusPreview() {
    RepairAuditTheme {
        StandbyStatusContent(
            uiState = StandbyUiState(
                isLoading = false,
                displayState = StandbyDisplayState.PAUSED,
                pauseReason = StandbyPauseReason.SYSTEM_PAUSED,
                operatingMode = OperatingMode.LIGHTWEIGHT_STANDBY,
                standbyPreferenceEnabled = true,
                latestSuccessfulCollectionAtEpochMillis = 1_735_689_600_000L,
                currentLagSinceLastSuccessMillis = 1_320_000L,
                maxRecordedDelayMillis = 1_080_000L,
                delayObservations = listOf(
                    StandbyDelayObservation("SYSTEM_DELAYED_WORK (USAGE)", 1_080_000L, 1_735_689_600_000L)
                ),
                collectorHealthItems = listOf(
                    StandbyCollectorHealthItem(
                        collector = CollectorType.USAGE,
                        status = MonitoringStatus.PAUSED_BY_SYSTEM,
                        checkedAtEpochMillis = 1_735_690_680_000L,
                        lastSuccessfulCollectionAtEpochMillis = 1_735_689_600_000L,
                        observedDelayMillis = 1_080_000L,
                        details = "Deferred by battery Doze window."
                    )
                ),
                gaps = listOf(
                    StandbyGapItem(
                        id = "gap-1",
                        collector = CollectorType.USAGE,
                        reason = GapReason.SYSTEM_DELAYED_WORK,
                        recoveryState = GapRecoveryState.RECOVERED,
                        intervalKnowledge = GapIntervalKnowledge.ESTIMATED,
                        startedAtEpochMillis = 1_735_689_600_000L,
                        endedAtEpochMillis = 1_735_690_680_000L,
                        detectedAtEpochMillis = 1_735_690_680_000L,
                        durationMillis = 1_080_000L,
                        details = "Periodic job delayed by 18 minutes."
                    )
                )
            ),
            onOpenStandbySettings = {}
        )
    }
}
