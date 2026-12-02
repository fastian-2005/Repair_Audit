package com.alpha.repairaudit.monitoring.background

import com.alpha.repairaudit.core.analysis.FileComparisonEngine
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.*
import com.alpha.repairaudit.data.local.repository.DefaultMonitoringController
import com.alpha.repairaudit.di.FakeDependencyGraph
import com.alpha.repairaudit.fake.*
import com.alpha.repairaudit.fixtures.RepairAuditFixtures as Fixtures
import com.alpha.repairaudit.monitoring.mode.SessionScheduler
import com.alpha.repairaudit.monitoring.mode.StandbyScheduler
import com.alpha.repairaudit.monitoring.usage.*
import com.alpha.repairaudit.platform.device.DeviceInfo
import com.alpha.repairaudit.platform.device.DeviceInfoSource
import com.alpha.repairaudit.platform.device.SessionBaselineCapturer
import com.alpha.repairaudit.security.integrity.ChainVerifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class RepairSessionFlowServiceTest {
    @Test fun activeStartReturnsReceiptIssued() = runBlocking {
        val h = Harness()
        val result = h.flow().start(request())
        assertTrue(result.command is MonitoringCommandResult.Success)
        assertEquals(SessionStatus.ACTIVE, (result.command as MonitoringCommandResult.Success).session?.status)
        assertEquals(true, result.baselineReceiptIssued)
        assertNull(result.receiptMessage)
        assertNotNull(h.chains.getBaselineReceipt(requireNotNull((result.command as MonitoringCommandResult.Success).session).id))
    }

    @Test fun emptySourceSelectionIsRejectedWithoutAttemptingReceipt() = runBlocking {
        val h = Harness()
        val result = h.flow().start(StartRepairSessionRequest(emptyList(), emptyList(), null))
        assertTrue(result.command is MonitoringCommandResult.Rejected)
        assertNull(result.baselineReceiptIssued)
        assertNull(result.receiptMessage)
    }

    @Test fun baselineReceiptFailureIsNonFatalAndSealRetriesIt() = runBlocking {
        val h = Harness()
        h.chains.failNextReceiptSave = true
        val started = h.flow().start(request())
        assertTrue(started.command is MonitoringCommandResult.Success)
        assertEquals(false, started.baselineReceiptIssued)
        assertTrue(started.receiptMessage.orEmpty().contains("Injected"))
        val session = requireNotNull((started.command as MonitoringCommandResult.Success).session)
        h.flow().end(session.id)
        val completed = h.flow().complete(session.id)
        assertTrue(completed is CompleteFlowResult.Completed && completed.seal is SealResult.Sealed)
        assertNotNull(h.chains.getBaselineReceipt(session.id))
    }

    @Test fun preparingPartialBaselineGetsReceiptOnlyAfterCompleteRetry() = runBlocking {
        val h = Harness(partialBaseline = true)
        val started = h.flow().start(request())
        assertNull(started.baselineReceiptIssued)
        val session = requireNotNull((started.command as MonitoringCommandResult.Success).session)
        assertEquals(SessionStatus.PREPARING, session.status)
        assertNull(h.chains.getBaselineReceipt(session.id))
        assertTrue(h.flow().acceptPartialBaseline(session.id, true).command is MonitoringCommandResult.Rejected)
        assertNull(h.chains.getBaselineReceipt(session.id))
        h.partialBaseline = false
        val retried = h.flow().continuePartialBaseline(session.id, true)
        assertEquals(true, retried.baselineReceiptIssued)
        assertEquals(SessionStatus.ACTIVE, (retried.command as MonitoringCommandResult.Success).session?.status)
    }

    @Test fun completeProducesSealedResultAndActiveSessionIsRejected() = runBlocking {
        val h = Harness()
        val started = h.flow().start(request()).command as MonitoringCommandResult.Success
        val active = requireNotNull(started.session)
        assertTrue(h.flow().complete(active.id) is CompleteFlowResult.Rejected)
        h.flow().end(active.id)
        val completed = h.flow().complete(active.id)
        assertTrue(completed is CompleteFlowResult.Completed && completed.seal is SealResult.Sealed)
    }

    @Test fun completionCommitFailureRecoversModeThenSeals() = runBlocking {
        val h = Harness()
        val started = h.flow().start(request()).command as MonitoringCommandResult.Success
        val session = requireNotNull(started.session)
        h.flow().end(session.id)
        h.failModeRestore = true
        val result = h.flow().complete(session.id)
        assertTrue(result.toString(), result is CompleteFlowResult.Completed && result.seal is SealResult.Sealed)
        assertEquals(SessionStatus.COMPLETED, h.sessions.getSession(session.id)?.status)
        assertEquals(OperatingMode.INACTIVE, h.modes.getModeState().mode)
    }

    @Test fun sealRejectionIsReturnedInsideCompletedResult() = runBlocking {
        val h = Harness()
        val session = requireNotNull((h.flow().start(request()).command as MonitoringCommandResult.Success).session)
        h.flow().end(session.id)
        h.chains.rejectNextAppend = true
        val result = h.flow().complete(session.id)
        assertTrue(result is CompleteFlowResult.Completed && result.seal is SealResult.Rejected)
    }

    @Test fun cancellationFromReceiptAndCompletionCollaboratorsPropagates() = runBlocking {
        val h = Harness()
        h.signer.cancelNextSign = true
        expectFailure<CancellationException> { h.flow().start(request()) }
        val session = requireNotNull(h.sessions.getCurrentSession())
        h.flow().end(session.id)
        val cancellation = CancellationException("completion cancelled")
        val completion = object : SessionCompletion {
            override suspend fun completeSessionWithReport(sessionId: String): MonitoringCommandResult =
                throw cancellation
        }
        expectFailure<CancellationException> { h.flow(completion).complete(session.id) }
    }

    @Test fun fakeFlowSupportsAppsOnlyReceiptAndCompletion() = runBlocking {
        val graph = FakeDependencyGraph.create { Fixtures.REFERENCE_TIME }
        graph.capabilities.setStatus(CapabilityId.USAGE_ACCESS, CapabilityStatus.GRANTED)
        TARGETS.forEach { graph.capabilities.setStatus(CapabilityId.SAF_FOLDER_ACCESS, CapabilityStatus.GRANTED, it.id) }
        val flow = graph.sessionFlow
        val appsOnly = flow.start(StartRepairSessionRequest(Fixtures.watchedApps, emptyList(), null))
        assertTrue(appsOnly.command is MonitoringCommandResult.Success)
        assertEquals(true, appsOnly.baselineReceiptIssued)
        val appsOnlySession = requireNotNull((appsOnly.command as MonitoringCommandResult.Success).session)
        assertTrue(appsOnlySession.configuration.scanTargets.isEmpty())
        flow.end(appsOnlySession.id)
        assertTrue(flow.complete(appsOnlySession.id) is CompleteFlowResult.Completed)
    }

    private class Scheduler : StandbyScheduler {
        override fun schedule(intervalMinutes: Long) = Unit
        override fun cancel() = Unit
    }

    private class SessionJobs : SessionScheduler {
        override fun schedule(scanIntervalMinutes: Long?) = Unit
        override fun cancel() = Unit
    }

    private class Harness(
        var partialBaseline: Boolean = false,
        standbyInitially: Boolean = false
    ) {
        val store = FakeStore(FakeState(
            modeState = OperatingModeState(
                if (standbyInitially) OperatingMode.LIGHTWEIGHT_STANDBY else OperatingMode.INACTIVE,
                null, Fixtures.REFERENCE_TIME),
            standbyEnabled = standbyInitially))
        private val modeRepo = FakeOperatingModeRepository(store)
        val sessions = FakeSessionRepository(store)
        val inventory = FakeFileInventoryRepository(store)
        private val appActivity = FakeAppActivityRepository(store)
        private val usb = FakeUsbObservationRepository(store)
        private val evidence = FakeEvidenceRepository(store)
        val chains = FakeIntegrityChainRepository()
        val signer = FakeSigner()
        var failModeRestore = false
        var now = Fixtures.REFERENCE_TIME
        private val clock = { now++ }
        private var nextId = 0
        private val newId = { "flow-${nextId++}" }
        val modes = object : OperatingModeRepository by modeRepo {
            override suspend fun updateOperatingMode(expectedMode: OperatingMode, expectedSessionId: String?,
                newMode: OperatingMode, newSessionId: String?, updatedAtEpochMillis: Long): Boolean {
                if (failModeRestore && expectedMode == OperatingMode.FULL_REPAIR_SESSION &&
                    newMode != OperatingMode.FULL_REPAIR_SESSION) {
                    failModeRestore = false
                    return false
                }
                return modeRepo.updateOperatingMode(expectedMode, expectedSessionId, newMode, newSessionId, updatedAtEpochMillis)
            }
        }
        private val capabilities = FakeCapabilityChecker(clock).apply {
            setStatus(CapabilityId.USAGE_ACCESS, CapabilityStatus.GRANTED)
            TARGETS.forEach { setStatus(CapabilityId.SAF_FOLDER_ACCESS, CapabilityStatus.GRANTED, it.id) }
        }
        private val actualScanner = FakeFileScanExecutor(inventory, clock)
        private val scanner = object : FileScanExecutor {
            override suspend fun execute(request: FileScanRequest): FileScanResult {
                if (!partialBaseline || request.type != ScanType.BASELINE) return actualScanner.execute(request)
                val targets = request.targets
                val outcomes = targets.mapIndexed { index, target ->
                    val targetStatus = if (index == 0) TargetScanStatus.COMPLETE else TargetScanStatus.UNAVAILABLE
                    TargetScanOutcome(target.id, targetStatus, 0, 0,
                        if (targetStatus == TargetScanStatus.COMPLETE) null else "Provider unavailable")
                }
                val ended = maxOf(clock(), request.requestedAtEpochMillis + 1)
                val run = ScanRun(request.scanRunId, request.sessionId, request.type, ScanStatus.PARTIAL,
                    request.requestedAtEpochMillis, request.requestedAtEpochMillis, ended,
                    targets.map { it.id }, outcomes, 0, 0, "One target unavailable")
                return FileScanResult(run, emptyList()).also { inventory.saveScanResult(it) }
            }
        }
        private val checkpoints = FakeCollectorCheckpointRepository(store)
        private val usage = UsageCollector(object : UsageEventSource {
            override fun queryEvents(fromInclusive: Long, toExclusive: Long) = emptyList<RawUsageEvent>()
        }, UsageAccessProbe { true }, appActivity, checkpoints, sessions, evidence, clock, newId)
        private val runner = SessionRunner(modes, sessions, inventory, scanner, usage, evidence,
            com.alpha.repairaudit.monitoring.files.FileChangeDetectionEngine(), SessionScanGate(), clock, newId)
        private val baseline = SessionBaselineCapturer(sessions, capabilities,
            DeviceInfoSource { DeviceInfo("Test", "Model", "14", 34, "1.0") }, clock)
        private val controller = DefaultMonitoringController(modes, sessions, inventory, scanner,
            capabilities, evidence, clock, newId, Scheduler(), FakeStandbySettingsRepository(store),
            FakeStandbyRunRepository(store), SessionJobs(), baseline, runner)
        private val reports = FakeReportDataProvider(store, appActivity, inventory, evidence, usb, sessions)
        private val completion = SessionCompletionService(
            modes, sessions, inventory, appActivity, usb, evidence, reports, controller, clock)
        private val integrity = IntegrityService(
            sessions, inventory, appActivity, usb, evidence, chains, signer, clock)
        private val verifier = ChainVerifier(chains, evidence, signer)

        fun flow(completionOverride: SessionCompletion = completion) =
            RepairSessionFlowService(controller, completionOverride, integrity, verifier, sessions)
    }

    private suspend inline fun <reified T : Throwable> expectFailure(noinline block: suspend () -> Unit) {
        try {
            block()
        } catch (failure: Throwable) {
            if (failure is T) return
            throw failure
        }
        throw AssertionError("Expected ${T::class.java.simpleName}")
    }

    companion object {
        private val TARGETS = listOf(
            ScanTarget("target-a", ScanTargetType.SAF_FOLDER, "A", "content://test/tree/a"),
            ScanTarget("target-b", ScanTargetType.SAF_FOLDER, "B", "content://test/tree/b"))

        private fun request() = StartRepairSessionRequest(Fixtures.watchedApps, TARGETS, null)
    }
}
