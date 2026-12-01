package com.alpha.repairaudit.core.model

/**
 * Ordinary-APK USB observations only. A connection signal may be produced by a charger.
 * MTP/PTP mode flags are experimental and are not proof that files were transferred.
 */
data class UsbConnectionObservation(
    val id: String,
    val sessionId: String?,
    val operatingMode: OperatingMode,
    val belongsToRepairSession: Boolean,
    val connectionState: UsbConnectionState,
    val usbPowerPresent: Boolean?,
    val configured: Boolean?,
    val mtpEnabled: Boolean?,
    val ptpEnabled: Boolean?,
    val modeSource: UsbModeSource,
    val source: EvidenceSource,
    val eventAtEpochMillis: Long?,
    val collectedAtEpochMillis: Long,
    val connectionCapability: CapabilityStatus,
    val modeCapability: CapabilityStatus,
    val classification: EvidenceClassification,
    val details: String? = null,
    val adbEnabled: Boolean? = null
) {
    init {
        require(id.isNotBlank())
        validateRecordScope(operatingMode, belongsToRepairSession, sessionId)
        require(eventAtEpochMillis == null || eventAtEpochMillis >= 0)
        require(collectedAtEpochMillis >= 0)
        if (configured != null || mtpEnabled != null || ptpEnabled != null || adbEnabled != null) {
            require(modeSource == UsbModeSource.EXPERIMENTAL_AOSP_USB_STATE)
            require(modeCapability in setOf(CapabilityStatus.GRANTED, CapabilityStatus.LIMITED))
        }
        if (connectionState != UsbConnectionState.UNKNOWN || usbPowerPresent != null) {
            require(connectionCapability in setOf(CapabilityStatus.GRANTED, CapabilityStatus.LIMITED))
        }
        val hasObservation = connectionState != UsbConnectionState.UNKNOWN || usbPowerPresent != null ||
            configured != null || mtpEnabled != null || ptpEnabled != null || adbEnabled != null
        require(classification == if (hasObservation) EvidenceClassification.OBSERVED else EvidenceClassification.UNAVAILABLE)
    }
}
