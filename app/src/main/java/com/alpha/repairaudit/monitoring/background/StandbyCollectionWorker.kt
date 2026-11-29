package com.alpha.repairaudit.monitoring.background

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

class StandbyCollectionWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        MonitoringServices.get(applicationContext).standbyRunner.runOnce()
        return Result.success()
    }
}
