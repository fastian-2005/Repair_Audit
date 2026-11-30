package com.alpha.repairaudit.ui.sessions

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.filled.ContentCopy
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
import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.FileChangeFinding
import com.alpha.repairaudit.core.model.FileChangeType
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.monitoring.files.AccessLostTargetNotice
import com.alpha.repairaudit.monitoring.files.AdditionFinding
import com.alpha.repairaudit.monitoring.files.DetectedDownloadOrApkFinding
import com.alpha.repairaudit.monitoring.files.DetectedMediaArtifactFinding
import com.alpha.repairaudit.monitoring.files.DuplicateFileEntry
import com.alpha.repairaudit.monitoring.files.DuplicateFileGroup
import com.alpha.repairaudit.monitoring.files.FileAuditAnalysisResult
import com.alpha.repairaudit.monitoring.files.IncrementalScanStats
import com.alpha.repairaudit.monitoring.files.LikelyMoveOrRenameFinding
import com.alpha.repairaudit.monitoring.files.ModificationFinding
import com.alpha.repairaudit.monitoring.files.ModificationKind
import com.alpha.repairaudit.monitoring.files.RemovalClassification
import com.alpha.repairaudit.monitoring.files.RemovalOrAccessLossFinding
import com.alpha.repairaudit.monitoring.files.UnavailableItemNotice
import com.alpha.repairaudit.ui.evidence.EvidenceClassificationBadge
import com.alpha.repairaudit.ui.evidence.EvidenceClassificationLegendCard
import com.alpha.repairaudit.ui.theme.RepairAuditTheme

/**
 * Stateful File Changes & Duplicate Detection screen (B7.4–B7.15, B8.3, B8.5–B8.6).
 */
@Composable
fun FileChangesScreen(
    sessionId: String,
    viewModel: FileChangesViewModel,
    onBackToSessionDetail: (String) -> Unit,
    modifier: Modifier = Modifier,
    onOpenFindingDetail: ((findingId: String, baselineScanId: String?, comparisonScanId: String?) -> Unit)? = null
) {
    LaunchedEffect(sessionId) {
        viewModel.loadSession(sessionId)
    }

    val uiState by viewModel.uiState.collectAsState()

    FileChangesContent(
        uiState = uiState,
        onSelectFilter = viewModel::onSelectFilter,
        onRunPeriodicScanNow = viewModel::onRunPeriodicScanNow,
        onBackToSessionDetail = onBackToSessionDetail,
        onOpenFindingDetail = onOpenFindingDetail,
        modifier = modifier
    )
}

/**
 * Stateless File Changes & Duplicate Detection UI (B7.4–B7.15, B8.3, B8.5–B8.6).
 */
@Composable
fun FileChangesContent(
    uiState: FileChangesUiState,
    onRunPeriodicScanNow: () -> Unit,
    onBackToSessionDetail: (String) -> Unit,
    modifier: Modifier = Modifier,
    onSelectFilter: (FileChangeFilter) -> Unit = {},
    onOpenFindingDetail: ((findingId: String, baselineScanId: String?, comparisonScanId: String?) -> Unit)? = null
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "File Changes & Findings",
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
                    text = uiState.statusMessage,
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
                    text = uiState.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }

        uiState.latestCancelledScan?.let { cancelled ->
            Surface(
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.75f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Latest scan (${cancelled.type.name}) was CANCELLED at ${SessionFormatters.formatTimestamp(cancelled.endedAtEpochMillis)} and is not treated as a complete inventory. ${cancelled.details ?: ""}".trim(),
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
                Text("Analyzing scanned file inventories...", style = MaterialTheme.typography.bodyMedium)
            }
            return@Column
        }

        if (uiState.canRunPeriodicScan) {
            Button(
                onClick = onRunPeriodicScanNow,
                enabled = !uiState.isRunningPeriodicScan,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (uiState.isRunningPeriodicScan) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Running Incremental Periodic Scan...")
                } else {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Run Incremental Periodic Scan Now")
                }
            }
        }

        uiState.lastIncrementalStats?.let { stats ->
            IncrementalStatsCard(stats = stats)
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FileChangeFilter.entries.forEach { filter ->
                FilterChip(
                    selected = uiState.selectedFilter == filter,
                    onClick = { onSelectFilter(filter) },
                    label = { Text(filter.label) }
                )
            }
        }

        val analysis = uiState.analysis
        val filter = uiState.selectedFilter
        if (analysis == null) {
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
                        text = "No Completed Scan Available Yet",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Complete the baseline scan (and subsequent periodic or final scans) to review additions, removals, modifications, likely moves, and duplicate files.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            val allFindings = (uiState.persistedFindings + analysis.repositoryFindings).distinctBy { it.id }
            val openFinding: ((String) -> Unit)? = onOpenFindingDetail?.let { handler ->
                { findingId ->
                    val matched = allFindings.firstOrNull { it.id == findingId }
                    handler(
                        findingId,
                        matched?.baselineScanId ?: analysis.baselineScanId,
                        matched?.comparisonScanId ?: analysis.comparisonScanId
                    )
                }
            }

            AnalysisSummaryCard(analysis = analysis)
            EvidenceClassificationLegendCard()

            if (filter == FileChangeFilter.ALL || filter == FileChangeFilter.UNAVAILABLE) {
                if (analysis.accessLostNotices.isNotEmpty()) {
                    AccessLostCard(notices = analysis.accessLostNotices, comparedAt = analysis.comparedAtEpochMillis)
                }
                if (analysis.unavailableItems.isNotEmpty()) {
                    UnavailableItemsCard(
                        items = analysis.unavailableItems,
                        comparedAt = analysis.comparedAtEpochMillis,
                        findings = allFindings,
                        onOpenFinding = openFinding
                    )
                }
            }

            if (analysis.comparisonScanType != ScanType.BASELINE) {
                if (filter == FileChangeFilter.ALL || filter == FileChangeFilter.ARTIFACTS) {
                    if (analysis.screenshotOrRecordingFindings.isNotEmpty()) {
                        ScreenshotsAndRecordingsCard(
                            findings = analysis.screenshotOrRecordingFindings,
                            repositoryFindings = allFindings,
                            onOpenFinding = openFinding
                        )
                    }
                    if (analysis.downloadOrApkFindings.isNotEmpty()) {
                        DownloadsAndApksCard(
                            findings = analysis.downloadOrApkFindings,
                            repositoryFindings = allFindings,
                            onOpenFinding = openFinding
                        )
                    }
                }
                if (filter == FileChangeFilter.ALL || filter == FileChangeFilter.ADDED) {
                    AdditionsCard(
                        additions = analysis.additions,
                        findings = allFindings,
                        onOpenFinding = openFinding
                    )
                }
                if (filter == FileChangeFilter.ALL || filter == FileChangeFilter.REMOVED) {
                    RemovalsCard(
                        removals = analysis.removals,
                        comparedAt = analysis.comparedAtEpochMillis,
                        findings = allFindings,
                        onOpenFinding = openFinding
                    )
                }
                if (filter == FileChangeFilter.ALL || filter == FileChangeFilter.MODIFIED) {
                    ModificationsCard(
                        modifications = analysis.modifications,
                        findings = allFindings,
                        onOpenFinding = openFinding
                    )
                }
                if (filter == FileChangeFilter.ALL || filter == FileChangeFilter.RENAMES_MOVES) {
                    MovesAndRenamesCard(
                        moves = analysis.likelyMovesOrRenames,
                        findings = allFindings,
                        onOpenFinding = openFinding
                    )
                }
            }

            if (filter == FileChangeFilter.ALL || filter == FileChangeFilter.DUPLICATES) {
                DuplicatesCard(
                    duplicateGroups = analysis.duplicateGroups,
                    findings = allFindings,
                    onOpenFinding = openFinding
                )
            }
        }

        if (uiState.persistedFindings.isNotEmpty() && filter == FileChangeFilter.ALL) {
            PersistedFindingsCard(
                findings = uiState.persistedFindings,
                onOpenFindingDetail = onOpenFindingDetail
            )
        }

        OutlinedButton(
            onClick = { onBackToSessionDetail(uiState.sessionId) },
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Back to Session Status")
        }
    }
}

private fun findFindingIdForComparisonItem(
    findings: List<FileChangeFinding>,
    itemId: String,
    types: Set<FileChangeType>
): String? = findings.firstOrNull { it.type in types && itemId in it.comparisonItemIds }?.id

private fun findFindingIdForBaselineItem(
    findings: List<FileChangeFinding>,
    itemId: String,
    types: Set<FileChangeType>
): String? = findings.firstOrNull { it.type in types && itemId in it.baselineItemIds }?.id

private fun findFindingIdForUnavailableItem(
    findings: List<FileChangeFinding>,
    itemId: String
): String? = findings.firstOrNull {
    it.type == FileChangeType.UNAVAILABLE && (itemId in it.comparisonItemIds || itemId in it.baselineItemIds)
}?.id

private fun findFindingIdForDuplicateGroup(
    findings: List<FileChangeFinding>,
    group: DuplicateFileGroup
): String? {
    val ids = group.entries.map { it.itemId }.toSet()
    return findings.firstOrNull {
        it.type == FileChangeType.DUPLICATE && it.comparisonItemIds.any { id -> id in ids }
    }?.id
}

@Composable
private fun IncrementalStatsCard(stats: IncrementalScanStats) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "Incremental Scan Efficiency",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "Evaluated ${stats.totalEvaluated} file(s): reused ${stats.reusedHashCount} verified hash(es), hashed ${stats.rehashedNewFileCount} new, ${stats.rehashedMetadataOrTimestampChangedCount} changed, ${stats.retriedPriorFailureCount} retried.",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun AnalysisSummaryCard(analysis: FileAuditAnalysisResult) {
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
                text = "Comparison Scope: ${analysis.comparisonScanType.name}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "Compared At: ${SessionFormatters.formatTimestamp(analysis.comparedAtEpochMillis)}",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = "Baseline: ${analysis.baselineScanId}",
                style = MaterialTheme.typography.bodySmall
            )
            analysis.previousScanId?.let { prev ->
                Text(
                    text = "Previous Scan: $prev",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Text(
                text = "Latest Scan: ${analysis.comparisonScanId}",
                style = MaterialTheme.typography.bodySmall
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            Text(
                text = "Inferred Added: ${analysis.additions.size} | Inferred Removed: ${analysis.likelyRemovedCount} | Access Lost: ${analysis.accessLostCount} | Modified: ${analysis.modifications.size} | Likely Moved/Renamed: ${analysis.likelyMovesOrRenames.size} | Duplicate Groups: ${analysis.duplicateGroups.size}",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = "Screenshots/Recordings: ${analysis.screenshotOrRecordingFindings.size} | Downloads/APKs: ${analysis.downloadOrApkFindings.size} | Unavailable Items: ${analysis.unavailableItems.size}",
                style = MaterialTheme.typography.bodySmall
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                EvidenceClassificationBadge(EvidenceClassification.OBSERVED, compact = true)
                Text(
                    text = "${analysis.classificationSummary.observedInventoryItemCount}",
                    style = MaterialTheme.typography.labelSmall
                )
                EvidenceClassificationBadge(EvidenceClassification.INFERRED, compact = true)
                Text(
                    text = "${analysis.classificationSummary.inferredChangeFindingCount}",
                    style = MaterialTheme.typography.labelSmall
                )
                EvidenceClassificationBadge(EvidenceClassification.UNAVAILABLE, compact = true)
                Text(
                    text = "${analysis.classificationSummary.unavailableFindingCount}",
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }
    }
}

@Composable
private fun UnavailableItemsCard(
    items: List<UnavailableItemNotice>,
    comparedAt: Long,
    findings: List<FileChangeFinding>,
    onOpenFinding: ((String) -> Unit)?
) {
    SectionCard(title = "Unavailable / Unreadable Items (${items.size})") {
        Text(
            text = "Access/hash status preserved without treating unreadable files as deleted.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        items.forEachIndexed { idx, notice ->
            val findingId = findFindingIdForUnavailableItem(findings, notice.item.id)
            FindingRowContainer(
                findingId = findingId,
                onOpenFinding = onOpenFinding
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "[${notice.accessStatus.name} / ${notice.hashStatus.name}] ${notice.item.displayName ?: notice.item.id}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f)
                    )
                    EvidenceClassificationBadge(EvidenceClassification.UNAVAILABLE, compact = true)
                }
                Text(
                    text = "Location: ${notice.location}",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    text = "Observed: ${SessionFormatters.formatTimestamp(notice.item.scannedAtEpochMillis)} | File modified: ${SessionFormatters.formatTimestamp(notice.item.modifiedAtEpochMillis)} | Compared: ${SessionFormatters.formatTimestamp(comparedAt)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = notice.explanation,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (idx < items.lastIndex) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
            }
        }
    }
}

@Composable
private fun ScreenshotsAndRecordingsCard(
    findings: List<DetectedMediaArtifactFinding>,
    repositoryFindings: List<FileChangeFinding>,
    onOpenFinding: ((String) -> Unit)?
) {
    SectionCard(title = "Screenshots & Screen Recordings (${findings.size})") {
        Text(
            text = "Inferred from newly appearing files inside the monitored scope (not live screen recording).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        findings.forEachIndexed { idx, finding ->
            val findingId = findFindingIdForComparisonItem(
                findings = repositoryFindings,
                itemId = finding.item.id,
                types = setOf(FileChangeType.ADDED, FileChangeType.LIKELY_MOVED_OR_RENAMED)
            )
            FindingRowContainer(findingId = findingId, onOpenFinding = onOpenFinding) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "[${finding.artifactType.name}] ${finding.item.displayName ?: finding.item.id}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    EvidenceClassificationBadge(EvidenceClassification.INFERRED, compact = true)
                }
                Text(
                    text = "Location: ${finding.location}",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    text = "File modified: ${SessionFormatters.formatTimestamp(finding.item.modifiedAtEpochMillis)} | Scanned: ${SessionFormatters.formatTimestamp(finding.item.scannedAtEpochMillis)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Signals: ${finding.matchedSignals.joinToString(", ")}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (idx < findings.lastIndex) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
            }
        }
    }
}

@Composable
private fun DownloadsAndApksCard(
    findings: List<DetectedDownloadOrApkFinding>,
    repositoryFindings: List<FileChangeFinding>,
    onOpenFinding: ((String) -> Unit)?
) {
    SectionCard(title = "Downloads & APK Files (${findings.size})") {
        findings.forEachIndexed { idx, finding ->
            val findingId = findFindingIdForComparisonItem(
                findings = repositoryFindings,
                itemId = finding.item.id,
                types = setOf(FileChangeType.ADDED, FileChangeType.LIKELY_MOVED_OR_RENAMED)
            )
            FindingRowContainer(findingId = findingId, onOpenFinding = onOpenFinding) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "[${finding.artifactType.name}] ${finding.item.displayName ?: finding.item.id}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    EvidenceClassificationBadge(EvidenceClassification.INFERRED, compact = true)
                }
                Text(
                    text = "Location: ${finding.location}",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    text = "File modified: ${SessionFormatters.formatTimestamp(finding.item.modifiedAtEpochMillis)} | Scanned: ${SessionFormatters.formatTimestamp(finding.item.scannedAtEpochMillis)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Signals: ${finding.matchedSignals.joinToString(", ")}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (idx < findings.lastIndex) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
            }
        }
    }
}

@Composable
private fun AccessLostCard(
    notices: List<AccessLostTargetNotice>,
    comparedAt: Long
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.WarningAmber,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Access / Provider Availability Lost (${notices.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
                EvidenceClassificationBadge(EvidenceClassification.UNAVAILABLE, compact = true)
            }
            Text(
                text = "Observed At: ${SessionFormatters.formatTimestamp(comparedAt)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            notices.forEach { notice ->
                Text(
                    text = "• ${notice.targetDisplayName} (${notice.targetStatus.name}): ${notice.reason}. ${notice.previouslyKnownCount} baseline item(s) marked UNAVAILABLE rather than REMOVED.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
        }
    }
}

@Composable
private fun AdditionsCard(
    additions: List<AdditionFinding>,
    findings: List<FileChangeFinding>,
    onOpenFinding: ((String) -> Unit)?
) {
    SectionCard(title = "Added Files (${additions.size})") {
        if (additions.isEmpty()) {
            Text("No new files detected within completely enumerated targets.", style = MaterialTheme.typography.bodySmall)
        } else {
            additions.forEachIndexed { idx, add ->
                val findingId = findFindingIdForComparisonItem(
                    findings = findings,
                    itemId = add.item.id,
                    types = setOf(FileChangeType.ADDED)
                )
                FindingRowContainer(findingId = findingId, onOpenFinding = onOpenFinding) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = add.item.displayName ?: add.item.id,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                        EvidenceClassificationBadge(EvidenceClassification.INFERRED, compact = true)
                    }
                    Text(
                        text = "Location: ${add.location}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "Modified: ${SessionFormatters.formatTimestamp(add.item.modifiedAtEpochMillis)} | Discovered: ${SessionFormatters.formatTimestamp(add.item.scannedAtEpochMillis)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = add.explanation,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (idx < additions.lastIndex) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                }
            }
        }
    }
}

@Composable
private fun RemovalsCard(
    removals: List<RemovalOrAccessLossFinding>,
    comparedAt: Long,
    findings: List<FileChangeFinding>,
    onOpenFinding: ((String) -> Unit)?
) {
    val likelyRemoved = removals.filter { it.classification == RemovalClassification.LIKELY_REMOVED }
    val unavailable = removals.filter { it.classification == RemovalClassification.ACCESS_OR_PROVIDER_UNAVAILABLE }
    SectionCard(title = "Missing Files (${likelyRemoved.size} Inferred Removed, ${unavailable.size} Access Lost)") {
        if (removals.isEmpty()) {
            Text("No missing files detected.", style = MaterialTheme.typography.bodySmall)
        } else {
            likelyRemoved.forEachIndexed { idx, rem ->
                val findingId = findFindingIdForBaselineItem(
                    findings = findings,
                    itemId = rem.priorItem.id,
                    types = setOf(FileChangeType.REMOVED)
                )
                FindingRowContainer(findingId = findingId, onOpenFinding = onOpenFinding) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Inferred Removed (Not Confirmed): ${rem.priorItem.displayName ?: rem.priorItem.id}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                        EvidenceClassificationBadge(EvidenceClassification.INFERRED, compact = true)
                    }
                    Text(
                        text = "Prior location: ${rem.priorLocation}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "Last seen in scan: ${SessionFormatters.formatTimestamp(rem.priorItem.scannedAtEpochMillis)} | Missing detected: ${SessionFormatters.formatTimestamp(comparedAt)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (idx < likelyRemoved.lastIndex || unavailable.isNotEmpty()) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                }
            }
            unavailable.forEachIndexed { idx, unavail ->
                val findingId = findFindingIdForBaselineItem(
                    findings = findings,
                    itemId = unavail.priorItem.id,
                    types = setOf(FileChangeType.UNAVAILABLE)
                )
                FindingRowContainer(findingId = findingId, onOpenFinding = onOpenFinding) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Access Lost / Unavailable: ${unavail.priorItem.displayName ?: unavail.priorItem.id}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f)
                        )
                        EvidenceClassificationBadge(EvidenceClassification.UNAVAILABLE, compact = true)
                    }
                    Text(
                        text = "Prior location: ${unavail.priorLocation}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "Last seen in scan: ${SessionFormatters.formatTimestamp(unavail.priorItem.scannedAtEpochMillis)} | Unavailable since: ${SessionFormatters.formatTimestamp(comparedAt)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (idx < unavailable.lastIndex) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                }
            }
        }
    }
}

@Composable
private fun ModificationsCard(
    modifications: List<ModificationFinding>,
    findings: List<FileChangeFinding>,
    onOpenFinding: ((String) -> Unit)?
) {
    SectionCard(title = "Modified Files (${modifications.size})") {
        if (modifications.isEmpty()) {
            Text("No content or metadata modifications detected.", style = MaterialTheme.typography.bodySmall)
        } else {
            modifications.forEachIndexed { idx, mod ->
                val classification = if (mod.kind == ModificationKind.ACCESS_OR_HASH_DEGRADED) {
                    EvidenceClassification.UNAVAILABLE
                } else {
                    EvidenceClassification.INFERRED
                }
                val findingId = findFindingIdForComparisonItem(
                    findings = findings,
                    itemId = mod.afterItem.id,
                    types = setOf(FileChangeType.MODIFIED, FileChangeType.UNAVAILABLE)
                )
                FindingRowContainer(findingId = findingId, onOpenFinding = onOpenFinding) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "[${mod.kind.name}] ${mod.afterItem.displayName ?: mod.afterItem.id}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                        EvidenceClassificationBadge(classification, compact = true)
                    }
                    Text(
                        text = "Location: ${mod.location}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "Modified: ${SessionFormatters.formatTimestamp(mod.beforeItem.modifiedAtEpochMillis)} -> ${SessionFormatters.formatTimestamp(mod.afterItem.modifiedAtEpochMillis)} | Scanned: ${SessionFormatters.formatTimestamp(mod.afterItem.scannedAtEpochMillis)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Fields: ${mod.changedFields.joinToString(", ") { it.name }} | Content verified: ${mod.contentVerified}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (idx < modifications.lastIndex) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                }
            }
        }
    }
}

@Composable
private fun MovesAndRenamesCard(
    moves: List<LikelyMoveOrRenameFinding>,
    findings: List<FileChangeFinding>,
    onOpenFinding: ((String) -> Unit)?
) {
    SectionCard(title = "Likely Renames / Moves (${moves.size})") {
        if (moves.isEmpty()) {
            Text("No likely renames or moves detected.", style = MaterialTheme.typography.bodySmall)
        } else {
            moves.forEachIndexed { idx, move ->
                val findingId = findFindingIdForComparisonItem(
                    findings = findings,
                    itemId = move.afterItem.id,
                    types = setOf(FileChangeType.LIKELY_MOVED_OR_RENAMED)
                )
                FindingRowContainer(findingId = findingId, onOpenFinding = onOpenFinding) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "[${move.kind.name}] ${move.beforeLocation} -> ${move.afterLocation}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                        EvidenceClassificationBadge(EvidenceClassification.INFERRED, compact = true)
                    }
                    Text(
                        text = "Prior scanned: ${SessionFormatters.formatTimestamp(move.beforeItem.scannedAtEpochMillis)} | New location scanned: ${SessionFormatters.formatTimestamp(move.afterItem.scannedAtEpochMillis)} | File mtime: ${SessionFormatters.formatTimestamp(move.afterItem.modifiedAtEpochMillis)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = move.explanation,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (idx < moves.lastIndex) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                }
            }
        }
    }
}

@Composable
private fun DuplicatesCard(
    duplicateGroups: List<DuplicateFileGroup>,
    findings: List<FileChangeFinding>,
    onOpenFinding: ((String) -> Unit)?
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "Duplicate Files by SHA-256 (${duplicateGroups.size} group(s))",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }

            if (duplicateGroups.isEmpty()) {
                Text(
                    text = "No files with matching SHA-256 hashes were found within the monitored scope.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                duplicateGroups.forEach { group ->
                    val findingId = findFindingIdForDuplicateGroup(findings, group)
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .let { mod ->
                                if (findingId != null && onOpenFinding != null) {
                                    mod.clickable { onOpenFinding(findingId) }
                                } else {
                                    mod
                                }
                            }
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "SHA-256: ${group.sha256.take(16)}... (${group.entries.size} copies, ${group.sizeBytes ?: 0L} bytes)",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f)
                                )
                                EvidenceClassificationBadge(EvidenceClassification.INFERRED, compact = true)
                            }
                            group.entries.forEach { entry ->
                                Text(
                                    text = "• ${entry.displayName} — Location: ${entry.location}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Text(
                                    text = "  Modified: ${SessionFormatters.formatTimestamp(entry.modifiedAtEpochMillis)} | Scanned: ${SessionFormatters.formatTimestamp(entry.scannedAtEpochMillis)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (findingId != null && onOpenFinding != null) {
                                Text(
                                    text = "Tap for evidence details",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PersistedFindingsCard(
    findings: List<FileChangeFinding>,
    onOpenFindingDetail: ((findingId: String, baselineScanId: String?, comparisonScanId: String?) -> Unit)?
) {
    SectionCard(title = "Recorded Repository Findings (${findings.size})") {
        findings.forEachIndexed { idx, finding ->
            val clickableModifier = if (onOpenFindingDetail != null) {
                Modifier
                    .fillMaxWidth()
                    .clickable {
                        onOpenFindingDetail(
                            finding.id,
                            finding.baselineScanId,
                            finding.comparisonScanId
                        )
                    }
                    .padding(vertical = 4.dp)
            } else {
                Modifier.fillMaxWidth()
            }
            Column(
                modifier = clickableModifier,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${finding.type.name.replace('_', ' ')} — Compared: ${SessionFormatters.formatTimestamp(finding.comparedAtEpochMillis)}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    EvidenceClassificationBadge(finding.classification, compact = true)
                }
                Text(
                    text = finding.explanation,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (onOpenFindingDetail != null) {
                    Text(
                        text = "Tap for evidence details",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            if (idx < findings.lastIndex) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            }
        }
    }
}

@Composable
private fun FindingRowContainer(
    findingId: String?,
    onOpenFinding: ((String) -> Unit)?,
    content: @Composable () -> Unit
) {
    val canOpen = findingId != null && onOpenFinding != null
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .let { mod ->
                if (canOpen) {
                    mod.clickable { onOpenFinding(findingId) }
                } else {
                    mod
                }
            }
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        content()
        if (canOpen) {
            Text(
                text = "Tap for evidence details",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun SectionCard(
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
private fun FileChangesScreenPreview() {
    RepairAuditTheme {
        FileChangesContent(
            uiState = FileChangesUiState(
                isLoading = false,
                sessionId = "s-1",
                analysis = FileAuditAnalysisResult(
                    sessionId = "s-1",
                    baselineScanId = "baseline-s-1",
                    previousScanId = null,
                    comparisonScanId = "periodic-s-1-1",
                    comparisonScanType = ScanType.PERIODIC,
                    comparedAtEpochMillis = 1_735_690_000_000L,
                    additions = emptyList(),
                    removals = emptyList(),
                    accessLostNotices = emptyList(),
                    modifications = emptyList(),
                    likelyMovesOrRenames = emptyList(),
                    duplicateGroups = listOf(
                        DuplicateFileGroup(
                            sha256 = "a".repeat(64),
                            sizeBytes = 4096L,
                            mimeType = "image/jpeg",
                            entries = listOf(
                                DuplicateFileEntry(
                                    itemId = "i1",
                                    targetId = "saf-1",
                                    targetDisplayName = "Documents",
                                    displayName = "copy1.jpg",
                                    location = "Documents/copy1.jpg",
                                    documentUri = null,
                                    mimeType = "image/jpeg",
                                    sizeBytes = 4096L
                                ),
                                DuplicateFileEntry(
                                    itemId = "i2",
                                    targetId = "media-images",
                                    targetDisplayName = "Images",
                                    displayName = "copy2.jpg",
                                    location = "Images (copy2.jpg)",
                                    documentUri = null,
                                    mimeType = "image/jpeg",
                                    sizeBytes = 4096L
                                )
                            )
                        )
                    ),
                    unavailableNotes = emptyList(),
                    repositoryFindings = emptyList()
                )
            ),
            onRunPeriodicScanNow = {},
            onBackToSessionDetail = {}
        )
    }
}
