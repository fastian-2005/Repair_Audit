package com.alpha.repairaudit.ui.sessions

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
import com.alpha.repairaudit.core.model.CollectorType
import com.alpha.repairaudit.core.model.EvidenceSource
import com.alpha.repairaudit.core.model.GapIntervalKnowledge
import com.alpha.repairaudit.core.model.GapReason
import com.alpha.repairaudit.core.model.GapRecoveryState
import com.alpha.repairaudit.core.model.MonitoringConfiguration
import com.alpha.repairaudit.core.model.MonitoringGap
import com.alpha.repairaudit.core.model.MonitoringHealth
import com.alpha.repairaudit.core.model.MonitoringStatus
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.OperatingModeState
import com.alpha.repairaudit.core.model.RepairSession
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.ui.theme.RepairAuditTheme

/**
 * Stateful Session Status & Completion screen (B3.5, B3.6).
 */
@Composable
fun SessionDetailScreen(
    sessionId: String,
    viewModel: SessionDetailViewModel,
    onOpenTimeline: (String) -> Unit,
    onOpenReport: (String) -> Unit,
    onOpenNewSessionSetup: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenScanProgress: ((String) -> Unit)? = null,
    onOpenFileChanges: ((String) -> Unit)? = null,
    onOpenMonitoringHealth: ((String) -> Unit)? = null
) {
    LaunchedEffect(sessionId) {
        viewModel.loadSession(sessionId)
    }

    val uiState by viewModel.uiState.collectAsState()

    SessionDetailContent(
        uiState = uiState,
        onOpenTimeline = onOpenTimeline,
        onOpenReport = onOpenReport,
        onOpenNewSessionSetup = onOpenNewSessionSetup,
        onRequestFinishSession = viewModel::onRequestFinishSession,
        onConfirmFinishSession = viewModel::onConfirmFinishSession,
        onDismissFinishConfirmation = viewModel::onDismissFinishConfirmation,
        onConfirmContinueBaseline = viewModel::onConfirmContinueBaseline,
        onReconcileRecovery = viewModel::onReconcileRecovery,
        onFinalizePendingReport = viewModel::onFinalizePendingReport,
        onOpenScanProgress = onOpenScanProgress,
        onOpenFileChanges = onOpenFileChanges,
        onOpenMonitoringHealth = onOpenMonitoringHealth,
        modifier = modifier
    )
}

/**
 * Stateless Session Status & Completion UI (B3.5, B3.6).
 */
@Composable
fun SessionDetailContent(
    uiState: SessionDetailUiState,
    onOpenTimeline: (String) -> Unit,
    onOpenReport: (String) -> Unit,
    onOpenNewSessionSetup: () -> Unit,
    onRequestFinishSession: () -> Unit,
    onConfirmFinishSession: () -> Unit,
    onDismissFinishConfirmation: () -> Unit,
    onConfirmContinueBaseline: () -> Unit,
    onReconcileRecovery: () -> Unit,
    modifier: Modifier = Modifier,
    onFinalizePendingReport: (() -> Unit)? = null,
    onOpenScanProgress: ((String) -> Unit)? = null,
    onOpenFileChanges: ((String) -> Unit)? = null,
    onOpenMonitoringHealth: ((String) -> Unit)? = null
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "Repair check",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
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
                Text("Loading your repair check...", style = MaterialTheme.typography.bodyMedium)
            }
            return@Column
        }

        val session = uiState.session
        val presentation = uiState.presentation
        if (session == null || presentation == null) {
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
                        text = "Repair check not found",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "This repair record could not be found. Return to Repairs or start a new check.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = onOpenNewSessionSetup,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Start a new repair check")
                    }
                }
            }
            return@Column
        }

        SessionStatusBannerCard(
            session = session,
            presentation = presentation,
            modeState = uiState.modeState
        )

        // Primary lifecycle actions (B3.5, B3.6)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (presentation.canConfirmPartialBaseline) {
                Button(
                    onClick = onConfirmContinueBaseline,
                    enabled = !uiState.isProcessingAction,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        if (uiState.isProcessingAction) "Retrying check…"
                        else "Retry starting check"
                    )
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

            if (session.status == SessionStatus.AWAITING_FINAL_SCAN && onFinalizePendingReport != null) {
                Button(
                    onClick = onFinalizePendingReport,
                    enabled = !uiState.isProcessingAction,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        if (uiState.isProcessingAction) "Preparing report..."
                        else "Finish report"
                    )
                }
            }

            if (presentation.displayStatus == SessionDisplayStatus.FAILED) {
                Button(
                    onClick = onOpenNewSessionSetup,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Start a new repair check")
                }
            }

            if (onOpenScanProgress != null) {
                OutlinedButton(
                    onClick = { onOpenScanProgress(session.id) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Starting check")
                }
            }

            if (onOpenFileChanges != null) {
                OutlinedButton(
                    onClick = { onOpenFileChanges(session.id) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("See file changes")
                }
            }

            if (onOpenMonitoringHealth != null) {
                OutlinedButton(
                    onClick = { onOpenMonitoringHealth(session.id) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Check status and missed activity")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = { onOpenTimeline(session.id) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("View activity")
                }
                if (presentation.canViewReport) {
                    Button(
                        onClick = { onOpenReport(session.id) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("View report")
                    }
                } else {
                    OutlinedButton(
                        onClick = { onOpenReport(session.id) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Report")
                    }
                }
            }
        }

        SessionCollectorHealthCard(healthItems = uiState.healthItems)

        SessionMonitoringGapsCard(gaps = uiState.gaps)

        SessionScopeAndScansCard(
            session = session,
            scans = uiState.scans,
            reportSummary = uiState.reportData?.summary,
            periodicScanSchedule = uiState.periodicScanSchedule
        )
    }

    val session = uiState.session
    if (uiState.isFinishConfirmationVisible && session != null) {
        FinishSessionConfirmationDialog(
            sessionId = session.id,
            isInterrupted = session.status == SessionStatus.INTERRUPTED,
            standbyEnabledBeforeSession = session.configuration.standbyEnabledBeforeSession,
            onConfirmFinish = onConfirmFinishSession,
            onDismiss = onDismissFinishConfirmation
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun SessionDetailInterruptedPreview() {
    val config = MonitoringConfiguration(
        watchedApps = emptyList(),
        scanTargets = emptyList(),
        periodicScanIntervalMinutes = 60L,
        standbyEnabledBeforeSession = true
    )
    val session = RepairSession(
        id = "session-interrupted-1",
        status = SessionStatus.INTERRUPTED,
        createdAtEpochMillis = 1_700_000_000_000L,
        startedAtEpochMillis = 1_700_000_001_000L,
        endedAtEpochMillis = null,
        configuration = config,
        baselineScanId = "starting check-1"
    )
    val modeState = OperatingModeState(OperatingMode.FULL_REPAIR_SESSION, session.id, 1_700_000_001_000L)
    val health = listOf(
        MonitoringHealth(
            id = "h1",
            operatingMode = OperatingMode.FULL_REPAIR_SESSION,
            sessionId = session.id,
            collector = CollectorType.SESSION_CONTROLLER,
            status = MonitoringStatus.MANUAL_RESUME_REQUIRED,
            checkedAtEpochMillis = 1_700_000_500_000L,
            lastSuccessfulCollectionAtEpochMillis = 1_700_000_100_000L,
            details = "Process restart observed during repair session"
        )
    )
    val gaps = listOf(
        MonitoringGap(
            id = "g1",
            operatingMode = OperatingMode.FULL_REPAIR_SESSION,
            sessionId = session.id,
            collector = CollectorType.SESSION_CONTROLLER,
            startedAtEpochMillis = null,
            endedAtEpochMillis = null,
            detectedAtEpochMillis = 1_700_000_500_000L,
            reason = GapReason.PROCESS_RESTART,
            source = EvidenceSource.MONITORING_SCHEDULER,
            recoveryState = GapRecoveryState.MANUAL_RESUME_REQUIRED,
            intervalKnowledge = GapIntervalKnowledge.UNKNOWN,
            details = "Recovery found a monitoring interruption; its interval is unknown."
        )
    )
    RepairAuditTheme {
        SessionDetailContent(
            uiState = SessionDetailUiState(
                isLoading = false,
                sessionId = session.id,
                session = session,
                modeState = modeState,
                presentation = SessionStatusMapper.present(session, modeState, health, gaps),
                healthItems = health,
                gaps = gaps
            ),
            onOpenTimeline = {},
            onOpenReport = {},
            onOpenNewSessionSetup = {},
            onRequestFinishSession = {},
            onConfirmFinishSession = {},
            onDismissFinishConfirmation = {},
            onConfirmContinueBaseline = {},
            onReconcileRecovery = {}
        )
    }
}
