package com.alpha.repairaudit.monitoring.packages

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.alpha.repairaudit.RepairAuditApplication
import com.alpha.repairaudit.core.model.SessionStatus
import kotlinx.coroutines.*

class PackageChangeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (PackageChangeEngine.broadcastType(action, intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) == null) return
        val name = intent.data?.takeIf { it.scheme == "package" }?.schemeSpecificPart?.takeIf { it.isNotBlank() } ?: return
        val receivedAt = System.currentTimeMillis()
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val container = (context.applicationContext as RepairAuditApplication).container
                val session = container.productionDataLayer.sessions.getCurrentSession() ?: return@launch
                if (session.status in setOf(SessionStatus.ACTIVE, SessionStatus.INTERRUPTED)) {
                    container.packageMonitor.broadcast(session.id, action, intent.getBooleanExtra(Intent.EXTRA_REPLACING, false), name, receivedAt)
                }
            } finally { pending.finish() }
        }
    }
}
