package com.alpha.repairaudit.monitoring.usb

import com.alpha.repairaudit.core.model.*

data class UsbStateExtras(
    val connected: Boolean?,
    val configured: Boolean?,
    val mtp: Boolean?,
    val ptp: Boolean?,
    val adb: Boolean? = null
)

object UsbStateParser {
    const val ACTION = "android.hardware.usb.action.USB_STATE"

    fun parse(
        extras: UsbStateExtras,
        scope: RecordScope,
        receivedAtEpochMillis: Long,
        isInitialSticky: Boolean,
        id: String
    ): UsbConnectionObservation {
        val sessionId = (scope as? RecordScope.Session)?.sessionId
        val unavailable = extras.connected == null && extras.configured == null &&
            extras.mtp == null && extras.ptp == null && extras.adb == null
        val modeAvailable = extras.configured != null || extras.mtp != null || extras.ptp != null || extras.adb != null
        val details = if (unavailable) "USB_STATE carried none of the expected extras"
        else "Experimental hidden USB_STATE broadcast; mode flags only, not evidence of a file transfer." +
            if (isInitialSticky)
                " Initial sticky value read at registration; the time of the actual change is unknown."
            else ""
        return UsbConnectionObservation(
            id = id, sessionId = sessionId,
            operatingMode = if (scope == RecordScope.Standby) OperatingMode.LIGHTWEIGHT_STANDBY
                else OperatingMode.FULL_REPAIR_SESSION,
            belongsToRepairSession = sessionId != null,
            connectionState = when (extras.connected) {
                true -> UsbConnectionState.CONNECTION_SIGNAL
                false -> UsbConnectionState.DISCONNECTION_SIGNAL
                null -> UsbConnectionState.UNKNOWN
            },
            usbPowerPresent = extras.connected, configured = extras.configured,
            mtpEnabled = extras.mtp, ptpEnabled = extras.ptp,
            modeSource = if (unavailable) UsbModeSource.UNAVAILABLE else UsbModeSource.EXPERIMENTAL_AOSP_USB_STATE,
            source = EvidenceSource.USB_STATE_BROADCAST,
            eventAtEpochMillis = null, collectedAtEpochMillis = receivedAtEpochMillis,
            connectionCapability = if (unavailable) CapabilityStatus.UNAVAILABLE else CapabilityStatus.LIMITED,
            modeCapability = if (modeAvailable) CapabilityStatus.LIMITED else CapabilityStatus.UNAVAILABLE,
            classification = if (unavailable) EvidenceClassification.UNAVAILABLE else EvidenceClassification.OBSERVED,
            details = details, adbEnabled = extras.adb)
    }
}
