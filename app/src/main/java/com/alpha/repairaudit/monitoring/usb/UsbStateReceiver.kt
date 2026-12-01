package com.alpha.repairaudit.monitoring.usb

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import com.alpha.repairaudit.core.model.RecordScope
import com.alpha.repairaudit.core.model.UsbConnectionObservation

/**
 * Observes a hidden/SystemApi action through dynamic registration only, never a manifest receiver.
 * Delivery is not guaranteed on every build.
 */
class UsbStateReceiver(
    private val scope: () -> RecordScope?,
    private val clock: () -> Long,
    private val newId: () -> String,
    private val onObservation: (UsbConnectionObservation) -> Unit
) : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != UsbStateParser.ACTION) return
        val recordScope = scope() ?: return
        val extras = intent.extras
        fun flag(key: String): Boolean? =
            if (extras != null && extras.containsKey(key)) extras.get(key) as? Boolean else null
        onObservation(UsbStateParser.parse(
            UsbStateExtras(flag("connected"), flag("configured"), flag("mtp"), flag("ptp"), flag("adb")),
            recordScope, clock(), isInitialStickyBroadcast, newId()))
    }

    fun register(context: Context) {
        try {
            val sticky = ContextCompat.registerReceiver(context, this, IntentFilter(UsbStateParser.ACTION),
                ContextCompat.RECEIVER_NOT_EXPORTED)
            registered = true
            if (sticky == null) unavailable("No sticky USB_STATE returned; experimental delivery is unverified.")
        } catch (_: SecurityException) {
            unavailable("USB_STATE registration denied on this build; experimental mode state unavailable.")
        }
    }

    private var registered = false
    private fun unavailable(message: String) {
        val recordScope = scope() ?: return
        onObservation(UsbStateParser.parse(UsbStateExtras(null, null, null, null),
            recordScope, clock(), true, newId()).copy(details = message))
    }

    fun unregister(context: Context) {
        if (registered) {
            context.unregisterReceiver(this)
            registered = false
        }
    }
}
