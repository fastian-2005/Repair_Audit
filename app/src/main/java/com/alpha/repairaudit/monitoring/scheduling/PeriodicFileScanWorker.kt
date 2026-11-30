package com.alpha.repairaudit.monitoring.scheduling

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.alpha.repairaudit.RepairAuditApplication
import com.alpha.repairaudit.di.AppContainer
import com.alpha.repairaudit.monitoring.background.MonitoringServices

/** Compatibility entry point for a legacy periodic scan; the shared runner enforces mode and baseline readiness. */
class PeriodicFileScanWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = testContainerOverride?.invoke(applicationContext)
            ?: (applicationContext as? RepairAuditApplication)?.container ?: return Result.failure()
        val expected = inputData.getString(KEY_SESSION_ID)
        if (expected != null && container.productionDataLayer.operatingMode.getModeState().sessionId != expected)
            return Result.success()
        MonitoringServices.get(applicationContext).sessionRunner.periodicScanOnce()
        container.monitoringController.syncCurrentSchedules()
        return Result.success()
    }

    companion object {
        const val KEY_SESSION_ID = "session_id"
        const val KEY_INTERVAL_MINUTES = "interval_minutes"
        @Volatile internal var testContainerOverride: ((Context) -> AppContainer?)? = null
    }
}
