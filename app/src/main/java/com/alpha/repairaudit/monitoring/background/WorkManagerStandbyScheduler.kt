package com.alpha.repairaudit.monitoring.background

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.alpha.repairaudit.core.model.StandbyDefaults
import com.alpha.repairaudit.monitoring.mode.StandbyScheduler
import java.util.concurrent.TimeUnit

class WorkManagerStandbyScheduler(context: Context) : StandbyScheduler {
    private val appContext = context.applicationContext

    override fun schedule(intervalMinutes: Long) {
        val request = PeriodicWorkRequestBuilder<StandbyCollectionWorker>(
            maxOf(intervalMinutes, StandbyDefaults.MIN_INTERVAL_MINUTES), TimeUnit.MINUTES)
            .addTag("standby")
            .build()
        WorkManager.getInstance(appContext).enqueueUniquePeriodicWork(
            "standby-collection", ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    override fun cancel() {
        WorkManager.getInstance(appContext).cancelUniqueWork("standby-collection")
    }
}
