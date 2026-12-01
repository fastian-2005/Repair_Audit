package com.alpha.repairaudit.reporting

import com.alpha.repairaudit.core.model.AppActivityType
import com.alpha.repairaudit.core.model.CapabilityId
import com.alpha.repairaudit.core.model.CapabilityStatus
import com.alpha.repairaudit.core.model.CollectorType
import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.EvidenceSource
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileChangeType
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.GapIntervalKnowledge
import com.alpha.repairaudit.core.model.GapReason
import com.alpha.repairaudit.core.model.GapRecoveryState
import com.alpha.repairaudit.core.model.MonitoringStatus
import com.alpha.repairaudit.core.model.RepairSession
import com.alpha.repairaudit.core.model.ReportCoverage
import com.alpha.repairaudit.core.model.ReportExportFormat
import com.alpha.repairaudit.core.model.ReportExportMetadata
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.model.TargetScanStatus
import com.alpha.repairaudit.core.model.TargetAccessCoverage
import com.alpha.repairaudit.core.model.UsbConnectionState
import com.alpha.repairaudit.core.model.UsbModeSource
import com.alpha.repairaudit.monitoring.files.FileAuditAnalysisResult

/**
 * Complete assembled audit report for a repair session (B9.1–B9.7).
 */
data class AuditReportDocument(
    val session: RepairSession,
    val overview: ReportOverviewSection,
    val appActivity: AppActivityReportSection,
    val fileIntegrity: FileIntegrityReportSection,
    val monitoringCoverage: MonitoringCoverageReportSection,
    val limitations: LimitationsReportSection,
    val evidenceSummary: EvidenceClassificationSummarySection,
    val exports: List<ReportExportMetadata> = emptyList(),
    val packageChanges: List<com.alpha.repairaudit.core.model.PackageChangeEvent> = emptyList(),
    val packageSnapshots: List<com.alpha.repairaudit.core.model.PackageInventorySnapshot> = emptyList()
)

data class ReportOverviewSection(
    val reportId: String,
    val generatedAtEpochMillis: Long,
    val sessionId: String,
    val sessionStatus: SessionStatus,
    val deviceManufacturer: String?,
    val deviceModel: String?,
    val androidVersion: String?,
    val apiLevel: Int?,
    val appVersion: String?,
    val deviceObservedAtEpochMillis: Long?,
    val createdAtEpochMillis: Long,
    val startedAtEpochMillis: Long?,
    val finalScanRequestedAtEpochMillis: Long?,
    val endedAtEpochMillis: Long?,
    val durationMillis: Long?,
    val fileScopeCoverage: ReportCoverage,
    val overallMonitoringCoverageLabel: String,
    val overallMonitoringCoverageDetail: String,
    val hasPartialBaselineWarning: Boolean,
    val partialBaselineWarning: String?,
    val watchedAppCount: Int,
    val scanTargetCount: Int,
    val standbyEnabledBeforeSession: Boolean
)

data class ReportAppSummaryRow(
    val packageName: String,
    val appLabel: String,
    val wasWatched: Boolean,
    val eventCount: Int,
    val firstEventAtEpochMillis: Long,
    val lastEventAtEpochMillis: Long
)

data class ReportAppActivityItem(
    val id: String,
    val packageName: String,
    val appLabel: String,
    val eventType: AppActivityType,
    val eventTypeLabel: String,
    val platformEventType: Int?,
    val isScreenOrKeyguard: Boolean,
    val wasWatched: Boolean,
    val eventAtEpochMillis: Long,
    val collectedAtEpochMillis: Long,
    val source: EvidenceSource,
    val classification: EvidenceClassification
)

data class AppActivityReportSection(
    val totalEvents: Int,
    val appLifecycleEventCount: Int,
    val screenKeyguardEventCount: Int,
    val watchedAppEventCount: Int,
    val appSummaries: List<ReportAppSummaryRow>,
    val events: List<ReportAppActivityItem>,
    val unavailableReason: String?
)

data class ReportScanRefSummary(
    val scanId: String,
    val type: ScanType,
    val status: ScanStatus,
    val requestedAtEpochMillis: Long,
    val startedAtEpochMillis: Long?,
    val endedAtEpochMillis: Long?,
    val itemCount: Int,
    val hashedCount: Int,
    val isCompleteSelectedScope: Boolean,
    val details: String?
)

data class ReportFileItemEntry(
    val findingId: String?,
    val changeType: FileChangeType,
    val classification: EvidenceClassification,
    val displayName: String,
    val location: String,
    val secondaryLocation: String? = null,
    val sizeBytes: Long? = null,
    val sha256: String? = null,
    val accessStatus: FileAccessStatus? = null,
    val hashStatus: FileHashStatus? = null,
    val modifiedAtEpochMillis: Long? = null,
    val scannedAtEpochMillis: Long? = null,
    val comparedAtEpochMillis: Long? = null,
    val changeAtEpochMillis: Long? = null,
    val explanation: String
)

data class FileIntegrityReportSection(
    val baselineScan: ReportScanRefSummary?,
    val comparisonScan: ReportScanRefSummary?,
    val isFinalComparison: Boolean,
    val comparisonStatusLabel: String,
    val addedFiles: List<ReportFileItemEntry>,
    val removedFiles: List<ReportFileItemEntry>,
    val modifiedFiles: List<ReportFileItemEntry>,
    val likelyRenamedOrMovedFiles: List<ReportFileItemEntry>,
    val duplicateFiles: List<ReportFileItemEntry>,
    val unavailableFiles: List<ReportFileItemEntry>,
    val cancelledOrFailedScanWarnings: List<String>,
    val analysis: FileAuditAnalysisResult?
) {
    val totalFindingsCount: Int
        get() = addedFiles.size + removedFiles.size + modifiedFiles.size +
            likelyRenamedOrMovedFiles.size + unavailableFiles.size
}

data class ReportCollectorStatusItem(
    val collector: CollectorType,
    val worked: Boolean,
    val status: MonitoringStatus?,
    val checkedAtEpochMillis: Long?,
    val lastSuccessfulCollectionAtEpochMillis: Long?,
    val details: String?
)

data class ReportPermissionStatusItem(
    val capability: CapabilityId,
    val targetId: String?,
    val targetName: String?,
    val status: CapabilityStatus,
    val checkedAtEpochMillis: Long,
    val details: String?
)

data class ReportTargetOutcomeItem(
    val targetId: String,
    val targetName: String,
    val targetType: ScanTargetType?,
    val status: TargetScanStatus,
    val enumeratedCount: Int,
    val hashedCount: Int,
    val details: String?,
    val accessCoverage: TargetAccessCoverage = TargetAccessCoverage.COMPLETE
)

data class ReportScanCompletionItem(
    val scanId: String,
    val type: ScanType,
    val status: ScanStatus,
    val requestedAtEpochMillis: Long,
    val startedAtEpochMillis: Long?,
    val endedAtEpochMillis: Long?,
    val itemCount: Int,
    val hashedCount: Int,
    val isCompleteSelectedScope: Boolean,
    val targetOutcomes: List<ReportTargetOutcomeItem>,
    val details: String?
)

data class ReportMonitoringGapItem(
    val id: String,
    val collector: CollectorType,
    val reason: GapReason,
    val recoveryState: GapRecoveryState,
    val intervalKnowledge: GapIntervalKnowledge,
    val startedAtEpochMillis: Long?,
    val endedAtEpochMillis: Long?,
    val detectedAtEpochMillis: Long,
    val details: String?,
    val unobservableStatement: String
)

data class ReportUsbObservationItem(
    val id: String,
    val connectionState: UsbConnectionState,
    val usbPowerPresent: Boolean?,
    val mtpEnabled: Boolean?,
    val ptpEnabled: Boolean?,
    val modeSource: UsbModeSource,
    val eventAtEpochMillis: Long?,
    val collectedAtEpochMillis: Long,
    val classification: EvidenceClassification,
    val details: String?,
    val configured: Boolean? = null,
    val adbEnabled: Boolean? = null,
    val modeCapability: com.alpha.repairaudit.core.model.CapabilityStatus = com.alpha.repairaudit.core.model.CapabilityStatus.UNAVAILABLE
)

data class MonitoringCoverageReportSection(
    val collectors: List<ReportCollectorStatusItem>,
    val permissions: List<ReportPermissionStatusItem>,
    val permissionsCapturedAtEpochMillis: Long?,
    val scans: List<ReportScanCompletionItem>,
    val gaps: List<ReportMonitoringGapItem>,
    val usbObservations: List<ReportUsbObservationItem>
)

data class ReportLimitationEntry(
    val category: String,
    val title: String,
    val description: String
)

data class LimitationsReportSection(
    val inaccessibleFileScopes: List<String>,
    val unavailableAppActivityNotes: List<String>,
    val monitoringGapNotes: List<String>,
    val usbAndMtpLimitations: List<String>,
    val generalLimitations: List<String>,
    val entries: List<ReportLimitationEntry>
) {
    val allLimitationStatements: List<String>
        get() = entries.map { "${it.title}: ${it.description}" }
}

data class EvidenceClassificationSummarySection(
    val observedCount: Int,
    val inferredCount: Int,
    val unavailableCount: Int,
    val evidenceRecordCount: Int
) {
    fun toClassificationMap(): Map<EvidenceClassification, Int> = mapOf(
        EvidenceClassification.OBSERVED to observedCount,
        EvidenceClassification.INFERRED to inferredCount,
        EvidenceClassification.UNAVAILABLE to unavailableCount
    )
}

/**
 * Result of exporting a local report file (B9.7).
 */
sealed interface LocalExportResult {
    data class Success(
        val metadata: ReportExportMetadata,
        val destinationDescription: String,
        val bytesWritten: Int
    ) : LocalExportResult

    data class Failure(
        val reason: String
    ) : LocalExportResult
}

data class ReportExportRequest(
    val sessionId: String,
    val format: ReportExportFormat
)
