package com.alpha.repairaudit.reporting

import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.ui.components.capabilityName
import com.alpha.repairaudit.ui.components.friendlyLocation
import com.alpha.repairaudit.ui.components.friendlyStatus

/** Human-readable presentation. Saved verification data is deliberately unchanged. */
fun readableReportLimitations(report: AuditReportDocument): List<String> = buildList {
    add("App activity shows which apps were opened, not what happened inside them.")
    add("File changes come from comparing checks. They do not show who made a change or exactly when.")
    add("A cable connection or file sharing setting does not confirm that any files were copied.")
    add("Only chosen files and apps can be checked. Private information inside other apps cannot be checked.")
    if (report.overview.hasPartialBaselineWarning) {
        add("The starting check missed some files. Changes in those files may be missing from this report.")
    }
    if (report.overview.fileScopeCoverage != ReportCoverage.COMPLETE_SELECTED_SCOPE) {
        add("Some selected files could not be checked. Missing access does not mean a file was deleted.")
    }
    report.monitoringCoverage.scans.forEach { scan ->
        scan.targetOutcomes.filter { it.status != TargetScanStatus.COMPLETE || it.accessCoverage != TargetAccessCoverage.COMPLETE }
            .forEach { add("Some files in ${friendlyLocation(it.targetName)} could not be checked.") }
    }
    if (report.appActivity.unavailableReason != null) {
        add("Some app activity could not be recorded. Review app activity access in phone settings.")
    }
    if (report.fileIntegrity.unavailableFiles.isNotEmpty()) {
        add("${report.fileIntegrity.unavailableFiles.size} file comparison(s) could not be finished.")
    }
    if (report.fileIntegrity.cancelledOrFailedScanWarnings.isNotEmpty()) {
        add("One or more file checks stopped before finishing.")
    }
    if (report.monitoringCoverage.gaps.isNotEmpty()) {
        add("Checks were interrupted ${report.monitoringCoverage.gaps.size} time(s). Activity during those times is not known.")
    }
    report.monitoringCoverage.permissions.filter { it.status != CapabilityStatus.GRANTED }.forEach {
        val name = it.targetName?.let(::friendlyLocation) ?: capabilityName(it.capability)
        add("$name: ${friendlyStatus(it.status.name)}.")
    }
    if (report.packageChanges.isNotEmpty() || report.packageSnapshots.isNotEmpty()) {
        add("Only apps visible to Repair Audit can be listed. Some app changes may be missing, and their exact time may not be known.")
    }
}.distinct()
