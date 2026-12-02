package com.alpha.repairaudit.ui.health

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import com.alpha.repairaudit.core.model.CapabilityId
import com.alpha.repairaudit.core.model.CapabilityStatus
import com.alpha.repairaudit.core.model.CollectorType
import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.GapIntervalKnowledge
import com.alpha.repairaudit.core.model.GapReason
import com.alpha.repairaudit.core.model.GapRecoveryState
import com.alpha.repairaudit.core.model.MonitoringStatus
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.OperatingModeState
import com.alpha.repairaudit.ui.evidence.EvidenceClassificationBadge
import com.alpha.repairaudit.ui.permissions.PermissionResolutionAction
import com.alpha.repairaudit.ui.sessions.SessionFormatters.displayName
import com.alpha.repairaudit.ui.standby.StandbyFormatters
import com.alpha.repairaudit.ui.theme.RepairAuditTheme

/**
 * Stateful Monitoring Health screen (B8.4).
 */
@Composable
fun MonitoringHealthScreen(
    sessionId: String?,
    viewModel: MonitoringHealthViewModel,
    onOpenPermissionReadiness: () -> Unit,
    onOpenUsageAccess: () -> Unit,
    onOpenSafFolders: () -> Unit,
    onOpenMediaStoreAccess: () -> Unit,
    modifier: Modifier = Modifier
) {
    LaunchedEffect(sessionId) {
        viewModel.loadSession(sessionId)
        viewModel.refresh()
    }

    val uiState by viewModel.uiState.collectAsState()

    MonitoringHealthContent(
        uiState = uiState,
        onSelectScope = viewModel::selectScope,
        onRefresh = viewModel::refresh,
        onRunManualRecovery = viewModel::onRunManualRecovery,
        onResolvePermission = { action ->
            when (action) {
                PermissionResolutionAction.OPEN_USAGE_ACCESS -> onOpenUsageAccess()
                PermissionResolutionAction.OPEN_SAF_FOLDERS -> onOpenSafFolders()
                PermissionResolutionAction.OPEN_MEDIASTORE_SCOPE -> onOpenMediaStoreAccess()
                PermissionResolutionAction.REQUEST_NOTIFICATIONS,
                PermissionResolutionAction.OPEN_BATTERY_SETTINGS,
                PermissionResolutionAction.OPEN_APP_SETTINGS,
                PermissionResolutionAction.NONE -> onOpenPermissionReadiness()
            }
        },
        onOpenPermissionReadiness = onOpenPermissionReadiness,
        modifier = modifier
    )
}

/**
 * Stateless Monitoring Health UI (B8.4).
 */
@Composable
fun MonitoringHealthContent(
    uiState: MonitoringHealthUiState,
    onSelectScope: (MonitoringHealthScope) -> Unit,
    onRefresh: () -> Unit,
    onRunManualRecovery: () -> Unit,
    onResolvePermission: (PermissionResolutionAction) -> Unit,
    onOpenPermissionReadiness: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Check status",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            OutlinedButton(onClick = onRefresh, shape = RoundedCornerShape(10.dp)) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Refresh",
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Refresh")
            }
        }

        if (!uiState.statusMessage.isNullOrBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = com.alpha.repairaudit.ui.components.consumerCopy(uiState.statusMessage),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }

        if (!uiState.errorMessage.isNullOrBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = com.alpha.repairaudit.ui.components.consumerCopy(uiState.errorMessage),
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
                Text("Checking that everything is working...", style = MaterialTheme.typography.bodyMedium)
            }
            return@Column
        }

        // Scope switcher when not pinned to an explicit session route
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MonitoringHealthScope.entries.forEach { scopeOption ->
                val enabled = scopeOption == MonitoringHealthScope.SESSION || uiState.canSwitchToStandby
                FilterChip(
                    selected = uiState.selectedScope == scopeOption,
                    onClick = { onSelectScope(scopeOption) },
                    enabled = enabled,
                    label = {
                        Text(
                            if (scopeOption == MonitoringHealthScope.SESSION && uiState.activeSessionId != null) {
                                "This repair check"
                            } else {
                                scopeOption.label
                            }
                        )
                    }
                )
            }
        }

        // Clear disclosure banner: when & why the app could NOT observe activity
        ObservabilityBannerCard(uiState = uiState)

        // Mode & timing overview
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
                    text = "Current checks",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Phone checks: ${com.alpha.repairaudit.ui.components.friendlyStatus(uiState.operatingModeState.mode.name)} · Background checks: ${if (uiState.standbyEnabled) "On" else "Off"}",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium
                )
                uiState.targetSession?.let { session ->
                    Text(
                        text = "Repair check: ${com.alpha.repairaudit.ui.components.friendlyStatus(session.status.name)}",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Text(
                    text = "Last check: ${StandbyFormatters.formatTimestamp(uiState.latestHealthCheckAtEpochMillis)}",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    text = "Last completed check: ${StandbyFormatters.formatTimestamp(uiState.latestSuccessfulCollectionAtEpochMillis)}",
                    style = MaterialTheme.typography.bodySmall
                )
                uiState.currentElapsedSinceSuccessMillis?.let { elapsed ->
                    Text(
                        text = "Time since last check: ${StandbyFormatters.formatDuration(elapsed)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
                Button(
                    onClick = onRunManualRecovery,
                    enabled = !uiState.isRecovering,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (uiState.isRecovering) "Trying again..." else "Try checks again")
                }
            }
        }

        // Unavailable & Active Collectors
        CollectorsCard(
            collectorItems = uiState.collectorItems,
            unavailableCount = uiState.unavailableCollectors.size
        )

        // Permission Losses & Restrictions
        PermissionLossesCard(
            losses = uiState.permissionLosses,
            onResolvePermission = onResolvePermission,
            onOpenPermissionReadiness = onOpenPermissionReadiness
        )

        // Collection Delays
        CollectionDelaysCard(delays = uiState.collectionDelays)

        // Monitoring Gaps
        MonitoringGapsCard(gaps = uiState.monitoringGaps)
    }
}

@Composable
private fun ObservabilityBannerCard(uiState: MonitoringHealthUiState) {
    val containerColor = if (uiState.canObserveFullActivity) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
    } else {
        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.75f)
    }
    val contentColor = if (uiState.canObserveFullActivity) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onErrorContainer
    }

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor),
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
                    imageVector = if (uiState.canObserveFullActivity) Icons.Default.CheckCircle else Icons.Default.WarningAmber,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = com.alpha.repairaudit.ui.components.consumerCopy(uiState.unobservableHeadline),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = contentColor
                )
            }

            if (uiState.unobservableReasons.isEmpty()) {
                Text(
                    text = "All selected checks are ready. No missing times were filled in.",
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor
                )
            } else {
                Text(
                    text = "Times when the app could not record activity:",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = contentColor
                )
                uiState.unobservableReasons.forEach { reason ->
                    Text(
                        text = "• ${com.alpha.repairaudit.ui.components.consumerCopy(reason)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = contentColor
                    )
                }
            }
        }
    }
}

@Composable
private fun CollectorsCard(
    collectorItems: List<CollectorHealthDisplayItem>,
    unavailableCount: Int
) {
    com.alpha.repairaudit.ui.components.ReviewSection("Detailed check status") {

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
                text = "Checks (${collectorItems.size - unavailableCount} working, $unavailableCount unavailable)",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            collectorItems.forEachIndexed { idx, item ->
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = com.alpha.repairaudit.ui.components.consumerCopy(item.collector.displayName()),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        if (item.isUnavailable) {
                            EvidenceClassificationBadge(
                                classification = EvidenceClassification.UNAVAILABLE,
                                compact = true
                            )
                        } else {
                            EvidenceClassificationBadge(
                                classification = EvidenceClassification.OBSERVED,
                                compact = true
                            )
                        }
                    }
                    Text(
                        text = "Checked: ${StandbyFormatters.formatTimestamp(item.checkedAtEpochMillis)} | Last Success: ${StandbyFormatters.formatTimestamp(item.lastSuccessfulCollectionAtEpochMillis)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (idx < collectorItems.lastIndex) {
                    HorizontalDivider()
                }
            }
        }
    }
    }
}

@Composable
private fun PermissionLossesCard(
    losses: List<PermissionLossNotice>,
    onResolvePermission: (PermissionResolutionAction) -> Unit,
    onOpenPermissionReadiness: () -> Unit
) {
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
                text = "Access changes (${losses.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            if (losses.isEmpty()) {
                Text(
                    text = "No missing access found.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                losses.forEachIndexed { idx, loss ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "• ${com.alpha.repairaudit.ui.components.consumerCopy(loss.title)} · ${com.alpha.repairaudit.ui.components.friendlyStatus(loss.currentStatus.name)}${if (loss.lostSinceBaseline) " · Access changed since the start" else ""}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.error
                        )
                        Text(
                            text = if (loss.lostSinceBaseline) {
                                "This access was available when the repair check began, but is no longer available."
                            } else {
                                "This access is needed for the selected check."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (loss.resolutionAction != PermissionResolutionAction.NONE) {
                            OutlinedButton(
                                onClick = { onResolvePermission(loss.resolutionAction) },
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text("Restore access")
                            }
                        }
                    }
                    if (idx < losses.lastIndex) {
                        HorizontalDivider()
                    }
                }
            }

            OutlinedButton(
                onClick = onOpenPermissionReadiness,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Review phone access")
            }
        }
    }
}

@Composable
private fun CollectionDelaysCard(delays: List<CollectionDelayItem>) {
    com.alpha.repairaudit.ui.components.ReviewSection("Check delays") {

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
                text = "Late checks (${delays.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            if (delays.isEmpty()) {
                Text(
                    text = "No late checks were recorded.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                delays.forEach { delay ->
                    Text(
                        text = "• ${com.alpha.repairaudit.ui.components.consumerCopy(delay.sourceLabel)} was late by ${StandbyFormatters.formatDuration(delay.delayMillis)}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
    }
}

@Composable
private fun MonitoringGapsCard(gaps: List<MonitoringGapDisplayItem>) {
    com.alpha.repairaudit.ui.components.ReviewSection("Missed activity details") {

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
                text = "Missed checks (${gaps.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            if (gaps.isEmpty()) {
                Text(
                    text = "No missed checks were recorded.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                gaps.forEachIndexed { idx, gap ->
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "• ${com.alpha.repairaudit.ui.components.consumerCopy(gap.reason.displayName())} · ${com.alpha.repairaudit.ui.components.friendlyStatus(gap.recoveryState.name)}",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )
                            EvidenceClassificationBadge(
                                classification = EvidenceClassification.UNAVAILABLE,
                                compact = true
                            )
                        }
                        Text(
                            text = com.alpha.repairaudit.ui.components.consumerCopy(gap.unobservableStatement),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                        Text(
                            text = "Noticed: ${StandbyFormatters.formatTimestamp(gap.detectedAtEpochMillis)}${gap.durationMillis?.let { " · Length: ${StandbyFormatters.formatDuration(it)}" } ?: ""}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (idx < gaps.lastIndex) {
                        HorizontalDivider()
                    }
                }
            }
        }
    }
    }
}

@Preview(showBackground = true)
@Composable
private fun MonitoringHealthPreview() {
    RepairAuditTheme {
        MonitoringHealthContent(
            uiState = MonitoringHealthUiState(
                isLoading = false,
                selectedScope = MonitoringHealthScope.SESSION,
                activeSessionId = "s-health-1",
                operatingModeState = OperatingModeState(OperatingMode.FULL_REPAIR_SESSION, "s-health-1", 1_735_690_000_000L),
                standbyEnabled = true,
                canObserveFullActivity = false,
                unobservableHeadline = "Observation Limited — Could not check Checks or Permission Loss",
                unobservableReasons = listOf(
                    "Usage Stats Check unavailable: Usage Access was revoked.",
                    "Process Restart: Monitoring was interrupted, and the exact unobservable interval is unknown."
                ),
                collectorItems = listOf(
                    CollectorHealthDisplayItem(
                        collector = CollectorType.USAGE,
                        status = MonitoringStatus.INTERRUPTED,
                        isUnavailable = true,
                        unavailabilityReason = "Usage Access revoked during session.",
                        checkedAtEpochMillis = 1_735_690_000_000L,
                        lastSuccessfulCollectionAtEpochMillis = 1_735_689_000_000L,
                        observedDelayMillis = 1_000_000L,
                        details = null
                    )
                ),
                unavailableCollectors = listOf(
                    CollectorHealthDisplayItem(
                        collector = CollectorType.USAGE,
                        status = MonitoringStatus.INTERRUPTED,
                        isUnavailable = true,
                        unavailabilityReason = "Usage Access revoked during session.",
                        checkedAtEpochMillis = 1_735_690_000_000L,
                        lastSuccessfulCollectionAtEpochMillis = 1_735_689_000_000L,
                        observedDelayMillis = 1_000_000L,
                        details = null
                    )
                ),
                permissionLosses = listOf(
                    PermissionLossNotice(
                        title = "Usage Access (App Activity)",
                        capability = CapabilityId.USAGE_ACCESS,
                        baselineStatus = CapabilityStatus.GRANTED,
                        currentStatus = CapabilityStatus.DENIED,
                        lostSinceBaseline = true,
                        reason = "Degraded from GRANTED at starting check to DENIED.",
                        resolutionAction = PermissionResolutionAction.OPEN_USAGE_ACCESS
                    )
                ),
                collectionDelays = listOf(
                    CollectionDelayItem(
                        sourceLabel = "System delayed work (Monitoring Controller)",
                        delayMillis = 900_000L,
                        observedAtEpochMillis = 1_735_689_900_000L,
                        details = "Doze delayed Android scheduling run"
                    )
                ),
                monitoringGaps = listOf(
                    MonitoringGapDisplayItem(
                        id = "gap-1",
                        collector = CollectorType.SESSION_CONTROLLER,
                        reason = GapReason.PROCESS_RESTART,
                        recoveryState = GapRecoveryState.MANUAL_RESUME_REQUIRED,
                        intervalKnowledge = GapIntervalKnowledge.UNKNOWN,
                        startedAtEpochMillis = null,
                        endedAtEpochMillis = null,
                        detectedAtEpochMillis = 1_735_690_000_000L,
                        durationMillis = null,
                        details = "Process restarted by system.",
                        unobservableStatement = "Monitoring was interrupted, and the exact unobservable interval is unknown (never reconstructed)."
                    )
                )
            ),
            onSelectScope = {},
            onRefresh = {},
            onRunManualRecovery = {},
            onResolvePermission = {},
            onOpenPermissionReadiness = {}
        )
    }
}
