package com.alpha.repairaudit.core.model

/** V3 heuristic grouping. Always inferred; group membership is not proof of actor or intent. */
data class ActivityGroup(
    val id: String,
    val sessionId: String,
    val title: String,
    val startedAtEpochMillis: Long?,
    val endedAtEpochMillis: Long?,
    val supportingRecords: List<RecordReference>,
    val createdAtEpochMillis: Long,
    val classification: EvidenceClassification = EvidenceClassification.INFERRED
) {
    init {
        require(id.isNotBlank() && sessionId.isNotBlank() && title.isNotBlank())
        require(startedAtEpochMillis == null || startedAtEpochMillis >= 0)
        require(endedAtEpochMillis == null || endedAtEpochMillis >= 0)
        require(startedAtEpochMillis == null || endedAtEpochMillis == null || endedAtEpochMillis >= startedAtEpochMillis)
        require(createdAtEpochMillis >= 0)
        require(classification == EvidenceClassification.INFERRED)
    }
}
