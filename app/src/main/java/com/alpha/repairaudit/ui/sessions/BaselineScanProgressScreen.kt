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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.ReportCoverage
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.TargetScanStatus
import com.alpha.repairaudit.monitoring.files.BaselineFileMediaReceipt
import com.alpha.repairaudit.monitoring.files.BaselineReceiptTargetSummary
import com.alpha.repairaudit.monitoring.files.BaselineScanProgress
import com.alpha.repairaudit.monitoring.files.ScanProgressError
import com.alpha.repairaudit.monitoring.files.ScanProgressPhase
import com.alpha.repairaudit.ui.sessions.SessionFormatters.displayName
import com.alpha.repairaudit.ui.theme.RepairAuditTheme
import kotlin.math.roundToInt

/**
 * Stateful Scan Progress & Baseline Receipt screen (B6.7, B6.8).
 */
@Composable
fun BaselineScanProgressScreen(
    sessionId: String,
    viewModel: BaselineScanProgressViewModel,
    onBackToSessionDetail: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    LaunchedEffect(sessionId) {
        viewModel.loadSession(sessionId)
    }

    val uiState by viewModel.uiState.collectAsState()

    BaselineScanProgressContent(
        uiState = uiState,
        onRetryBaseline = viewModel::onRetryBaselineScan,
        onRequestPartialProceed = viewModel::onRequestPartialBaselineProceed,
        onConfirmPartialProceed = viewModel::onConfirmPartialBaselineProceed,
        onDismissPartialProceed = viewModel::onDismissPartialBaselineProceed,
        onGenerateReceipt = viewModel::onGenerateAndPersistReceipt,
        onBackToSessionDetail = onBackToSessionDetail,
        modifier = modifier
    )
}

/**
 * Stateless Scan Progress & Baseline Receipt UI (B6.7, B6.8).
 */
@Composable
fun BaselineScanProgressContent(
    uiState: BaselineScanProgressUiState,
    onRetryBaseline: () -> Unit,
    onRequestPartialProceed: () -> Unit,
    onConfirmPartialProceed: () -> Unit,
    onDismissPartialProceed: () -> Unit,
    onGenerateReceipt: () -> Unit,
    onBackToSessionDetail: (String) -> Unit,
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
            text = "Your starting check",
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
                    text = com.alpha.repairaudit.ui.components.friendlyErrorMessage(),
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
                Text("Loading your starting check...", style = MaterialTheme.typography.bodyMedium)
            }
            return@Column
        }

        val progress = uiState.progress
        if (progress == null) {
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
                        text = "No starting check yet",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Your starting check will appear here once it begins.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            OutlinedButton(
                onClick = { onBackToSessionDetail(uiState.sessionId) },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Back to repair check")
            }
            return@Column
        }

        // Progress overview card (B6.7)
        ScanProgressSummaryCard(
            progress = progress,
            reportCoverage = uiState.reportCoverage,
            partialConfirmedByOwner = uiState.partialConfirmedByOwner
        )

        // Action buttons (Retry / Explicit Partial Confirm / Receipt / Back)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (uiState.canProceedWithPartialBaseline) {
                Button(
                    onClick = onRequestPartialProceed,
                    enabled = !uiState.isProcessingAction,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Review missed items and try again")
                }
            }

            if (uiState.canRetryBaseline) {
                OutlinedButton(
                    onClick = onRetryBaseline,
                    enabled = !uiState.isProcessingAction,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(if (uiState.isProcessingAction) "Checking your files again..." else "Check your files again")
                }
            }

            if (uiState.baselineRun?.endedAtEpochMillis != null) {
                OutlinedButton(
                    onClick = onGenerateReceipt,
                    enabled = !uiState.isProcessingAction,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ReceiptLong,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Save or update your starting record")
                }
            }

            OutlinedButton(
                onClick = { onBackToSessionDetail(uiState.sessionId) },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Back to repair check")
            }
        }

        // Errors list (B6.7)
        ScanErrorsCard(errors = progress.errors)

        // Baseline Receipt Card (B6.8)
        uiState.receipt?.let { receipt ->
            BaselineReceiptCard(receipt = receipt)
        }
    }

    if (uiState.isPartialConfirmationDialogVisible) {
        val progress = uiState.progress
        AlertDialog(
            onDismissRequest = onDismissPartialProceed,
            title = {
                Text(
                    text = "Try the starting check again?",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Some selected files could not be checked. Restore access to them, then try again.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = "• Discovered: ${progress?.discoveredFilesCount ?: 0}\n" +
                            "• Verified: ${progress?.hashedFilesCount ?: 0}\n" +
                            "• Errors/Could not check: ${progress?.failedFilesCount ?: 0} item(s), ${progress?.errors?.size ?: 0} recorded issue(s)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Your repair check will start only after all selected files have been checked. Files that could not be checked are not reported as deleted.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            confirmButton = {
                Button(onClick = onConfirmPartialProceed) {
                    Text("Retry check")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissPartialProceed) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun ScanProgressSummaryCard(
    progress: BaselineScanProgress,
    reportCoverage: ReportCoverage,
    partialConfirmedByOwner: Boolean
) {
    val isInProgress = progress.phase == ScanProgressPhase.ENUMERATING ||
        progress.phase == ScanProgressPhase.HASHING
    val (containerColor, contentColor, icon) = when {
        progress.phase == ScanProgressPhase.FAILED || progress.phase == ScanProgressPhase.CANCELLED -> Triple(
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
            Icons.Default.ErrorOutline
        )
        progress.hasPartialFailures || reportCoverage == ReportCoverage.PARTIAL -> Triple(
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer,
            Icons.Default.WarningAmber
        )
        progress.phase == ScanProgressPhase.COMPLETED -> Triple(
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
            Icons.Default.CheckCircle
        )
        else -> Triple(
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant,
            Icons.Default.Refresh
        )
    }

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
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
                    Icon(imageVector = icon, contentDescription = null, tint = contentColor)
                    Text(
                    text = "Checking your selected files…",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = contentColor
                    )
                }
                Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = com.alpha.repairaudit.ui.components.consumerCopy(reportCoverage.displayName()),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            if (isInProgress) {
                LinearProgressIndicator(
                    progress = { progress.hashingProgressFraction },
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                LinearProgressIndicator(
                    progress = {
                        if (progress.discoveredFilesCount > 0) progress.hashingProgressFraction else 1f
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            val pct = (progress.hashingProgressFraction * 100f).roundToInt()
            Text(
                text = buildString {
                    appendLine("Folders checked: ${progress.completedTargets} of ${progress.totalTargets}")
                    appendLine("Files checked: ${progress.scannedFilesCount} of ${progress.discoveredFilesCount} ($pct%)")
                    appendLine("Could not check: ${progress.failedFilesCount}")
                    if (!progress.currentTargetName.isNullOrBlank()) {
                        appendLine("Checking folder: ${com.alpha.repairaudit.ui.components.friendlyLocation(progress.currentTargetName.orEmpty())}")
                    }
                    if (!progress.currentFileName.isNullOrBlank()) {
                        appendLine("Checking item: ${com.alpha.repairaudit.ui.components.friendlyFileName(progress.currentFileName)}")
                    }
                    if (partialConfirmedByOwner) {
                        append("You chose to try again. Some items may still be unchecked.")
                    } else {
                        append("Some selected items may not be checked.")
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = contentColor
            )
        }
    }
}

@Composable
private fun ScanErrorsCard(errors: List<ScanProgressError>) {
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
                text = "Items that could not be checked (${errors.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            if (errors.isEmpty()) {
                Text(
                    text = "All selected items were checked.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                errors.take(25).forEachIndexed { idx, err ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = buildString {
                                append(com.alpha.repairaudit.ui.components.friendlyLocation(err.targetName))
                                if (!err.itemName.isNullOrBlank()) {
                                    append(" • ${com.alpha.repairaudit.ui.components.friendlyLocation(err.itemName)}")
                                }
                                if (err.hashStatus != null) append(" · ${com.alpha.repairaudit.ui.components.friendlyStatus(err.hashStatus.name)}")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Try opening this folder or item again, then repeat the check.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (idx < errors.take(25).lastIndex) {
                        HorizontalDivider()
                    }
                }
                if (errors.size > 25) {
                    Text(
                        text = "...and ${errors.size - 25} more items.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun BaselineReceiptCard(receipt: BaselineFileMediaReceipt) {
    com.alpha.repairaudit.ui.components.ReviewSection("Your starting record") {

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
                text = "Starting check summary",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )

            Text(
                text = buildString {
                    appendLine("Checked: ${receipt.scanEndedAtEpochMillis?.let { SessionFormatters.formatTimestamp(it) } ?: "Still in progress"}")
                    appendLine("Folders and items chosen: ${receipt.selectedMonitoringScope.size}")
                    appendLine("Items found: ${receipt.fileInventory.size}")
                    appendLine("Items checked: ${receipt.totalHashedCount}")
                    append("Could not check: ${receipt.failedOrUnavailableCount}")
                },
                style = MaterialTheme.typography.bodySmall
            )

            if (receipt.targetSummaries.isNotEmpty()) {
                HorizontalDivider()
                Text(
                    text = "Folders checked",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                receipt.targetSummaries.forEach { target ->
                    Text(
                        text = "• ${com.alpha.repairaudit.ui.components.friendlyLocation(target.displayName)}: ${com.alpha.repairaudit.ui.components.friendlyStatus(target.scanStatus.name)} · ${target.hashedCount} of ${target.enumeratedCount} items checked",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (receipt.coverageLimitations.isNotEmpty()) {
                HorizontalDivider()
                Text(
                    text = "What could not be checked",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.error
                )
                receipt.coverageLimitations.forEach { note ->
                    Text(
                        text = "• ${com.alpha.repairaudit.ui.components.consumerCopy(note)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
    }
}

@Preview(showBackground = true)
@Composable
private fun BaselineScanProgressPartialPreview() {
    val progress = BaselineScanProgress(
        sessionId = "session-preview-1",
        scanRunId = "starting check-session-preview-1",
        phase = ScanProgressPhase.PARTIAL,
        completedTargets = 2,
        totalTargets = 2,
        discoveredFilesCount = 12,
        scannedFilesCount = 12,
        hashedFilesCount = 10,
        failedFilesCount = 2,
        errors = listOf(
            ScanProgressError(
                targetId = "target-images",
                targetName = "Images",
                itemName = "cloud_photo.jpg",
                hashStatus = FileHashStatus.CLOUD_ITEM_OFFLINE,
                accessStatus = FileAccessStatus.CLOUD_ITEM_OFFLINE,
                message = "Cloud item offline"
            )
        ),
        reportCoverage = ReportCoverage.PARTIAL,
        updatedAtEpochMillis = 1_735_689_700_000L
    )
    val receipt = BaselineFileMediaReceipt(
        receiptId = "receipt-starting check-1",
        sessionId = "session-preview-1",
        scanRunId = "starting check-session-preview-1",
        scanRequestedAtEpochMillis = 1_735_689_600_000L,
        scanStartedAtEpochMillis = 1_735_689_601_000L,
        scanEndedAtEpochMillis = 1_735_689_700_000L,
        generatedAtEpochMillis = 1_735_689_700_000L,
        selectedMonitoringScope = listOf(
            ScanTarget("target-images", ScanTargetType.MEDIASTORE_IMAGES, "Images")
        ),
        targetSummaries = listOf(
            BaselineReceiptTargetSummary(
                targetId = "target-images",
                targetType = ScanTargetType.MEDIASTORE_IMAGES,
                displayName = "Images",
                uri = null,
                scanStatus = TargetScanStatus.PARTIAL,
                enumeratedCount = 12,
                hashedCount = 10,
                failedOrUnavailableCount = 2,
                details = "2 items could not be verified"
            )
        ),
        totalDiscoveredCount = 12,
        totalHashedCount = 10,
        failedOrUnavailableCount = 2,
        hashStatusBreakdown = mapOf(
            FileHashStatus.SUCCESS to 10,
            FileHashStatus.CLOUD_ITEM_OFFLINE to 2
        ),
        fileInventory = emptyList(),
        scanCoverage = ReportCoverage.PARTIAL,
        coverageLimitations = listOf("2 items could not be verified"),
        partialBaselineConfirmedByOwner = false,
        receiptDigestSha256 = "a".repeat(64)
    )
    RepairAuditTheme {
        BaselineScanProgressContent(
            uiState = BaselineScanProgressUiState(
                isLoading = false,
                sessionId = "session-preview-1",
                progress = progress,
                receipt = receipt,
                reportCoverage = ReportCoverage.PARTIAL
            ),
            onRetryBaseline = {},
            onRequestPartialProceed = {},
            onConfirmPartialProceed = {},
            onDismissPartialProceed = {},
            onGenerateReceipt = {},
            onBackToSessionDetail = {}
        )
    }
}
