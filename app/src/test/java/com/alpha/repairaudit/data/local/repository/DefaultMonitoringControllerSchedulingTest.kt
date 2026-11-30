package com.alpha.repairaudit.data.local.repository

import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.FileScanExecutor
import com.alpha.repairaudit.core.analysis.FileComparisonEngine
import com.alpha.repairaudit.fake.*
import com.alpha.repairaudit.fixtures.RepairAuditFixtures
import com.alpha.repairaudit.monitoring.background.SessionRunner
import com.alpha.repairaudit.monitoring.background.SessionScanGate
import com.alpha.repairaudit.monitoring.mode.SessionScheduler
import com.alpha.repairaudit.monitoring.mode.StandbyScheduler
import com.alpha.repairaudit.monitoring.usage.UsageCollector
import com.alpha.repairaudit.monitoring.usage.UsageEventSource
import com.alpha.repairaudit.monitoring.usage.UsageAccessProbe
import com.alpha.repairaudit.monitoring.usage.RawUsageEvent
import com.alpha.repairaudit.platform.device.DeviceInfo
import com.alpha.repairaudit.platform.device.DeviceInfoSource
import com.alpha.repairaudit.platform.device.SessionBaselineCapturer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DefaultMonitoringControllerSchedulingTest {
    private class RecordingSessionScheduler : SessionScheduler {
        val scheduled = mutableListOf<Long?>()
        val periodicIntervals = mutableListOf<Long>()
        var collectionCount = 0
        var periodicCancelCount = 0
        var cancelCount = 0
        override fun schedule(scanIntervalMinutes: Long?) {
            scheduled += scanIntervalMinutes
            collectionCount++
            if (scanIntervalMinutes == null) periodicCancelCount++
            else periodicIntervals += maxOf(scanIntervalMinutes, StandbyDefaults.MIN_INTERVAL_MINUTES)
        }
        override fun cancel() { cancelCount++ }
    }

    private class RecordingScheduler : StandbyScheduler {
        val scheduled = mutableListOf<Long>()
        var cancelCount = 0
        var scheduleFailure: Exception? = null
        override fun schedule(intervalMinutes: Long) {
            scheduled += intervalMinutes
            scheduleFailure?.let { throw it }
        }
        override fun cancel() { cancelCount++ }
    }

    private class Harness(
        mode: OperatingMode = OperatingMode.INACTIVE,
        enabled: Boolean = false
    ) {
        val store = FakeStore(FakeState(
            modeState = OperatingModeState(mode, null, BASE - 1L), standbyEnabled = enabled))
        val modes = FakeOperatingModeRepository(store)
        val sessions = FakeSessionRepository(store)
        val inventory = FakeFileInventoryRepository(store)
        val activity = FakeAppActivityRepository(store)
        val evidence = FakeEvidenceRepository(store)
        val usb = FakeUsbObservationRepository(store)
        val settings = FakeStandbySettingsRepository(store)
        val runs = FakeStandbyRunRepository(store)
        val scheduler = RecordingScheduler()
        val sessionScheduler = RecordingSessionScheduler()
        var now = BASE
        private var nextId = 0L
        val clock: () -> Long = { now++ }
        private val newId: () -> String = { "id-${nextId++}" }
        val capabilities = FakeCapabilityChecker(clock)
        private val scanner = FakeFileScanExecutor(inventory, clock)
        val checkpoints = FakeCollectorCheckpointRepository(store)
        val usage = UsageCollector(
            object : UsageEventSource {
                override fun queryEvents(fromInclusive: Long, toExclusive: Long): List<RawUsageEvent> =
                    emptyList()
            },
            UsageAccessProbe { true },
            activity, checkpoints, sessions, evidence, clock, newId)
        val baselineCapturer = SessionBaselineCapturer(
            sessions, capabilities,
            DeviceInfoSource {
                DeviceInfo("Test", "Synthetic", "14", 34, "1.0")
            },
            clock)
        val sessionRunner = SessionRunner(
            modes, sessions, inventory, scanner, usage, evidence,
            FileComparisonEngine(), SessionScanGate(), clock, newId)

        fun controller(executor: FileScanExecutor = scanner) = DefaultMonitoringController(
            modes, sessions, inventory, executor, capabilities, evidence, clock, newId,
            scheduler, settings, runs, sessionScheduler, baselineCapturer, sessionRunner)

        fun grantRequiredCapabilities() {
            capabilities.setStatus(CapabilityId.USAGE_ACCESS, CapabilityStatus.GRANTED)
            capabilities.setStatus(CapabilityId.SAF_FOLDER_ACCESS, CapabilityStatus.GRANTED, RepairAuditFixtures.TARGET_ID)
        }
    }

    private fun request(interval: Long? = null) =
        StartRepairSessionRequest(RepairAuditFixtures.watchedApps, RepairAuditFixtures.targets, interval)

    @Test fun startingStandbySchedulesTheStoredIntervalAndUpdatesIt() = runBlocking {
        val h = Harness()
        val controller = h.controller()
        val first = controller.startLightweightStandby() as MonitoringCommandResult.Success
        assertEquals(OperatingMode.LIGHTWEIGHT_STANDBY, first.modeState.mode)
        assertTrue(h.modes.isStandbyEnabled())
        assertEquals(listOf(30L), h.scheduler.scheduled)
        h.settings.setIntervalMinutes(15L)
        val second = controller.startLightweightStandby() as MonitoringCommandResult.Success
        assertEquals(OperatingMode.LIGHTWEIGHT_STANDBY, second.modeState.mode)
        assertEquals(listOf(30L, 15L), h.scheduler.scheduled)
        assertEquals(0, h.scheduler.cancelCount)
    }

    @Test fun stoppingStandbyCancelsAndEndsInInactiveMode() = runBlocking {
        val h = Harness()
        val controller = h.controller()
        controller.startLightweightStandby()
        val result = controller.stopLightweightStandby() as MonitoringCommandResult.Success
        assertEquals(OperatingMode.INACTIVE, result.modeState.mode)
        assertEquals(OperatingMode.INACTIVE, h.modes.getModeState().mode)
        assertFalse(h.modes.isStandbyEnabled())
        assertTrue(h.scheduler.cancelCount > 0)
        assertEquals(listOf(30L), h.scheduler.scheduled)
    }

    @Test fun enteringFullRepairCancelsStandbyAndNeverSchedulesIt() = runBlocking {
        val h = Harness(OperatingMode.LIGHTWEIGHT_STANDBY, true)
        h.grantRequiredCapabilities()
        val result = h.controller().startFullRepairSession(request()) as MonitoringCommandResult.Success
        assertEquals(OperatingMode.FULL_REPAIR_SESSION, result.modeState.mode)
        assertEquals(SessionStatus.ACTIVE, result.session?.status)
        assertTrue(h.scheduler.cancelCount > 0)
        assertTrue(h.scheduler.scheduled.isEmpty())
    }

    @Test fun nullPeriodicIntervalSchedulesCollectionOnly() = runBlocking {
        val h = Harness(OperatingMode.LIGHTWEIGHT_STANDBY, true)
        h.grantRequiredCapabilities()
        h.controller().startFullRepairSession(request(null))
        assertEquals(listOf<Long?>(null), h.sessionScheduler.scheduled)
        assertEquals(1, h.sessionScheduler.collectionCount)
        assertEquals(1, h.sessionScheduler.periodicCancelCount)
        assertTrue(h.sessionScheduler.periodicIntervals.isEmpty())
    }

    @Test fun nonNullPeriodicIntervalSchedulesBothAtMinimum() = runBlocking {
        val h = Harness(OperatingMode.LIGHTWEIGHT_STANDBY, true)
        h.grantRequiredCapabilities()
        h.controller().startFullRepairSession(request(10L))
        assertEquals(listOf<Long?>(10L), h.sessionScheduler.scheduled)
        assertEquals(1, h.sessionScheduler.collectionCount)
        assertEquals(0, h.sessionScheduler.periodicCancelCount)
        assertEquals(listOf(15L), h.sessionScheduler.periodicIntervals)
    }

    @Test fun processRestartAndManualRecoveryInStandbyCreateNoGapAndReschedule() = runBlocking {
        for (trigger in listOf(RecoveryTrigger.PROCESS_RESTART, RecoveryTrigger.MANUAL)) {
            val h = Harness(OperatingMode.LIGHTWEIGHT_STANDBY, true)
            val outcome = h.controller().recover(trigger)
            assertEquals(MonitoringStatus.RUNNING, outcome.status)
            assertTrue(outcome.gapIds.isEmpty())
            assertTrue(h.evidence.getMonitoringGaps(RecordScope.Standby).isEmpty())
            assertEquals(listOf(30L), h.scheduler.scheduled)
            assertEquals(0, h.scheduler.cancelCount)
        }
    }

    @Test fun bootRecoveryUsesLastRunEndForOneEstimatedGap() = runBlocking {
        val h = Harness(OperatingMode.LIGHTWEIGHT_STANDBY, true)
        val last = RepairAuditFixtures.standbyRun(id = "last",
            startedAtEpochMillis = BASE - 60_000L, endedAtEpochMillis = BASE - 30_000L)
        h.runs.saveRun(last)
        val outcome = h.controller().recover(RecoveryTrigger.BOOT)
        assertEquals(MonitoringStatus.RECOVERED, outcome.status)
        val gap = h.evidence.getMonitoringGaps(RecordScope.Standby).single()
        assertEquals(listOf(gap.id), outcome.gapIds)
        assertEquals(GapReason.REBOOT_DETECTED, gap.reason)
        assertEquals(GapIntervalKnowledge.ESTIMATED, gap.intervalKnowledge)
        assertEquals(last.endedAtEpochMillis, gap.startedAtEpochMillis)
        assertEquals(BASE, gap.endedAtEpochMillis)
        assertEquals(BASE, gap.detectedAtEpochMillis)
        assertEquals(CollectorType.SESSION_CONTROLLER, gap.collector)
        assertEquals(EvidenceSource.MONITORING_SCHEDULER, gap.source)
        assertEquals(GapRecoveryState.RECOVERED, gap.recoveryState)
        assertNull(gap.sessionId)
        assertTrue(requireNotNull(gap.details).contains("powered-off period inside it is unknown"))
        assertEquals(listOf(30L), h.scheduler.scheduled)
    }

    @Test fun bootWithoutAUsablePreviousRunCreatesOneUnknownGap() = runBlocking {
        for (saveFutureRun in listOf(false, true)) {
            val h = Harness(OperatingMode.LIGHTWEIGHT_STANDBY, true)
            if (saveFutureRun) h.runs.saveRun(RepairAuditFixtures.standbyRun(
                id = "future", startedAtEpochMillis = BASE, endedAtEpochMillis = BASE + 1L))
            val outcome = h.controller().recover(RecoveryTrigger.BOOT)
            val gap = h.evidence.getMonitoringGaps(RecordScope.Standby).single()
            assertEquals(MonitoringStatus.RECOVERED, outcome.status)
            assertEquals(listOf(gap.id), outcome.gapIds)
            assertEquals(GapReason.REBOOT_DETECTED, gap.reason)
            assertEquals(GapIntervalKnowledge.UNKNOWN, gap.intervalKnowledge)
            assertNull(gap.startedAtEpochMillis)
            assertNull(gap.endedAtEpochMillis)
            assertEquals(listOf(30L), h.scheduler.scheduled)
        }
    }

    @Test fun inactiveRecoveryCancelsStandby() = runBlocking {
        val h = Harness()
        val outcome = h.controller().recover(RecoveryTrigger.PROCESS_RESTART)
        assertEquals(MonitoringStatus.NOT_RUNNING, outcome.status)
        assertTrue(outcome.gapIds.isEmpty())
        assertEquals(1, h.scheduler.cancelCount)
        assertTrue(h.scheduler.scheduled.isEmpty())
    }

    @Test fun baselineFailureRestoresSchedulingAndSuppressesSchedulerFailure() = runBlocking {
        val h = Harness(OperatingMode.LIGHTWEIGHT_STANDBY, true)
        h.grantRequiredCapabilities()
        val baselineFailure = IllegalStateException("Synthetic baseline failure")
        val syncFailure = IllegalArgumentException("Synthetic scheduler failure")
        h.scheduler.scheduleFailure = syncFailure
        val scanner = object : FileScanExecutor {
            override suspend fun execute(request: FileScanRequest): FileScanResult { throw baselineFailure }
        }
        try {
            h.controller(scanner).startFullRepairSession(request())
            fail("Expected baseline failure")
        } catch (actual: IllegalStateException) {
            assertSame(baselineFailure, actual)
            assertEquals(listOf(syncFailure), actual.suppressed.toList())
        }
        assertEquals(OperatingMode.LIGHTWEIGHT_STANDBY, h.modes.getModeState().mode)
        assertEquals(SessionStatus.FAILED, h.sessions.observeSessions().first().single().status)
        assertEquals(listOf(30L), h.scheduler.scheduled)
        assertEquals(1, h.scheduler.cancelCount)
    }

    @Test fun cancellationDuringFailureResynchronizationIsRethrown() = runBlocking {
        val h = Harness(OperatingMode.LIGHTWEIGHT_STANDBY, true)
        h.grantRequiredCapabilities()
        val cancellation = CancellationException("Cancelled resynchronization")
        h.scheduler.scheduleFailure = cancellation
        val scanner = object : FileScanExecutor {
            override suspend fun execute(request: FileScanRequest): FileScanResult =
                throw IllegalStateException("Synthetic baseline failure")
        }
        try {
            h.controller(scanner).startFullRepairSession(request())
            fail("Expected cancellation")
        } catch (actual: CancellationException) {
            assertSame(cancellation, actual)
        }
        assertEquals(OperatingMode.LIGHTWEIGHT_STANDBY, h.modes.getModeState().mode)
    }

    @Test fun reportFinalizationRestoresStandbyWithTheCurrentInterval() = runBlocking {
        val h = Harness(OperatingMode.LIGHTWEIGHT_STANDBY, true)
        h.grantRequiredCapabilities()
        val controller = h.controller()
        val started = controller.startFullRepairSession(request()) as MonitoringCommandResult.Success
        val session = requireNotNull(started.session)
        controller.endFullRepairSession(session.id)
        val finalId = "final-${session.id}"
        val summary = RepairAuditFixtures.reportSummary(sessionId = session.id,
            baselineId = requireNotNull(session.baselineScanId), finalId = finalId)
            .copy(monitoredScope = session.configuration)
        val reports = FakeReportDataProvider(h.store, h.activity, h.inventory, h.evidence, h.usb, h.sessions)
        reports.saveReportSummary(summary)
        h.settings.setIntervalMinutes(15L)
        assertTrue(h.scheduler.scheduled.isEmpty())
        val completed = controller.finalizeAfterReport(session.id, finalId, summary.id, h.clock())
        assertEquals(SessionStatus.COMPLETED, completed.status)
        assertEquals(OperatingMode.LIGHTWEIGHT_STANDBY, h.modes.getModeState().mode)
        assertEquals(listOf(15L), h.scheduler.scheduled)
    }

    private companion object {
        const val BASE = RepairAuditFixtures.REFERENCE_TIME
    }
}
