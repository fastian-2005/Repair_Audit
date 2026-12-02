package com.alpha.repairaudit.ui.components

import com.alpha.repairaudit.core.model.UsbConnectionState
import org.junit.Assert.*
import org.junit.Test

class UsbMessageTest {
    @Test fun connectedSharingUsesTheRequiredCautionForEitherMode() {
        for ((mtp, ptp) in listOf(true to false, false to true, true to true)) {
            val message = usbMessage(UsbConnectionState.CONNECTION_SIGNAL, mtp, ptp)
            assertEquals("Cable connected", message.title)
            assertEquals("File sharing was available. Files may have been copied, but the app cannot confirm that.", message.description)
        }
    }
    @Test fun unknownAndFalseFlagsDoNotEstablishACopy() {
        for ((mtp, ptp) in listOf(null to null, false to false, null to false)) {
            assertEquals("The connection type could not be checked. The app cannot tell whether files were copied.",
                usbMessage(UsbConnectionState.CONNECTION_SIGNAL, mtp, ptp).description)
        }
    }
    @Test fun staleSharingFlagsNeverOverrideDisconnectedOrUnknownConnection() {
        assertEquals("Cable disconnected", usbMessage(UsbConnectionState.DISCONNECTION_SIGNAL, true, true).title)
        assertEquals("Cable status unknown", usbMessage(UsbConnectionState.UNKNOWN, true, true).title)
    }
}
