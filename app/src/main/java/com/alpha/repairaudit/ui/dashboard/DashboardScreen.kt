package com.alpha.repairaudit.ui.dashboard

import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.OperatingModeState
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.ui.evidence.EvidenceClassificationBadge
import com.alpha.repairaudit.ui.permissions.ReadinessLevel
import com.alpha.repairaudit.ui.sessions.SessionBadgeTone
import com.alpha.repairaudit.ui.sessions.SessionFormatters
import com.alpha.repairaudit.ui.theme.RepairAuditTheme

/**
 * Stateful Main Dashboard screen (B8.1).
 */
@Composable
fun DashboardScreen(
    viewModel: DashboardViewModel,
    onOpenRepairSessions: () -> Unit,
    onOpenSessionDetail: (String) -> Unit,
    onOpenFullSessionSetup: () -> Unit,
    onOpenStandbyStatus: () -> Unit,
    onOpenStandbySettings: () -> Unit,
    onOpenMonitoringHealth: (String?) -> Unit,
    onOpenTimeline: (String?) -> Unit,
    onOpenFileChanges: ((String) -> Unit)?,
    onOpenReports: (String?) -> Unit,
    onOpenSafFolders: () -> Unit,
    onOpenMediaStoreAccess: () -> Unit,
    onOpenUsageAccess: () -> Unit,
    onOpenPermissionReadiness: () -> Unit,
    onOpenPreRepairChecklist: () -> Unit,
    onOpenCapabilities: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenEvidenceDetail: ((sessionId: String, findingId: String, baselineScanId: String?, comparisonScanId: String?) -> Unit)? = null
) {
    LaunchedEffect(viewModel) {
        viewModel.refresh()
    }

    val uiState by viewModel.uiState.collectAsState()

    DashboardContent(
        uiState = uiState,
        onRefresh = viewModel::refresh,
        onOpenRepairSessions = onOpenRepairSessions,
        onOpenSessionDetail = onOpenSessionDetail,
        onOpenFullSessionSetup = onOpenFullSessionSetup,
        onOpenStandbyStatus = onOpenStandbyStatus,
        onOpenStandbySettings = onOpenStandbySettings,
        onOpenMonitoringHealth = onOpenMonitoringHealth,
        onOpenTimeline = onOpenTimeline,
        onOpenFileChanges = onOpenFileChanges,
        onOpenReports = onOpenReports,
        onOpenSafFolders = onOpenSafFolders,
        onOpenMediaStoreAccess = onOpenMediaStoreAccess,
        onOpenUsageAccess = onOpenUsageAccess,
        onOpenPermissionReadiness = onOpenPermissionReadiness,
        onOpenPreRepairChecklist = onOpenPreRepairChecklist,
        onOpenCapabilities = onOpenCapabilities,
        onOpenEvidenceDetail = onOpenEvidenceDetail,
        modifier = modifier
    )
}

/**
 * Stateless Main Dashboard UI (B8.1).
 */
@Composable
fun DashboardContent(
    uiState: DashboardUiState,
    onRefresh: () -> Unit,
    onOpenRepairSessions: () -> Unit,
    onOpenSessionDetail: (String) -> Unit,
    onOpenFullSessionSetup: () -> Unit,
    onOpenStandbyStatus: () -> Unit,
    onOpenStandbySettings: () -> Unit,
    onOpenMonitoringHealth: (String?) -> Unit,
    onOpenTimeline: (String?) -> Unit,
    onOpenFileChanges: ((String) -> Unit)?,
    onOpenReports: (String?) -> Unit,
    onOpenSafFolders: () -> Unit,
    onOpenMediaStoreAccess: () -> Unit,
    onOpenUsageAccess: () -> Unit,
    onOpenPermissionReadiness: () -> Unit,
    onOpenPreRepairChecklist: () -> Unit,
    onOpenCapabilities: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenEvidenceDetail: ((sessionId: String, findingId: String, baselineScanId: String?, comparisonScanId: String?) -> Unit)? = null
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
                text = "Audit Dashboard",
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
                Text("Loading audit dashboard...", style = MaterialTheme.typography.bodyMedium)
            }
            return@Column
        }

        // 1. Current Operating Mode Card
        OperatingModeCard(
            modeState = uiState.operatingModeState,
            sessionStatus = uiState.activeOrLatestSession
                ?.takeIf { it.id == uiState.operatingModeState.sessionId }?.status,
            standbyEnabled = uiState.standbyPreferenceEnabled,
            scheduleStatus = uiState.scheduleStatus,
            hasVerifiedStandbyCollection = uiState.hasVerifiedStandbyCollection,
            configuredPeriodicIntervalMinutes = uiState.activeOrLatestSession?.configuration?.periodicScanIntervalMinutes,
            onOpenStandbyStatus = onOpenStandbyStatus,
            onOpenStandbySettings = onOpenStandbySettings,
            onOpenMonitoringHealth = { onOpenMonitoringHealth(uiState.activeOrLatestSession?.id) }
        )

        // 2. Repair-Session Status Card
        RepairSessionSummaryCard(
            uiState = uiState,
            onOpenFullSessionSetup = onOpenFullSessionSetup,
            onOpenSessionDetail = onOpenSessionDetail,
            onOpenRepairSessions = onOpenRepairSessions,
            onOpenFileChanges = onOpenFileChanges
        )

        // 3. Monitoring Readiness & Health Card
        MonitoringReadinessSummaryCard(
            uiState = uiState,
            onOpenPermissionReadiness = onOpenPermissionReadiness,
            onOpenMonitoringHealth = { onOpenMonitoringHealth(uiState.activeOrLatestSession?.id) },
            onOpenPreRepairChecklist = onOpenPreRepairChecklist
        )

        // 4. Important Recent Activity Card
        RecentActivityCard(
            uiState = uiState,
            onOpenTimeline = { onOpenTimeline(uiState.activeOrLatestSession?.id) },
            onOpenFileChanges = onOpenFileChanges,
            onOpenEvidenceDetail = onOpenEvidenceDetail
        )

        // 5. Scope & Capabilities Quick Links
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
                    text = "Scope, Permissions & Reports",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onOpenSafFolders,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("SAF Folders")
                    }
                    OutlinedButton(
                        onClick = onOpenMediaStoreAccess,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("MediaStore")
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onOpenUsageAccess,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Usage Access")
                    }
                    OutlinedButton(
                        onClick = { onOpenReports(uiState.activeOrLatestSession?.id) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Reports")
                    }
                }
                OutlinedButton(
                    onClick = onOpenCapabilities,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("Review Capabilities & Limitations")
                }
            }
        }
    }
}

@Composable
private fun OperatingModeCard(
    modeState: OperatingModeState,
    sessionStatus: SessionStatus?,
    standbyEnabled: Boolean,
    scheduleStatus: com.alpha.repairaudit.monitoring.scheduling.MonitoringScheduleStatus?,
    hasVerifiedStandbyCollection: Boolean,
    configuredPeriodicIntervalMinutes: Long?,
    onOpenStandbyStatus: () -> Unit,
    onOpenStandbySettings: () -> Unit,
    onOpenMonitoringHealth: () -> Unit
) {
    val (modeLabel, modeDescription, badgeColor, onBadgeColor) = when (modeState.mode) {
        OperatingMode.FULL_REPAIR_SESSION -> {
            val scanSummary = when {
                configuredPeriodicIntervalMinutes == null ->
                    "Periodic file scans: Baseline & Final only."
                scheduleStatus?.periodicFileScanWork?.isScheduled == true ->
                    "Periodic file scan WorkManager job: ${scheduleStatus.periodicFileScanWork.stateLabel} (every ${configuredPeriodicIntervalMinutes}m)."
                scheduleStatus != null ->
                    "Periodic file scan configured (${configuredPeriodicIntervalMinutes}m), WorkManager status: ${scheduleStatus.periodicFileScanWork.stateLabel}."
                else ->
                    "Periodic file scan interval: ${configuredPeriodicIntervalMinutes}m."
            }
            val statusSummary = when (sessionStatus) {
                SessionStatus.ACTIVE ->
                    "Monitoring is active for session ${modeState.sessionId}."
                SessionStatus.INTERRUPTED ->
                    "Session ${modeState.sessionId} is interrupted; missed activity was not reconstructed."
                SessionStatus.AWAITING_FINAL_SCAN ->
                    "Ongoing monitoring has stopped; the final scan/report is pending."
                SessionStatus.READY ->
                    "The complete baseline is saved; session activation is being finalized. Ongoing monitoring has not started yet."
                SessionStatus.PREPARING ->
                    "Baseline preparation is incomplete. Ongoing monitoring has not started."
                else ->
                    "Session state is unavailable. Do not assume monitoring is active."
            }
            Quad(
                if (sessionStatus == SessionStatus.ACTIVE) "Full Repair Session" else "Full Session Status",
                "$statusSummary $scanSummary",
                MaterialTheme.colorScheme.primaryContainer,
                MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
        OperatingMode.LIGHTWEIGHT_STANDBY -> {
            val standbyWork = scheduleStatus?.standbyWork
            val desc = when {
                standbyWork != null && !standbyWork.isScheduled ->
                    "Standby mode preference is active, but WorkManager periodic job is NOT scheduled (${standbyWork.stateLabel})."
                standbyWork != null && hasVerifiedStandbyCollection ->
                    "WorkManager periodic standby is scheduled (${standbyWork.stateLabel}) and actively collecting."
                standbyWork != null ->
                    "WorkManager periodic standby is scheduled (${standbyWork.stateLabel}); awaiting first verified collection."
                else ->
                    "Lightweight standby mode is selected."
            }
            Quad(
                "Lightweight Standby",
                desc,
                MaterialTheme.colorScheme.secondaryContainer,
                MaterialTheme.colorScheme.onSecondaryContainer
            )
        }
        OperatingMode.INACTIVE -> Quad(
            "Inactive",
            "No background standby or repair session monitoring is currently active.",
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = badgeColor.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Operating Mode: $modeLabel",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = onBadgeColor
            )
            Text(
                text = modeDescription,
                style = MaterialTheme.typography.bodySmall,
                color = onBadgeColor
            )
            Text(
                text = "Standby Preference: ${if (standbyEnabled) "Enabled" else "Disabled"} | Updated: ${SessionFormatters.formatTimestamp(modeState.updatedAtEpochMillis)}",
                style = MaterialTheme.typography.bodySmall,
                color = onBadgeColor
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenMonitoringHealth,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("Health")
                }
                OutlinedButton(
                    onClick = onOpenStandbyStatus,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("Standby")
                }
                OutlinedButton(
                    onClick = onOpenStandbySettings,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("Settings")
                }
            }
        }
    }
}

@Composable
private fun RepairSessionSummaryCard(
    uiState: DashboardUiState,
    onOpenFullSessionSetup: () -> Unit,
    onOpenSessionDetail: (String) -> Unit,
    onOpenRepairSessions: () -> Unit,
    onOpenFileChanges: ((String) -> Unit)?
) {
    val session = uiState.activeOrLatestSession
    val presentation = uiState.sessionPresentation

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
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Repair-Session Status",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                if (presentation != null) {
                    val (chipColor, textColor) = when (presentation.badgeTone) {
                        SessionBadgeTone.ACTIVE -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
                        SessionBadgeTone.COMPLETED -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
                        SessionBadgeTone.WARNING -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
                        SessionBadgeTone.ERROR -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
                        SessionBadgeTone.NEUTRAL -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Surface(color = chipColor, shape = RoundedCornerShape(8.dp)) {
                        Text(
                            text = presentation.badgeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = textColor,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            if (session == null || presentation == null) {
                Text(
                    text = "No repair sessions created yet. Configure your storage scope, run the pre-repair checklist, and capture a baseline before device handover.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = onOpenFullSessionSetup,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("Start Full Repair Session")
                }
            } else {
                Text(
                    text = presentation.headline,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = presentation.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Session ID: ${session.id} | Started: ${SessionFormatters.formatTimestamp(session.startedAtEpochMillis ?: session.createdAtEpochMillis)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { onOpenSessionDetail(session.id) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Session Detail")
                    }
                    if (onOpenFileChanges != null && !session.baselineScanId.isNullOrBlank()) {
                        OutlinedButton(
                            onClick = { onOpenFileChanges(session.id) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("File Changes")
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onOpenRepairSessions,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("All Sessions")
                    }
                    OutlinedButton(
                        onClick = onOpenFullSessionSetup,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("New Session")
                    }
                }
            }
        }
    }
}

@Composable
private fun MonitoringReadinessSummaryCard(
    uiState: DashboardUiState,
    onOpenPermissionReadiness: () -> Unit,
    onOpenMonitoringHealth: () -> Unit,
    onOpenPreRepairChecklist: () -> Unit
) {
    val readinessLabel = when (uiState.readinessLevel) {
        ReadinessLevel.READY_FULL -> "Ready (Full Selected Capabilities)"
        ReadinessLevel.READY_WITH_RESTRICTIONS -> "Ready With Restrictions"
        ReadinessLevel.ACTION_REQUIRED -> "Action Required"
    }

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
                text = "Monitoring Readiness & Health",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "Readiness: $readinessLabel",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "Granted: ${uiState.grantedCapabilityCount} | Restricted: ${uiState.restrictedCapabilityCount} | Missing Critical: ${uiState.missingCriticalCapabilityCount}",
                style = MaterialTheme.typography.bodySmall
            )
            if (uiState.missingCriticalTitles.isNotEmpty()) {
                Text(
                    text = "Needs attention: ${uiState.missingCriticalTitles.joinToString(", ")}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (!uiState.unobservableWarning.isNullOrBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.WarningAmber,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "${uiState.unobservableWarning} (Unavailable collectors: ${uiState.unavailableCollectorCount}, Gaps: ${uiState.activeGapCount})",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenPermissionReadiness,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("Readiness")
                }
                OutlinedButton(
                    onClick = onOpenMonitoringHealth,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("Health")
                }
                OutlinedButton(
                    onClick = onOpenPreRepairChecklist,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("Checklist")
                }
            }
        }
    }
}

@Composable
private fun RecentActivityCard(
    uiState: DashboardUiState,
    onOpenTimeline: () -> Unit,
    onOpenFileChanges: ((String) -> Unit)?,
    onOpenEvidenceDetail: ((sessionId: String, findingId: String, baselineScanId: String?, comparisonScanId: String?) -> Unit)?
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
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Important Recent Activity (${uiState.recentActivity.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = if (uiState.activeOrLatestSession != null) {
                    "Scoped to repair session ${uiState.activeOrLatestSession.id}. Standby history is kept separate from session evidence."
                } else {
                    "Scoped to Lightweight Standby history only (separate from repair-session evidence windows)."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (uiState.recentActivity.isEmpty()) {
                Text(
                    text = "No recent app events, file changes, USB signals, or monitoring gaps recorded in the current scope.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val activeSessionId = uiState.activeOrLatestSession?.id
                uiState.recentActivity.forEachIndexed { idx, item ->
                    val canOpenFinding = activeSessionId != null &&
                        item.findingId != null &&
                        onOpenEvidenceDetail != null
                    Column(
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .let { mod ->
                                if (canOpenFinding) {
                                    mod.clickable {
                                        onOpenEvidenceDetail.invoke(
                                            activeSessionId,
                                            item.findingId,
                                            item.baselineScanId,
                                            item.comparisonScanId
                                        )
                                    }
                                } else {
                                    mod
                                }
                            }
                            .padding(vertical = 2.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "[${item.category.label}] ${item.title}",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (item.requiresAttention) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            EvidenceClassificationBadge(
                                classification = item.classification,
                                compact = true
                            )
                        }
                        Text(
                            text = item.summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = SessionFormatters.formatTimestamp(item.timestampEpochMillis),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (canOpenFinding) {
                                Text(
                                    text = "Tap for evidence details",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                    if (idx < uiState.recentActivity.lastIndex) {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenTimeline,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("Full Timeline")
                }
                val session = uiState.activeOrLatestSession
                if (onOpenFileChanges != null && session != null && !session.baselineScanId.isNullOrBlank()) {
                    OutlinedButton(
                        onClick = { onOpenFileChanges(session.id) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("File Changes")
                    }
                }
            }
        }
    }
}

private data class Quad<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D
)

@Preview(showBackground = true)
@Composable
private fun DashboardPreview() {
    RepairAuditTheme {
        DashboardContent(
            uiState = DashboardUiState(
                isLoading = false,
                operatingModeState = OperatingModeState(
                    mode = OperatingMode.LIGHTWEIGHT_STANDBY,
                    sessionId = null,
                    updatedAtEpochMillis = 1_735_690_000_000L
                ),
                standbyPreferenceEnabled = true,
                readinessLevel = ReadinessLevel.READY_WITH_RESTRICTIONS,
                grantedCapabilityCount = 7,
                restrictedCapabilityCount = 1,
                missingCriticalCapabilityCount = 0,
                unavailableCollectorCount = 0,
                activeGapCount = 1,
                unobservableWarning = "1 monitoring gap(s) recorded; unobservable intervals are never fabricated.",
                recentActivity = listOf(
                    DashboardRecentActivityItem(
                        id = "1",
                        category = RecentActivityCategory.APP_ACTIVITY,
                        title = "Settings — Moved to Foreground",
                        summary = "com.android.settings (Watched)",
                        timestampEpochMillis = 1_735_690_000_000L,
                        requiresAttention = true
                    ),
                    DashboardRecentActivityItem(
                        id = "2",
                        category = RecentActivityCategory.MONITORING_GAP,
                        title = "WorkManager Delay (Monitoring Controller)",
                        summary = "Delayed 12 minutes by system Doze",
                        timestampEpochMillis = 1_735_689_500_000L,
                        requiresAttention = true
                    )
                )
            ),
            onRefresh = {},
            onOpenRepairSessions = {},
            onOpenSessionDetail = {},
            onOpenFullSessionSetup = {},
            onOpenStandbyStatus = {},
            onOpenStandbySettings = {},
            onOpenMonitoringHealth = {},
            onOpenTimeline = {},
            onOpenFileChanges = {},
            onOpenReports = {},
            onOpenSafFolders = {},
            onOpenMediaStoreAccess = {},
            onOpenUsageAccess = {},
            onOpenPermissionReadiness = {},
            onOpenPreRepairChecklist = {},
            onOpenCapabilities = {}
        )
    }
}
