package com.alpha.repairaudit.monitoring.scheduling

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.alpha.repairaudit.RepairAuditApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Receives `ACTION_BOOT_COMPLETED` and `ACTION_MY_PACKAGE_REPLACED` to reconcile persisted
 * repair-session / standby state and re-register WorkManager periodic jobs automatically.
 */
class BootCompletedReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        val appContext = context?.applicationContext ?: return
        val action = intent?.action ?: return
        if (action !in SUPPORTED_ACTIONS) return

        val app = appContext as? RepairAuditApplication ?: return
        val pendingResult = goAsync()
        receiverScope.launch {
            try {
                if (action == Intent.ACTION_BOOT_COMPLETED) {
                    app.container.appRecoveryManager.onBootCompleted()
                } else {
                    app.container.appRecoveryManager.onApplicationStarted()
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private companion object {
        val SUPPORTED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED
        )
        val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
