package com.alpha.repairaudit.core.model

data class ReportSummary(
    val id: String,
    val sessionId: String,
    val generatedAtEpochMillis: Long,
    val monitoredScope: MonitoringConfiguration,
    val baselineScanId: String?,
    val finalScanId: String?,
    /** Describes the selected file scope, not uninterrupted activity monitoring. */
    val coverage: ReportCoverage,
    val appActivityCount: Int,
    val fileChangeCount: Int,
    val monitoringGapCount: Int,
    val evidenceCounts: Map<EvidenceClassification, Int>,
    val limitations: List<String>,
    val verificationStatus: VerificationStatus = VerificationStatus.NOT_PERFORMED
) {
    init {
        require(id.isNotBlank() && sessionId.isNotBlank())
        require(generatedAtEpochMillis >= 0)
        require(listOf(appActivityCount, fileChangeCount, monitoringGapCount).all { it >= 0 })
        require(evidenceCounts.values.all { it >= 0 })
        if (coverage == ReportCoverage.COMPLETE_SELECTED_SCOPE) {
            require(!baselineScanId.isNullOrBlank() && !finalScanId.isNullOrBlank())
        } else {
            require(limitations.isNotEmpty())
        }
    }
}

data class ReportExportMetadata(
    val id: String,
    val reportId: String,
    val sessionId: String,
    val exportedAtEpochMillis: Long,
    val format: ReportExportFormat,
    val destinationUri: String?,
    val sha256: String?,
    val verificationStatus: VerificationStatus,
    val verifiedAtEpochMillis: Long? = null
) {
    init {
        require(listOf(id, reportId, sessionId).all { it.isNotBlank() })
        require(exportedAtEpochMillis >= 0)
        require(sha256 == null || Sha256Hex.isValid(sha256))
        require(verifiedAtEpochMillis == null || verifiedAtEpochMillis >= 0)
        if (verificationStatus == VerificationStatus.VERIFIED) {
            require(sha256 != null && verifiedAtEpochMillis != null)
        }
    }
}

data class ReportData(
    val session: RepairSession,
    val device: DeviceObservation?,
    val permissionSnapshots: List<PermissionSnapshot>,
    val appActivity: List<AppActivityEvent>,
    val scans: List<ScanRun>,
    val fileItems: List<FileScanItem>,
    val fileChanges: List<FileChangeFinding>,
    val monitoringHealth: List<MonitoringHealth>,
    val monitoringGaps: List<MonitoringGap>,
    val usbObservations: List<UsbConnectionObservation>,
    val evidence: List<EvidenceRecord>,
    val summary: ReportSummary?,
    val exports: List<ReportExportMetadata> = emptyList(),
    val packageChanges: List<PackageChangeEvent> = emptyList(),
    val packageSnapshots: List<PackageInventorySnapshot> = emptyList()
)
