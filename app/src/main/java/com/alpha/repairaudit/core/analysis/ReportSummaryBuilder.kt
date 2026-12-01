package com.alpha.repairaudit.core.analysis

import com.alpha.repairaudit.core.model.*

data class ReportInputs(
    val session: RepairSession,
    val finalScan: ScanRun,
    val scans: List<ScanRun>,
    val device: DeviceObservation?,
    val permissionSnapshots: List<PermissionSnapshot>,
    val appActivity: List<AppActivityEvent>,
    val usbObservations: List<UsbConnectionObservation>,
    val findings: List<FileChangeFinding>,
    val gaps: List<MonitoringGap>,
    val health: List<MonitoringHealth>,
    val packageEvidence: List<EvidenceRecord> = emptyList()
)

object ReportSummaryBuilder {
    fun build(inputs: ReportInputs, generatedAtEpochMillis: Long): ReportSummary {
        val session = inputs.session
        val baseline = requireNotNull(inputs.scans.firstOrNull { it.id == session.baselineScanId }) {
            "Baseline scan is missing from report inputs"
        }
        val finalFindings = inputs.findings.filter { it.comparisonScanId == inputs.finalScan.id }
        val unavailableCount = finalFindings.count { it.type == FileChangeType.UNAVAILABLE }
        val evidenceCounts = EvidenceClassification.entries.associateWith { classification ->
            inputs.appActivity.count { it.classification == classification } +
                inputs.usbObservations.count { it.classification == classification } +
                finalFindings.count { it.classification == classification } +
                inputs.packageEvidence.count { it.classification == classification }
        }
        fun uncoveredNames(run: ScanRun): String = session.configuration.scanTargets
            .filter { target -> run.targetOutcomes.none { it.targetId == target.id && it.status == TargetScanStatus.COMPLETE && it.accessCoverage == TargetAccessCoverage.COMPLETE } }
            .joinToString(", ") { it.displayName }

        val limitations = buildList {
            add("App activity comes from Android UsageStats events; it shows which apps were in the foreground, not what happened inside them.")
            if (inputs.packageEvidence.isNotEmpty())
                add("Package changes describe visible package updates and component settings; inventory comparisons have unknown event times.")
            add("File changes are inferred from differences between scans; they do not show who acted or when.")
            val baselineNames = uncoveredNames(baseline)
            if (baselineNames.isNotEmpty()) add("Baseline did not fully cover: $baselineNames.")
            if (session.partialBaselineAcceptedAtEpochMillis != null)
                add("The owner accepted an incomplete baseline; files added or changed in uncovered targets cannot be identified, and removals are not assessed while coverage is partial.")
            val finalNames = uncoveredNames(inputs.finalScan)
            if (finalNames.isNotEmpty()) add("Final scan did not fully cover: $finalNames.")
            if (unavailableCount > 0) add("$unavailableCount file comparison(s) could not be concluded.")
            if (inputs.gaps.isNotEmpty())
                add("Monitoring was interrupted ${inputs.gaps.size} time(s); activity during those intervals is unknown.")
            CollectorType.entries.forEach { collector ->
                val count = inputs.health.count { it.collector == collector && it.status == MonitoringStatus.INTERRUPTED }
                if (count > 0) add("${collector.name} reported $count interruption(s).")
            }
            val initial = inputs.permissionSnapshots.firstOrNull { it.id == session.initialPermissionSnapshotId }
            if (initial == null) {
                add("No initial permission snapshot was recorded.")
            } else {
                if (initial.resultOf(CapabilityId.USAGE_ACCESS)?.status != CapabilityStatus.GRANTED)
                    add("Usage Access was not granted at session start.")
                session.configuration.scanTargets.forEach { target ->
                    initial.results.filter { it.targetId == target.id && it.status != CapabilityStatus.GRANTED }
                        .forEach { result ->
                            add("Access to ${target.displayName} was ${result.status.name.lowercase()} at session start.")
                        }
                }
            }
            if (inputs.device == null) add("No device observation was recorded.")
        }
        return ReportSummary(
            id = "report-${session.id}",
            sessionId = session.id,
            generatedAtEpochMillis = generatedAtEpochMillis,
            monitoredScope = session.configuration,
            baselineScanId = session.baselineScanId,
            finalScanId = inputs.finalScan.id,
            coverage = if (baseline.isCompleteSelectedScope && inputs.finalScan.isCompleteSelectedScope &&
                session.partialBaselineAcceptedAtEpochMillis == null) ReportCoverage.COMPLETE_SELECTED_SCOPE
                else ReportCoverage.PARTIAL,
            appActivityCount = inputs.appActivity.size,
            fileChangeCount = finalFindings.count { it.type != FileChangeType.UNAVAILABLE },
            monitoringGapCount = inputs.gaps.size,
            evidenceCounts = evidenceCounts,
            limitations = limitations)
    }
}
