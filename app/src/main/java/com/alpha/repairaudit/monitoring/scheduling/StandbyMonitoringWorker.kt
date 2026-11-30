package com.alpha.repairaudit.monitoring.scheduling

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.alpha.repairaudit.RepairAuditApplication
import com.alpha.repairaudit.di.AppContainer
import com.alpha.repairaudit.monitoring.background.MonitoringServices

/** Compatibility entry point for an already-enqueued legacy job; uses the shared measured runner. */
class StandbyMonitoringWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = testContainerOverride?.invoke(applicationContext)
            ?: (applicationContext as? RepairAuditApplication)?.container ?: return Result.failure()
        MonitoringServices.get(applicationContext).standbyRunner.runOnce()
        container.monitoringController.syncCurrentSchedules()
        return Result.success()
    }

    companion object {
        @Volatile internal var testContainerOverride: ((Context) -> AppContainer?)? = null
    }
}
