package com.alpha.repairaudit.monitoring.background

import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.*
import com.alpha.repairaudit.monitoring.usage.UsageCollectionResult
import com.alpha.repairaudit.monitoring.usage.UsageCollector
import kotlinx.coroutines.CancellationException

/**
 * Records one standby attempt. scheduledAt is an approximate expected time: the previous
 * run's start plus the configured interval, rather than WorkManager's actual schedule.
 * CPU and memory are process-wide boundary samples; their maximum is not a true memory peak
 * and the samples are not attributable to the worker alone.
 */
class StandbyCollectionRunner(
    private val modes: OperatingModeRepository,
    private val settings: StandbySettingsRepository,
    private val collector: UsageCollector,
    private val runs: StandbyRunRepository,
    private val evidence: EvidenceRepository,
    private val cleaner: StandbyRetentionCleaner,
    private val resources: RunResourceProbe,
    private val clock: () -> Long,
    private val newId: () -> String,
    private val collectUsb: suspend (RecordScope) -> Unit = { }
) {
    suspend fun runOnce(): StandbyRun {
        val startedAt = clock()
        val cpu0 = resources.cpuTimeMillis()
        val mem0 = resources.memoryBytes()
        val state = modes.getModeState()
        val enabled = modes.isStandbyEnabled()
        if (state.mode != OperatingMode.LIGHTWEIGHT_STANDBY || !enabled) {
            return finishRun(startedAt, cpu0, mem0, null, null, StandbyRunOutcome.SKIPPED,
                null, null, 0, "Standby not active (mode=${state.mode}, enabled=$enabled)")
        }

        val intervalMillis = settings.getIntervalMinutes() * 60_000L
        val newest = runs.getRuns(1).firstOrNull()
        val scheduledAt = newest?.let { it.startedAtEpochMillis + intervalMillis }
        val delay = scheduledAt?.let { maxOf(0L, startedAt - it) }
        if (newest != null && delay != null && delay > intervalMillis && newest.endedAtEpochMillis <= startedAt) {
            evidence.saveMonitoringGap(MonitoringGap(
                newId(), OperatingMode.LIGHTWEIGHT_STANDBY, null, CollectorType.USAGE,
                newest.endedAtEpochMillis, startedAt, startedAt, GapReason.SYSTEM_DELAYED_WORK,
                EvidenceSource.MONITORING_SCHEDULER, GapRecoveryState.RECOVERED, GapIntervalKnowledge.ESTIMATED,
                "Periodic standby work ran later than expected; at least one scheduled collection was missed. " +
                    "Events the system still retained are collected on this run; others are unavailable."))
        }

        var outcome = StandbyRunOutcome.FAILED
        var windowFrom: Long? = null
        var windowTo: Long? = null
        var eventsCollected = 0
        var details: String? = null
        var cleanAfterCollection = false
        try {
            when (val result = collector.collect(RecordScope.Standby)) {
                is UsageCollectionResult.Collected -> {
                    outcome = StandbyRunOutcome.COMPLETED
                    windowFrom = result.windowFromEpochMillis
                    windowTo = result.windowToEpochMillis
                    eventsCollected = result.newEvents
                    cleanAfterCollection = true
                }
                is UsageCollectionResult.NoWindow -> {
                    outcome = StandbyRunOutcome.SKIPPED
                    details = result.reason
                    cleanAfterCollection = true
                }
                UsageCollectionResult.PermissionMissing -> {
                    outcome = StandbyRunOutcome.PERMISSION_MISSING
                    details = "Usage Access is not granted"
                }
                is UsageCollectionResult.SessionNotCollecting -> {
                    outcome = StandbyRunOutcome.FAILED
                    details = "Unexpected session result for standby scope"
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            outcome = StandbyRunOutcome.FAILED
            details = "${failure::class.java.simpleName}: ${failure.message ?: "no message"}"
        }

        if (cleanAfterCollection) {
            try {
                collectUsb(RecordScope.Standby)
                cleaner.clean(clock())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val cleanupFailure = "Cleanup failed: ${failure::class.java.simpleName}: ${failure.message ?: "no message"}"
                details = details?.let { "$it; $cleanupFailure" } ?: cleanupFailure
            }
        }

        return finishRun(startedAt, cpu0, mem0, scheduledAt, delay, outcome,
            windowFrom, windowTo, eventsCollected, details)
    }

    private suspend fun finishRun(
        startedAt: Long,
        cpu0: Long,
        mem0: Long,
        scheduledAt: Long?,
        delay: Long?,
        outcome: StandbyRunOutcome,
        windowFrom: Long?,
        windowTo: Long?,
        eventsCollected: Int,
        details: String?
    ): StandbyRun {
        val cpu1 = resources.cpuTimeMillis()
        val mem1 = resources.memoryBytes()
        val endedAt = maxOf(clock(), startedAt)
        val run = StandbyRun(
            id = newId(), scheduledAtEpochMillis = scheduledAt,
            startedAtEpochMillis = startedAt, endedAtEpochMillis = endedAt, outcome = outcome,
            windowFromEpochMillis = windowFrom, windowToEpochMillis = windowTo,
            eventsCollected = eventsCollected, delayMillis = delay,
            peakMemoryBytes = maxOf(mem0, mem1), cpuTimeMillis = maxOf(0L, cpu1 - cpu0),
            details = details)
        runs.saveRun(run)
        return run
    }
}
