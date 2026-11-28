package com.alpha.repairaudit.core.model

data class FileChangeFinding(
    val id: String,
    val sessionId: String,
    val type: FileChangeType,
    val baselineScanId: String,
    val comparisonScanId: String,
    val baselineItemIds: List<String>,
    val comparisonItemIds: List<String>,
    /** Scan-difference findings are inferred; they do not prove who acted or when. */
    val classification: EvidenceClassification,
    val explanation: String,
    val comparedAtEpochMillis: Long,
    val supportingEvidenceIds: List<String> = emptyList(),
    /** Null unless a separate trustworthy source actually establishes a change time. */
    val changeAtEpochMillis: Long? = null
) {
    init {
        require(listOf(id, sessionId, baselineScanId, comparisonScanId, explanation).all { it.isNotBlank() })
        require(baselineScanId != comparisonScanId)
        require(comparedAtEpochMillis >= 0)
        require(changeAtEpochMillis == null || changeAtEpochMillis >= 0)
        when (type) {
            FileChangeType.ADDED -> require(baselineItemIds.isEmpty() && comparisonItemIds.isNotEmpty())
            FileChangeType.REMOVED -> require(baselineItemIds.isNotEmpty() && comparisonItemIds.isEmpty())
            FileChangeType.MODIFIED, FileChangeType.LIKELY_MOVED_OR_RENAMED ->
                require(baselineItemIds.isNotEmpty() && comparisonItemIds.isNotEmpty())
            FileChangeType.DUPLICATE -> require(comparisonItemIds.distinct().size >= 2)
            FileChangeType.UNAVAILABLE -> Unit
        }
        if (type == FileChangeType.UNAVAILABLE) {
            require(classification == EvidenceClassification.UNAVAILABLE)
        } else {
            require(classification == EvidenceClassification.INFERRED)
        }
        if (type == FileChangeType.LIKELY_MOVED_OR_RENAMED) {
            require(classification == EvidenceClassification.INFERRED)
        }
    }
}
