package com.alpha.repairaudit

import android.app.Application
import com.alpha.repairaudit.di.AppContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class RepairAuditApplication : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        val filter = android.content.IntentFilter().apply {
            addAction(android.content.Intent.ACTION_PACKAGE_ADDED)
            addAction(android.content.Intent.ACTION_PACKAGE_REMOVED)
            addAction(android.content.Intent.ACTION_PACKAGE_REPLACED)
            addAction(android.content.Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        androidx.core.content.ContextCompat.registerReceiver(this,
            com.alpha.repairaudit.monitoring.packages.PackageChangeReceiver(), filter,
            androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
        com.alpha.repairaudit.monitoring.background.MonitoringServices.get(this).startUsbMonitoring(appScope)
        appScope.launch {
            runCatching {
                container.appRecoveryManager.onApplicationStarted()
            }
        }
    }
}
