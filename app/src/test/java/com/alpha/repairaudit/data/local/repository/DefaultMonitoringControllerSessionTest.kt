package com.alpha.repairaudit.data.local.repository

import com.alpha.repairaudit.core.analysis.FileComparisonEngine
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.FileScanExecutor
import com.alpha.repairaudit.fake.*
import com.alpha.repairaudit.fixtures.RepairAuditFixtures
import com.alpha.repairaudit.monitoring.background.SessionRunner
import com.alpha.repairaudit.monitoring.background.SessionScanGate
import com.alpha.repairaudit.monitoring.mode.SessionScheduler
import com.alpha.repairaudit.monitoring.mode.StandbyScheduler
import com.alpha.repairaudit.monitoring.usage.*
import com.alpha.repairaudit.platform.device.DeviceInfo
import com.alpha.repairaudit.platform.device.DeviceInfoSource
import com.alpha.repairaudit.platform.device.SessionBaselineCapturer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DefaultMonitoringControllerSessionTest {
    private class RecordingStandbyScheduler : StandbyScheduler {
        val scheduled = mutableListOf<Long>()
        var cancelCount = 0
        override fun schedule(intervalMinutes: Long) { scheduled += intervalMinutes }
        override fun cancel() { cancelCount++ }
    }

    private class RecordingSessionScheduler : SessionScheduler {
        val scheduled = mutableListOf<Long?>()
        var cancelCount = 0
        override fun schedule(scanIntervalMinutes: Long?) {
            scheduled += scanIntervalMinutes
        }
        override fun cancel() { cancelCount++ }
    }

    private class Harness {
        val store = FakeStore()
        val modes = FakeOperatingModeRepository(store)
        val sessions = FakeSessionRepository(store)
        val inventory = FakeFileInventoryRepository(store)
        val activity = FakeAppActivityRepository(store)
        val evidence = FakeEvidenceRepository(store)
        val settings = FakeStandbySettingsRepository(store)
        val checkpoints = FakeCollectorCheckpointRepository(store)
        val standbyRuns = FakeStandbyRunRepository(store)
        val standbyScheduler = RecordingStandbyScheduler()
        val sessionScheduler = RecordingSessionScheduler()
        var now = RepairAuditFixtures.REFERENCE_TIME
        var nextId = 0L
        val clock: () -> Long = { now++ }
        val newId: () -> String = { "session-test-${nextId++}" }
        val capabilities = FakeCapabilityChecker(clock)
        val scanner = FakeFileScanExecutor(inventory, clock)
        val usage = UsageCollector(
            object : UsageEventSource {
                override fun queryEvents(fromInclusive: Long, toExclusive: Long) = emptyList<RawUsageEvent>()
            },
            UsageAccessProbe { true }, activity, checkpoints, sessions, evidence, clock, newId)
        val baselineCapturer = SessionBaselineCapturer(
            sessions, capabilities,
            DeviceInfoSource { DeviceInfo("Test", "Model", "14", 34, "1.0") }, clock)
        val runner = SessionRunner(modes, sessions, inventory, scanner, usage, evidence,
            com.alpha.repairaudit.monitoring.files.FileChangeDetectionEngine(), SessionScanGate(), clock, newId)

        fun controller(executor: FileScanExecutor = scanner) = DefaultMonitoringController(
            modes, sessions, inventory, executor, capabilities, evidence, clock, newId,
            standbyScheduler, settings, standbyRuns,
            sessionScheduler, baselineCapturer,
            SessionRunner(modes, sessions, inventory, executor, usage, evidence,
                com.alpha.repairaudit.monitoring.files.FileChangeDetectionEngine(), SessionScanGate(), clock, newId))

        fun grant() {
            capabilities.setStatus(CapabilityId.USAGE_ACCESS, CapabilityStatus.GRANTED)
            capabilities.setStatus(CapabilityId.SAF_FOLDER_ACCESS, CapabilityStatus.GRANTED,
                RepairAuditFixtures.TARGET_ID)
        }

        fun grantTargets(targets: List<ScanTarget>) {
            capabilities.setStatus(CapabilityId.USAGE_ACCESS, CapabilityStatus.GRANTED)
            targets.forEach { target ->
                val capability = if (target.type == ScanTargetType.SAF_FOLDER) {
                    CapabilityId.SAF_FOLDER_ACCESS
                } else {
                    CapabilityId.MEDIASTORE_ACCESS
                }
                capabilities.setStatus(capability, CapabilityStatus.GRANTED, target.id)
            }
        }
    }

    private fun request(interval: Long? = 60L) = StartRepairSessionRequest(
        RepairAuditFixtures.watchedApps, RepairAuditFixtures.targets, interval)

    @Test fun startFullCapturesBaselineAndSchedulesSession() = runBlocking {
        val h = Harness()
        h.grant()
        val result = h.controller().startFullRepairSession(request()) as MonitoringCommandResult.Success
        assertEquals(SessionStatus.ACTIVE, result.session?.status)
        assertNotNull(result.session?.deviceObservationId)
        assertNotNull(result.session?.initialPermissionSnapshotId)
        assertEquals(listOf(60L), h.sessionScheduler.scheduled)
    }

    @Test fun appsOnlySessionStartsWithAnEmptySelectedFileBaseline() = runBlocking {
        val h = Harness()
        h.grantTargets(emptyList())
        val selectedApps = listOf(WatchedApp("com.example.selected", "Selected"))

        val result = h.controller().startFullRepairSession(
            StartRepairSessionRequest(selectedApps, emptyList(), 30L)
        ) as MonitoringCommandResult.Success

        assertEquals(SessionStatus.ACTIVE, result.session?.status)
        assertEquals(selectedApps, result.session?.configuration?.watchedApps)
        assertTrue(result.session?.configuration?.scanTargets.orEmpty().isEmpty())
        val baseline = h.inventory.getScanRun(requireNotNull(result.session?.baselineScanId))
        assertNotNull(baseline)
        assertTrue(baseline?.isCompleteSelectedScope == true)
        assertTrue(baseline?.targetIds.orEmpty().isEmpty())
        assertEquals(listOf(30L), h.sessionScheduler.scheduled)
    }

    @Test fun rejectsSessionWithNoSelectedAppsOrFileTargets() = runBlocking {
        val h = Harness()
        h.grantTargets(emptyList())

        val result = h.controller().startFullRepairSession(
            StartRepairSessionRequest(emptyList(), emptyList())
        ) as MonitoringCommandResult.Rejected

        assertEquals(MonitoringRejectionReason.INVALID_CONFIGURATION, result.reason)
        assertNull(h.sessions.getCurrentSession())
        assertEquals(OperatingMode.INACTIVE, h.modes.getModeState().mode)
    }

    @Test fun selectedFileTargetsAreTheOnlyTargetsFrozenIntoEachSession() = runBlocking {
        val folderA = RepairAuditFixtures.targets[0]
        val folderB = ScanTarget("folder-b", ScanTargetType.SAF_FOLDER, "Folder B", "content://test/tree/b")
        val images = ScanTarget("target-images", ScanTargetType.MEDIASTORE_IMAGES, "Images")
        val video = ScanTarget("target-video", ScanTargetType.MEDIASTORE_VIDEO, "Videos")
        val audio = ScanTarget("target-audio", ScanTargetType.MEDIASTORE_AUDIO, "Audio")
        val selectedApp = WatchedApp("com.example.selected", "Selected")
        val cases = listOf(
            listOf(folderA) to emptyList(),
            listOf(folderA, folderB) to listOf(selectedApp),
            emptyList<ScanTarget>() to listOf(selectedApp),
            listOf(images) to emptyList(),
            listOf(video) to emptyList(),
            listOf(audio) to emptyList(),
            listOf(images, video) to emptyList(),
            listOf(images, audio) to emptyList(),
            listOf(video, audio) to emptyList(),
            listOf(folderA, images, audio) to listOf(selectedApp),
            listOf(folderA, folderB, images, video, audio) to listOf(selectedApp)
        )

        cases.forEach { (targets, apps) ->
            val h = Harness()
            h.grantTargets(targets)
            val result = h.controller().startFullRepairSession(
                StartRepairSessionRequest(apps, targets, 30L)
            ) as MonitoringCommandResult.Success

            assertEquals(SessionStatus.ACTIVE, result.session?.status)
            assertEquals(targets, result.session?.configuration?.scanTargets)
            assertEquals(apps, result.session?.configuration?.watchedApps)
            val baseline = h.inventory.getScanRun(requireNotNull(result.session?.baselineScanId))
            assertEquals(targets.map { it.id }.toSet(), baseline?.targetIds?.toSet())
        }
    }

    @Test fun partialBaselineLeavesPreparingAndSchedulesNothing() = runBlocking {
        val h = Harness()
        h.grant()
        val partial = object : FileScanExecutor {
            override suspend fun execute(request: FileScanRequest): FileScanResult {
                h.inventory.saveScanRun(ScanRun(request.scanRunId, request.sessionId, request.type,
                    ScanStatus.PENDING, request.requestedAtEpochMillis, null, null,
                    request.targets.map { it.id }))
                val outcome = TargetScanOutcome(request.targets.first().id,
                    TargetScanStatus.PARTIAL, 0, 0, "Partial")
                val run = ScanRun(request.scanRunId, request.sessionId, ScanType.BASELINE,
                    ScanStatus.PARTIAL, request.requestedAtEpochMillis,
                    request.requestedAtEpochMillis + 1L, request.requestedAtEpochMillis + 2L,
                    request.targets.map { it.id }, listOf(outcome), 0, 0,
                    "Partial baseline")
                val result = FileScanResult(run, emptyList())
                h.inventory.saveScanResult(result)
                return result
            }
        }
        val result = h.controller(partial).startFullRepairSession(request()) as MonitoringCommandResult.Success
        assertEquals(SessionStatus.PREPARING, result.session?.status)
        assertTrue(h.sessionScheduler.scheduled.isEmpty())
    }

    @Test fun endFullMovesToAwaitingAndReturnsSuccess() = runBlocking {
        val h = Harness()
        h.grant()
        val controller = h.controller()
        val started = controller.startFullRepairSession(request()) as MonitoringCommandResult.Success
        val session = requireNotNull(started.session)
        val ended = controller.endFullRepairSession(session.id) as MonitoringCommandResult.Success
        assertEquals(SessionStatus.AWAITING_FINAL_SCAN, ended.session?.status)
        assertEquals(OperatingMode.FULL_REPAIR_SESSION, ended.modeState.mode)
        assertTrue(h.sessionScheduler.cancelCount > 0)
    }

    @Test fun finalRetryAndRecoverDoNotStartNewScanFromRecovery() = runBlocking {
        val h = Harness()
        h.grant()
        val controller = h.controller()
        val started = controller.startFullRepairSession(request()) as MonitoringCommandResult.Success
        val session = requireNotNull(started.session)
        controller.endFullRepairSession(session.id)
        val outcome = controller.recover(RecoveryTrigger.PROCESS_RESTART)
        assertEquals(MonitoringStatus.MANUAL_RESUME_REQUIRED, outcome.status)
        assertEquals(0, outcome.gapIds.size)
        assertTrue(requireNotNull(outcome.details).contains("Final scan not confirmed complete"))
        val ended = controller.endFullRepairSession(session.id) as MonitoringCommandResult.Success
        assertEquals(SessionStatus.AWAITING_FINAL_SCAN, ended.session?.status)
    }

    @Test fun recoverInterruptedCancelsSessionJobs() = runBlocking {
        val h = Harness()
        h.grant()
        val controller = h.controller()
        val started = controller.startFullRepairSession(request()) as MonitoringCommandResult.Success
        val session = requireNotNull(started.session)
        h.sessions.updateSession(session.id, SessionStatus.ACTIVE,
            session.copy(status = SessionStatus.INTERRUPTED))
        controller.recover(RecoveryTrigger.PROCESS_RESTART)
        assertTrue(h.sessionScheduler.cancelCount > 0)
    }

    @Test fun finalizationLeavesFullModeForStandbyAndCancelsSessionJobs() = runBlocking {
        val h = Harness()
        h.grant()
        h.modes.setStandbyEnabled(true)
        val controller = h.controller()
        val started = controller.startFullRepairSession(request()) as MonitoringCommandResult.Success
        val session = requireNotNull(started.session)
        val ended = controller.endFullRepairSession(session.id) as MonitoringCommandResult.Success
        val awaiting = requireNotNull(ended.session)
        val finalRun = h.inventory.getScanRun("final-${session.id}")
        assertNotNull(finalRun)
        val summary = RepairAuditFixtures.reportSummary(
            sessionId = session.id,
            baselineId = requireNotNull(session.baselineScanId),
            finalId = requireNotNull(finalRun?.id))
        val reports = FakeReportDataProvider(h.store, h.activity, h.inventory, h.evidence,
            FakeUsbObservationRepository(h.store), h.sessions)
        reports.saveReportSummary(summary)
        val completed = controller.finalizeAfterReport(
            session.id, requireNotNull(finalRun?.id), summary.id, h.clock())
        assertEquals(SessionStatus.COMPLETED, completed.status)
        assertEquals(OperatingMode.LIGHTWEIGHT_STANDBY, h.modes.getModeState().mode)
        assertTrue(h.sessionScheduler.cancelCount > 0)
        assertTrue(h.standbyScheduler.scheduled.isNotEmpty())
    }

    @Test fun baselineExceptionMarksSessionFailed() = runBlocking {
        val h = Harness()
        h.grant()
        val failing = object : FileScanExecutor {
            override suspend fun execute(request: FileScanRequest): FileScanResult =
                throw IllegalStateException("baseline failed")
        }
        try {
            h.controller(failing).startFullRepairSession(request())
            fail("Expected baseline failure")
        } catch (_: IllegalStateException) {}
        val session = h.sessions.observeSessions().first().single()
        assertEquals(SessionStatus.FAILED, session?.status)
    }

    @Test fun secondEndRetriesWithoutNewFinalRunId() = runBlocking {
        val h = Harness()
        h.grant()
        val controller = h.controller()
        val started = controller.startFullRepairSession(request()) as MonitoringCommandResult.Success
        val session = requireNotNull(started.session)
        controller.endFullRepairSession(session.id)
        val first = h.inventory.getScanRun("final-${session.id}")
        controller.endFullRepairSession(session.id)
        val second = h.inventory.getScanRun("final-${session.id}")
        assertEquals(first?.id, second?.id)
    }

    @Test fun endWhileRunningDoesNotHoldControllerMutex() = runBlocking {
        val h = Harness()
        h.grant()
        val controller = h.controller()
        val started = controller.startFullRepairSession(request()) as MonitoringCommandResult.Success
        val session = requireNotNull(started.session)
        controller.endFullRepairSession(session.id)
        val outcome = controller.recover(RecoveryTrigger.MANUAL)
        assertEquals(MonitoringStatus.MANUAL_RESUME_REQUIRED, outcome.status)
    }
}
