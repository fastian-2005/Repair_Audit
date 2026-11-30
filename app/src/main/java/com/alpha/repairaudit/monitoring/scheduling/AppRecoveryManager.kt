package com.alpha.repairaudit.monitoring.scheduling

import com.alpha.repairaudit.core.model.RecoveryOutcome
import com.alpha.repairaudit.core.model.RecoveryTrigger
import com.alpha.repairaudit.security.pin.PinRetryState
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Coordinates automatic recovery across application startup ([onApplicationStarted]) and
 * device boot / package update broadcasts ([onBootCompleted]).
 *
 * Uses [RecoveryCheckpointStore] + system `BOOT_COUNT` to accurately distinguish `BOOT` from
 * `PROCESS_RESTART` and guarantees idempotency so `Application.onCreate` + `BootCompletedReceiver`
 * never produce duplicate gaps.
 */
class AppRecoveryManager(
    private val monitoringController: WorkScheduledMonitoringController,
    private val checkpointStore: RecoveryCheckpointStore,
    private val bootCountProvider: () -> Int = { PinRetryState.NO_BOOT_COUNT }
) {
    private val mutex = Mutex()

    @Volatile
    private var startupRecoveredInProcess = false

    @Volatile
    private var lastStartupOutcome: RecoveryOutcome? = null

    suspend fun onApplicationStarted(): RecoveryOutcome = mutex.withLock {
        if (startupRecoveredInProcess) {
            lastStartupOutcome?.let { return@withLock it }
        }
        val currentBootCount = bootCountProvider()
        val checkpoint = checkpointStore.getCheckpoint()

        val trigger = if (
            currentBootCount >= 0 &&
            checkpoint.lastObservedBootCount >= 0 &&
            currentBootCount != checkpoint.lastObservedBootCount
        ) {
            RecoveryTrigger.BOOT
        } else {
            RecoveryTrigger.PROCESS_RESTART
        }

        val outcome = monitoringController.recover(trigger)
        if (currentBootCount >= 0) {
            checkpointStore.recordObservedBootCount(currentBootCount)
        }
        startupRecoveredInProcess = true
        lastStartupOutcome = outcome
        outcome
    }

    suspend fun onBootCompleted(): RecoveryOutcome = mutex.withLock {
        val currentBootCount = bootCountProvider()
        val outcome = monitoringController.recover(RecoveryTrigger.BOOT)
        if (currentBootCount >= 0) {
            checkpointStore.recordObservedBootCount(currentBootCount)
        }
        monitoringController.syncCurrentSchedules()
        outcome
    }
}
