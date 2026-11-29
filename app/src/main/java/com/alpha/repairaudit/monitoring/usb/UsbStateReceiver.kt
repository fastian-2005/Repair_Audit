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
    private val scope: () -> RecordScope,
    private val clock: () -> Long,
    private val newId: () -> String,
    private val onObservation: (UsbConnectionObservation) -> Unit
) : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != UsbStateParser.ACTION) return
        val extras = intent.extras
        fun flag(key: String): Boolean? =
            if (extras != null && extras.containsKey(key)) extras.getBoolean(key) else null
        onObservation(UsbStateParser.parse(
            UsbStateExtras(flag("connected"), flag("configured"), flag("mtp"), flag("ptp")),
            scope(), clock(), isInitialStickyBroadcast, newId()))
    }

    fun register(context: Context) {
        ContextCompat.registerReceiver(context, this, IntentFilter(UsbStateParser.ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    fun unregister(context: Context) {
        context.unregisterReceiver(this)
    }
}
