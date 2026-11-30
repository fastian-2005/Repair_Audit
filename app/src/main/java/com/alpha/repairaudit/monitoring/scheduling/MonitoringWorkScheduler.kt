package com.alpha.repairaudit.monitoring.scheduling

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.alpha.repairaudit.monitoring.background.StandbyCollectionWorker
import com.alpha.repairaudit.monitoring.background.SessionCollectionWorker
import com.alpha.repairaudit.monitoring.background.SessionPeriodicScanWorker
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.OperatingModeState
import com.alpha.repairaudit.core.model.RepairSession
import com.alpha.repairaudit.core.model.SessionStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Snapshot of an actual WorkManager unique periodic work schedule.
 */
data class WorkScheduleSummary(
    val isScheduled: Boolean = false,
    val isRunningNow: Boolean = false,
    val state: WorkInfo.State? = null,
    val stateLabel: String = "Not scheduled",
    val intervalMinutes: Long? = null,
    val scheduledSessionId: String? = null
)

/**
 * Live schedule status observed from WorkManager for both standby and periodic file scans.
 */
data class MonitoringScheduleStatus(
    val standbyWork: WorkScheduleSummary = WorkScheduleSummary(),
    val periodicFileScanWork: WorkScheduleSummary = WorkScheduleSummary()
)

/**
 * Exposes actual WorkManager schedule status to UI ViewModels so monitoring is never displayed
 * as active/scheduled unless WorkManager genuinely has active work enqueued.
 */
interface MonitoringScheduleStatusProvider {
    fun observeScheduleStatus(): Flow<MonitoringScheduleStatus>
    suspend fun getScheduleStatus(): MonitoringScheduleStatus
}

/**
 * Schedules and cancels background WorkManager work for Lightweight Standby and periodic
 * Full Repair Session file scans, and keeps WorkManager synchronized with persisted state.
 */
interface MonitoringWorkScheduler : MonitoringScheduleStatusProvider {
    suspend fun scheduleStandby()
    suspend fun cancelStandby()
    suspend fun schedulePeriodicFileScan(sessionId: String, intervalMinutes: Long)
    suspend fun cancelPeriodicFileScan()
    suspend fun syncWithState(modeState: OperatingModeState, currentSession: RepairSession?)
}

class WorkManagerMonitoringScheduler(
    private val workManager: WorkManager,
    private val metadataStore: RecoveryCheckpointStore? = null,
    private val standbyInterval: suspend () -> Long = { STANDBY_INTERVAL_MINUTES },
    private val hasCompleteBaseline: suspend (RepairSession) -> Boolean = { false }
) : MonitoringWorkScheduler {

    constructor(
        context: Context,
        metadataStore: RecoveryCheckpointStore? = null,
        standbyInterval: suspend () -> Long = { STANDBY_INTERVAL_MINUTES },
        hasCompleteBaseline: suspend (RepairSession) -> Boolean = { false }
    ) : this(
        workManager = WorkManager.getInstance(context.applicationContext),
        metadataStore = metadataStore,
        standbyInterval = standbyInterval,
        hasCompleteBaseline = hasCompleteBaseline
    )

    override suspend fun scheduleStandby() {
        val request = PeriodicWorkRequestBuilder<StandbyCollectionWorker>(
            standbyInterval().coerceAtLeast(MIN_PERIODIC_INTERVAL_MINUTES),
            TimeUnit.MINUTES
        )
            .addTag(TAG_STANDBY)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1L, TimeUnit.MINUTES)
            .build()

        workManager.enqueueUniquePeriodicWork(
            STANDBY_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }

    override suspend fun cancelStandby() {
        workManager.cancelUniqueWork(STANDBY_WORK_NAME)
    }

    override suspend fun schedulePeriodicFileScan(sessionId: String, intervalMinutes: Long) {
        val safeInterval = intervalMinutes.coerceAtLeast(MIN_PERIODIC_INTERVAL_MINUTES)
        val inputData = Data.Builder()
            .putString(PeriodicFileScanWorker.KEY_SESSION_ID, sessionId)
            .putLong(PeriodicFileScanWorker.KEY_INTERVAL_MINUTES, safeInterval)
            .build()

        val request = PeriodicWorkRequestBuilder<SessionPeriodicScanWorker>(
            safeInterval,
            TimeUnit.MINUTES
        )
            .setInputData(inputData)
            .addTag(TAG_PERIODIC_SCAN)
            .addTag("$TAG_SESSION_PREFIX$sessionId")
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1L, TimeUnit.MINUTES)
            .build()

        workManager.enqueueUniquePeriodicWork(
            PERIODIC_SCAN_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
        metadataStore?.setScheduledPeriodicScanMetadata(sessionId, safeInterval)
    }

    override suspend fun cancelPeriodicFileScan() {
        workManager.cancelUniqueWork(PERIODIC_SCAN_WORK_NAME)
        metadataStore?.clearScheduledPeriodicScanMetadata()
    }

    override suspend fun syncWithState(
        modeState: OperatingModeState,
        currentSession: RepairSession?
    ) {
        // Cancel jobs enqueued by the previous branch before reconciling the canonical jobs.
        workManager.cancelUniqueWork("repair_audit_standby_monitoring")
        workManager.cancelUniqueWork("repair_audit_periodic_file_scan")
        val collects = modeState.mode == OperatingMode.FULL_REPAIR_SESSION &&
            currentSession?.id == modeState.sessionId && currentSession?.status == SessionStatus.ACTIVE &&
            !currentSession.baselineScanId.isNullOrBlank() && hasCompleteBaseline(currentSession)
        if (collects) {
            val request = PeriodicWorkRequestBuilder<SessionCollectionWorker>(
                MIN_PERIODIC_INTERVAL_MINUTES, TimeUnit.MINUTES).addTag("session").build()
            workManager.enqueueUniquePeriodicWork("session-collection", ExistingPeriodicWorkPolicy.UPDATE, request)
        } else {
            workManager.cancelUniqueWork("session-collection")
        }
        when (modeState.mode) {
            OperatingMode.INACTIVE -> {
                cancelStandby()
                cancelPeriodicFileScan()
            }
            OperatingMode.LIGHTWEIGHT_STANDBY -> {
                cancelPeriodicFileScan()
                scheduleStandby()
            }
            OperatingMode.FULL_REPAIR_SESSION -> {
                cancelStandby()
                val sessionId = modeState.sessionId
                val interval = currentSession?.configuration?.periodicScanIntervalMinutes
                val isEligible = currentSession != null &&
                    currentSession.id == sessionId &&
                    currentSession.status == SessionStatus.ACTIVE && hasCompleteBaseline(currentSession) &&
                    interval != null &&
                    interval > 0L

                if (isEligible) {
                    schedulePeriodicFileScan(currentSession.id, interval)
                } else {
                    cancelPeriodicFileScan()
                }
            }
        }
    }

    override fun observeScheduleStatus(): Flow<MonitoringScheduleStatus> {
        val standbyFlow = workManager.getWorkInfosForUniqueWorkFlow(STANDBY_WORK_NAME)
        val scanFlow = workManager.getWorkInfosForUniqueWorkFlow(PERIODIC_SCAN_WORK_NAME)
        val metaFlow = metadataStore?.observeCheckpoint()

        return if (metaFlow != null) {
            combine(standbyFlow, scanFlow, metaFlow) { standbyInfos, scanInfos, checkpoint ->
                MonitoringScheduleStatus(
                    standbyWork = summarize(standbyInfos, standbyInterval(), null),
                    periodicFileScanWork = summarize(
                        infos = scanInfos,
                        defaultInterval = checkpoint.scheduledPeriodicIntervalMinutes,
                        sessionId = checkpoint.scheduledPeriodicSessionId
                    )
                )
            }
        } else {
            combine(standbyFlow, scanFlow) { standbyInfos, scanInfos ->
                MonitoringScheduleStatus(
                    standbyWork = summarize(standbyInfos, STANDBY_INTERVAL_MINUTES, null),
                    periodicFileScanWork = summarize(scanInfos, null, null)
                )
            }
        }
    }

    override suspend fun getScheduleStatus(): MonitoringScheduleStatus = withContext(Dispatchers.IO) {
        val standbyInfos = runCatching {
            workManager.getWorkInfosForUniqueWork(STANDBY_WORK_NAME).get()
        }.getOrDefault(emptyList())
        val scanInfos = runCatching {
            workManager.getWorkInfosForUniqueWork(PERIODIC_SCAN_WORK_NAME).get()
        }.getOrDefault(emptyList())
        val checkpoint = metadataStore?.getCheckpoint()
        MonitoringScheduleStatus(
            standbyWork = summarize(standbyInfos, STANDBY_INTERVAL_MINUTES, null),
            periodicFileScanWork = summarize(
                infos = scanInfos,
                defaultInterval = checkpoint?.scheduledPeriodicIntervalMinutes,
                sessionId = checkpoint?.scheduledPeriodicSessionId
            )
        )
    }

    private fun summarize(
        infos: List<WorkInfo>,
        defaultInterval: Long?,
        sessionId: String?
    ): WorkScheduleSummary {
        val activeInfo = infos.firstOrNull {
            it.state == WorkInfo.State.RUNNING ||
                it.state == WorkInfo.State.ENQUEUED ||
                it.state == WorkInfo.State.BLOCKED
        } ?: infos.firstOrNull()

        if (activeInfo == null) {
            return WorkScheduleSummary(
                isScheduled = false,
                isRunningNow = false,
                state = null,
                stateLabel = "Not scheduled"
            )
        }

        val scheduled = activeInfo.state in setOf(
            WorkInfo.State.ENQUEUED,
            WorkInfo.State.RUNNING,
            WorkInfo.State.BLOCKED
        )
        val running = activeInfo.state == WorkInfo.State.RUNNING
        val label = when (activeInfo.state) {
            WorkInfo.State.RUNNING -> "Running"
            WorkInfo.State.ENQUEUED -> "Scheduled (Enqueued)"
            WorkInfo.State.BLOCKED -> "Scheduled (Blocked on constraints)"
            WorkInfo.State.CANCELLED -> "Cancelled"
            WorkInfo.State.SUCCEEDED -> "Finished"
            WorkInfo.State.FAILED -> "Failed"
        }
        val tagSessionId = activeInfo.tags
            .firstOrNull { it.startsWith(TAG_SESSION_PREFIX) }
            ?.removePrefix(TAG_SESSION_PREFIX)
            ?: sessionId

        return WorkScheduleSummary(
            isScheduled = scheduled,
            isRunningNow = running,
            state = activeInfo.state,
            stateLabel = label,
            intervalMinutes = if (scheduled) defaultInterval else null,
            scheduledSessionId = if (scheduled) tagSessionId else null
        )
    }

    companion object {
        const val STANDBY_WORK_NAME = "standby-collection"
        const val PERIODIC_SCAN_WORK_NAME = "session-periodic-scan"
        const val MIN_PERIODIC_INTERVAL_MINUTES = 15L
        const val STANDBY_INTERVAL_MINUTES = 30L
        private const val TAG_STANDBY = "standby_monitoring"
        private const val TAG_PERIODIC_SCAN = "periodic_file_scan"
        private const val TAG_SESSION_PREFIX = "session:"
    }
}
