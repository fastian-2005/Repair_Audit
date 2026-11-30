package com.alpha.repairaudit.monitoring.background

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.alpha.repairaudit.core.model.StandbyDefaults
import com.alpha.repairaudit.monitoring.mode.SessionScheduler
import java.util.concurrent.TimeUnit

class WorkManagerSessionScheduler(context: Context) : SessionScheduler {
    private val appContext = context.applicationContext

    override fun schedule(scanIntervalMinutes: Long?) {
        val collectionRequest = PeriodicWorkRequestBuilder<SessionCollectionWorker>(
            StandbyDefaults.MIN_INTERVAL_MINUTES, TimeUnit.MINUTES
        ).addTag("session").build()
        WorkManager.getInstance(appContext).enqueueUniquePeriodicWork(
            "session-collection", ExistingPeriodicWorkPolicy.UPDATE, collectionRequest)

        if (scanIntervalMinutes == null) {
            WorkManager.getInstance(appContext).cancelUniqueWork("session-periodic-scan")
            return
        }
        val scanRequest = PeriodicWorkRequestBuilder<SessionPeriodicScanWorker>(
            maxOf(scanIntervalMinutes, StandbyDefaults.MIN_INTERVAL_MINUTES), TimeUnit.MINUTES
        ).addTag("session").build()
        WorkManager.getInstance(appContext).enqueueUniquePeriodicWork(
            "session-periodic-scan", ExistingPeriodicWorkPolicy.UPDATE, scanRequest)
    }

    override fun cancel() {
        WorkManager.getInstance(appContext).cancelUniqueWork("session-collection")
        WorkManager.getInstance(appContext).cancelUniqueWork("session-periodic-scan")
    }
}
