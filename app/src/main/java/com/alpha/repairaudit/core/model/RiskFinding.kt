package com.alpha.repairaudit.core.model

/** V3 heuristic interpretation. It is never proof of misconduct or attribution of a person. */
data class RiskFinding(
    val id: String,
    val sessionId: String,
    val severity: RiskSeverity,
    val explanation: String,
    val supportingRecords: List<RecordReference>,
    val createdAtEpochMillis: Long,
    val classification: EvidenceClassification = EvidenceClassification.INFERRED
) {
    init {
        require(id.isNotBlank() && sessionId.isNotBlank() && explanation.isNotBlank())
        require(createdAtEpochMillis >= 0)
        require(supportingRecords.isNotEmpty())
        require(classification == EvidenceClassification.INFERRED)
    }
}
