package com.alpha.repairaudit.monitoring.usb

import com.alpha.repairaudit.core.model.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class UsbStateParserTest {
    @Test fun connectedTrueAndFalseProduceConnectionAndDisconnectionSignals() = runBlocking<Unit> {
        val connected = parse(UsbStateExtras(true, null, null, null))
        assertEquals(UsbConnectionState.CONNECTION_SIGNAL, connected.connectionState)
        assertEquals(true, connected.usbPowerPresent)
        val disconnected = parse(UsbStateExtras(false, null, null, null))
        assertEquals(UsbConnectionState.DISCONNECTION_SIGNAL, disconnected.connectionState)
        assertEquals(false, disconnected.usbPowerPresent)
        assertEquals(EvidenceClassification.OBSERVED, disconnected.classification)
    }

    @Test fun absentConnectionWithModeFlagsRemainsUnknownAndPreservesMtpAndPtp() = runBlocking<Unit> {
        val observation = parse(UsbStateExtras(null, null, true, false))
        assertEquals(UsbConnectionState.UNKNOWN, observation.connectionState)
        assertNull(observation.usbPowerPresent)
        assertNull(observation.configured)
        assertEquals(true, observation.mtpEnabled)
        assertEquals(false, observation.ptpEnabled)
        assertEquals(CapabilityStatus.LIMITED, observation.modeCapability)
        assertEquals(UsbModeSource.EXPERIMENTAL_AOSP_USB_STATE, observation.modeSource)
    }

    @Test fun allAbsentExtrasProduceAnUnavailableRecordWithNullFlags() = runBlocking<Unit> {
        val observation = parse(UsbStateExtras(null, null, null, null))
        assertEquals(EvidenceClassification.UNAVAILABLE, observation.classification)
        assertEquals(UsbConnectionState.UNKNOWN, observation.connectionState)
        assertEquals(UsbModeSource.UNAVAILABLE, observation.modeSource)
        assertEquals(CapabilityStatus.UNAVAILABLE, observation.connectionCapability)
        assertEquals(CapabilityStatus.UNAVAILABLE, observation.modeCapability)
        assertNull(observation.usbPowerPresent)
        assertNull(observation.configured)
        assertNull(observation.mtpEnabled)
        assertNull(observation.ptpEnabled)
        assertEquals("USB_STATE carried none of the expected extras", observation.details)
    }

    @Test fun stickySuffixIsAppendedOnlyToTheInitialValue() = runBlocking<Unit> {
        val extras = UsbStateExtras(true, true, true, false)
        val regular = parse(extras)
        val sticky = UsbStateParser.parse(extras, RecordScope.Standby, NOW, true, "sticky")
        assertEquals(DETAILS, regular.details)
        assertEquals(DETAILS + " Initial sticky value read at registration; the time of the actual change is unknown.",
            sticky.details)
    }

    @Test fun standbyAndSessionScopesUseTheirExistingModelFields() = runBlocking<Unit> {
        val extras = UsbStateExtras(true, null, null, null)
        val standby = parse(extras)
        assertEquals(OperatingMode.LIGHTWEIGHT_STANDBY, standby.operatingMode)
        assertNull(standby.sessionId)
        assertFalse(standby.belongsToRepairSession)
        val session = UsbStateParser.parse(extras, RecordScope.Session("session-1"), NOW, false, "session-usb")
        assertEquals(OperatingMode.FULL_REPAIR_SESSION, session.operatingMode)
        assertEquals("session-1", session.sessionId)
        assertTrue(session.belongsToRepairSession)
    }

    @Test fun eventTimeIsUnknownAndIdAndReceiptTimeArePreserved() = runBlocking<Unit> {
        val observation = UsbStateParser.parse(
            UsbStateExtras(true, false, false, true), RecordScope.Standby, 12_345L, false, "given-id")
        assertEquals("given-id", observation.id)
        assertEquals(12_345L, observation.collectedAtEpochMillis)
        assertNull(observation.eventAtEpochMillis)
        assertEquals(EvidenceSource.USB_STATE_BROADCAST, observation.source)
    }

    @Test fun configuredTrueWithoutMtpOrPtpConstructsWithLimitedModeCapability() = runBlocking<Unit> {
        val observation = parse(UsbStateExtras(true, true, null, null))
        assertEquals(CapabilityStatus.LIMITED, observation.modeCapability)
        assertEquals(UsbModeSource.EXPERIMENTAL_AOSP_USB_STATE, observation.modeSource)
        assertEquals(true, observation.configured)
    }

    @Test fun connectionOnlyConstructsWithUnavailableModeAndLimitedConnectionCapability() = runBlocking<Unit> {
        val observation = parse(UsbStateExtras(true, null, null, null))
        assertEquals(CapabilityStatus.UNAVAILABLE, observation.modeCapability)
        assertEquals(CapabilityStatus.LIMITED, observation.connectionCapability)
    }

    @Test fun configuredFalseWithoutConnectionOrModeFlagsConstructsAsObservedUnknownConnection() = runBlocking<Unit> {
        val observation = parse(UsbStateExtras(null, false, null, null))
        assertEquals(UsbConnectionState.UNKNOWN, observation.connectionState)
        assertEquals(EvidenceClassification.OBSERVED, observation.classification)
        assertEquals(CapabilityStatus.LIMITED, observation.modeCapability)
        assertEquals(false, observation.configured)
    }

    @Test fun allFlagCombinationsConstructAndContainOnlyTheFixedCaution() = runBlocking<Unit> {
        val values = listOf<Boolean?>(null, false, true)
        var index = 0
        for (connected in values) for (configured in values) for (mtp in values) for (ptp in values) {
            val extras = UsbStateExtras(connected, configured, mtp, ptp)
            for (scope in listOf(RecordScope.Standby, RecordScope.Session("session-1"))) {
                for (sticky in listOf(false, true)) {
                    val observation = UsbStateParser.parse(extras, scope, NOW, sticky, "usb-${index++}")
                    assertEquals(connected, observation.usbPowerPresent)
                    assertEquals(configured, observation.configured)
                    assertEquals(mtp, observation.mtpEnabled)
                    assertEquals(ptp, observation.ptpEnabled)
                    assertNull(observation.eventAtEpochMillis)
                    val text = observation.toString().replace("not evidence of a file transfer", "")
                    assertFalse(text.contains("transfer", ignoreCase = true))
                    assertFalse(text.contains("copied", ignoreCase = true))
                    assertFalse(text.contains("host", ignoreCase = true))
                }
            }
        }
        assertEquals(324, index)
    }

    private fun parse(extras: UsbStateExtras): UsbConnectionObservation =
        UsbStateParser.parse(extras, RecordScope.Standby, NOW, false, "usb-1")

    companion object {
        private const val NOW = 1_000L
        private const val DETAILS =
            "Experimental hidden USB_STATE broadcast; mode flags only, not evidence of a file transfer."
    }
}
