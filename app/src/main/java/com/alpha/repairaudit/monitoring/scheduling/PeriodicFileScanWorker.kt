package com.alpha.repairaudit.monitoring.scheduling

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.alpha.repairaudit.RepairAuditApplication
import com.alpha.repairaudit.core.model.CollectorType
import com.alpha.repairaudit.core.model.MonitoringHealth
import com.alpha.repairaudit.core.model.MonitoringStatus
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.di.AppContainer
import com.alpha.repairaudit.monitoring.files.PeriodicScanOutcome
import kotlinx.coroutines.CancellationException
import java.util.UUID

/**
 * Periodic WorkManager worker executing scheduled file scans ([PeriodicScanCoordinator]) and
 * usage/USB polling during an eligible `FULL_REPAIR_SESSION` (`ACTIVE` or `INTERRUPTED`).
 * Immediately self-cancels whenever the session ends, completes, or disables periodic scanning.
 */
class PeriodicFileScanWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val container = resolveContainer(applicationContext) ?: return Result.failure()
        val layer = container.productionDataLayer
        val scheduler = container.monitoringWorkScheduler

        val modeState = layer.operatingMode.getModeState()
        val sessionId = inputData.getString(KEY_SESSION_ID)?.takeIf { it.isNotBlank() }
            ?: modeState.sessionId

        if (modeState.mode != OperatingMode.FULL_REPAIR_SESSION ||
            sessionId.isNullOrBlank() ||
            modeState.sessionId != sessionId
        ) {
            scheduler.cancelPeriodicFileScan()
            return Result.success()
        }

        val session = layer.sessions.getSession(sessionId)
        if (session == null ||
            session.status !in setOf(SessionStatus.ACTIVE, SessionStatus.INTERRUPTED) ||
            session.configuration.periodicScanIntervalMinutes == null
        ) {
            scheduler.cancelPeriodicFileScan()
            return Result.success()
        }

        return try {
            val now = container.clock()
            val scanOutcome = container.periodicScanCoordinator.runPeriodicScan(sessionId)

            // Also collect fresh usage/USB events while the session runs
            runCatching { container.usageStatsCollector.collectNow() }
                .onFailure { if (it is CancellationException) throw it }

            when (scanOutcome) {
                is PeriodicScanOutcome.Executed -> {
                    val run = scanOutcome.scanResult.run
                    val healthStatus = when (run.status) {
                        ScanStatus.COMPLETED -> MonitoringStatus.RUNNING
                        ScanStatus.PARTIAL -> MonitoringStatus.PAUSED_BY_SYSTEM
                        ScanStatus.CANCELLED -> {
                            throw CancellationException("Periodic scan was cancelled.")
                        }
                        else -> MonitoringStatus.INTERRUPTED
                    }
                    layer.evidence.saveMonitoringHealth(
                        MonitoringHealth(
                            id = "health-filescan-$sessionId-$now-${UUID.randomUUID()}",
                            operatingMode = OperatingMode.FULL_REPAIR_SESSION,
                            sessionId = sessionId,
                            collector = CollectorType.FILE_SCAN,
                            status = healthStatus,
                            checkedAtEpochMillis = now,
                            lastSuccessfulCollectionAtEpochMillis = if (
                                run.status == ScanStatus.COMPLETED ||
                                (run.status == ScanStatus.PARTIAL && run.itemCount > 0)
                            ) {
                                run.endedAtEpochMillis ?: now
                            } else {
                                null
                            },
                            details = run.details ?: "Periodic scan ${run.status.name} (${run.itemCount} items)."
                        )
                    )
                    Result.success()
                }
                is PeriodicScanOutcome.Skipped -> {
                    val refreshed = layer.sessions.getSession(sessionId)
                    if (refreshed == null ||
                        refreshed.status !in setOf(SessionStatus.ACTIVE, SessionStatus.INTERRUPTED) ||
                        refreshed.configuration.periodicScanIntervalMinutes == null
                    ) {
                        scheduler.cancelPeriodicFileScan()
                    }
                    Result.success()
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            val now = container.clock()
            val refreshed = layer.sessions.getSession(sessionId)
            if (refreshed != null && refreshed.status in setOf(SessionStatus.ACTIVE, SessionStatus.INTERRUPTED)) {
                runCatching {
                    layer.evidence.saveMonitoringHealth(
                        MonitoringHealth(
                            id = "health-filescan-err-$sessionId-$now-${UUID.randomUUID()}",
                            operatingMode = OperatingMode.FULL_REPAIR_SESSION,
                            sessionId = sessionId,
                            collector = CollectorType.FILE_SCAN,
                            status = MonitoringStatus.INTERRUPTED,
                            checkedAtEpochMillis = now,
                            lastSuccessfulCollectionAtEpochMillis = null,
                            details = "Periodic file scan failed: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                        )
                    )
                }
            } else {
                scheduler.cancelPeriodicFileScan()
                return Result.success()
            }
            if (runAttemptCount < MAX_RETRY_ATTEMPTS) Result.retry() else Result.failure()
        }
    }

    private fun resolveContainer(context: Context): AppContainer? {
        testContainerOverride?.invoke(context)?.let { return it }
        return (context.applicationContext as? RepairAuditApplication)?.container
    }

    companion object {
        const val KEY_SESSION_ID = "session_id"
        const val KEY_INTERVAL_MINUTES = "interval_minutes"
        private const val MAX_RETRY_ATTEMPTS = 3

        @Volatile
        internal var testContainerOverride: ((Context) -> AppContainer?)? = null
    }
}
