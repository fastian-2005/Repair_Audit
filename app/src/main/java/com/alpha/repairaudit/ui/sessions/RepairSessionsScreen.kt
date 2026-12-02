package com.alpha.repairaudit.ui.sessions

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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.OperatingModeState
import com.alpha.repairaudit.core.model.RepairSession
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.ui.theme.RepairAuditTheme

/**
 * Stateful Repair Sessions overview screen (B3.5, B3.6).
 */
@Composable
fun RepairSessionsScreen(
    viewModel: RepairSessionsViewModel,
    onOpenFullSessionSetup: () -> Unit,
    onOpenPreRepairChecklist: () -> Unit,
    onOpenSessionDetail: (String) -> Unit,
    onOpenTimeline: (String?) -> Unit,
    onOpenReports: (String?) -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsState()

    RepairSessionsContent(
        uiState = uiState,
        onOpenFullSessionSetup = onOpenFullSessionSetup,
        onOpenPreRepairChecklist = onOpenPreRepairChecklist,
        onOpenSessionDetail = onOpenSessionDetail,
        onOpenTimeline = onOpenTimeline,
        onOpenReports = onOpenReports,
        onRequestFinishSession = viewModel::onRequestFinishCurrentSession,
        onConfirmFinishSession = viewModel::onConfirmFinishCurrentSession,
        onDismissFinishConfirmation = viewModel::onDismissFinishConfirmation,
        onConfirmContinueBaseline = viewModel::onConfirmContinueBaseline,
        onReconcileRecovery = viewModel::onReconcileRecovery,
        modifier = modifier
    )
}

/**
 * Stateless Repair Sessions overview UI displaying current non-terminal session state,
 * completion trigger, and historical sessions (B3.5, B3.6).
 */
@Composable
fun RepairSessionsContent(
    uiState: RepairSessionsUiState,
    onOpenFullSessionSetup: () -> Unit,
    onOpenPreRepairChecklist: () -> Unit,
    onOpenSessionDetail: (String) -> Unit,
    onOpenTimeline: (String?) -> Unit,
    onOpenReports: (String?) -> Unit,
    onRequestFinishSession: () -> Unit,
    onConfirmFinishSession: () -> Unit,
    onDismissFinishConfirmation: () -> Unit,
    onConfirmContinueBaseline: () -> Unit,
    onReconcileRecovery: () -> Unit,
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
            text = "Repair checks",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Start a check before repair. When your phone comes back, finish it here and review your report.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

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
                Text("Loading your repair checks...", style = MaterialTheme.typography.bodyMedium)
            }
        } else if (uiState.currentSession != null && uiState.currentPresentation != null) {
            val current = uiState.currentSession
            val presentation = uiState.currentPresentation

            SessionStatusBannerCard(
                session = current,
                presentation = presentation,
                modeState = uiState.modeState
            )

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (presentation.canConfirmPartialBaseline) {
                    Button(
                        onClick = onConfirmContinueBaseline,
                        enabled = !uiState.isProcessingAction,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (uiState.isProcessingAction) "Checking your files again..."
                            else "Try checking your files again"
                        )
                    }
                }

                if (presentation.canFinishSession) {
                    Button(
                        onClick = onRequestFinishSession,
                        enabled = !uiState.isProcessingAction,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (uiState.isProcessingAction) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Checking files...")
                        } else {
                            Text("Finish repair check")
                        }
                    }
                }

                if (presentation.canReconcileRecovery) {
                    OutlinedButton(
                        onClick = onReconcileRecovery,
                        enabled = !uiState.isProcessingAction,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Try checks again")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { onOpenSessionDetail(current.id) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Repair check status")
                    }
                    OutlinedButton(
                        onClick = { onOpenTimeline(current.id) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Activity during repair")
                    }
                }
            }
        } else {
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
                        text = "No repair check is running",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = when (uiState.modeState?.mode) {
                            OperatingMode.LIGHTWEIGHT_STANDBY ->
                                "Background checks are on. They pause while a repair check is running and return when it is finished."
                            else ->
                                "No checks are running. Choose what to check before handing over your phone."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = onOpenFullSessionSetup,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Start repair check")
                    }
                    OutlinedButton(
                        onClick = onOpenPreRepairChecklist,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Before handing over your phone")
                    }
                }
            }
        }

        // Session history
        Text(
            text = "Past repair checks (${uiState.historicalSessions.size})",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )

        if (uiState.historicalSessions.isEmpty()) {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "No past repair checks yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp)
                )
            }
        } else {
            uiState.historicalSessions.forEach { item ->
                HistoricalSessionCard(
                    item = item,
                    onClick = { onOpenSessionDetail(item.session.id) },
                    onOpenReport = { onOpenReports(item.session.id) }
                )
            }
        }
    }

    val current = uiState.currentSession
    if (uiState.isFinishConfirmationVisible && current != null) {
        FinishSessionConfirmationDialog(
            sessionId = current.id,
            isInterrupted = current.status == SessionStatus.INTERRUPTED,
            standbyEnabledBeforeSession = current.configuration.standbyEnabledBeforeSession,
            onConfirmFinish = onConfirmFinishSession,
            onDismiss = onDismissFinishConfirmation
        )
    }
}

@Composable
private fun HistoricalSessionCard(
    item: SessionListItemUiModel,
    onClick: () -> Unit,
    onOpenReport: () -> Unit
) {
    val session = item.session
    val presentation = item.presentation
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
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
                    text = "Repair from ${SessionFormatters.formatTimestamp(session.startedAtEpochMillis ?: session.createdAtEpochMillis)}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                SessionStatusBadge(
                    label = presentation.badgeLabel,
                    tone = presentation.badgeTone
                )
            }

            Text(
                text = "Started: ${SessionFormatters.formatTimestamp(session.startedAtEpochMillis ?: session.createdAtEpochMillis)} • Finished: ${session.endedAtEpochMillis?.let { SessionFormatters.formatTimestamp(it) } ?: "Still running"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onClick,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Repair check status")
                }
                if (presentation.canViewReport) {
                    Button(
                        onClick = onOpenReport,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("View report")
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun RepairSessionsPreview() {
    val config = com.alpha.repairaudit.core.model.MonitoringConfiguration(
        watchedApps = emptyList(),
        scanTargets = emptyList(),
        periodicScanIntervalMinutes = 60L,
        standbyEnabledBeforeSession = true
    )
    val activeSession = RepairSession(
        id = "session-101",
        status = SessionStatus.ACTIVE,
        createdAtEpochMillis = 1_700_000_000_000L,
        startedAtEpochMillis = 1_700_000_001_000L,
        endedAtEpochMillis = null,
        configuration = config,
        baselineScanId = "starting check-session-101"
    )
    val completedSession = RepairSession(
        id = "session-100",
        status = SessionStatus.COMPLETED,
        createdAtEpochMillis = 1_699_000_000_000L,
        startedAtEpochMillis = 1_699_000_001_000L,
        endedAtEpochMillis = 1_699_003_600_000L,
        configuration = config,
        baselineScanId = "starting check-100",
        finalScanId = "final-100",
        reportId = "report-100",
        finalScanRequestedAtEpochMillis = 1_699_003_500_000L
    )
    val modeState = OperatingModeState(OperatingMode.FULL_REPAIR_SESSION, activeSession.id, 1_700_000_001_000L)
    RepairAuditTheme {
        RepairSessionsContent(
            uiState = RepairSessionsUiState(
                isLoading = false,
                modeState = modeState,
                currentSession = activeSession,
                currentPresentation = SessionStatusMapper.present(activeSession, modeState),
                sessions = listOf(
                    SessionListItemUiModel(activeSession, SessionStatusMapper.present(activeSession, modeState)),
                    SessionListItemUiModel(completedSession, SessionStatusMapper.present(completedSession, modeState))
                )
            ),
            onOpenFullSessionSetup = {},
            onOpenPreRepairChecklist = {},
            onOpenSessionDetail = {},
            onOpenTimeline = {},
            onOpenReports = {},
            onRequestFinishSession = {},
            onConfirmFinishSession = {},
            onDismissFinishConfirmation = {},
            onConfirmContinueBaseline = {},
            onReconcileRecovery = {}
        )
    }
}
