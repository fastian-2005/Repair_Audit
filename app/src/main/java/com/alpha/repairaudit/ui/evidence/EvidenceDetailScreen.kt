package com.alpha.repairaudit.ui.evidence

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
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
import com.alpha.repairaudit.core.model.AppActivityEvent
import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.EvidenceRecord
import com.alpha.repairaudit.core.model.EvidenceSource
import com.alpha.repairaudit.core.model.FileChangeFinding
import com.alpha.repairaudit.core.model.FileChangeType
import com.alpha.repairaudit.core.model.FileScanItem
import com.alpha.repairaudit.core.model.MonitoringGap
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.ScanRun
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.UsbConnectionObservation
import com.alpha.repairaudit.ui.sessions.SessionFormatters
import com.alpha.repairaudit.ui.sessions.SessionFormatters.displayName
import com.alpha.repairaudit.ui.theme.RepairAuditTheme

/**
 * Stateful Evidence Details screen (B8.6).
 */
@Composable
fun EvidenceDetailScreen(
    sessionId: String?,
    findingId: String?,
    evidenceId: String?,
    baselineScanId: String?,
    comparisonScanId: String?,
    viewModel: EvidenceDetailViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    LaunchedEffect(sessionId, findingId, evidenceId, baselineScanId, comparisonScanId) {
        viewModel.loadDetail(
            sessionId = sessionId,
            findingId = findingId,
            evidenceId = evidenceId,
            baselineScanId = baselineScanId,
            comparisonScanId = comparisonScanId
        )
    }

    val uiState by viewModel.uiState.collectAsState()

    EvidenceDetailContent(
        uiState = uiState,
        onBack = onBack,
        modifier = modifier
    )
}

/**
 * Stateless Evidence Details UI (B8.6).
 */
@Composable
fun EvidenceDetailContent(
    uiState: EvidenceDetailUiState,
    onBack: () -> Unit,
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
                text = uiState.finding?.let {
                    when (it.type) {
                        com.alpha.repairaudit.core.model.FileChangeType.ADDED -> "New file"
                        com.alpha.repairaudit.core.model.FileChangeType.REMOVED -> "File not found"
                        com.alpha.repairaudit.core.model.FileChangeType.MODIFIED -> "Changed file"
                        com.alpha.repairaudit.core.model.FileChangeType.LIKELY_MOVED_OR_RENAMED -> "Possibly moved or renamed"
                        com.alpha.repairaudit.core.model.FileChangeType.DUPLICATE -> "Matching copies"
                        com.alpha.repairaudit.core.model.FileChangeType.UNAVAILABLE -> "Could not check"
                    }
                } ?: "Activity details",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            EvidenceClassificationBadge(classification = uiState.classification)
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
                Text("Loading change details...", style = MaterialTheme.typography.bodyMedium)
            }
            return@Column
        }

        EvidenceClassificationCallout(classification = uiState.classification)

        // Explanation & Summary
        DetailSectionCard(title = "What this means") {
            Text(
                text = uiState.finding?.let { com.alpha.repairaudit.ui.components.findingDescription(it.type) } ?: "Recorded information from this check. The app cannot tell who made a change.",
                style = MaterialTheme.typography.bodyMedium
            )
        }

        DetailSectionCard(title = "When it was checked") {
            if (uiState.timestampDetails.isEmpty()) {
                Text("No times recorded.", style = MaterialTheme.typography.bodySmall)
            } else {
                uiState.timestampDetails.forEach { ts ->
                    Text(
                        text = "• ${com.alpha.repairaudit.ui.components.consumerCopy(ts.label)}: ${ts.epochMillis?.let { SessionFormatters.formatTimestamp(it) } ?: (ts.fallbackNote?.let { note -> com.alpha.repairaudit.ui.components.consumerCopy(note) } ?: "Not recorded")}",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        // Baseline & Comparison File Items
        if (uiState.baselineFileItems.isNotEmpty()) {
            FileItemsDetailCard(
                title = "Files before repair (${uiState.baselineFileItems.size})",
                items = uiState.baselineFileItems,
                targetNames = uiState.targetNames
            )
        }
        if (uiState.comparisonFileItems.isNotEmpty()) {
            FileItemsDetailCard(
                title = "Files after repair (${uiState.comparisonFileItems.size})",
                items = uiState.comparisonFileItems,
                targetNames = uiState.targetNames
            )
        }

        // Relevant Scan Records
        RelevantScansCard(scans = uiState.relevantScanRuns)

        // Supporting Evidence & Activity
        SupportingInformationCard(
            supportingEvidence = uiState.supportingEvidenceRecords,
            appEvents = uiState.supportingAppEvents,
            usbObservations = uiState.supportingUsbObservations,
            overlappingGaps = uiState.overlappingMonitoringGaps
        )

        EvidenceClassificationLegendCard()

        OutlinedButton(
            onClick = onBack,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Back")
        }
    }
}

@Composable
private fun FileItemsDetailCard(
    title: String,
    items: List<FileScanItem>,
    targetNames: Map<String, String>
) {
    DetailSectionCard(title = title) {
        items.forEachIndexed { idx, item ->
            val folderName = targetNames[item.targetId]?.takeIf { it.isNotBlank() }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = com.alpha.repairaudit.ui.components.friendlyFileName(item.displayName),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                EvidenceClassificationBadge(classification = item.classification, compact = true)
            }
            Text(
                text = folderName?.let { "Folder: ${com.alpha.repairaudit.ui.components.friendlyLocation(it)}" } ?: "Folder name not available",
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                text = "Size: ${item.sizeBytes?.let { "$it bytes" } ?: "Not known"} · Last changed: ${SessionFormatters.formatTimestamp(item.modifiedAtEpochMillis)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (idx < items.lastIndex) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            }
        }
    }
}

@Composable
private fun RelevantScansCard(scans: List<ScanRun>) {
    DetailSectionCard(title = "Related checks (${scans.size})") {
        if (scans.isEmpty()) {
            Text(
                text = "No other checks are linked to this change.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            scans.forEachIndexed { idx, scan ->
                Text(
                    text = "${scan.type.displayName()}: ${com.alpha.repairaudit.ui.components.friendlyStatus(scan.status.name)}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Checked: ${SessionFormatters.formatTimestamp(scan.startedAtEpochMillis ?: scan.requestedAtEpochMillis)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Items checked: ${scan.itemCount}",
                    style = MaterialTheme.typography.bodySmall
                )
                scan.targetOutcomes.forEach { outcome ->
                    Text(
                        text = "  • ${com.alpha.repairaudit.ui.components.friendlyStatus(outcome.status.name)} · ${outcome.enumeratedCount} items checked",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (idx < scans.lastIndex) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                }
            }
        }
    }
}

@Composable
private fun SupportingInformationCard(
    supportingEvidence: List<EvidenceRecord>,
    appEvents: List<AppActivityEvent>,
    usbObservations: List<UsbConnectionObservation>,
    overlappingGaps: List<MonitoringGap>
) {
    DetailSectionCard(
        title = "Other things noticed (${supportingEvidence.size + appEvents.size + usbObservations.size + overlappingGaps.size})"
    ) {
        if (supportingEvidence.isEmpty() && appEvents.isEmpty() && usbObservations.isEmpty() && overlappingGaps.isEmpty()) {
            Text(
                text = "Nothing else was recorded around this change.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            return@DetailSectionCard
        }

        supportingEvidence.forEach { rec ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "• ${com.alpha.repairaudit.ui.components.consumerCopy(rec.type.name.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() })}",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                EvidenceClassificationBadge(classification = rec.classification, compact = true)
            }
            Text(
                text = "  Noticed: ${SessionFormatters.formatTimestamp(rec.collectedAtEpochMillis)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        appEvents.forEach { ev ->
            Text(
                text = "• ${com.alpha.repairaudit.ui.components.friendlyAppName(ev.appLabelSnapshot, ev.packageName)}: ${com.alpha.repairaudit.ui.components.activityName(ev.eventType)} at ${SessionFormatters.formatTimestamp(ev.eventAtEpochMillis)}",
                style = MaterialTheme.typography.bodySmall
            )
        }

        usbObservations.forEach { usb ->
            Text(
                text = "• ${com.alpha.repairaudit.ui.components.usbMessage(usb.connectionState, usb.mtpEnabled, usb.ptpEnabled).title} at ${SessionFormatters.formatTimestamp(usb.eventAtEpochMillis ?: usb.collectedAtEpochMillis)}",
                style = MaterialTheme.typography.bodySmall
            )
        }

        overlappingGaps.forEach { gap ->
            Text(
                text = "• Some checks were missed at ${SessionFormatters.formatTimestamp(gap.detectedAtEpochMillis)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
    }
}

@Composable
private fun DetailSectionCard(title: String, content: @Composable () -> Unit) {
    com.alpha.repairaudit.ui.components.ReviewSection(
        title = title,
        initiallyExpanded = title == "What this means"
    ) { content() }
}

@Preview(showBackground = true)
@Composable
private fun EvidenceDetailPreview() {
    RepairAuditTheme {
        EvidenceDetailContent(
            uiState = EvidenceDetailUiState(
                isLoading = false,
                sessionId = "s-1",
                finding = FileChangeFinding(
                    id = "f-1",
                    sessionId = "s-1",
                    type = FileChangeType.ADDED,
                    baselineScanId = "base-1",
                    comparisonScanId = "per-1",
                    baselineItemIds = emptyList(),
                    comparisonItemIds = listOf("item-1"),
                    classification = EvidenceClassification.INFERRED,
                    explanation = "New file 'invoice.pdf' appeared in Documents.",
                    comparedAtEpochMillis = 1_735_690_100_000L
                ),
                relevantScanRuns = listOf(
                    ScanRun(
                        id = "base-1",
                        sessionId = "s-1",
                        type = ScanType.BASELINE,
                        status = ScanStatus.COMPLETED,
                        requestedAtEpochMillis = 1_735_689_000_000L,
                        startedAtEpochMillis = 1_735_689_001_000L,
                        endedAtEpochMillis = 1_735_689_010_000L,
                        targetIds = listOf("saf-1")
                    )
                ),
                headline = "ADDED (Inferred)",
                summaryExplanation = "New file 'invoice.pdf' appeared in Documents.",
                classification = EvidenceClassification.INFERRED,
                source = EvidenceSource.FILE_COMPARISON,
                operatingMode = OperatingMode.FULL_REPAIR_SESSION,
                timestampDetails = listOf(
                    EvidenceTimestampDetail("Comparison Computed At", 1_735_690_100_000L),
                    EvidenceTimestampDetail("Actual Change Time", null, "Not established from scan comparison alone")
                )
            ),
            onBack = {}
        )
    }
}
