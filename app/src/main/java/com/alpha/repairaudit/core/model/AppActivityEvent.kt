package com.alpha.repairaudit.core.model

data class AppActivityEvent(
    val id: String,
    val packageName: String,
    val appLabelSnapshot: String?,
    val eventType: AppActivityType,
    /** Original UsageEvents.Event type constant when Android exposes it. */
    val platformEventType: Int?,
    val eventAtEpochMillis: Long,
    val collectedAtEpochMillis: Long,
    val source: EvidenceSource = EvidenceSource.USAGE_STATS_EVENTS,
    val operatingMode: OperatingMode,
    val sessionId: String?,
    val belongsToRepairSession: Boolean,
    val classification: EvidenceClassification = EvidenceClassification.OBSERVED,
    /** Snapshot of watchlist membership at the event time, when that can be established. */
    val wasWatched: Boolean = true
) {
    init {
        require(id.isNotBlank() && packageName.isNotBlank())
        require(eventAtEpochMillis >= 0 && collectedAtEpochMillis >= 0)
        validateRecordScope(operatingMode, belongsToRepairSession, sessionId)
        require(classification == EvidenceClassification.OBSERVED)
    }
}
