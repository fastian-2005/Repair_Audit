package com.alpha.repairaudit.core.model

/** V3-only privileged phone-side record. It never proves that a host saved the transferred file. */
data class MtpTransferObservation(
    val id: String,
    val sessionId: String,
    val source: PrivilegedMtpSource,
    val operation: MtpOperation,
    val result: MtpTransferResult,
    val objectReference: String?,
    val bytesSent: Long?,
    val eventAtEpochMillis: Long?,
    val collectedAtEpochMillis: Long,
    val classification: EvidenceClassification,
    val details: String? = null
) {
    init {
        require(id.isNotBlank() && sessionId.isNotBlank())
        require(bytesSent == null || bytesSent >= 0)
        require(eventAtEpochMillis == null || eventAtEpochMillis >= 0)
        require(collectedAtEpochMillis >= 0)
        require(classification != EvidenceClassification.INFERRED)
        if (result != MtpTransferResult.UNKNOWN) require(classification == EvidenceClassification.OBSERVED)
    }
}
