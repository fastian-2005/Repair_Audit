package com.alpha.repairaudit.monitoring.background

import com.alpha.repairaudit.core.analysis.FileComparisonEngine
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.*
import com.alpha.repairaudit.data.local.repository.DefaultMonitoringController
import com.alpha.repairaudit.fake.*
import com.alpha.repairaudit.fixtures.RepairAuditFixtures as Fixtures
import com.alpha.repairaudit.monitoring.mode.SessionScheduler
import com.alpha.repairaudit.monitoring.mode.StandbyScheduler
import com.alpha.repairaudit.monitoring.usage.*
import com.alpha.repairaudit.platform.device.DeviceInfo
import com.alpha.repairaudit.platform.device.DeviceInfoSource
import com.alpha.repairaudit.platform.device.SessionBaselineCapturer
import com.alpha.repairaudit.security.integrity.ChainVerifier
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class FullSessionIntegrationTest {
    @Test fun fullFlowSealsAndVerifiesWithBothRestorationModes() = runBlocking {
        for (standby in listOf(false, true)) {
            val h = Harness(standbyInitially = standby)
            val started = h.flow.start(request()) as FlowResult
            assertEquals(true, started.baselineReceiptIssued)
            val session = requireNotNull((started.command as MonitoringCommandResult.Success).session)
            assertTrue(h.runner.periodicScanOnce() is SessionRunOutcome.ScanDone)
            h.flow.end(session.id)
            val result = h.flow.complete(session.id) as CompleteFlowResult.Completed
            assertTrue(result.seal is SealResult.Sealed && result.seal.signature == SignatureStatus.SIGNED)
            assertEquals(if (standby) OperatingMode.LIGHTWEIGHT_STANDBY else OperatingMode.INACTIVE, h.modeState.mode)
            val verification = h.flow.verify(session.id) as ChainVerification.Valid
            assertEquals(ChainSignature.VALID, verification.signature)
        }
    }

    @Test fun partialBaselineRequiresCompleteRetryBeforeReceiptAndCompletion() = runBlocking {
        val h = Harness(partialBaseline = true)
        val preparing = h.flow.start(request())
        val session = requireNotNull((preparing.command as MonitoringCommandResult.Success).session)
        assertEquals(SessionStatus.PREPARING, session.status)
        assertTrue(h.flow.acceptPartialBaseline(session.id, true).command is MonitoringCommandResult.Rejected)
        assertNull(h.chains.getBaselineReceipt(session.id))
        assertEquals(OperatingMode.INACTIVE, h.modeState.mode)
        h.partialBaseline = false
        val retried = h.flow.continuePartialBaseline(session.id, true)
        assertEquals(true, retried.baselineReceiptIssued)
        h.flow.end(session.id)
        val completed = h.flow.complete(session.id) as CompleteFlowResult.Completed
        assertTrue(completed.seal is SealResult.Sealed)
        assertEquals(ReportCoverage.COMPLETE_SELECTED_SCOPE, h.reports.getReportSummary(session.id)?.coverage)
        assertTrue((h.flow.verify(session.id) as ChainVerification.Valid).length > 0)
    }

    @Test fun uiCompletionCoordinatorUsesTheSharedSummaryAndIntegrityChain() = runBlocking {
        val h = Harness()
        val session = requireNotNull((h.flow.start(request()).command as MonitoringCommandResult.Success).session)
        val result = h.coordinator().finishAndFinalizeSession(session.id)
            as com.alpha.repairaudit.reporting.SessionCompletionResult.Completed
        assertEquals(SessionStatus.COMPLETED, result.session.status)
        assertNull(result.integrityWarning)
        assertEquals(result.reportId, h.reports.getReportSummary(session.id)?.id)
        assertTrue(h.flow.verify(session.id) is ChainVerification.Valid)
    }

    @Test fun uiCompletionKeepsSessionCompleteAndSurfacesRejectedSeal() = runBlocking {
        val h = Harness()
        val session = requireNotNull((h.flow.start(request()).command as MonitoringCommandResult.Success).session)
        h.chains.rejectNextAppend = true
        val result = h.coordinator().finishAndFinalizeSession(session.id)
            as com.alpha.repairaudit.reporting.SessionCompletionResult.Completed
        assertEquals(SessionStatus.COMPLETED, result.session.status)
        assertTrue(result.integrityWarning.orEmpty().contains("integrity sealing failed"))
        assertNotNull(h.reports.getReportSummary(session.id))
    }

    @Test fun uiCompletionReportsUnavailableSignatureWithoutLosingTheChain() = runBlocking {
        val h = Harness()
        val session = requireNotNull((h.flow.start(request()).command as MonitoringCommandResult.Success).session)
        h.signer.available = false
        val result = h.coordinator().finishAndFinalizeSession(session.id)
            as com.alpha.repairaudit.reporting.SessionCompletionResult.Completed
        assertTrue(result.integrityWarning.orEmpty().contains("signature is unavailable"))
        assertTrue(h.flow.verify(session.id) is ChainVerification.Valid)
    }

    @Test fun failedFinalScanCanBeRetriedByCallingEndAgain() = runBlocking {
        val h = Harness(failFirstFinal = true)
        val session = requireNotNull((h.flow.start(request()).command as MonitoringCommandResult.Success).session)
        expectFailure<IllegalStateException> { h.flow.end(session.id) }
        assertEquals(SessionStatus.AWAITING_FINAL_SCAN, h.sessions.getSession(session.id)?.status)
        h.flow.end(session.id)
        assertTrue(h.flow.complete(session.id) is CompleteFlowResult.Completed)
    }

    @Test fun repeatedCompletionAndSealingAreIdempotent() = runBlocking {
        val h = Harness()
        val session = requireNotNull((h.flow.start(request()).command as MonitoringCommandResult.Success).session)
        h.flow.end(session.id)
        val first = h.flow.complete(session.id) as CompleteFlowResult.Completed
        val headHash = (first.seal as SealResult.Sealed).headHash
        assertTrue(h.flow.complete(session.id) is CompleteFlowResult.Rejected)
        val secondSeal = h.integrity.sealSession(session.id) as SealResult.Sealed
        assertTrue(secondSeal.alreadySealed)
        assertEquals(headHash, secondSeal.headHash)
    }

    @Test fun verifierDetectsEditedAndRemovedEvidenceAfterSealing() = runBlocking {
        val edited = Harness()
        val editSession = edited.completeSession()
        val record = edited.evidence.getEvidence(RecordScope.Session(editSession.id)).first()
        edited.store.update { old ->
            old.copy(evidence = old.evidence + (record.id to record.copy(details = mapOf("edited" to "true"))))
        }
        val editResult = edited.flow.verify(editSession.id) as ChainVerification.Invalid
        assertTrue(editResult.failures.any { it is ChainFailure.HashMismatch })

        val removed = Harness()
        val removeSession = removed.completeSession()
        val removedId = removed.evidence.getEvidence(RecordScope.Session(removeSession.id)).first().id
        removed.store.update { old -> old.copy(evidence = old.evidence - removedId) }
        val removeResult = removed.flow.verify(removeSession.id) as ChainVerification.Invalid
        assertTrue(removeResult.failures.any { it is ChainFailure.MissingEvidence })
    }

    @Test fun unavailableSignerLeavesVerifiableUnsignedChainAndCanBeUpgraded() = runBlocking {
        val h = Harness()
        val session = requireNotNull((h.flow.start(request()).command as MonitoringCommandResult.Success).session)
        h.flow.end(session.id)
        h.signer.available = false
        val first = h.flow.complete(session.id) as CompleteFlowResult.Completed
        assertEquals(SignatureStatus.UNAVAILABLE, (first.seal as SealResult.Sealed).signature)
        assertEquals(ChainSignature.NOT_SIGNED, (h.flow.verify(session.id) as ChainVerification.Valid).signature)
        h.signer.available = true
        val upgraded = h.integrity.sealSession(session.id) as SealResult.Sealed
        assertEquals(SignatureStatus.SIGNED, upgraded.signature)
        assertEquals(ChainSignature.VALID, (h.flow.verify(session.id) as ChainVerification.Valid).signature)
    }

    @Test fun gapAndInterruptedHealthAreJournaledAndReported() = runBlocking {
        val h = Harness()
        val session = requireNotNull((h.flow.start(request()).command as MonitoringCommandResult.Success).session)
        val scope = RecordScope.Session(session.id)
        h.evidence.saveMonitoringGap(MonitoringGap(
            "gap-${session.id}", OperatingMode.FULL_REPAIR_SESSION, session.id, CollectorType.USAGE,
            null, null, h.clock(), GapReason.PROCESS_RESTART, EvidenceSource.MONITORING_SCHEDULER,
            GapRecoveryState.PENDING, GapIntervalKnowledge.UNKNOWN))
        h.evidence.saveMonitoringHealth(MonitoringHealth(
            "health-${session.id}", OperatingMode.FULL_REPAIR_SESSION, session.id, CollectorType.USAGE,
            MonitoringStatus.INTERRUPTED, h.clock(), null))
        h.flow.end(session.id)
        h.flow.complete(session.id)
        val records = h.evidence.getEvidence(scope)
        assertTrue(records.any { it.type == EvidenceType.MONITORING_GAP })
        assertTrue(records.any { it.type == EvidenceType.MONITORING_HEALTH })
        val limitations = requireNotNull(h.reports.getReportSummary(session.id)).limitations
        assertTrue(limitations.any { it.startsWith("Monitoring was interrupted 1 time") })
        assertTrue(limitations.any { it == "USAGE reported 1 interruption(s)." })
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
        standbyInitially: Boolean = false,
        private val failFirstFinal: Boolean = false
    ) {
        val store = FakeStore(FakeState(
            modeState = OperatingModeState(
                if (standbyInitially) OperatingMode.LIGHTWEIGHT_STANDBY else OperatingMode.INACTIVE,
                null, BASE),
            standbyEnabled = standbyInitially))
        val sessions = FakeSessionRepository(store)
        val inventory = FakeFileInventoryRepository(store)
        private val activity = FakeAppActivityRepository(store)
        private val usb = FakeUsbObservationRepository(store)
        val evidence = FakeEvidenceRepository(store)
        val chains = FakeIntegrityChainRepository()
        val signer = FakeSigner()
        var now = BASE
        val clock = { now++ }
        private var nextId = 0
        private val newId = { "integration-${nextId++}" }
        val modes = FakeOperatingModeRepository(store)
        private val capabilities = FakeCapabilityChecker(clock).apply {
            setStatus(CapabilityId.USAGE_ACCESS, CapabilityStatus.GRANTED)
            TARGETS.forEach { setStatus(CapabilityId.SAF_FOLDER_ACCESS, CapabilityStatus.GRANTED, it.id) }
        }
        private val ordinaryScanner = FakeFileScanExecutor(inventory, clock)
        private var failedFinalOnce = false
        private val scanner = object : FileScanExecutor {
            override suspend fun execute(request: FileScanRequest): FileScanResult {
                if (partialBaseline && request.type == ScanType.BASELINE) {
                    val outcomes = request.targets.mapIndexed { index, target ->
                        val status = if (index == 0) TargetScanStatus.COMPLETE else TargetScanStatus.UNAVAILABLE
                        TargetScanOutcome(target.id, status, 0, 0,
                            if (status == TargetScanStatus.COMPLETE) null else "Provider unavailable")
                    }
                    val ended = maxOf(clock(), request.requestedAtEpochMillis + 1)
                    return FileScanResult(ScanRun(request.scanRunId, request.sessionId, request.type,
                        ScanStatus.PARTIAL, request.requestedAtEpochMillis, request.requestedAtEpochMillis, ended,
                        request.targets.map { it.id }, outcomes, 0, 0, "One target unavailable"), emptyList())
                        .also { inventory.saveScanResult(it) }
                }
                if (failFirstFinal && request.type == ScanType.FINAL && !failedFinalOnce) {
                    failedFinalOnce = true
                    throw IllegalStateException("Injected final scan failure")
                }
                return ordinaryScanner.execute(request)
            }
        }
        private val checkpoints = FakeCollectorCheckpointRepository(store)
        private val usage = UsageCollector(object : UsageEventSource {
            override fun queryEvents(fromInclusive: Long, toExclusive: Long) = emptyList<RawUsageEvent>()
        }, UsageAccessProbe { true }, activity, checkpoints, sessions, evidence, clock, newId)
        val runner = SessionRunner(modes, sessions, inventory, scanner, usage, evidence,
            com.alpha.repairaudit.monitoring.files.FileChangeDetectionEngine(), SessionScanGate(), clock, newId)
        private val baseline = SessionBaselineCapturer(sessions, capabilities,
            DeviceInfoSource { DeviceInfo("Test", "Model", "14", 34, "1.0") }, clock)
        private val controller = DefaultMonitoringController(modes, sessions, inventory, scanner,
            capabilities, evidence, clock, newId, Scheduler(), FakeStandbySettingsRepository(store),
            FakeStandbyRunRepository(store), SessionJobs(), baseline, runner)
        val reports = FakeReportDataProvider(store, activity, inventory, evidence, usb, sessions)
        private val completion = SessionCompletionService(
            modes, sessions, inventory, activity, usb, evidence, reports, controller, clock)
        val integrity = IntegrityService(sessions, inventory, activity, usb, evidence, chains, signer, clock)
        private val verifier = ChainVerifier(chains, evidence, signer)
        val flow = RepairSessionFlowService(controller, completion, integrity, verifier, sessions)

        fun coordinator() = com.alpha.repairaudit.reporting.SessionCompletionCoordinator(
            controller, modes, sessions, inventory, reports,
            com.alpha.repairaudit.monitoring.files.FinalScanCoordinator(
                modes, sessions, inventory, object : FileScanExecutor {
                    override suspend fun execute(request: FileScanRequest): FileScanResult =
                        throw AssertionError("The UI must use the shared session runner")
                }, evidenceRepository = evidence, clock = clock),
            clock = clock, sessionFlow = flow)

        val modeState get() = runBlocking { modes.getModeState() }

        suspend fun completeSession(): RepairSession {
            val session = requireNotNull((flow.start(request()).command as MonitoringCommandResult.Success).session)
            flow.end(session.id)
            flow.complete(session.id)
            return requireNotNull(sessions.getSession(session.id))
        }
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
        private const val BASE = Fixtures.REFERENCE_TIME
        private val TARGETS = listOf(
            ScanTarget("target-a", ScanTargetType.SAF_FOLDER, "A", "content://test/tree/a"),
            ScanTarget("target-b", ScanTargetType.SAF_FOLDER, "B", "content://test/tree/b"))

        private fun request() = StartRepairSessionRequest(Fixtures.watchedApps, TARGETS, 30L)
    }
}
