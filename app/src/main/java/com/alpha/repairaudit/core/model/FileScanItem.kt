package com.alpha.repairaudit.core.model

data class FileScanItem(
    /** ID identifies this inventory observation, not necessarily the same file across scans. */
    val id: String,
    val scanRunId: String,
    val sessionId: String,
    val targetId: String,
    val displayName: String?,
    /** SAF or MediaStore URI string; may be unavailable for an item-level provider error. */
    val documentUri: String?,
    val mimeType: String?,
    val sizeBytes: Long?,
    val createdAtEpochMillis: Long?,
    val modifiedAtEpochMillis: Long?,
    /** Canonical lowercase SHA-256; non-null only for SUCCESS. */
    val sha256: String?,
    val hashStatus: FileHashStatus,
    val accessStatus: FileAccessStatus,
    val scannedAtEpochMillis: Long,
    val operatingMode: OperatingMode = OperatingMode.FULL_REPAIR_SESSION,
    val belongsToRepairSession: Boolean = true,
    val classification: EvidenceClassification,
    val details: String? = null,
    val providerItemId: String? = null,
    /** Path relative to the target root when the provider exposes it. */
    val relativePath: String? = null,
    /** Null means unknown/not exposed by the provider. */
    val isTrashed: Boolean? = null,
    /** Provider location retained for file-browser display. */
    val location: String? = null
) {
    init {
        require(listOf(id, scanRunId, sessionId, targetId).all { it.isNotBlank() })
        require(operatingMode == OperatingMode.FULL_REPAIR_SESSION && belongsToRepairSession)
        require(sizeBytes == null || sizeBytes >= 0)
        require(scannedAtEpochMillis >= 0)
        require(createdAtEpochMillis == null || createdAtEpochMillis >= 0)
        require(modifiedAtEpochMillis == null || modifiedAtEpochMillis >= 0)
        if (hashStatus == FileHashStatus.SUCCESS) {
            require(sha256 != null && Sha256Hex.isValid(sha256))
            require(accessStatus == FileAccessStatus.READABLE)
            require(classification == EvidenceClassification.OBSERVED)
        } else {
            require(sha256 == null)
            require(classification != EvidenceClassification.INFERRED)
        }
    }
}
