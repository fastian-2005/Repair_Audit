package com.alpha.repairaudit.ui.sessions

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.alpha.repairaudit.core.model.CapabilityId
import com.alpha.repairaudit.core.model.CapabilityStatus
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.WatchedApp
import com.alpha.repairaudit.monitoring.files.FolderAccessStatus
import com.alpha.repairaudit.monitoring.files.MonitoredFolder
import com.alpha.repairaudit.monitoring.files.mediastore.MediaCategory
import com.alpha.repairaudit.monitoring.files.mediastore.PermissionAccessLevel
import com.alpha.repairaudit.ui.permissions.CheckedPermissionItem
import com.alpha.repairaudit.ui.permissions.PermissionReadinessReport
import com.alpha.repairaudit.ui.permissions.PermissionResolutionAction
import com.alpha.repairaudit.ui.theme.RepairAuditTheme

/**
 * Stateful Full Session Setup screen (B3.3).
 */
@Composable
fun FullSessionSetupScreen(
    viewModel: FullSessionSetupViewModel,
    onOpenSessionDetail: (String) -> Unit,
    onOpenSafFolders: () -> Unit,
    onOpenMediaStoreScope: () -> Unit,
    onOpenUsageAccess: () -> Unit,
    onOpenPermissionReadiness: () -> Unit,
    onOpenPreRepairChecklist: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshSetup()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.actions.collect { action ->
            when (action) {
                is FullSessionSetupAction.OpenSessionDetail -> onOpenSessionDetail(action.sessionId)
                FullSessionSetupAction.OpenSafFolders -> onOpenSafFolders()
                FullSessionSetupAction.OpenMediaStoreScope -> onOpenMediaStoreScope()
                FullSessionSetupAction.OpenUsageAccess -> onOpenUsageAccess()
                FullSessionSetupAction.OpenPermissionReadiness -> onOpenPermissionReadiness()
                FullSessionSetupAction.OpenPreRepairChecklist -> onOpenPreRepairChecklist()
            }
        }
    }

    FullSessionSetupContent(
        uiState = uiState,
        onRefreshClick = viewModel::refreshSetup,
        onToggleSafTarget = viewModel::onToggleSafTarget,
        onToggleMediaTarget = viewModel::onToggleMediaTarget,
        onToggleWatchedApp = viewModel::onToggleWatchedApp,
        onSelectPeriodicInterval = viewModel::onSelectPeriodicScanInterval,
        onAcknowledgeLimitationsChanged = viewModel::onAcknowledgeSetupLimitationsChanged,
        onStartSessionClick = viewModel::onRequestSessionConfirmation,
        onConfirmCreateSessionClick = viewModel::onConfirmStartFullSession,
        onDismissConfirmationClick = viewModel::onDismissSessionConfirmation,
        onConfirmContinueBaselineClick = viewModel::onConfirmContinueIncompleteBaseline,
        onOpenSessionDetail = viewModel::onOpenSessionDetail,
        onOpenSafFolders = viewModel::onOpenSafFolders,
        onOpenMediaStoreScope = viewModel::onOpenMediaStoreScope,
        onOpenUsageAccess = viewModel::onOpenUsageAccess,
        onOpenPermissionReadiness = viewModel::onOpenPermissionReadiness,
        onOpenPreRepairChecklist = viewModel::onOpenPreRepairChecklist,
        modifier = modifier
    )
}

/**
 * Stateless Full Session Setup UI (B3.3).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FullSessionSetupContent(
    uiState: FullSessionSetupUiState,
    onRefreshClick: () -> Unit,
    onToggleSafTarget: (String) -> Unit,
    onToggleMediaTarget: (MediaCategory) -> Unit,
    onToggleWatchedApp: (String) -> Unit,
    onSelectPeriodicInterval: (Long?) -> Unit,
    onAcknowledgeLimitationsChanged: (Boolean) -> Unit,
    onStartSessionClick: () -> Unit,
    onConfirmCreateSessionClick: () -> Unit,
    onDismissConfirmationClick: () -> Unit,
    onConfirmContinueBaselineClick: () -> Unit,
    onOpenSessionDetail: (String) -> Unit,
    onOpenSafFolders: () -> Unit,
    onOpenMediaStoreScope: () -> Unit,
    onOpenUsageAccess: () -> Unit,
    onOpenPermissionReadiness: () -> Unit,
    onOpenPreRepairChecklist: () -> Unit,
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
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Full Repair Session Setup",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Review your monitoring scope, required permissions, and session rules before capturing the baseline scan.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TextButton(onClick = onRefreshClick, enabled = !uiState.isLoading) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Refresh setup",
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("Refresh")
            }
        }

        if (!uiState.statusMessage.isNullOrBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Text(
                        text = uiState.statusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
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

        // Active / Preparing session banner
        uiState.currentSession?.let { active ->
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Existing Repair Session: ${active.status.name}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                    Text(
                        text = "Session ID: ${active.id}\nBaseline scan: ${active.baselineScanId ?: "Not yet completed"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                    if (uiState.isPreparingWithIncompleteBaseline) {
                        Text(
                            text = "The initial baseline scan did not complete all targets. Confirm below to retry baseline capture before marking the session active.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                        Button(
                            onClick = onConfirmContinueBaselineClick,
                            enabled = !uiState.isRetryingBaseline,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                if (uiState.isRetryingBaseline) {
                                    "Retrying Baseline Scan..."
                                } else {
                                    "Confirm & Retry Baseline Scan"
                                }
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = { onOpenSessionDetail(active.id) },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Inspect Session Detail")
                    }
                }
            }
        }

        // 1. Selected Monitoring Scope
        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "1. Selected Monitoring Scope (${uiState.selectedTargets.size} target(s) selected)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )

                Text(
                    text = "SAF Monitored Folders",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium
                )
                if (uiState.safFolders.isEmpty()) {
                    Text(
                        text = "No SAF folders selected yet. Add Documents, Downloads, or custom folders via SAF.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    uiState.safFolders.forEach { folder ->
                        val isAccessible = folder.accessStatus is FolderAccessStatus.Accessible
                        val isSelected = folder.target.id in uiState.selectedSafTargetIds
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !uiState.hasActiveOrPreparingSession) {
                                    onToggleSafTarget(folder.target.id)
                                },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = isSelected,
                                onCheckedChange = { onToggleSafTarget(folder.target.id) },
                                enabled = !uiState.hasActiveOrPreparingSession
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = folder.target.displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = if (isAccessible) "Accessible" else "Permission/target needs attention",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isAccessible) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.error
                                    }
                                )
                            }
                        }
                    }
                }
                OutlinedButton(
                    onClick = onOpenSafFolders,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Manage SAF Folders")
                }

                HorizontalDivider()

                Text(
                    text = "MediaStore Collections",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium
                )
                uiState.mediaTargets.forEach { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = item.isAccessible && !uiState.hasActiveOrPreparingSession) {
                                onToggleMediaTarget(item.category)
                            },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = item.isSelected,
                            onCheckedChange = { onToggleMediaTarget(item.category) },
                            enabled = item.isAccessible && !uiState.hasActiveOrPreparingSession
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.target.displayName,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = when (item.accessLevel) {
                                    PermissionAccessLevel.FULL -> "Full collection access"
                                    PermissionAccessLevel.PARTIAL -> "Limited access (user-selected items only)"
                                    PermissionAccessLevel.DENIED -> "Permission denied"
                                    PermissionAccessLevel.UNSUPPORTED -> "Unsupported on this Android version"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                OutlinedButton(
                    onClick = onOpenMediaStoreScope,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Manage MediaStore Scope")
                }

                HorizontalDivider()

                Text(
                    text = "Watched Applications (${uiState.selectedWatchedApps.size} selected)",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    uiState.watchedApps.forEach { item ->
                        FilterChip(
                            selected = item.isSelected,
                            onClick = {
                                if (!uiState.hasActiveOrPreparingSession) {
                                    onToggleWatchedApp(item.app.packageName)
                                }
                            },
                            label = {
                                Text(item.app.appLabelSnapshot ?: item.app.packageName)
                            }
                        )
                    }
                }

                HorizontalDivider()

                Text(
                    text = "Periodic Check Interval",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium
                )
                val intervalOptions = listOf<Pair<Long?, String>>(
                    null to "Baseline & Final only",
                    15L to "Every 15m",
                    30L to "Every 30m",
                    60L to "Every 60m"
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    intervalOptions.forEach { (minutes, label) ->
                        FilterChip(
                            selected = uiState.periodicScanIntervalMinutes == minutes,
                            onClick = {
                                if (!uiState.hasActiveOrPreparingSession) {
                                    onSelectPeriodicInterval(minutes)
                                }
                            },
                            label = { Text(label) }
                        )
                    }
                }
            }
        }

        // 2. Required Permissions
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
                    text = "2. Required Permissions & Capabilities",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )

                val itemsToShow = uiState.permissionReport?.items?.filter {
                    it.capability in setOf(
                        CapabilityId.USAGE_ACCESS,
                        CapabilityId.SAF_FOLDER_ACCESS,
                        CapabilityId.MEDIASTORE_ACCESS,
                        CapabilityId.POST_NOTIFICATIONS,
                        CapabilityId.BATTERY_OPTIMIZATION_EXEMPTION,
                        CapabilityId.USB_CONNECTION_OBSERVATION
                    )
                }.orEmpty()

                if (itemsToShow.isEmpty()) {
                    Text(
                        text = "Inspecting device capabilities...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    itemsToShow.forEach { item ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = item.details,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            StatusChip(status = item.status)
                        }
                    }
                }

                if (uiState.missingRequiredCapabilities.isNotEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.WarningAmber,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Text(
                                text = "Missing required permission(s): ${uiState.missingRequiredCapabilities.joinToString { it.title }}. Grant them before starting.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onOpenUsageAccess,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Usage Access")
                    }
                    OutlinedButton(
                        onClick = onOpenPermissionReadiness,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("All Permissions")
                    }
                }
            }
        }

        // 3. Relevant Setup Information
        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Text(
                        text = "3. Setup Information & Limitations",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
                Text(
                    text = "• Baseline Scan: Starting captures SHA-256 baseline hashes of your selected scope before handover.\n" +
                        "• Standby Handoff: ${if (uiState.isStandbyEnabled) "Lightweight standby continues during baseline preparation and pauses only after a complete baseline activates the session; it resumes after completion." else "Lightweight standby is currently disabled."}\n" +
                        "• Incomplete Baselines: If any target fails enumeration, the session remains PREPARING. Confirmation authorizes a retry only; monitoring does not start on partial coverage.\n" +
                        "• Platform Limits: Standard Android logs USB attach/state signals only (not MTP file identities) and relies on Usage Access for app transitions.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
                TextButton(onClick = onOpenPreRepairChecklist) {
                    Text("Review Pre-Repair Handover Checklist")
                }
            }
        }

        // Confirmation checkbox
        Card(
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
            ),
            onClick = { onAcknowledgeLimitationsChanged(!uiState.hasAcknowledgedSetupLimitations) },
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Checkbox(
                    checked = uiState.hasAcknowledgedSetupLimitations,
                    onCheckedChange = onAcknowledgeLimitationsChanged
                )
                Text(
                    text = "I have verified my selected scope, required permissions, and V1 monitoring limitations and am ready to capture the baseline scan.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        Button(
            onClick = onStartSessionClick,
            enabled = uiState.canStartSession,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
        ) {
            if (uiState.isStarting) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Capturing Baseline & Starting...")
            } else {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Review & Confirm New Session")
            }
        }
    }

    if (uiState.isConfirmationDialogVisible) {
        val intervalSummary = uiState.periodicScanIntervalMinutes
            ?.let { "Every $it minutes" }
            ?: "Baseline & Final only"
        AlertDialog(
            onDismissRequest = onDismissConfirmationClick,
            title = {
                Text(
                    text = "Confirm New Repair Session",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Starting this repair session creates a brand-new unique Session ID and captures a fresh SHA-256 baseline inventory across your selected monitoring scope.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = "Frozen session configuration:\n" +
                            "• Storage targets: ${uiState.selectedTargets.size} (${uiState.selectedSafTargets.size} SAF, ${uiState.selectedMediaTargets.size} MediaStore)\n" +
                            "• Watched apps: ${uiState.selectedWatchedApps.size}\n" +
                            "• Periodic scan interval: $intervalSummary\n" +
                            "• Standby handoff: ${if (uiState.isStandbyEnabled) "Lightweight Standby continues during baseline preparation; it pauses after complete-baseline activation and resumes after completion" else "Standby disabled"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "This session's records and baseline remain isolated from Lightweight Standby history and prior repair sessions.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Button(onClick = onConfirmCreateSessionClick) {
                    Text("Confirm & Create Session")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissConfirmationClick) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun StatusChip(status: CapabilityStatus) {
    val (bg, fg) = when (status) {
        CapabilityStatus.GRANTED ->
            MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        CapabilityStatus.LIMITED ->
            MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        CapabilityStatus.DENIED,
        CapabilityStatus.UNAVAILABLE ->
            MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        CapabilityStatus.UNSUPPORTED ->
            MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        color = bg,
        shape = RoundedCornerShape(6.dp)
    ) {
        Text(
            text = status.name,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun FullSessionSetupPreview() {
    val folderTarget = ScanTarget(
        id = "saf-1",
        type = ScanTargetType.SAF_FOLDER,
        displayName = "Documents",
        uri = "content://com.android.externalstorage.documents/tree/primary%3ADocuments"
    )
    RepairAuditTheme {
        FullSessionSetupContent(
            uiState = FullSessionSetupUiState(
                isLoading = false,
                operatingMode = OperatingMode.LIGHTWEIGHT_STANDBY,
                isStandbyEnabled = true,
                safFolders = listOf(MonitoredFolder(folderTarget, FolderAccessStatus.Accessible)),
                selectedSafTargetIds = setOf("saf-1"),
                mediaTargets = listOf(
                    SelectableMediaTarget(
                        category = MediaCategory.IMAGES,
                        target = FullSessionSetupViewModel.defaultMediaTarget(MediaCategory.IMAGES),
                        accessLevel = PermissionAccessLevel.FULL,
                        isSelected = true
                    )
                ),
                watchedApps = listOf(
                    SelectableWatchedApp(WatchedApp("com.android.settings", "Settings"), true),
                    SelectableWatchedApp(WatchedApp("com.google.android.apps.photos", "Photos"), true)
                ),
                permissionReport = PermissionReadinessReport(
                    items = listOf(
                        CheckedPermissionItem(
                            capability = CapabilityId.USAGE_ACCESS,
                            title = "Usage Access",
                            status = CapabilityStatus.GRANTED,
                            details = "Granted",
                            functionalImpact = "Collects foreground transitions",
                            isCriticalForFullSession = true,
                            resolutionAction = PermissionResolutionAction.OPEN_USAGE_ACCESS,
                            checkedAtEpochMillis = 0L
                        )
                    ),
                    checkedAtEpochMillis = 0L
                ),
                hasAcknowledgedSetupLimitations = true
            ),
            onRefreshClick = {},
            onToggleSafTarget = {},
            onToggleMediaTarget = {},
            onToggleWatchedApp = {},
            onSelectPeriodicInterval = {},
            onAcknowledgeLimitationsChanged = {},
            onStartSessionClick = {},
            onConfirmCreateSessionClick = {},
            onDismissConfirmationClick = {},
            onConfirmContinueBaselineClick = {},
            onOpenSessionDetail = {},
            onOpenSafFolders = {},
            onOpenMediaStoreScope = {},
            onOpenUsageAccess = {},
            onOpenPermissionReadiness = {},
            onOpenPreRepairChecklist = {}
        )
    }
}
