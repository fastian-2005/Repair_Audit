package com.alpha.repairaudit.monitoring.scheduling

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.alpha.repairaudit.RepairAuditApplication
import com.alpha.repairaudit.core.model.CollectorType
import com.alpha.repairaudit.core.model.MonitoringHealth
import com.alpha.repairaudit.core.model.MonitoringStatus
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.di.AppContainer
import com.alpha.repairaudit.monitoring.usage.UsageCollectionOutcome
import kotlinx.coroutines.CancellationException
import java.util.UUID

/**
 * Periodic WorkManager worker performing Lightweight Standby usage/USB collection and 3-day
 * standby retention cleanup. Self-cancels if the app is no longer in `LIGHTWEIGHT_STANDBY`.
 */
class StandbyMonitoringWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val container = resolveContainer(applicationContext) ?: return Result.failure()
        val modes = container.productionDataLayer.operatingMode
        val modeState = modes.getModeState()

        if (modeState.mode != OperatingMode.LIGHTWEIGHT_STANDBY || !modes.isStandbyEnabled()) {
            container.monitoringWorkScheduler.cancelStandby()
            return Result.success()
        }

        return try {
            when (container.usageStatsCollector.collectNow()) {
                is UsageCollectionOutcome.Collected,
                is UsageCollectionOutcome.PermissionDenied -> Result.success()
                is UsageCollectionOutcome.Skipped -> {
                    val refreshed = modes.getModeState()
                    if (refreshed.mode != OperatingMode.LIGHTWEIGHT_STANDBY) {
                        container.monitoringWorkScheduler.cancelStandby()
                    }
                    Result.success()
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            val now = container.clock()
            val refreshed = modes.getModeState()
            if (refreshed.mode == OperatingMode.LIGHTWEIGHT_STANDBY) {
                runCatching {
                    container.productionDataLayer.evidence.saveMonitoringHealth(
                        MonitoringHealth(
                            id = "health-standby-worker-err-$now-${UUID.randomUUID()}",
                            operatingMode = OperatingMode.LIGHTWEIGHT_STANDBY,
                            sessionId = null,
                            collector = CollectorType.USAGE,
                            status = MonitoringStatus.INTERRUPTED,
                            checkedAtEpochMillis = now,
                            lastSuccessfulCollectionAtEpochMillis = null,
                            details = "Standby worker failed: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                        )
                    )
                }
            }
            if (runAttemptCount < MAX_RETRY_ATTEMPTS) Result.retry() else Result.failure()
        }
    }

    private fun resolveContainer(context: Context): AppContainer? {
        testContainerOverride?.invoke(context)?.let { return it }
        return (context.applicationContext as? RepairAuditApplication)?.container
    }

    companion object {
        private const val MAX_RETRY_ATTEMPTS = 3

        @Volatile
        internal var testContainerOverride: ((Context) -> AppContainer?)? = null
    }
}
