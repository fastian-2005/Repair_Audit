package com.alpha.repairaudit.reporting

import com.alpha.repairaudit.core.model.CapabilityId
import com.alpha.repairaudit.core.model.CapabilityStatus
import com.alpha.repairaudit.core.model.CollectorType
import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.FileChangeFinding
import com.alpha.repairaudit.core.model.FileChangeType
import com.alpha.repairaudit.core.model.FileScanResult
import com.alpha.repairaudit.core.model.MonitoringGap
import com.alpha.repairaudit.core.model.MonitoringHealth
import com.alpha.repairaudit.core.model.MonitoringStatus
import com.alpha.repairaudit.core.model.ReportCoverage
import com.alpha.repairaudit.core.model.ReportData
import com.alpha.repairaudit.core.model.ReportSummary
import com.alpha.repairaudit.core.model.ScanRun
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.TargetScanStatus
import com.alpha.repairaudit.core.model.TargetAccessCoverage
import com.alpha.repairaudit.core.repository.FileInventoryRepository
import com.alpha.repairaudit.monitoring.files.FileAuditAnalysisResult
import com.alpha.repairaudit.monitoring.files.FileChangeDetectionEngine
import com.alpha.repairaudit.monitoring.files.ModificationKind
import com.alpha.repairaudit.monitoring.files.RemovalClassification
import com.alpha.repairaudit.ui.sessions.SessionFormatters
import com.alpha.repairaudit.ui.sessions.SessionFormatters.displayName
import com.alpha.repairaudit.ui.timeline.ActivityTimelineViewModel
import java.util.UUID

/**
 * B9.1–B9.6 – Pure assembler transforming Member A's [ReportData] snapshot into a structured,
 * honest [AuditReportDocument] and corresponding [ReportSummary].
 *
 * Guarantees:
 * - Only session-scoped records inside [ReportData] are included (standby history is never mixed).
 * - Inferred file differences remain explicitly marked [EvidenceClassification.INFERRED] and
 *   unreadable/unavailable items remain [EvidenceClassification.UNAVAILABLE].
 * - Partial or incomplete baseline/final scans and monitoring gaps produce explicit warnings
 *   and honest [ReportCoverage] & limitations.
 */
class AuditReportAssembler(
    private val fileInventoryRepository: FileInventoryRepository? = null,
    private val changeDetectionEngine: FileChangeDetectionEngine = FileChangeDetectionEngine(),
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val idGenerator: () -> String = { UUID.randomUUID().toString() }
) {

    suspend fun assemble(reportData: ReportData): AuditReportDocument {
        val generatedAt = reportData.summary?.generatedAtEpochMillis ?: clock()
        val session = reportData.session
        val targetMap = session.configuration.scanTargets.associateBy { it.id }
        val watchedLabelMap = session.configuration.watchedApps
            .mapNotNull { app -> app.appLabelSnapshot?.takeIf { it.isNotBlank() }?.let { app.packageName to it } }
            .toMap()

        val scansOrdered = reportData.scans.sortedBy { it.requestedAtEpochMillis }
        val fileItemsByScan = reportData.fileItems.groupBy { it.scanRunId }

        val baselineRun = session.baselineScanId?.let { id -> scansOrdered.firstOrNull { it.id == id } }
            ?: scansOrdered.lastOrNull { it.type == ScanType.BASELINE }
        val usableFinalRun = session.finalScanId?.let { id ->
            scansOrdered.firstOrNull { it.id == id && it.status in USABLE_TERMINAL_SCAN_STATUSES }
        } ?: scansOrdered.lastOrNull { it.type == ScanType.FINAL && it.status in USABLE_TERMINAL_SCAN_STATUSES }
        val latestFinalAttempt = scansOrdered.lastOrNull { it.type == ScanType.FINAL }
        val latestComparisonRun = usableFinalRun
            ?: scansOrdered.lastOrNull {
                it.id != baselineRun?.id &&
                    it.endedAtEpochMillis != null &&
                    it.status in USABLE_TERMINAL_SCAN_STATUSES
            }
        val previousComparisonRun = if (latestComparisonRun != null && baselineRun != null) {
            scansOrdered.lastOrNull {
                it.id != baselineRun.id &&
                    it.id != latestComparisonRun.id &&
                    it.endedAtEpochMillis != null &&
                    it.status in USABLE_TERMINAL_SCAN_STATUSES
            }
        } else {
            null
        }

        val partialBaselineWarning = evaluatePartialBaselineWarning(
            baselineRun = baselineRun,
            targetMap = targetMap
        )

        val baselineResult = baselineRun?.let { resolveScanResult(it, fileItemsByScan) }
        val comparisonResult = latestComparisonRun?.let { resolveScanResult(it, fileItemsByScan) }
        val previousResult = previousComparisonRun?.let { resolveScanResult(it, fileItemsByScan) }

        val analysis = if (baselineResult != null &&
            comparisonResult != null &&
            baselineResult.run.status in USABLE_TERMINAL_SCAN_STATUSES
        ) {
            changeDetectionEngine.analyze(
                sessionTargets = session.configuration.scanTargets,
                baseline = baselineResult,
                current = comparisonResult,
                previous = previousResult,
                comparedAtEpochMillis = comparisonResult.run.endedAtEpochMillis ?: generatedAt
            )
        } else if (baselineResult != null && baselineResult.run.status in USABLE_TERMINAL_SCAN_STATUSES) {
            changeDetectionEngine.analyze(
                sessionTargets = session.configuration.scanTargets,
                baseline = baselineResult,
                current = baselineResult,
                comparedAtEpochMillis = baselineResult.run.endedAtEpochMillis ?: generatedAt
            )
        } else {
            null
        }

        val fileIntegrity = buildFileIntegritySection(
            baselineRun = baselineRun,
            comparisonRun = latestComparisonRun ?: latestFinalAttempt,
            isFinalComparison = usableFinalRun != null,
            scansOrdered = scansOrdered,
            analysis = analysis,
            persistedFindings = reportData.fileChanges
        )

        val latestSnapshot = reportData.permissionSnapshots.maxByOrNull { it.capturedAtEpochMillis }
        val monitoringCoverage = buildMonitoringCoverageSection(
            reportData = reportData,
            latestSnapshot = latestSnapshot,
            scansOrdered = scansOrdered,
            targetMap = targetMap
        )

        val appActivity = buildAppActivitySection(
            reportData = reportData,
            watchedLabelMap = watchedLabelMap,
            monitoringCoverage = monitoringCoverage
        )

        val fileScopeCoverage = computeFileScopeCoverage(
            savedSummary = reportData.summary,
            baselineRun = baselineRun,
            finalRun = usableFinalRun,
            targetCount = session.configuration.scanTargets.size
        )

        val limitations = buildLimitationsSection(
            reportData = reportData,
            fileScopeCoverage = fileScopeCoverage,
            partialBaselineWarning = partialBaselineWarning,
            baselineRun = baselineRun,
            usableFinalRun = usableFinalRun,
            latestFinalAttempt = latestFinalAttempt,
            fileIntegrity = fileIntegrity,
            monitoringCoverage = monitoringCoverage,
            appActivity = appActivity
        )

        val evidenceSummary = computeEvidenceSummary(
            reportData = reportData,
            fileIntegrity = fileIntegrity,
            monitoringCoverage = monitoringCoverage
        )

        val overview = buildOverviewSection(
            reportData = reportData,
            generatedAt = generatedAt,
            fileScopeCoverage = fileScopeCoverage,
            partialBaselineWarning = partialBaselineWarning,
            monitoringCoverage = monitoringCoverage,
            limitations = limitations
        )

        return AuditReportDocument(
            session = session,
            overview = overview,
            appActivity = appActivity,
            fileIntegrity = fileIntegrity,
            monitoringCoverage = monitoringCoverage,
            limitations = limitations,
            evidenceSummary = evidenceSummary,
            exports = reportData.exports.sortedByDescending { it.exportedAtEpochMillis },
            packageChanges = reportData.packageChanges,
            packageSnapshots = reportData.packageSnapshots
        )
    }

    /**
     * Produces a valid [ReportSummary] for persistence via [com.alpha.repairaudit.core.repository.ReportDataProvider.saveReportSummary]
     * if none has been saved yet for the session.
     */
    fun buildSummaryForPersistence(
        reportData: ReportData,
        document: AuditReportDocument
    ): ReportSummary {
        reportData.summary?.let { return it }
        val coverage = document.overview.fileScopeCoverage
        val baselineId = document.fileIntegrity.baselineScan?.scanId
        val finalId = document.fileIntegrity.comparisonScan
            ?.takeIf { document.fileIntegrity.isFinalComparison }
            ?.scanId
        val persistedCoverage = if (coverage == ReportCoverage.COMPLETE_SELECTED_SCOPE &&
            (baselineId.isNullOrBlank() || finalId.isNullOrBlank())
        ) {
            ReportCoverage.PARTIAL
        } else {
            coverage
        }
        val limitations = document.limitations.allLimitationStatements.ifEmpty {
            listOf("Report generated with standard Android app monitoring boundaries.")
        }
        return ReportSummary(
            id = document.overview.reportId,
            sessionId = document.overview.sessionId,
            generatedAtEpochMillis = document.overview.generatedAtEpochMillis,
            monitoredScope = reportData.session.configuration,
            baselineScanId = baselineId,
            finalScanId = finalId,
            coverage = persistedCoverage,
            appActivityCount = document.appActivity.totalEvents,
            fileChangeCount = document.fileIntegrity.totalFindingsCount,
            monitoringGapCount = document.monitoringCoverage.gaps.size,
            evidenceCounts = document.evidenceSummary.toClassificationMap(),
            limitations = if (persistedCoverage == ReportCoverage.COMPLETE_SELECTED_SCOPE) {
                limitations
            } else {
                limitations
            }
        )
    }

    private suspend fun resolveScanResult(
        run: ScanRun,
        fileItemsByScan: Map<String, List<com.alpha.repairaudit.core.model.FileScanItem>>
    ): FileScanResult {
        val directItems = fileItemsByScan[run.id]
        if (directItems != null) {
            return FileScanResult(run = run, items = directItems)
        }
        return fileInventoryRepository?.getScanResult(run.id) ?: FileScanResult(run = run, items = emptyList())
    }

    private fun evaluatePartialBaselineWarning(
        baselineRun: ScanRun?,
        targetMap: Map<String, com.alpha.repairaudit.core.model.ScanTarget>
    ): String? {
        if (baselineRun == null) {
            return "Baseline inventory scan is missing; file comparison coverage is incomplete."
        }
        if (baselineRun.status == ScanStatus.CANCELLED) {
            return "Baseline scan (${baselineRun.id}) was CANCELLED and is NOT a complete baseline inventory."
        }
        if (baselineRun.status == ScanStatus.FAILED) {
            return "Baseline scan (${baselineRun.id}) FAILED (${baselineRun.details ?: "unknown error"}); baseline coverage is incomplete."
        }
        if (baselineRun.status != ScanStatus.COMPLETED || !baselineRun.isCompleteSelectedScope) {
            val problematic = baselineRun.targetOutcomes
                .filter {
                    it.status != TargetScanStatus.COMPLETE ||
                        it.accessCoverage != TargetAccessCoverage.COMPLETE ||
                        !it.details.isNullOrBlank()
                }
                .joinToString("; ") { outcome ->
                    val name = targetMap[outcome.targetId]?.displayName ?: outcome.targetId
                    "$name=${outcome.status.name}/access=${outcome.accessCoverage.name}"
                }
            val suffix = if (problematic.isNotBlank()) " Incomplete targets: $problematic." else ""
            return "Partial baseline inventory (${baselineRun.status.name}): baseline scan (${baselineRun.id}) did not cover 100% of the selected scope.$suffix"
        }
        val degradedOutcomes = baselineRun.targetOutcomes.filter {
            it.status != TargetScanStatus.COMPLETE ||
                it.accessCoverage != TargetAccessCoverage.COMPLETE
        }
        if (degradedOutcomes.isNotEmpty()) {
            val names = degradedOutcomes.joinToString { targetMap[it.targetId]?.displayName ?: it.targetId }
            return "Partial baseline inventory: target(s) [$names] completed with degraded/partial status."
        }
        return null
    }

    private fun computeFileScopeCoverage(
        savedSummary: ReportSummary?,
        baselineRun: ScanRun?,
        finalRun: ScanRun?,
        targetCount: Int
    ): ReportCoverage {
        savedSummary?.let { return it.coverage }
        if (targetCount == 0 || baselineRun == null || baselineRun.status !in USABLE_TERMINAL_SCAN_STATUSES) {
            return ReportCoverage.UNAVAILABLE
        }
        val baselineComplete = baselineRun.status == ScanStatus.COMPLETED &&
            baselineRun.isCompleteSelectedScope &&
            baselineRun.targetOutcomes.all {
                it.status == TargetScanStatus.COMPLETE &&
                    it.accessCoverage == TargetAccessCoverage.COMPLETE
            }
        val finalComplete = finalRun != null &&
            finalRun.status == ScanStatus.COMPLETED &&
            finalRun.isCompleteSelectedScope &&
            finalRun.targetOutcomes.all {
                it.status == TargetScanStatus.COMPLETE &&
                    it.accessCoverage == TargetAccessCoverage.COMPLETE
            }
        return if (baselineComplete && finalComplete) {
            ReportCoverage.COMPLETE_SELECTED_SCOPE
        } else {
            ReportCoverage.PARTIAL
        }
    }

    private fun buildOverviewSection(
        reportData: ReportData,
        generatedAt: Long,
        fileScopeCoverage: ReportCoverage,
        partialBaselineWarning: String?,
        monitoringCoverage: MonitoringCoverageReportSection,
        limitations: LimitationsReportSection
    ): ReportOverviewSection {
        val session = reportData.session
        val device = reportData.device
        val startedAt = session.startedAtEpochMillis
        val endedAt = session.endedAtEpochMillis
        val durationMillis = if (startedAt != null && endedAt != null && endedAt >= startedAt) {
            endedAt - startedAt
        } else {
            null
        }

        val healthyCollectors = monitoringCoverage.collectors.count { it.worked }
        val totalCollectors = monitoringCoverage.collectors.size
        val gapCount = monitoringCoverage.gaps.size
        val hasCoverageIssues = fileScopeCoverage != ReportCoverage.COMPLETE_SELECTED_SCOPE ||
            partialBaselineWarning != null ||
            healthyCollectors < totalCollectors ||
            gapCount > 0

        val overallLabel = when {
            fileScopeCoverage == ReportCoverage.UNAVAILABLE -> "Unavailable / Incomplete Scope"
            partialBaselineWarning != null -> "Partial Coverage (Partial Baseline)"
            !hasCoverageIssues -> "Complete Selected Scope (No Gaps Recorded)"
            fileScopeCoverage == ReportCoverage.COMPLETE_SELECTED_SCOPE ->
                "Complete File Scope (Monitoring Caveats Present)"
            else -> "Partial Coverage"
        }

        val overallDetail = buildString {
            append("File Scope: ${fileScopeCoverage.displayName()} | ")
            append("Working Collectors: $healthyCollectors/$totalCollectors | ")
            append("Monitoring Gaps: $gapCount | ")
            append("Disclosed Limitations: ${limitations.entries.size}")
        }

        return ReportOverviewSection(
            reportId = reportData.summary?.id ?: session.reportId ?: "report-${session.id}-${idGenerator().take(8)}",
            generatedAtEpochMillis = generatedAt,
            sessionId = session.id,
            sessionStatus = session.status,
            deviceManufacturer = device?.manufacturer,
            deviceModel = device?.model,
            androidVersion = device?.androidVersion,
            apiLevel = device?.apiLevel,
            appVersion = device?.appVersion,
            deviceObservedAtEpochMillis = device?.observedAtEpochMillis,
            createdAtEpochMillis = session.createdAtEpochMillis,
            startedAtEpochMillis = startedAt,
            finalScanRequestedAtEpochMillis = session.finalScanRequestedAtEpochMillis,
            endedAtEpochMillis = endedAt,
            durationMillis = durationMillis,
            fileScopeCoverage = fileScopeCoverage,
            overallMonitoringCoverageLabel = overallLabel,
            overallMonitoringCoverageDetail = overallDetail,
            hasPartialBaselineWarning = partialBaselineWarning != null,
            partialBaselineWarning = partialBaselineWarning,
            watchedAppCount = session.configuration.watchedApps.size,
            scanTargetCount = session.configuration.scanTargets.size,
            standbyEnabledBeforeSession = session.configuration.standbyEnabledBeforeSession
        )
    }

    private fun buildAppActivitySection(
        reportData: ReportData,
        watchedLabelMap: Map<String, String>,
        monitoringCoverage: MonitoringCoverageReportSection
    ): AppActivityReportSection {
        val mapped = reportData.appActivity
            .sortedBy { it.eventAtEpochMillis }
            .map { event ->
                val (typeLabel, isScreenOrKeyguard) = ActivityTimelineViewModel.describeEventType(
                    eventType = event.eventType,
                    platformEventType = event.platformEventType
                )
                val label = event.appLabelSnapshot?.takeIf { it.isNotBlank() }
                    ?: watchedLabelMap[event.packageName]
                    ?: if (isScreenOrKeyguard && (event.packageName == "android" || event.packageName == "com.android.systemui")) {
                        "Android System (Screen / Keyguard)"
                    } else {
                        event.packageName
                    }
                ReportAppActivityItem(
                    id = event.id,
                    packageName = event.packageName,
                    appLabel = label,
                    eventType = event.eventType,
                    eventTypeLabel = typeLabel,
                    platformEventType = event.platformEventType,
                    isScreenOrKeyguard = isScreenOrKeyguard,
                    wasWatched = event.wasWatched,
                    eventAtEpochMillis = event.eventAtEpochMillis,
                    collectedAtEpochMillis = event.collectedAtEpochMillis,
                    source = event.source,
                    classification = event.classification
                )
            }

        val summaries = mapped
            .filter { !it.isScreenOrKeyguard }
            .groupBy { it.packageName }
            .values
            .map { group ->
                val sorted = group.sortedBy { it.eventAtEpochMillis }
                ReportAppSummaryRow(
                    packageName = sorted.first().packageName,
                    appLabel = sorted.first().appLabel,
                    wasWatched = sorted.any { it.wasWatched },
                    eventCount = sorted.size,
                    firstEventAtEpochMillis = sorted.first().eventAtEpochMillis,
                    lastEventAtEpochMillis = sorted.last().eventAtEpochMillis
                )
            }
            .sortedByDescending { it.eventCount }

        val usagePerm = monitoringCoverage.permissions.firstOrNull { it.capability == CapabilityId.USAGE_ACCESS }
        val usageCollector = monitoringCoverage.collectors.firstOrNull { it.collector == CollectorType.USAGE }
        val unavailableReason = when {
            usagePerm != null && usagePerm.status != CapabilityStatus.GRANTED ->
                "Usage Access capability was ${usagePerm.status.name}; foreground/background app activity could not be reliably observed."
            usageCollector != null && !usageCollector.worked && mapped.isEmpty() ->
                "Usage collector status was ${usageCollector.status?.name ?: "NOT_RUNNING"}; no app activity could be collected."
            else -> null
        }

        return AppActivityReportSection(
            totalEvents = mapped.size,
            appLifecycleEventCount = mapped.count { !it.isScreenOrKeyguard },
            screenKeyguardEventCount = mapped.count { it.isScreenOrKeyguard },
            watchedAppEventCount = mapped.count { it.wasWatched },
            appSummaries = summaries,
            events = mapped,
            unavailableReason = unavailableReason
        )
    }

    private fun buildFileIntegritySection(
        baselineRun: ScanRun?,
        comparisonRun: ScanRun?,
        isFinalComparison: Boolean,
        scansOrdered: List<ScanRun>,
        analysis: FileAuditAnalysisResult?,
        persistedFindings: List<FileChangeFinding>
    ): FileIntegrityReportSection {
        val cancelledOrFailedWarnings = scansOrdered
            .filter { it.status == ScanStatus.CANCELLED || it.status == ScanStatus.FAILED }
            .map { scan ->
                "${scan.type.displayName()} scan (${scan.id}) finished with status ${scan.status.name}" +
                    (scan.details?.let { ": $it" } ?: "") +
                    " and is not treated as a complete inventory."
            }

        val allFindings = (persistedFindings + analysis?.repositoryFindings.orEmpty()).distinctBy { it.id }

        val added = mutableListOf<ReportFileItemEntry>()
        val removed = mutableListOf<ReportFileItemEntry>()
        val modified = mutableListOf<ReportFileItemEntry>()
        val renamedOrMoved = mutableListOf<ReportFileItemEntry>()
        val duplicates = mutableListOf<ReportFileItemEntry>()
        val unavailable = mutableListOf<ReportFileItemEntry>()

        if (analysis != null && analysis.comparisonScanId != analysis.baselineScanId) {
            analysis.additions.forEach { add ->
                val f = allFindings.firstOrNull { it.type == FileChangeType.ADDED && add.item.id in it.comparisonItemIds }
                added += ReportFileItemEntry(
                    findingId = f?.id,
                    changeType = FileChangeType.ADDED,
                    classification = EvidenceClassification.INFERRED,
                    displayName = add.item.displayName ?: add.item.id,
                    location = add.location,
                    sizeBytes = add.item.sizeBytes,
                    sha256 = add.item.sha256,
                    accessStatus = add.item.accessStatus,
                    hashStatus = add.item.hashStatus,
                    modifiedAtEpochMillis = add.item.modifiedAtEpochMillis,
                    scannedAtEpochMillis = add.item.scannedAtEpochMillis,
                    comparedAtEpochMillis = analysis.comparedAtEpochMillis,
                    changeAtEpochMillis = f?.changeAtEpochMillis,
                    explanation = add.explanation
                )
            }
            analysis.removals.forEach { rem ->
                if (rem.classification == RemovalClassification.LIKELY_REMOVED) {
                    val f = allFindings.firstOrNull { it.type == FileChangeType.REMOVED && rem.priorItem.id in it.baselineItemIds }
                    removed += ReportFileItemEntry(
                        findingId = f?.id,
                        changeType = FileChangeType.REMOVED,
                        classification = EvidenceClassification.INFERRED,
                        displayName = rem.priorItem.displayName ?: rem.priorItem.id,
                        location = rem.priorLocation,
                        sizeBytes = rem.priorItem.sizeBytes,
                        sha256 = rem.priorItem.sha256,
                        accessStatus = rem.priorItem.accessStatus,
                        hashStatus = rem.priorItem.hashStatus,
                        modifiedAtEpochMillis = rem.priorItem.modifiedAtEpochMillis,
                        scannedAtEpochMillis = rem.priorItem.scannedAtEpochMillis,
                        comparedAtEpochMillis = analysis.comparedAtEpochMillis,
                        changeAtEpochMillis = f?.changeAtEpochMillis,
                        explanation = rem.explanation
                    )
                } else {
                    val f = allFindings.firstOrNull { it.type == FileChangeType.UNAVAILABLE && rem.priorItem.id in it.baselineItemIds }
                    unavailable += ReportFileItemEntry(
                        findingId = f?.id,
                        changeType = FileChangeType.UNAVAILABLE,
                        classification = EvidenceClassification.UNAVAILABLE,
                        displayName = rem.priorItem.displayName ?: rem.priorItem.id,
                        location = rem.priorLocation,
                        sizeBytes = rem.priorItem.sizeBytes,
                        sha256 = rem.priorItem.sha256,
                        accessStatus = rem.priorItem.accessStatus,
                        hashStatus = rem.priorItem.hashStatus,
                        modifiedAtEpochMillis = rem.priorItem.modifiedAtEpochMillis,
                        scannedAtEpochMillis = rem.priorItem.scannedAtEpochMillis,
                        comparedAtEpochMillis = analysis.comparedAtEpochMillis,
                        changeAtEpochMillis = f?.changeAtEpochMillis,
                        explanation = rem.explanation
                    )
                }
            }
            analysis.modifications.forEach { mod ->
                val isDegraded = mod.kind == ModificationKind.ACCESS_OR_HASH_DEGRADED
                val f = allFindings.firstOrNull {
                    (it.type == FileChangeType.MODIFIED || it.type == FileChangeType.UNAVAILABLE) &&
                        mod.afterItem.id in it.comparisonItemIds
                }
                val entry = ReportFileItemEntry(
                    findingId = f?.id,
                    changeType = if (isDegraded) FileChangeType.UNAVAILABLE else FileChangeType.MODIFIED,
                    classification = if (isDegraded) EvidenceClassification.UNAVAILABLE else EvidenceClassification.INFERRED,
                    displayName = mod.afterItem.displayName ?: mod.afterItem.id,
                    location = mod.location,
                    sizeBytes = mod.afterItem.sizeBytes,
                    sha256 = mod.afterItem.sha256,
                    accessStatus = mod.afterItem.accessStatus,
                    hashStatus = mod.afterItem.hashStatus,
                    modifiedAtEpochMillis = mod.afterItem.modifiedAtEpochMillis,
                    scannedAtEpochMillis = mod.afterItem.scannedAtEpochMillis,
                    comparedAtEpochMillis = analysis.comparedAtEpochMillis,
                    changeAtEpochMillis = f?.changeAtEpochMillis,
                    explanation = mod.explanation
                )
                if (isDegraded) unavailable += entry else modified += entry
            }
            analysis.likelyMovesOrRenames.forEach { move ->
                val f = allFindings.firstOrNull {
                    it.type == FileChangeType.LIKELY_MOVED_OR_RENAMED && move.afterItem.id in it.comparisonItemIds
                }
                renamedOrMoved += ReportFileItemEntry(
                    findingId = f?.id,
                    changeType = FileChangeType.LIKELY_MOVED_OR_RENAMED,
                    classification = EvidenceClassification.INFERRED,
                    displayName = move.afterItem.displayName ?: move.afterItem.id,
                    location = move.afterLocation,
                    secondaryLocation = move.beforeLocation,
                    sizeBytes = move.afterItem.sizeBytes,
                    sha256 = move.sha256,
                    accessStatus = move.afterItem.accessStatus,
                    hashStatus = move.afterItem.hashStatus,
                    modifiedAtEpochMillis = move.afterItem.modifiedAtEpochMillis,
                    scannedAtEpochMillis = move.afterItem.scannedAtEpochMillis,
                    comparedAtEpochMillis = analysis.comparedAtEpochMillis,
                    changeAtEpochMillis = f?.changeAtEpochMillis,
                    explanation = move.explanation
                )
            }
            analysis.unavailableItems.forEach { unavail ->
                val alreadyListed = unavailable.any { it.location == unavail.location && it.displayName == (unavail.item.displayName ?: unavail.item.id) }
                if (!alreadyListed) {
                    val f = allFindings.firstOrNull {
                        it.type == FileChangeType.UNAVAILABLE && unavail.item.id in it.comparisonItemIds
                    }
                    unavailable += ReportFileItemEntry(
                        findingId = f?.id,
                        changeType = FileChangeType.UNAVAILABLE,
                        classification = EvidenceClassification.UNAVAILABLE,
                        displayName = unavail.item.displayName ?: unavail.item.id,
                        location = unavail.location,
                        sizeBytes = unavail.item.sizeBytes,
                        sha256 = unavail.item.sha256,
                        accessStatus = unavail.accessStatus,
                        hashStatus = unavail.hashStatus,
                        modifiedAtEpochMillis = unavail.item.modifiedAtEpochMillis,
                        scannedAtEpochMillis = unavail.item.scannedAtEpochMillis,
                        comparedAtEpochMillis = analysis.comparedAtEpochMillis,
                        changeAtEpochMillis = f?.changeAtEpochMillis,
                        explanation = unavail.explanation
                    )
                }
            }
            analysis.duplicateGroups.forEach { group ->
                val ids = group.entries.map { it.itemId }.toSet()
                val f = allFindings.firstOrNull {
                    it.type == FileChangeType.DUPLICATE && it.comparisonItemIds.any { id -> id in ids }
                }
                duplicates += ReportFileItemEntry(
                    findingId = f?.id,
                    changeType = FileChangeType.DUPLICATE,
                    classification = EvidenceClassification.INFERRED,
                    displayName = "${group.entries.size} matching copies (SHA-256 ${group.sha256.take(12)}...)",
                    location = group.entries.joinToString(" | ") { it.location },
                    sizeBytes = group.sizeBytes,
                    sha256 = group.sha256,
                    comparedAtEpochMillis = analysis.comparedAtEpochMillis,
                    explanation = "Files sharing identical SHA-256 hash: ${group.entries.joinToString { it.displayName }}."
                )
            }
        } else {
            // Fall back directly to persisted FileChangeFindings (for example, when raw FileScanItems are omitted)
            persistedFindings.forEach { finding ->
                val entry = ReportFileItemEntry(
                    findingId = finding.id,
                    changeType = finding.type,
                    classification = finding.classification,
                    displayName = finding.type.name.replace('_', ' '),
                    location = "Scan ${finding.comparisonScanId}",
                    comparedAtEpochMillis = finding.comparedAtEpochMillis,
                    changeAtEpochMillis = finding.changeAtEpochMillis,
                    explanation = finding.explanation
                )
                when (finding.type) {
                    FileChangeType.ADDED -> added += entry
                    FileChangeType.REMOVED -> removed += entry
                    FileChangeType.MODIFIED -> modified += entry
                    FileChangeType.LIKELY_MOVED_OR_RENAMED -> renamedOrMoved += entry
                    FileChangeType.DUPLICATE -> duplicates += entry
                    FileChangeType.UNAVAILABLE -> unavailable += entry
                }
            }
        }

        // Also surface any baseline-only unavailable items if no follow-up scan completed yet
        if (analysis != null && analysis.comparisonScanId == analysis.baselineScanId) {
            analysis.unavailableItems.forEach { unavail ->
                unavailable += ReportFileItemEntry(
                    findingId = null,
                    changeType = FileChangeType.UNAVAILABLE,
                    classification = EvidenceClassification.UNAVAILABLE,
                    displayName = unavail.item.displayName ?: unavail.item.id,
                    location = unavail.location,
                    sizeBytes = unavail.item.sizeBytes,
                    sha256 = unavail.item.sha256,
                    accessStatus = unavail.accessStatus,
                    hashStatus = unavail.hashStatus,
                    modifiedAtEpochMillis = unavail.item.modifiedAtEpochMillis,
                    scannedAtEpochMillis = unavail.item.scannedAtEpochMillis,
                    comparedAtEpochMillis = analysis.comparedAtEpochMillis,
                    explanation = unavail.explanation
                )
            }
            analysis.duplicateGroups.forEach { group ->
                duplicates += ReportFileItemEntry(
                    findingId = null,
                    changeType = FileChangeType.DUPLICATE,
                    classification = EvidenceClassification.INFERRED,
                    displayName = "${group.entries.size} matching copies (SHA-256 ${group.sha256.take(12)}...)",
                    location = group.entries.joinToString(" | ") { it.location },
                    sizeBytes = group.sizeBytes,
                    sha256 = group.sha256,
                    comparedAtEpochMillis = analysis.comparedAtEpochMillis,
                    explanation = "Files sharing identical SHA-256 hash: ${group.entries.joinToString { it.displayName }}."
                )
            }
        }

        val comparisonStatusLabel = when {
            baselineRun == null -> "No baseline scan recorded"
            isFinalComparison -> "Baseline vs Final Inventory Comparison"
            comparisonRun != null && comparisonRun.id != baselineRun.id && comparisonRun.status in USABLE_TERMINAL_SCAN_STATUSES ->
                "Baseline vs Interim ${comparisonRun.type.displayName()} Scan (Final Scan Pending)"
            comparisonRun != null && comparisonRun.type == ScanType.FINAL ->
                "Final Scan ${comparisonRun.status.name} (Unavailable for Full Comparison)"
            else -> "Baseline Inventory Only (No Follow-Up Comparison Scan)"
        }

        return FileIntegrityReportSection(
            baselineScan = baselineRun?.toRefSummary(),
            comparisonScan = comparisonRun?.takeIf { it.id != baselineRun?.id }?.toRefSummary(),
            isFinalComparison = isFinalComparison,
            comparisonStatusLabel = comparisonStatusLabel,
            addedFiles = added,
            removedFiles = removed,
            modifiedFiles = modified,
            likelyRenamedOrMovedFiles = renamedOrMoved,
            duplicateFiles = duplicates,
            unavailableFiles = unavailable,
            cancelledOrFailedScanWarnings = cancelledOrFailedWarnings,
            analysis = analysis
        )
    }

    private fun buildMonitoringCoverageSection(
        reportData: ReportData,
        latestSnapshot: com.alpha.repairaudit.core.model.PermissionSnapshot?,
        scansOrdered: List<ScanRun>,
        targetMap: Map<String, com.alpha.repairaudit.core.model.ScanTarget>
    ): MonitoringCoverageReportSection {
        val latestHealthByCollector = reportData.monitoringHealth
            .groupBy { it.collector }
            .mapValues { (_, items) -> items.maxByOrNull { it.checkedAtEpochMillis } }

        val collectors = CollectorType.entries.map { collector ->
            val h: MonitoringHealth? = latestHealthByCollector[collector]
            val worked = h != null && h.status in WORKING_MONITORING_STATUSES
            ReportCollectorStatusItem(
                collector = collector,
                worked = worked,
                status = h?.status,
                checkedAtEpochMillis = h?.checkedAtEpochMillis,
                lastSuccessfulCollectionAtEpochMillis = h?.lastSuccessfulCollectionAtEpochMillis,
                details = h?.details ?: if (h == null) "No health observation recorded for ${collector.displayName()}." else null
            )
        }

        val permissions = latestSnapshot?.results.orEmpty().map { res ->
            ReportPermissionStatusItem(
                capability = res.capability,
                targetId = res.targetId,
                targetName = res.targetId?.let { targetMap[it]?.displayName ?: it },
                status = res.status,
                checkedAtEpochMillis = res.checkedAtEpochMillis,
                details = res.details
            )
        }

        val scans = scansOrdered.map { scan ->
            ReportScanCompletionItem(
                scanId = scan.id,
                type = scan.type,
                status = scan.status,
                requestedAtEpochMillis = scan.requestedAtEpochMillis,
                startedAtEpochMillis = scan.startedAtEpochMillis,
                endedAtEpochMillis = scan.endedAtEpochMillis,
                itemCount = scan.itemCount,
                hashedCount = scan.hashedCount,
                isCompleteSelectedScope = scan.isCompleteSelectedScope,
                targetOutcomes = scan.targetOutcomes.map { outcome ->
                    val t = targetMap[outcome.targetId]
                    ReportTargetOutcomeItem(
                        targetId = outcome.targetId,
                        targetName = t?.displayName ?: outcome.targetId,
                        targetType = t?.type,
                        status = outcome.status,
                        enumeratedCount = outcome.enumeratedCount,
                        hashedCount = outcome.hashedCount,
                        details = outcome.details,
                        accessCoverage = outcome.accessCoverage
                    )
                },
                details = scan.details
            )
        }

        val gaps = reportData.monitoringGaps
            .sortedBy { it.detectedAtEpochMillis }
            .map { gap -> mapGapItem(gap) }

        val usb = reportData.usbObservations
            .sortedBy { it.eventAtEpochMillis ?: it.collectedAtEpochMillis }
            .map { obs ->
                ReportUsbObservationItem(
                    id = obs.id,
                    connectionState = obs.connectionState,
                    usbPowerPresent = obs.usbPowerPresent,
                    mtpEnabled = obs.mtpEnabled,
                    ptpEnabled = obs.ptpEnabled,
                    modeSource = obs.modeSource,
                    eventAtEpochMillis = obs.eventAtEpochMillis,
                    collectedAtEpochMillis = obs.collectedAtEpochMillis,
                    classification = obs.classification,
                    details = obs.details,
                    configured = obs.configured,
                    adbEnabled = obs.adbEnabled,
                    modeCapability = obs.modeCapability
                )
            }

        return MonitoringCoverageReportSection(
            collectors = collectors,
            permissions = permissions,
            permissionsCapturedAtEpochMillis = latestSnapshot?.capturedAtEpochMillis,
            scans = scans,
            gaps = gaps,
            usbObservations = usb
        )
    }

    private fun mapGapItem(gap: MonitoringGap): ReportMonitoringGapItem {
        val windowText = when {
            gap.startedAtEpochMillis != null && gap.endedAtEpochMillis != null ->
                "between ${SessionFormatters.formatTimestamp(gap.startedAtEpochMillis)} and ${SessionFormatters.formatTimestamp(gap.endedAtEpochMillis)}"
            gap.startedAtEpochMillis != null ->
                "starting at ${SessionFormatters.formatTimestamp(gap.startedAtEpochMillis)} (end unknown)"
            else ->
                "detected at ${SessionFormatters.formatTimestamp(gap.detectedAtEpochMillis)} (exact interval unknown)"
        }
        return ReportMonitoringGapItem(
            id = gap.id,
            collector = gap.collector,
            reason = gap.reason,
            recoveryState = gap.recoveryState,
            intervalKnowledge = gap.intervalKnowledge,
            startedAtEpochMillis = gap.startedAtEpochMillis,
            endedAtEpochMillis = gap.endedAtEpochMillis,
            detectedAtEpochMillis = gap.detectedAtEpochMillis,
            details = gap.details,
            unobservableStatement = "Activity for ${gap.collector.displayName()} could not be observed $windowText (${gap.reason.displayName()}; missed data is never fabricated)."
        )
    }

    private fun buildLimitationsSection(
        reportData: ReportData,
        fileScopeCoverage: ReportCoverage,
        partialBaselineWarning: String?,
        baselineRun: ScanRun?,
        usableFinalRun: ScanRun?,
        latestFinalAttempt: ScanRun?,
        fileIntegrity: FileIntegrityReportSection,
        monitoringCoverage: MonitoringCoverageReportSection,
        appActivity: AppActivityReportSection
    ): LimitationsReportSection {
        val inaccessibleFileScopes = buildList {
            if (partialBaselineWarning != null) add(partialBaselineWarning)
            if (usableFinalRun == null) {
                if (latestFinalAttempt != null) {
                    add("Final scan (${latestFinalAttempt.id}) finished as ${latestFinalAttempt.status.name} and cannot serve as a complete return-from-repair inventory.")
                } else {
                    add("No completed final inventory scan was recorded; baseline vs. final integrity verification is incomplete.")
                }
            }
            monitoringCoverage.scans
                .flatMap { it.targetOutcomes }
                .filter {
                    it.status != TargetScanStatus.COMPLETE ||
                        it.accessCoverage != TargetAccessCoverage.COMPLETE
                }
                .distinctBy { "${it.targetId}:${it.status}:${it.accessCoverage}" }
                .forEach { outcome ->
                    add("Storage target '${outcome.targetName}' had ${outcome.status.name} enumeration and ${outcome.accessCoverage.name} access coverage${outcome.details?.let { ": $it" } ?: "."}")
                }
            if (fileIntegrity.unavailableFiles.isNotEmpty()) {
                add("${fileIntegrity.unavailableFiles.size} file item(s) could not be read or hashed (e.g., revoked permission, provider failure, or offline cloud item) and were kept as UNAVAILABLE rather than deleted.")
            }
            monitoringCoverage.permissions
                .filter {
                    it.capability in setOf(CapabilityId.SAF_FOLDER_ACCESS, CapabilityId.MEDIASTORE_ACCESS) &&
                        it.status != CapabilityStatus.GRANTED
                }
                .forEach { perm ->
                    val name = perm.targetName ?: perm.capability.name
                    add("Storage scope permission '$name' was ${perm.status.name}${perm.details?.let { " ($it)" } ?: ""}.")
                }
            add("Unselected folders, other apps' private directories (/data/data/*), and system partitions lie outside standard Android app scope and were not monitored.")
        }.distinct()

        val unavailableAppActivityNotes = buildList {
            appActivity.unavailableReason?.let { add(it) }
            val usagePerm = monitoringCoverage.permissions.firstOrNull { it.capability == CapabilityId.USAGE_ACCESS }
            if (usagePerm == null) {
                add("Usage Access permission snapshot was not captured; completeness of app activity history is unverified.")
            }
            if (appActivity.screenKeyguardEventCount == 0) {
                add("No screen or keyguard state events were supplied by Android UsageEvents for this session; OS/OEM support varies.")
            }
            add("UsageStatsManager reports app/component transitions where permitted by the OS; it does not capture inside-app actions, passwords, or screen contents.")
        }.distinct()

        val monitoringGapNotes = buildList {
            if (monitoringCoverage.gaps.isEmpty()) {
                add("No explicit monitoring gaps were recorded, though Android OEM battery management can still delay background scheduling.")
            } else {
                monitoringCoverage.gaps.forEach { add(it.unobservableStatement) }
            }
            val nonWorkingCollectors = monitoringCoverage.collectors.filter { !it.worked }
            if (nonWorkingCollectors.isNotEmpty()) {
                add(
                    "Collector(s) not running cleanly: " +
                        nonWorkingCollectors.joinToString { "${it.collector.displayName()} (${it.status?.name ?: "NO_SIGNAL"})" } + "."
                )
            }
        }.distinct()

        val usbAndMtpLimitations = buildList {
            add("Standard unprivileged Android apps cannot identify exact files, filenames, or hashes transferred over USB/MTP between the phone and a host computer.")
            val usbModePerm = monitoringCoverage.permissions.firstOrNull { it.capability == CapabilityId.EXPERIMENTAL_USB_MODE }
            if (usbModePerm == null || usbModePerm.status != CapabilityStatus.GRANTED) {
                add("Privileged/system USB MTP transfer instrumentation is unavailable (${usbModePerm?.status?.name ?: "UNAVAILABLE"}); only public USB attachment/charging signals may appear.")
            }
            if (monitoringCoverage.usbObservations.isEmpty()) {
                add("No USB connection signals were recorded during this session (absence of signals does not guarantee no USB cable was connected if monitoring was interrupted).")
            } else {
                add("${monitoringCoverage.usbObservations.size} USB connection signal(s) were recorded, indicating attachment/power/capability state only — not confirmed data transfer.")
            }
        }.distinct()

        val generalLimitations = buildList {
            add("File additions, removals, modifications, duplicates, and likely renames/moves are INFERRED from comparing inventory snapshots; they do not prove who performed an action or exact change timestamps.")
            add("Granting an unlocked device to a technician allows interactive use within device privileges; this app audits observable evidence after the fact and does not lock down the OS.")
            reportData.summary?.limitations?.forEach { savedLimitation ->
                if (savedLimitation.isNotBlank()) add(savedLimitation)
            }
            if (fileScopeCoverage == ReportCoverage.COMPLETE_SELECTED_SCOPE && baselineRun != null && usableFinalRun != null) {
                add("File scope coverage is COMPLETE_SELECTED_SCOPE for the user-chosen SAF/MediaStore targets only; non-selected device locations remain unmonitored.")
            }
        }.distinct()

        val entries = buildList {
            inaccessibleFileScopes.forEach {
                add(ReportLimitationEntry("FILE_SCOPE", "Inaccessible / Partial File Scope", it))
            }
            unavailableAppActivityNotes.forEach {
                add(ReportLimitationEntry("APP_ACTIVITY", "Unavailable / Limited App Activity", it))
            }
            monitoringGapNotes.forEach {
                add(ReportLimitationEntry("MONITORING_GAPS", "Monitoring Gap / Unobservable Period", it))
            }
            usbAndMtpLimitations.forEach {
                add(ReportLimitationEntry("USB_MTP", "USB / MTP Transfer Limitation", it))
            }
            generalLimitations.forEach {
                add(ReportLimitationEntry("GENERAL", "Audit Interpretation & Scope Boundary", it))
            }
        }

        return LimitationsReportSection(
            inaccessibleFileScopes = inaccessibleFileScopes,
            unavailableAppActivityNotes = unavailableAppActivityNotes,
            monitoringGapNotes = monitoringGapNotes,
            usbAndMtpLimitations = usbAndMtpLimitations,
            generalLimitations = generalLimitations,
            entries = entries
        )
    }

    private fun computeEvidenceSummary(
        reportData: ReportData,
        fileIntegrity: FileIntegrityReportSection,
        monitoringCoverage: MonitoringCoverageReportSection
    ): EvidenceClassificationSummarySection {
        val observedFromAppAndUsb = reportData.appActivity.count { it.classification == EvidenceClassification.OBSERVED } +
            monitoringCoverage.usbObservations.count { it.classification == EvidenceClassification.OBSERVED } +
            reportData.fileItems.count { it.classification == EvidenceClassification.OBSERVED }
        val inferredFromFiles = fileIntegrity.addedFiles.size +
            fileIntegrity.removedFiles.size +
            fileIntegrity.modifiedFiles.size +
            fileIntegrity.likelyRenamedOrMovedFiles.size +
            fileIntegrity.duplicateFiles.size
        val unavailableFromAll = fileIntegrity.unavailableFiles.size +
            monitoringCoverage.gaps.size +
            reportData.appActivity.count { it.classification == EvidenceClassification.UNAVAILABLE } +
            monitoringCoverage.usbObservations.count { it.classification == EvidenceClassification.UNAVAILABLE }

        val recordCounts = reportData.evidence.groupingBy { it.classification }.eachCount()

        return EvidenceClassificationSummarySection(
            observedCount = maxOf(observedFromAppAndUsb, recordCounts[EvidenceClassification.OBSERVED] ?: 0),
            inferredCount = maxOf(inferredFromFiles, recordCounts[EvidenceClassification.INFERRED] ?: 0),
            unavailableCount = maxOf(unavailableFromAll, recordCounts[EvidenceClassification.UNAVAILABLE] ?: 0),
            evidenceRecordCount = reportData.evidence.size
        )
    }

    private fun ScanRun.toRefSummary(): ReportScanRefSummary = ReportScanRefSummary(
        scanId = id,
        type = type,
        status = status,
        requestedAtEpochMillis = requestedAtEpochMillis,
        startedAtEpochMillis = startedAtEpochMillis,
        endedAtEpochMillis = endedAtEpochMillis,
        itemCount = itemCount,
        hashedCount = hashedCount,
        isCompleteSelectedScope = isCompleteSelectedScope,
        details = details
    )

    companion object {
        private val USABLE_TERMINAL_SCAN_STATUSES = setOf(
            ScanStatus.COMPLETED,
            ScanStatus.PARTIAL
        )
        private val WORKING_MONITORING_STATUSES = setOf(
            MonitoringStatus.RUNNING,
            MonitoringStatus.RECOVERED
        )
    }
}
