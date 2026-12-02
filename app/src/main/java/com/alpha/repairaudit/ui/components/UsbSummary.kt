package com.alpha.repairaudit.ui.components

import com.alpha.repairaudit.core.model.UsbConnectionState

data class UsbMessage(val title: String, val description: String)

/** Presentation only. Unknown mode flags never establish a file transfer. */
fun usbMessage(state: UsbConnectionState, mtp: Boolean?, ptp: Boolean?): UsbMessage = when (state) {
    UsbConnectionState.CONNECTION_SIGNAL -> UsbMessage("Cable connected",
        if (mtp == true || ptp == true)
            "File sharing was available. Files may have been copied, but the app cannot confirm that."
        else "The connection type could not be checked. The app cannot tell whether files were copied.")
    UsbConnectionState.DISCONNECTION_SIGNAL -> UsbMessage("Cable disconnected", "No cable connection was reported when checked. This does not tell us whether files were copied.")
    UsbConnectionState.UNKNOWN -> UsbMessage("Cable status unknown", "The connection type could not be checked. The app cannot tell whether files were copied.")
}
