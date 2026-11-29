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
import com.alpha.repairaudit.monitoring.files.FileChangeDetectionEngine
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
                text = uiState.headline,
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
                Text("Loading finding details & supporting records...", style = MaterialTheme.typography.bodyMedium)
            }
            return@Column
        }

        EvidenceClassificationCallout(classification = uiState.classification)

        // Explanation & Summary
        DetailSectionCard(title = "Finding Summary") {
            Text(
                text = uiState.summaryExplanation,
                style = MaterialTheme.typography.bodyMedium
            )
            uiState.finding?.let { finding ->
                Text(
                    text = "Finding ID: ${finding.id} | Baseline Scan: ${finding.baselineScanId} | Comparison Scan: ${finding.comparisonScanId}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Source & Provenance
        DetailSectionCard(title = "Source & Scope Provenance") {
            Text(
                text = "Source: ${uiState.source?.name ?: "Not recorded"} | Operating Mode: ${uiState.operatingMode?.name ?: "Unknown"}",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium
            )
            uiState.primaryEvidenceRecord?.let { rec ->
                Text(
                    text = "Evidence Record ID: ${rec.id}",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    text = "Source Reference: ${rec.sourceReference.type.name} -> ${rec.sourceReference.id}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (rec.details.isNotEmpty()) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    Text(
                        text = "Structured Metadata:",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    rec.details.entries.sortedBy { it.key }.forEach { (k, v) ->
                        Text(
                            text = "• $k: $v",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Timestamps
        DetailSectionCard(title = "Timestamps (${uiState.timestampDetails.size})") {
            if (uiState.timestampDetails.isEmpty()) {
                Text("No timestamps recorded.", style = MaterialTheme.typography.bodySmall)
            } else {
                uiState.timestampDetails.forEach { ts ->
                    Text(
                        text = "• ${ts.label}: ${ts.epochMillis?.let { SessionFormatters.formatTimestamp(it) } ?: (ts.fallbackNote ?: "Not recorded")}",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        // Baseline & Comparison File Items
        if (uiState.baselineFileItems.isNotEmpty()) {
            FileItemsDetailCard(
                title = "Baseline File Items (${uiState.baselineFileItems.size})",
                items = uiState.baselineFileItems,
                targetNames = uiState.targetNames
            )
        }
        if (uiState.comparisonFileItems.isNotEmpty()) {
            FileItemsDetailCard(
                title = "Comparison File Items (${uiState.comparisonFileItems.size})",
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
            val targetName = targetNames[item.targetId] ?: item.targetId
            val location = FileChangeDetectionEngine.formatLocation(item, targetName)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = item.displayName ?: item.id,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                EvidenceClassificationBadge(classification = item.classification, compact = true)
            }
            Text(
                text = "Location: $location",
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                text = "Access: ${item.accessStatus.name} | Hash: ${item.hashStatus.name} | Size: ${item.sizeBytes?.let { "$it B" } ?: "Unknown"} | MIME: ${item.mimeType ?: "Unknown"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "SHA-256: ${item.sha256 ?: "Not hashed"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "Modified: ${SessionFormatters.formatTimestamp(item.modifiedAtEpochMillis)} | Scanned: ${SessionFormatters.formatTimestamp(item.scannedAtEpochMillis)}",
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
    DetailSectionCard(title = "Relevant Scan Records (${scans.size})") {
        if (scans.isEmpty()) {
            Text(
                text = "No scan run records linked to this finding.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            scans.forEachIndexed { idx, scan ->
                Text(
                    text = "${scan.type.displayName()} (${scan.id}) — ${scan.status.name}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Requested: ${SessionFormatters.formatTimestamp(scan.requestedAtEpochMillis)} | Started: ${SessionFormatters.formatTimestamp(scan.startedAtEpochMillis)} | Ended: ${SessionFormatters.formatTimestamp(scan.endedAtEpochMillis)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Items: ${scan.itemCount} | Hashed: ${scan.hashedCount} | Complete Scope: ${scan.isCompleteSelectedScope}",
                    style = MaterialTheme.typography.bodySmall
                )
                scan.targetOutcomes.forEach { outcome ->
                    Text(
                        text = "  • Target ${outcome.targetId}: ${outcome.status.name} (${outcome.enumeratedCount} items, ${outcome.hashedCount} hashed)${outcome.details?.let { " — $it" } ?: ""}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (!scan.details.isNullOrBlank()) {
                    Text(
                        text = "Details: ${scan.details}",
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
        title = "Supporting Evidence & Context (${supportingEvidence.size + appEvents.size + usbObservations.size + overlappingGaps.size})"
    ) {
        if (supportingEvidence.isEmpty() && appEvents.isEmpty() && usbObservations.isEmpty() && overlappingGaps.isEmpty()) {
            Text(
                text = "No additional supporting evidence records or overlapping activity events recorded.",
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
                    text = "• Evidence [${rec.type.name}] from ${rec.source.name}",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                EvidenceClassificationBadge(classification = rec.classification, compact = true)
            }
            Text(
                text = "  Ref: ${rec.sourceReference.type.name}:${rec.sourceReference.id} | Collected: ${SessionFormatters.formatTimestamp(rec.collectedAtEpochMillis)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        appEvents.forEach { ev ->
            Text(
                text = "• [App Activity] ${ev.appLabelSnapshot ?: ev.packageName} (${ev.eventType.name}) at ${SessionFormatters.formatTimestamp(ev.eventAtEpochMillis)}",
                style = MaterialTheme.typography.bodySmall
            )
        }

        usbObservations.forEach { usb ->
            Text(
                text = "• [USB Signal] ${usb.connectionState.name} at ${SessionFormatters.formatTimestamp(usb.eventAtEpochMillis ?: usb.collectedAtEpochMillis)}",
                style = MaterialTheme.typography.bodySmall
            )
        }

        overlappingGaps.forEach { gap ->
            Text(
                text = "• [Monitoring Gap] ${gap.reason.displayName()} (${gap.collector.displayName()}) detected at ${SessionFormatters.formatTimestamp(gap.detectedAtEpochMillis)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
    }
}

@Composable
private fun DetailSectionCard(
    title: String,
    content: @Composable () -> Unit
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
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            content()
        }
    }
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
