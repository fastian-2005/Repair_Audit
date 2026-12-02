package com.alpha.repairaudit.ui.reports

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.Download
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.alpha.repairaudit.core.model.CapabilityStatus
import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.MonitoringConfiguration
import com.alpha.repairaudit.core.model.RepairSession
import com.alpha.repairaudit.core.model.ReportCoverage
import com.alpha.repairaudit.core.model.ReportExportFormat
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.model.TargetScanStatus
import com.alpha.repairaudit.reporting.AppActivityReportSection
import com.alpha.repairaudit.reporting.AuditReportDocument
import com.alpha.repairaudit.reporting.EvidenceClassificationSummarySection
import com.alpha.repairaudit.reporting.FileIntegrityReportSection
import com.alpha.repairaudit.reporting.LimitationsReportSection
import com.alpha.repairaudit.reporting.MonitoringCoverageReportSection
import com.alpha.repairaudit.reporting.ReportFileItemEntry
import com.alpha.repairaudit.reporting.ReportOverviewSection
import com.alpha.repairaudit.ui.auth.LocalExternalSystemFlowNotifier
import com.alpha.repairaudit.ui.evidence.EvidenceClassificationBadge
import com.alpha.repairaudit.ui.evidence.EvidenceClassificationLegendCard
import com.alpha.repairaudit.ui.sessions.SessionFormatters
import com.alpha.repairaudit.ui.sessions.SessionFormatters.displayName
import com.alpha.repairaudit.ui.standby.StandbyFormatters
import com.alpha.repairaudit.ui.theme.RepairAuditTheme

/**
 * Stateful Audit Reports screen (B9.1–B9.7).
 */
@Composable
fun ReportsScreen(
    sessionId: String?,
    viewModel: ReportsViewModel,
    modifier: Modifier = Modifier,
    onOpenEvidenceDetail: ((sessionId: String, findingId: String, baselineScanId: String?, comparisonScanId: String?) -> Unit)? = null,
    onOpenTimeline: ((String) -> Unit)? = null,
    onOpenFileChanges: ((String) -> Unit)? = null,
    onOpenMonitoringHealth: ((String) -> Unit)? = null
) {
    LaunchedEffect(sessionId) {
        viewModel.loadSession(sessionId)
    }

    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val notifyExternalFlow = LocalExternalSystemFlowNotifier.current

    val createJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            viewModel.onExportToDestination(
                format = ReportExportFormat.JSON,
                destinationUri = uri.toString(),
                openOutputStream = { context.contentResolver.openOutputStream(uri) },
                openInputStream = { context.contentResolver.openInputStream(uri) }
            )
        }
    }

    val createPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        if (uri != null) {
            viewModel.onExportToDestination(
                format = ReportExportFormat.PDF,
                destinationUri = uri.toString(),
                openOutputStream = { context.contentResolver.openOutputStream(uri) },
                openInputStream = { context.contentResolver.openInputStream(uri) }
            )
        }
    }

    ReportsContent(
        uiState = uiState,
        onSelectSession = viewModel::selectSession,
        onSelectFilter = viewModel::onSelectFilter,
        onExportToAppStorage = { format -> viewModel.onExportToAppStorage(format) },
        onSaveReportAs = { format ->
            notifyExternalFlow()
            when (format) {
                ReportExportFormat.JSON -> createJsonLauncher.launch("repair-report.json")
                ReportExportFormat.PDF -> createPdfLauncher.launch("repair-report.pdf")
            }
        },
        onOpenEvidenceDetail = onOpenEvidenceDetail,
        onOpenTimeline = onOpenTimeline,
        onOpenFileChanges = onOpenFileChanges,
        onOpenMonitoringHealth = onOpenMonitoringHealth,
        modifier = modifier
    )
}

/**
 * Stateless Audit Reports UI (B9.2–B9.7).
 */
@Composable
fun ReportsContent(
    uiState: ReportsUiState,
    onSelectSession: (String) -> Unit,
    onSelectFilter: (ReportSectionFilter) -> Unit,
    onExportToAppStorage: (ReportExportFormat) -> Unit,
    onSaveReportAs: (ReportExportFormat) -> Unit,
    modifier: Modifier = Modifier,
    onOpenEvidenceDetail: ((sessionId: String, findingId: String, baselineScanId: String?, comparisonScanId: String?) -> Unit)? = null,
    onOpenTimeline: ((String) -> Unit)? = null,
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
            text = "Repair reports",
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
                    text = if (uiState.statusMessage.contains("Saved", ignoreCase = true) ||
                        uiState.statusMessage.contains("Exported", ignoreCase = true)
                    ) {
                        "Your report was saved."
                    } else {
                        com.alpha.repairaudit.ui.components.consumerCopy(uiState.statusMessage)
                    },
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
                Text("Getting your repair report ready...", style = MaterialTheme.typography.bodyMedium)
            }
            return@Column
        }

        if (uiState.availableSessions.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                uiState.availableSessions.forEach { session ->
                    FilterChip(
                        selected = session.id == uiState.selectedSessionId,
                        onClick = { onSelectSession(session.id) },
                        label = {
                            Text("Repair from ${SessionFormatters.formatTimestamp(session.startedAtEpochMillis ?: session.createdAtEpochMillis)}")
                        }
                    )
                }
            }
        }

        val report = uiState.report
        if (report == null) {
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
                        text = "No reports yet",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Your reports will appear here after you finish a repair check.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            return@Column
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ReportSectionFilter.entries.forEach { filter ->
                FilterChip(
                    selected = uiState.selectedFilter == filter,
                    onClick = { onSelectFilter(filter) },
                    label = { Text(com.alpha.repairaudit.ui.components.consumerCopy(filter.label)) }
                )
            }
        }

        val filter = uiState.selectedFilter

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Your repair report", style = MaterialTheme.typography.headlineSmall)
                Text("${report.fileIntegrity.totalFindingsCount} file changes · ${report.appActivity.totalEvents} app records")
                Text(if (report.monitoringCoverage.gaps.isNotEmpty() || report.overview.fileScopeCoverage != com.alpha.repairaudit.core.model.ReportCoverage.COMPLETE_SELECTED_SCOPE)
                    "Some files or activity could not be checked. Review what may be missed below."
                else "Your selected files were checked. This does not guarantee that all phone activity was recorded.")
                Text("Changes do not show who caused them. Open a section below to review the results.")
            }
        }

        // B9.7 Local Export Actions
        if (filter == ReportSectionFilter.ALL || filter == ReportSectionFilter.SUMMARY) {
            LocalReportExportCard(
                isExporting = uiState.isExporting,
                exports = report.exports,
                onExportToAppStorage = onExportToAppStorage,
                onSaveReportAs = onSaveReportAs
            )
        }

        // B9.2 Summary Overview
        if (filter == ReportSectionFilter.ALL || filter == ReportSectionFilter.SUMMARY) {
            ReportOverviewCard(
                overview = report.overview,
                evidenceSummary = report.evidenceSummary,
                onOpenTimeline = onOpenTimeline,
                onOpenFileChanges = onOpenFileChanges,
                onOpenMonitoringHealth = onOpenMonitoringHealth
            )
            EvidenceClassificationLegendCard()
        }

        // B9.3 App Activity Report
        if (filter == ReportSectionFilter.ALL || filter == ReportSectionFilter.APP_ACTIVITY) {
            AppActivityReportCard(section = report.appActivity)
        }

        // B9.4 File Integrity Report
        if (filter == ReportSectionFilter.ALL || filter == ReportSectionFilter.FILE_INTEGRITY) {
            FileIntegrityReportCard(
                section = report.fileIntegrity,
                sessionId = report.overview.sessionId,
                onOpenEvidenceDetail = onOpenEvidenceDetail
            )
        }

        // B9.5 Monitoring Coverage Report
        if (filter == ReportSectionFilter.ALL || filter == ReportSectionFilter.COVERAGE) {
            MonitoringCoverageReportCard(section = report.monitoringCoverage)
        }

        // B9.6 Limitations Section
        if (filter == ReportSectionFilter.ALL || filter == ReportSectionFilter.LIMITATIONS) {
            LimitationsReportCard(section = report.limitations)
        }
    }
}

@Composable
private fun LocalReportExportCard(
    isExporting: Boolean,
    exports: List<com.alpha.repairaudit.core.model.ReportExportMetadata>,
    onExportToAppStorage: (ReportExportFormat) -> Unit,
    onSaveReportAs: (ReportExportFormat) -> Unit
) {
    com.alpha.repairaudit.ui.components.ReviewSection("Save your report", initiallyExpanded = true) {
        Text("Save a PDF to read or share. You choose where it goes.")
        Button(onClick = { onSaveReportAs(ReportExportFormat.PDF) }, enabled = !isExporting, modifier = Modifier.fillMaxWidth()) {
            Text(if (isExporting) "Saving…" else "Save PDF report")
        }
        OutlinedButton(onClick = { onExportToAppStorage(ReportExportFormat.PDF) }, enabled = !isExporting, modifier = Modifier.fillMaxWidth()) {
            Text("Keep PDF on this phone")
        }
        com.alpha.repairaudit.ui.components.ReviewSection("More ways to save") {
            Text("Save a detailed copy for another app.")
            OutlinedButton(onClick = { onSaveReportAs(ReportExportFormat.JSON) }, enabled = !isExporting) {
                Text("Save a detailed copy")
            }
            OutlinedButton(onClick = { onExportToAppStorage(ReportExportFormat.JSON) }, enabled = !isExporting) {
                Text("Keep a detailed copy on this phone")
            }
            exports.filter { it.format == ReportExportFormat.PDF }.forEach { export ->
                Text("PDF copy saved on ${SessionFormatters.formatTimestamp(export.exportedAtEpochMillis)}")
            }
        }
    }
}

@Composable
private fun ReportOverviewCard(
    overview: ReportOverviewSection,
    evidenceSummary: EvidenceClassificationSummarySection,
    onOpenTimeline: ((String) -> Unit)?,
    onOpenFileChanges: ((String) -> Unit)?,
    onOpenMonitoringHealth: ((String) -> Unit)?
) {
    ReportSectionCard(title = "Report Overview") {
        if (overview.hasPartialBaselineWarning && !overview.partialBaselineWarning.isNullOrBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.8f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = Icons.Default.WarningAmber,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = com.alpha.repairaudit.ui.components.consumerCopy(overview.partialBaselineWarning),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        Text(
            text = "Repair check: ${com.alpha.repairaudit.ui.components.friendlyStatus(overview.sessionStatus.name)}",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = "Report made: ${SessionFormatters.formatTimestamp(overview.generatedAtEpochMillis)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = "Phone: ${listOfNotNull(overview.deviceManufacturer, overview.deviceModel).joinToString(" ").ifBlank { "Not known" }}",
            style = MaterialTheme.typography.bodySmall
        )
        Text(
            text = "Started: ${SessionFormatters.formatTimestamp(overview.startedAtEpochMillis)}",
            style = MaterialTheme.typography.bodySmall
        )
        Text(
            text = "Ended: ${overview.endedAtEpochMillis?.let { SessionFormatters.formatTimestamp(it) } ?: "Still running"}",
            style = MaterialTheme.typography.bodySmall
        )
        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
        Text(
            text = "What was checked: ${com.alpha.repairaudit.ui.components.consumerCopy(overview.overallMonitoringCoverageLabel)}",
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = com.alpha.repairaudit.ui.components.consumerCopy(overview.overallMonitoringCoverageDetail),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            EvidenceClassificationBadge(EvidenceClassification.OBSERVED, compact = true)
            Text("${evidenceSummary.observedCount}", style = MaterialTheme.typography.labelSmall)
            EvidenceClassificationBadge(EvidenceClassification.INFERRED, compact = true)
            Text("${evidenceSummary.inferredCount}", style = MaterialTheme.typography.labelSmall)
            EvidenceClassificationBadge(EvidenceClassification.UNAVAILABLE, compact = true)
            Text("${evidenceSummary.unavailableCount}", style = MaterialTheme.typography.labelSmall)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            onOpenTimeline?.let { open ->
                OutlinedButton(
                    onClick = { open(overview.sessionId) },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) { Text("Timeline") }
            }
            onOpenFileChanges?.let { open ->
                OutlinedButton(
                    onClick = { open(overview.sessionId) },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) { Text("Files") }
            }
            onOpenMonitoringHealth?.let { open ->
                OutlinedButton(
                    onClick = { open(overview.sessionId) },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) { Text("Health") }
            }
        }
    }
}

@Composable
private fun AppActivityReportCard(section: AppActivityReportSection) {
    ReportSectionCard(title = "Apps opened (${section.totalEvents} records)") {
        Text(
            text = "Apps opened or closed: ${section.appLifecycleEventCount} · Screen and lock: ${section.screenKeyguardEventCount} · Selected apps: ${section.watchedAppEventCount}",
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium
        )
        if (!section.unavailableReason.isNullOrBlank()) {
            Text(
                text = com.alpha.repairaudit.ui.components.consumerCopy(section.unavailableReason),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        if (section.appSummaries.isNotEmpty()) {
            Text(
                text = "Apps noticed (${section.appSummaries.size}):",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold
            )
            section.appSummaries.forEach { app ->
                Text(
                    text = "• ${com.alpha.repairaudit.ui.components.friendlyAppName(app.appLabel, app.packageName)}${if (app.wasWatched) " (selected)" else ""}: ${app.eventCount} times, ${SessionFormatters.formatTimestamp(app.firstEventAtEpochMillis)} to ${SessionFormatters.formatTimestamp(app.lastEventAtEpochMillis)}",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
        if (section.events.isEmpty()) {
            Text(
                text = "No app activity or screen/phone lock events recorded during this repair session.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            section.events.forEach { ev ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${com.alpha.repairaudit.ui.components.friendlyAppName(ev.appLabel, ev.packageName)} — ${com.alpha.repairaudit.ui.components.consumerCopy(ev.eventTypeLabel)}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    EvidenceClassificationBadge(ev.classification, compact = true)
                }
                Text(
                    text = "  ${com.alpha.repairaudit.ui.components.friendlyAppName(ev.appLabel, ev.packageName)} · ${SessionFormatters.formatTimestamp(ev.eventAtEpochMillis)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun FileIntegrityReportCard(
    section: FileIntegrityReportSection,
    sessionId: String,
    onOpenEvidenceDetail: ((sessionId: String, findingId: String, baselineScanId: String?, comparisonScanId: String?) -> Unit)?
) {
    ReportSectionCard(title = "File changes (${section.totalFindingsCount})") {
        Text(
            text = com.alpha.repairaudit.ui.components.consumerCopy(section.comparisonStatusLabel),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold
        )
        section.baselineScan?.let { b ->
            Text(
                text = "Starting check: ${com.alpha.repairaudit.ui.components.friendlyStatus(b.status.name)} · ${b.itemCount} items checked",
                style = MaterialTheme.typography.bodySmall
            )
        }
        section.comparisonScan?.let { c ->
            Text(
                text = "${c.type.displayName()}: ${com.alpha.repairaudit.ui.components.friendlyStatus(c.status.name)} · ${c.itemCount} items checked",
                style = MaterialTheme.typography.bodySmall
            )
        }
        section.cancelledOrFailedScanWarnings.forEach { warning ->
            Text(
                text = "Note: ${com.alpha.repairaudit.ui.components.consumerCopy(warning)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }

        val baselineId = section.baselineScan?.scanId
        val comparisonId = section.comparisonScan?.scanId
        val openEntry: ((ReportFileItemEntry) -> Unit)? = onOpenEvidenceDetail?.let { open ->
            { entry ->
                entry.findingId?.let { fid -> open(sessionId, fid, baselineId, comparisonId) }
            }
        }

        ReportFileCategoryGroup("Added files (possible)", section.addedFiles, openEntry)
        ReportFileCategoryGroup("Removed files (possible)", section.removedFiles, openEntry)
        ReportFileCategoryGroup("Changed files", section.modifiedFiles, openEntry)
        ReportFileCategoryGroup("Files that may have moved", section.likelyRenamedOrMovedFiles, openEntry)
        ReportFileCategoryGroup("Possible duplicate files", section.duplicateFiles, openEntry)
        ReportFileCategoryGroup("Files the app could not check", section.unavailableFiles, openEntry)
    }
}

@Composable
private fun ReportFileCategoryGroup(
    title: String,
    entries: List<ReportFileItemEntry>,
    onOpenEntry: ((ReportFileItemEntry) -> Unit)?
) {
    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
    Text(
        text = "$title (${entries.size})",
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold
    )
    if (entries.isEmpty()) {
        Text(
            text = "None.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    } else {
        entries.forEach { entry ->
            val canOpen = entry.findingId != null && onOpenEntry != null
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .let { mod -> if (canOpen) mod.clickable { onOpenEntry(entry) } else mod }
                    .padding(vertical = 3.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = entry.displayName,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    EvidenceClassificationBadge(entry.classification, compact = true)
                }
                Text(
                    text = if (entry.secondaryLocation != null) {
                        "${com.alpha.repairaudit.ui.components.friendlyLocation(entry.secondaryLocation)} → ${com.alpha.repairaudit.ui.components.friendlyLocation(entry.location)}"
                    } else {
                        "Folder: ${com.alpha.repairaudit.ui.components.friendlyLocation(entry.location)}"
                    },
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    text = "Modified: ${SessionFormatters.formatTimestamp(entry.modifiedAtEpochMillis)} | Scanned: ${SessionFormatters.formatTimestamp(entry.scannedAtEpochMillis)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = com.alpha.repairaudit.ui.components.consumerCopy(entry.explanation),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (canOpen) {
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

@Composable
private fun MonitoringCoverageReportCard(section: MonitoringCoverageReportSection) {
    section.usbObservations.forEach { observation ->
        val message = com.alpha.repairaudit.ui.components.usbMessage(observation.connectionState, observation.mtpEnabled, observation.ptpEnabled)
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(message.title, style = MaterialTheme.typography.titleMedium)
                Text(message.description)
            }
        }
    }
    ReportSectionCard(title = "What the app could check") {
        Text(
            text = "Checks ready: ${section.collectors.count { it.worked }} of ${section.collectors.size}",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold
        )
        section.collectors.forEach { c ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${com.alpha.repairaudit.ui.components.consumerCopy(c.collector.displayName())}: ${c.status?.name?.let { com.alpha.repairaudit.ui.components.friendlyStatus(it) } ?: "Not checked"}",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                EvidenceClassificationBadge(
                    classification = if (c.worked) EvidenceClassification.OBSERVED else EvidenceClassification.UNAVAILABLE,
                    compact = true
                )
            }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
        Text(
            text = "Access needed for checks",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold
        )
        if (section.permissions.isEmpty()) {
            Text(
                text = "No access information was saved.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            section.permissions.forEach { p ->
                Text(
                    text = "• ${com.alpha.repairaudit.ui.components.capabilityCopy(p.capability.name.lowercase())?.first ?: "Phone access"}: ${com.alpha.repairaudit.ui.components.friendlyStatus(p.status.name)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (p.status == CapabilityStatus.GRANTED) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error
                )
            }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
        Text(
            text = "File checks (${section.scans.size})",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold
        )
        section.scans.forEach { s ->
            Text(
                text = "• ${s.type.displayName()}: ${com.alpha.repairaudit.ui.components.friendlyStatus(s.status.name)} · ${s.itemCount} items checked",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium
            )
            s.targetOutcomes.forEach { t ->
                Text(
                    text = "  - ${t.targetName}: ${com.alpha.repairaudit.ui.components.friendlyStatus(t.status.name)} · ${t.enumeratedCount} items checked",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (t.status == TargetScanStatus.COMPLETE) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
                )
            }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
        Text(
            text = "Times checks were missed (${section.gaps.size})",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold
        )
        if (section.gaps.isEmpty()) {
            Text(
                text = "No missed checks were recorded.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            section.gaps.forEach { g ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${com.alpha.repairaudit.ui.components.consumerCopy(g.reason.displayName())} · ${com.alpha.repairaudit.ui.components.friendlyStatus(g.recoveryState.name)}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    EvidenceClassificationBadge(EvidenceClassification.UNAVAILABLE, compact = true)
                }
                Text(
                    text = com.alpha.repairaudit.ui.components.consumerCopy(g.unobservableStatement),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun LimitationsReportCard(section: LimitationsReportSection) {
    ReportSectionCard(title = "What the app could not check (${section.entries.size})") {
        section.entries.forEachIndexed { idx, item ->
            Text(
                text = "• ${com.alpha.repairaudit.ui.components.consumerCopy(item.title)}",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "  ${com.alpha.repairaudit.ui.components.consumerCopy(item.description)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (idx < section.entries.lastIndex) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
            }
        }
    }
}

@Composable
private fun ReportSectionCard(title: String, content: @Composable () -> Unit) {
    com.alpha.repairaudit.ui.components.ReviewSection(
        title = title,
        initiallyExpanded = title.startsWith("Local Report Export")
    ) { content() }
}

@Preview(showBackground = true)
@Composable
private fun ReportsScreenPreview() {
    RepairAuditTheme {
        val session = RepairSession(
            id = "s-preview",
            status = SessionStatus.COMPLETED,
            createdAtEpochMillis = 1_735_689_000_000L,
            startedAtEpochMillis = 1_735_689_010_000L,
            finalScanRequestedAtEpochMillis = 1_735_690_000_000L,
            endedAtEpochMillis = 1_735_690_050_000L,
            configuration = MonitoringConfiguration(emptyList(), emptyList(), null, false),
            baselineScanId = "base-1",
            finalScanId = "final-1",
            reportId = "rep-1"
        )
        ReportsContent(
            uiState = ReportsUiState(
                isLoading = false,
                availableSessions = listOf(session),
                selectedSessionId = session.id,
                report = AuditReportDocument(
                    session = session,
                    overview = ReportOverviewSection(
                        reportId = "rep-1",
                        generatedAtEpochMillis = 1_735_690_060_000L,
                        sessionId = session.id,
                        sessionStatus = SessionStatus.COMPLETED,
                        deviceManufacturer = "Google",
                        deviceModel = "Pixel",
                        androidVersion = "14",
                        apiLevel = 34,
                        appVersion = "1.0",
                        deviceObservedAtEpochMillis = 1_735_689_010_000L,
                        createdAtEpochMillis = 1_735_689_000_000L,
                        startedAtEpochMillis = 1_735_689_010_000L,
                        finalScanRequestedAtEpochMillis = 1_735_690_000_000L,
                        endedAtEpochMillis = 1_735_690_050_000L,
                        durationMillis = 1_040_000L,
                        fileScopeCoverage = ReportCoverage.PARTIAL,
                        overallMonitoringCoverageLabel = "Partial Coverage (Partial Starting check)",
                        overallMonitoringCoverageDetail = "File Scope: Partial | Working Checks: 3/4",
                        hasPartialBaselineWarning = true,
                        partialBaselineWarning = "Partial starting check inventory (PARTIAL): starting check scan did not cover 100% of selected files.",
                        watchedAppCount = 1,
                        scanTargetCount = 1,
                        standbyEnabledBeforeSession = false
                    ),
                    appActivity = AppActivityReportSection(0, 0, 0, 0, emptyList(), emptyList(), null),
                    fileIntegrity = FileIntegrityReportSection(null, null, false, "Starting check vs Final", emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), null),
                    monitoringCoverage = MonitoringCoverageReportSection(emptyList(), emptyList(), null, emptyList(), emptyList(), emptyList()),
                    limitations = LimitationsReportSection(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList()),
                    evidenceSummary = EvidenceClassificationSummarySection(2, 1, 1, 4)
                )
            ),
            onSelectSession = {},
            onSelectFilter = {},
            onExportToAppStorage = {},
            onSaveReportAs = {}
        )
    }
}
