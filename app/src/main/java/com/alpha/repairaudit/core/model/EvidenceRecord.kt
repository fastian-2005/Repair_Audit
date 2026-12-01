package com.alpha.repairaudit.core.model

data class RecordReference(val type: SourceRecordType, val id: String) {
    init { require(id.isNotBlank()) }
}

data class EvidenceRecord(
    val id: String,
    val sessionId: String?,
    val eventAtEpochMillis: Long?,
    val collectedAtEpochMillis: Long,
    val source: EvidenceSource,
    val type: EvidenceType,
    val operatingMode: OperatingMode,
    val belongsToRepairSession: Boolean,
    val classification: EvidenceClassification,
    val sourceReference: RecordReference,
    val supportingReferences: List<RecordReference> = emptyList(),
    /** Small structured metadata only. Never store raw file contents here. */
    val details: Map<String, String> = emptyMap()
) {
    init {
        require(id.isNotBlank())
        require(eventAtEpochMillis == null || eventAtEpochMillis >= 0)
        require(collectedAtEpochMillis >= 0)
        validateRecordScope(operatingMode, belongsToRepairSession, sessionId)
        val expectedSourceType = when (type) {
            EvidenceType.PACKAGE_CHANGE -> SourceRecordType.PACKAGE_CHANGE
            EvidenceType.APP_ACTIVITY -> SourceRecordType.APP_ACTIVITY
            EvidenceType.FILE_SCAN -> sourceReference.type.takeIf {
                it == SourceRecordType.FILE_ITEM || it == SourceRecordType.SCAN_RUN
            } ?: throw IllegalArgumentException("FILE_SCAN must reference a file item or scan run")
            EvidenceType.FILE_CHANGE -> SourceRecordType.FILE_CHANGE
            EvidenceType.USB_CONNECTION -> SourceRecordType.USB_OBSERVATION
            EvidenceType.MONITORING_GAP -> SourceRecordType.MONITORING_GAP
            EvidenceType.MONITORING_HEALTH -> SourceRecordType.MONITORING_HEALTH
            EvidenceType.CAPABILITY -> SourceRecordType.PERMISSION_SNAPSHOT
            EvidenceType.DEVICE_OBSERVATION -> SourceRecordType.DEVICE_OBSERVATION
            EvidenceType.SESSION_EVENT -> SourceRecordType.SESSION
            EvidenceType.PRIVILEGED_MTP_TRANSFER -> SourceRecordType.PRIVILEGED_MTP_TRANSFER
        }
        require(sourceReference.type == expectedSourceType)
        if (type in setOf(EvidenceType.FILE_SCAN, EvidenceType.FILE_CHANGE,
                EvidenceType.DEVICE_OBSERVATION, EvidenceType.SESSION_EVENT,
                EvidenceType.PRIVILEGED_MTP_TRANSFER)) {
            require(operatingMode == OperatingMode.FULL_REPAIR_SESSION)
        }
    }
}
