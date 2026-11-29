package com.alpha.repairaudit.monitoring.background

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.alpha.repairaudit.core.model.RecoveryTrigger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            try {
                MonitoringServices.get(context).controller.recover(RecoveryTrigger.BOOT)
            } finally {
                pending.finish()
            }
        }
    }
}
