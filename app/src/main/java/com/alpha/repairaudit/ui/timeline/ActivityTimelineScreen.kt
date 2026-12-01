package com.alpha.repairaudit.ui.timeline

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.alpha.repairaudit.core.model.AppActivityType
import com.alpha.repairaudit.core.model.CollectorType
import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.EvidenceSource
import com.alpha.repairaudit.core.model.GapIntervalKnowledge
import com.alpha.repairaudit.core.model.GapReason
import com.alpha.repairaudit.core.model.GapRecoveryState
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.UsbConnectionState
import com.alpha.repairaudit.ui.evidence.EvidenceClassificationBadge
import com.alpha.repairaudit.ui.sessions.SessionFormatters
import com.alpha.repairaudit.ui.sessions.SessionFormatters.displayName
import com.alpha.repairaudit.ui.theme.RepairAuditTheme

/**
 * Stateful Activity Timeline screen (B8.2).
 */
@Composable
fun ActivityTimelineScreen(
    sessionId: String?,
    viewModel: ActivityTimelineViewModel,
    modifier: Modifier = Modifier
) {
    LaunchedEffect(sessionId) {
        viewModel.loadSession(sessionId)
    }

    val uiState by viewModel.uiState.collectAsState()

    ActivityTimelineContent(
        uiState = uiState,
        onSelectScope = viewModel::selectScope,
        onSelectFilter = viewModel::onSelectFilter,
        onToggleSortOrder = viewModel::onToggleSortOrder,
        onTogglePreSessionStandbyContext = viewModel::onTogglePreSessionStandbyContext,
        modifier = modifier
    )
}

/**
 * Stateless Activity Timeline UI (B8.2, B8.5, B8.7).
 */
@Composable
fun ActivityTimelineContent(
    uiState: ActivityTimelineUiState,
    onSelectScope: (TimelineScopeOption) -> Unit,
    onSelectFilter: (TimelineFilter) -> Unit,
    onToggleSortOrder: () -> Unit,
    modifier: Modifier = Modifier,
    onTogglePreSessionStandbyContext: () -> Unit = {}
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Activity Timeline",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            OutlinedButton(onClick = onToggleSortOrder, shape = RoundedCornerShape(10.dp)) {
                Text(if (uiState.newestFirst) "Newest First" else "Oldest First")
            }
        }

        if (!uiState.errorMessage.isNullOrBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = uiState.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }

        if (uiState.isLoading) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Text("Loading activity timeline...", style = MaterialTheme.typography.bodyMedium)
            }
            return@Column
        }

        // Scope selector
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TimelineScopeOption.entries.forEach { option ->
                val enabled = option == TimelineScopeOption.SESSION || uiState.canSwitchToStandby
                FilterChip(
                    selected = uiState.selectedScope == option,
                    onClick = { onSelectScope(option) },
                    enabled = enabled,
                    label = {
                        Text(
                            if (option == TimelineScopeOption.SESSION && uiState.activeSession != null) {
                                "Session (${uiState.activeSession.id.take(10)})"
                            } else {
                                option.label
                            }
                        )
                    }
                )
            }
        }

        // Filter bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TimelineFilter.entries.forEach { filter ->
                FilterChip(
                    selected = uiState.selectedFilter == filter,
                    onClick = { onSelectFilter(filter) },
                    label = { Text(filter.label) }
                )
            }
        }

        // Summary & Screen/Keyguard + USB honest capabilities card
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "Apps: ${uiState.appActivityCount} | Screen/Keyguard: ${uiState.screenKeyguardCount} | USB: ${uiState.usbObservationCount} | Gaps: ${uiState.gapCount}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = if (uiState.hasScreenKeyguardObservations) {
                        "Screen interactive & keyguard observations supplied by UsageEvents are included below."
                    } else {
                        "No screen/keyguard platform events are present in this scope yet (Android only reports them when exposed by UsageEvents and Usage Access is granted)."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "USB signals indicate attachment/charging/transfer-capability state only; exact files transferred over USB/MTP cannot be identified.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Standby vs Full-Session Separation Banner & Optional Pre-Session Context (B8.7)
        if (uiState.selectedScope == TimelineScopeOption.STANDBY) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Lightweight Standby History Only — Stored and displayed separately from Full Repair-Session evidence windows.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(12.dp)
                )
            }
        } else if (uiState.activeSession != null) {
            PreSessionStandbyContextCard(
                sessionWindowStartEpochMillis = uiState.sessionWindowStartEpochMillis,
                standbyEntries = uiState.preSessionStandbyEntries,
                expanded = uiState.showPreSessionStandbyContext,
                onToggleExpand = onTogglePreSessionStandbyContext
            )
        }

        if (uiState.filteredEntries.isEmpty()) {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "No Matching Timeline Records",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "No activity events, USB signals, or monitoring gaps were recorded for the selected scope and filter.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(
                    items = uiState.filteredEntries,
                    key = { "${it::class.java.simpleName}-${it.id}" }
                ) { entry ->
                    when (entry) {
                        is TimelineEntry.PackageEvent -> Card {
                            Column(Modifier.padding(16.dp)) {
                                val e = entry.event
                                Text("${e.type}: ${(e.after ?: e.before)?.appLabel ?: e.packageName}")
                                Text(e.packageName)
                                Text("Version: ${e.before?.versionName ?: "unknown"}/${e.before?.versionCode ?: "unknown"} -> ${e.after?.versionName ?: "unknown"}/${e.after?.versionCode ?: "unknown"}")
                                Text("${e.classification} | ${if (e.eventAtEpochMillis == null) "Event time unknown; comparison at" else "Broadcast received at"} ${SessionFormatters.formatTimestamp(entry.timestampEpochMillis)}")
                            }
                        }
                        is TimelineEntry.AppEvent -> AppActivityCard(entry = entry)
                        is TimelineEntry.UsbEvent -> UsbObservationCard(entry = entry)
                        is TimelineEntry.GapEvent -> TimelineGapCard(entry = entry)
                    }
                }
            }
        }
    }
}

@Composable
private fun AppActivityCard(entry: TimelineEntry.AppEvent) {
    val containerColor = if (entry.isScreenOrKeyguardEvent) {
        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
    }

    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = entry.appLabel,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (entry.isScreenOrKeyguardEvent) {
                        MaterialTheme.colorScheme.secondary
                    } else {
                        MaterialTheme.colorScheme.primary
                    }
                ) {
                    Text(
                        text = entry.eventTypeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (entry.isScreenOrKeyguardEvent) {
                            MaterialTheme.colorScheme.onSecondary
                        } else {
                            MaterialTheme.colorScheme.onPrimary
                        },
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            Text(
                text = "Package: ${entry.packageName} | Type: ${entry.eventType.name}${entry.platformEventType?.let { " (platform=$it)" } ?: ""}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "Event Time: ${SessionFormatters.formatTimestamp(entry.timestampEpochMillis)} | Collected: ${SessionFormatters.formatTimestamp(entry.collectedAtEpochMillis)}",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = "${entry.classification.name} • ${if (entry.wasWatched) "Watched App" else "Unwatched / System"} • ${entry.source.name}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            EvidenceClassificationBadge(classification = entry.classification, compact = true)
        }
    }
}

@Composable
private fun UsbObservationCard(entry: TimelineEntry.UsbEvent) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                EvidenceClassificationBadge(classification = entry.classification, compact = true)
            }
            Text(
                text = "Observed: ${SessionFormatters.formatTimestamp(entry.timestampEpochMillis)} | Collected: ${SessionFormatters.formatTimestamp(entry.collectedAtEpochMillis)}",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium
            )
            Text("Experimental modes: ${entry.modeCapability}. MTP/PTP are detected modes, not proof that files were copied.")
            Text("Configured: ${entry.configured ?: "Unknown"} | ADB: ${entry.adbEnabled ?: "Unknown"} | MTP: ${entry.mtpEnabled ?: "Unknown"} | PTP: ${entry.ptpEnabled ?: "Unknown"}")
            val flags = listOfNotNull(
                entry.usbPowerPresent?.let { "Power: ${if (it) "Present" else "Absent"}" },
                entry.mtpEnabled?.let { "Experimental MTP flag: ${if (it) "True" else "False"}" },
                entry.ptpEnabled?.let { "Experimental PTP flag: ${if (it) "True" else "False"}" }
            ).joinToString(" | ")
            if (flags.isNotBlank()) {
                Text(
                    text = flags,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!entry.details.isNullOrBlank()) {
                Text(
                    text = entry.details,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun TimelineGapCard(entry: TimelineEntry.GapEvent) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Monitoring Gap: ${entry.reason.displayName()} (${entry.collector.displayName()})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.weight(1f)
                )
                EvidenceClassificationBadge(
                    classification = EvidenceClassification.UNAVAILABLE,
                    compact = true
                )
            }
            Text(
                text = "Time: ${SessionFormatters.formatTimestamp(entry.timestampEpochMillis)} | End: ${SessionFormatters.formatTimestamp(entry.endedAtEpochMillis)} | ${entry.intervalKnowledge.displayName()}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            Text(
                text = "Recovery State: ${entry.recoveryState.name}${entry.details?.let { " — $it" } ?: ""}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
        }
    }
}

@Composable
private fun PreSessionStandbyContextCard(
    sessionWindowStartEpochMillis: Long?,
    standbyEntries: List<TimelineEntry>,
    expanded: Boolean,
    onToggleExpand: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Pre-Session Standby Context (${standbyEntries.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Lightweight standby records before ${SessionFormatters.formatTimestamp(sessionWindowStartEpochMillis)} — excluded from the repair-session evidence window.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (standbyEntries.isNotEmpty()) {
                    OutlinedButton(onClick = onToggleExpand, shape = RoundedCornerShape(8.dp)) {
                        Text(if (expanded) "Hide" else "Show")
                    }
                }
            }
            if (expanded && standbyEntries.isNotEmpty()) {
                standbyEntries.take(10).forEach { entry ->
                    val label = when (entry) {
                        is TimelineEntry.PackageEvent -> entry.event.type.name
                        is TimelineEntry.AppEvent -> "${entry.appLabel} — ${entry.eventTypeLabel}"
                        is TimelineEntry.UsbEvent -> entry.title
                        is TimelineEntry.GapEvent -> "Standby Gap: ${entry.reason.displayName()}"
                    }
                    Text(
                        text = "• [STANDBY CONTEXT] $label (${SessionFormatters.formatTimestamp(entry.timestampEpochMillis)})",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ActivityTimelinePreview() {
    RepairAuditTheme {
        ActivityTimelineContent(
            uiState = ActivityTimelineUiState(
                isLoading = false,
                selectedScope = TimelineScopeOption.SESSION,
                operatingMode = OperatingMode.FULL_REPAIR_SESSION,
                appActivityCount = 1,
                screenKeyguardCount = 1,
                usbObservationCount = 1,
                gapCount = 1,
                filteredEntries = listOf(
                    TimelineEntry.AppEvent(
                        id = "e1",
                        timestampEpochMillis = 1_735_690_010_000L,
                        collectedAtEpochMillis = 1_735_690_015_000L,
                        packageName = "com.android.settings",
                        appLabel = "Settings",
                        eventType = AppActivityType.FOREGROUND,
                        eventTypeLabel = "Moved to Foreground",
                        platformEventType = ActivityTimelineViewModel.PLATFORM_EVENT_ACTIVITY_RESUMED,
                        isScreenOrKeyguardEvent = false,
                        wasWatched = true,
                        source = EvidenceSource.USAGE_STATS_EVENTS,
                        classification = EvidenceClassification.OBSERVED
                    ),
                    TimelineEntry.AppEvent(
                        id = "e2",
                        timestampEpochMillis = 1_735_690_005_000L,
                        collectedAtEpochMillis = 1_735_690_015_000L,
                        packageName = "android",
                        appLabel = "Android System (Screen / Keyguard)",
                        eventType = AppActivityType.OTHER,
                        eventTypeLabel = "Keyguard Hidden (Unlocked)",
                        platformEventType = ActivityTimelineViewModel.PLATFORM_EVENT_KEYGUARD_HIDDEN,
                        isScreenOrKeyguardEvent = true,
                        wasWatched = false,
                        source = EvidenceSource.USAGE_STATS_EVENTS,
                        classification = EvidenceClassification.OBSERVED
                    ),
                    TimelineEntry.UsbEvent(
                        id = "u1",
                        timestampEpochMillis = 1_735_690_002_000L,
                        collectedAtEpochMillis = 1_735_690_003_000L,
                        connectionState = UsbConnectionState.CONNECTION_SIGNAL,
                        title = "USB Connection Signal",
                        usbPowerPresent = true,
                        mtpEnabled = null,
                        ptpEnabled = null,
                        classification = EvidenceClassification.OBSERVED,
                        details = "Charger or host cable connected"
                    ),
                    TimelineEntry.GapEvent(
                        id = "g1",
                        timestampEpochMillis = 1_735_689_900_000L,
                        collector = CollectorType.USAGE,
                        reason = GapReason.SYSTEM_DELAYED_WORK,
                        recoveryState = GapRecoveryState.RECOVERED,
                        intervalKnowledge = GapIntervalKnowledge.ESTIMATED,
                        startedAtEpochMillis = 1_735_689_800_000L,
                        endedAtEpochMillis = 1_735_689_900_000L,
                        details = "Background check delayed by Doze."
                    )
                )
            ),
            onSelectScope = {},
            onSelectFilter = {},
            onToggleSortOrder = {}
        )
    }
}
