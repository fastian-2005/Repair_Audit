package com.alpha.repairaudit.ui.checklist

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.ui.theme.RepairAuditTheme

/**
 * Stateful Pre-Repair Checklist screen (B4.6) shown before technician handover.
 */
@Composable
fun PreRepairChecklistScreen(
    viewModel: PreRepairChecklistViewModel,
    onOpenPermissionReadiness: () -> Unit,
    onOpenSafFolders: () -> Unit,
    onOpenMediaStoreScope: () -> Unit,
    onProceedToRepairSessions: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshChecklist()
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
                PreRepairChecklistAction.OpenPermissionReadiness -> onOpenPermissionReadiness()
                PreRepairChecklistAction.OpenSafFolders -> onOpenSafFolders()
                PreRepairChecklistAction.OpenMediaStoreScope -> onOpenMediaStoreScope()
                PreRepairChecklistAction.ProceedToRepairSessions -> onProceedToRepairSessions()
            }
        }
    }

    PreRepairChecklistContent(
        uiState = uiState,
        onRefreshClick = viewModel::refreshChecklist,
        onResolvePermissionsClick = viewModel::onResolvePermissionsClick,
        onConfigureSafFoldersClick = viewModel::onConfigureSafFoldersClick,
        onConfigureMediaStoreClick = viewModel::onConfigureMediaStoreClick,
        onExternalReceiptSavedChanged = viewModel::onExternalReceiptSavedChanged,
        onAcknowledgeWarningsChanged = viewModel::onAcknowledgeWarningsChanged,
        onConfirmHandoverReady = viewModel::onConfirmHandoverReady,
        modifier = modifier
    )
}

/**
 * Stateless UI for the Pre-Repair Handover Checklist.
 */
@Composable
fun PreRepairChecklistContent(
    uiState: PreRepairChecklistUiState,
    onRefreshClick: () -> Unit,
    onResolvePermissionsClick: () -> Unit,
    onConfigureSafFoldersClick: () -> Unit,
    onConfigureMediaStoreClick: () -> Unit,
    onExternalReceiptSavedChanged: (Boolean) -> Unit,
    onAcknowledgeWarningsChanged: (Boolean) -> Unit,
    onConfirmHandoverReady: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Pre-Repair Handover Checklist",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Verify permissions, scope, standby/session state, and external baseline receipt before handing the phone to a technician.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            OutlinedButton(
                onClick = onRefreshClick,
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Refresh checklist",
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        if (uiState.isLoading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        if (!uiState.errorMessage.isNullOrBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = uiState.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        // 1. Permission Readiness
        ChecklistSectionCard(
            title = "1. Permission Readiness",
            state = uiState.permissionReadinessState,
            summary = uiState.permissionSummary,
            actionLabel = "Review & Resolve Permissions",
            onActionClick = onResolvePermissionsClick
        )

        // 2. Selected Monitoring Scope
        ChecklistSectionCard(
            title = "2. Selected Monitoring Scope",
            state = uiState.scopeState,
            summary = uiState.scopeSummary,
            actionLabel = "Configure SAF Folders",
            onActionClick = onConfigureSafFoldersClick,
            secondaryActionLabel = "Configure MediaStore Scope",
            onSecondaryActionClick = onConfigureMediaStoreClick
        )

        // 3. Standby & Session Status
        ChecklistSectionCard(
            title = "3. Standby & Repair Session Status",
            state = uiState.standbyAndSessionState,
            summary = uiState.standbyAndSessionSummary,
            extraNote = "Acknowledging permission or scope warnings does not replace an ACTIVE repair session with a complete selected-scope baseline. Full-session file scanning does not run during Lightweight standby."
        )

        // 4. External Baseline Receipt Reminder
        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ReceiptLong,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Text(
                        text = "4. Save Baseline Receipt Externally",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
                Text(
                    text = buildString {
                        append("Before handing over your phone, record or back up your baseline receipt externally (e.g., screenshot sent to a trusted device or written session & baseline ID). ")
                        if (!uiState.currentSessionId.isNullOrBlank()) {
                            append("Current session: ${uiState.currentSessionId}")
                            if (!uiState.baselineScanId.isNullOrBlank()) {
                                append(" • Baseline: ${uiState.baselineScanId}")
                            }
                            append(". ")
                        }
                        append("An external receipt protects verification if on-device data is altered or reset during repair.")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Checkbox(
                        checked = uiState.hasSavedBaselineReceiptExternally,
                        onCheckedChange = onExternalReceiptSavedChanged
                    )
                    Text(
                        text = "I have saved or noted my baseline receipt externally.",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }
        }

        if (uiState.requiresWarningAcknowledgment) {
            Card(
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.65f)
                ),
                onClick = { onAcknowledgeWarningsChanged(!uiState.acknowledgesScopeOrPermissionWarnings) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Checkbox(
                        checked = uiState.acknowledgesScopeOrPermissionWarnings,
                        onCheckedChange = onAcknowledgeWarningsChanged
                    )
                    Text(
                        text = "I acknowledge the permission or scope warnings above and understand report coverage may be PARTIAL.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                }
            }
        }

        Button(
            onClick = onConfirmHandoverReady,
            enabled = uiState.canProceedToHandover,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
        ) {
            Text("Continue to Repair Sessions")
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun ChecklistSectionCard(
    title: String,
    state: ChecklistItemState,
    summary: String,
    extraNote: String? = null,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
    secondaryActionLabel: String? = null,
    onSecondaryActionClick: (() -> Unit)? = null
) {
    val (chipBg, chipFg, badgeText, icon) = when (state) {
        ChecklistItemState.READY -> ChecklistBadge(
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
            "READY",
            Icons.Default.CheckCircle
        )
        ChecklistItemState.WARNING -> ChecklistBadge(
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer,
            "PARTIAL / CHECK",
            Icons.Default.WarningAmber
        )
        ChecklistItemState.ATTENTION_REQUIRED -> ChecklistBadge(
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
            "ACTION NEEDED",
            Icons.Default.ErrorOutline
        )
    }

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = chipFg,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Surface(color = chipBg, shape = RoundedCornerShape(6.dp)) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall,
                        color = chipFg,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface
            )

            if (!extraNote.isNullOrBlank()) {
                Text(
                    text = extraNote,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (actionLabel != null && onActionClick != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onActionClick,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(actionLabel)
                    }
                    if (secondaryActionLabel != null && onSecondaryActionClick != null) {
                        OutlinedButton(
                            onClick = onSecondaryActionClick,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(secondaryActionLabel)
                        }
                    }
                }
            }
        }
    }
}

private data class ChecklistBadge(
    val bg: androidx.compose.ui.graphics.Color,
    val fg: androidx.compose.ui.graphics.Color,
    val text: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector
)

@Preview(showBackground = true)
@Composable
private fun PreRepairChecklistPreview() {
    RepairAuditTheme {
        PreRepairChecklistContent(
            uiState = PreRepairChecklistUiState(
                isLoading = false,
                permissionReadinessState = ChecklistItemState.WARNING,
                permissionSummary = "5 available, 2 restricted, 0 optional missing.",
                scopeState = ChecklistItemState.READY,
                scopeSummary = "SAF folders: 2/2 usable. MediaStore: 3 full, 0 partial of 3 categories.",
                standbyAndSessionState = ChecklistItemState.READY,
                operatingMode = OperatingMode.FULL_REPAIR_SESSION,
                isStandbyEnabled = true,
                currentSessionId = "session-101",
                currentSessionStatus = SessionStatus.READY,
                baselineScanId = "scan-baseline-101",
                standbyAndSessionSummary = "Active Full Repair Session (session-101, status READY) with baseline scan-baseline-101.",
                hasSavedBaselineReceiptExternally = true,
                acknowledgesScopeOrPermissionWarnings = true
            ),
            onRefreshClick = {},
            onResolvePermissionsClick = {},
            onConfigureSafFoldersClick = {},
            onConfigureMediaStoreClick = {},
            onExternalReceiptSavedChanged = {},
            onAcknowledgeWarningsChanged = {},
            onConfirmHandoverReady = {}
        )
    }
}
