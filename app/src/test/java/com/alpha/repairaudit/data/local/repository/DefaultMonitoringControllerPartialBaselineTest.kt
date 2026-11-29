package com.alpha.repairaudit.data.local.repository

import com.alpha.repairaudit.core.analysis.FileComparisonEngine
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.*
import com.alpha.repairaudit.fake.*
import com.alpha.repairaudit.fixtures.RepairAuditFixtures as Fixtures
import com.alpha.repairaudit.monitoring.background.SessionRunner
import com.alpha.repairaudit.monitoring.background.SessionScanGate
import com.alpha.repairaudit.monitoring.mode.SessionScheduler
import com.alpha.repairaudit.monitoring.mode.StandbyScheduler
import com.alpha.repairaudit.monitoring.usage.*
import com.alpha.repairaudit.platform.device.DeviceInfo
import com.alpha.repairaudit.platform.device.DeviceInfoSource
import com.alpha.repairaudit.platform.device.SessionBaselineCapturer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DefaultMonitoringControllerPartialBaselineTest {
    @Test fun acceptsPartialBaselineAndSchedulesCollectionOnly() = runBlocking<Unit> {
        val h = Harness()
        val baseline = h.baseline()
        val result = h.controller().acceptPartialBaselineAfterOwnerConfirmation(SID, true)
            as MonitoringCommandResult.Success
        val session = requireNotNull(result.session)
        assertEquals(SessionStatus.ACTIVE, session.status)
        assertEquals(baseline.id, session.baselineScanId)
        assertEquals(BASE, session.partialBaselineAcceptedAtEpochMillis)
        assertEquals(OperatingMode.FULL_REPAIR_SESSION, result.modeState.mode)
        assertEquals(SID, result.modeState.sessionId)
        assertEquals(listOf<Long?>(null), h.scheduler.scheduled)
        assertTrue(h.evidence.getMonitoringGaps(RecordScope.Session(SID)).isEmpty())
        assertTrue(h.evidence.getMonitoringHealth(RecordScope.Session(SID)).isEmpty())
    }

    @Test fun refusingAcceptanceConfirmationPreservesPreparingAndSchedulesNothing() = runBlocking<Unit> {
        val h = Harness()
        h.baseline()
        val before = h.store.state.value
        val result = h.controller().acceptPartialBaselineAfterOwnerConfirmation(SID, false)
        assertRejected(result, MonitoringRejectionReason.INVALID_SESSION_STATE)
        assertEquals("Owner confirmation is required to accept an incomplete baseline.",
            (result as MonitoringCommandResult.Rejected).message)
        assertEquals(before, h.store.state.value)
        assertTrue(h.scheduler.scheduled.isEmpty())
    }

    @Test fun rejectsMissingNonPartialAndEntirelyUnscannedBaselines() = runBlocking<Unit> {
        val cases = listOf(
            null to "missing",
            ScanStatus.COMPLETED to "not PARTIAL",
            ScanStatus.FAILED to "not PARTIAL",
            ScanStatus.PARTIAL to "fully scanned")
        for ((status, message) in cases) {
            val h = Harness()
            if (status != null) h.baseline(status, completeTarget = status != ScanStatus.PARTIAL)
            val before = h.store.state.value
            val result = h.controller().acceptPartialBaselineAfterOwnerConfirmation(SID, true)
            assertRejected(result, MonitoringRejectionReason.INVALID_SESSION_STATE)
            assertTrue(requireNotNull((result as MonitoringCommandResult.Rejected).message).contains(message))
            assertEquals(before, h.store.state.value)
            assertTrue(h.scheduler.scheduled.isEmpty())
        }
    }

    @Test fun rejectsAcceptanceForActiveSessionWrongModeWrongSessionAndMissingSession() = runBlocking<Unit> {
        val active = Harness()
        active.makeActive()
        assertRejected(active.controller().acceptPartialBaselineAfterOwnerConfirmation(SID, true),
            MonitoringRejectionReason.INVALID_SESSION_STATE)
        val inactive = Harness(mode = OperatingMode.INACTIVE)
        inactive.baseline()
        assertRejected(inactive.controller().acceptPartialBaselineAfterOwnerConfirmation(SID, true),
            MonitoringRejectionReason.NO_ACTIVE_FULL_SESSION)
        val wrongSession = Harness(modeSessionId = "other")
        wrongSession.baseline()
        assertRejected(wrongSession.controller().acceptPartialBaselineAfterOwnerConfirmation(SID, true),
            MonitoringRejectionReason.NO_ACTIVE_FULL_SESSION)
        val missing = Harness(modeSessionId = "missing")
        assertRejected(missing.controller().acceptPartialBaselineAfterOwnerConfirmation("missing", true),
            MonitoringRejectionReason.INVALID_SESSION_STATE)
        listOf(active, inactive, wrongSession, missing).forEach { assertTrue(it.scheduler.scheduled.isEmpty()) }
    }

    @Test fun acceptanceTimestampCannotBeChangedOrCleared() = runBlocking<Unit> {
        val h = Harness()
        h.baseline()
        h.controller().acceptPartialBaselineAfterOwnerConfirmation(SID, true)
        val active = requireNotNull(h.sessions.getSession(SID))
        for (timestamp in listOf(null, BASE + 1L)) {
            expectFailure<IllegalArgumentException> {
                h.sessions.updateSession(SID, SessionStatus.ACTIVE,
                    active.copy(status = SessionStatus.INTERRUPTED, partialBaselineAcceptedAtEpochMillis = timestamp))
            }
            assertEquals(active, h.sessions.getSession(SID))
        }
        assertTrue(h.sessions.updateSession(SID, SessionStatus.ACTIVE,
            active.copy(status = SessionStatus.INTERRUPTED)))
        assertEquals(BASE, h.sessions.getSession(SID)?.partialBaselineAcceptedAtEpochMillis)
    }

    @Test fun acceptanceTimestampCanOnlyBeIntroducedOnPreparingToReady() = runBlocking<Unit> {
        val h = Harness()
        val baseline = h.baseline(ScanStatus.COMPLETED)
        val preparing = requireNotNull(h.sessions.getSession(SID))
        expectFailure<IllegalArgumentException> {
            h.sessions.updateSession(SID, SessionStatus.PREPARING,
                preparing.copy(status = SessionStatus.FAILED, baselineScanId = baseline.id,
                    partialBaselineAcceptedAtEpochMillis = BASE, endedAtEpochMillis = BASE, failureReason = "Failed"))
        }
        val ready = preparing.copy(status = SessionStatus.READY, baselineScanId = baseline.id)
        assertTrue(h.sessions.updateSession(SID, SessionStatus.PREPARING, ready))
        expectFailure<IllegalArgumentException> {
            h.sessions.updateSession(SID, SessionStatus.READY,
                ready.copy(status = SessionStatus.ACTIVE, partialBaselineAcceptedAtEpochMillis = BASE))
        }
        val active = ready.copy(status = SessionStatus.ACTIVE)
        assertTrue(h.sessions.updateSession(SID, SessionStatus.READY, active))
        expectFailure<IllegalArgumentException> {
            h.sessions.updateSession(SID, SessionStatus.ACTIVE,
                active.copy(status = SessionStatus.INTERRUPTED, partialBaselineAcceptedAtEpochMillis = BASE))
        }
    }

    @Test fun acceptanceTimestampRequiresBaselineAndCannotPredateCreation() = runBlocking<Unit> {
        val h = Harness()
        val session = requireNotNull(h.sessions.getSession(SID))
        expectFailure<IllegalArgumentException> { session.copy(partialBaselineAcceptedAtEpochMillis = BASE) }
        expectFailure<IllegalArgumentException> {
            session.copy(baselineScanId = "baseline", partialBaselineAcceptedAtEpochMillis = session.createdAtEpochMillis - 1L)
        }
        assertNull(session.partialBaselineAcceptedAtEpochMillis)
    }

    @Test fun resumesAcceptedPartialSessionWithoutAddingGapOrHealth() = runBlocking<Unit> {
        val h = Harness()
        h.baseline()
        val controller = h.controller()
        controller.acceptPartialBaselineAfterOwnerConfirmation(SID, true)
        controller.recover(RecoveryTrigger.PROCESS_RESTART)
        val scope = RecordScope.Session(SID)
        val gaps = h.evidence.getMonitoringGaps(scope)
        val health = h.evidence.getMonitoringHealth(scope)
        assertEquals(1, gaps.size)
        h.scheduler.scheduled.clear()
        val result = controller.resumeInterruptedSession(SID, true) as MonitoringCommandResult.Success
        assertEquals(SessionStatus.ACTIVE, result.session?.status)
        assertEquals(BASE, result.session?.partialBaselineAcceptedAtEpochMillis)
        assertEquals(listOf<Long?>(null), h.scheduler.scheduled)
        assertEquals(gaps, h.evidence.getMonitoringGaps(scope))
        assertEquals(health, h.evidence.getMonitoringHealth(scope))
    }

    @Test fun rejectsResumeWithoutConfirmationFromWrongStatusOrWithoutBaseline() = runBlocking<Unit> {
        val interrupted = Harness()
        interrupted.makeActive()
        interrupted.controller().recover(RecoveryTrigger.PROCESS_RESTART)
        val before = interrupted.store.state.value
        assertRejected(interrupted.controller().resumeInterruptedSession(SID, false),
            MonitoringRejectionReason.INVALID_SESSION_STATE)
        assertEquals(before, interrupted.store.state.value)
        for (status in listOf(SessionStatus.ACTIVE, SessionStatus.READY)) {
            val h = Harness()
            h.makeReady()
            if (status == SessionStatus.ACTIVE) {
                val ready = requireNotNull(h.sessions.getSession(SID))
                assertTrue(h.sessions.updateSession(SID, SessionStatus.READY, ready.copy(status = status)))
            }
            assertRejected(h.controller().resumeInterruptedSession(SID, true),
                MonitoringRejectionReason.INVALID_SESSION_STATE)
            assertEquals(status, h.sessions.getSession(SID)?.status)
            assertTrue(h.scheduler.scheduled.isEmpty())
        }
        val missingBaseline = Harness(interruptedWithoutBaseline = true)
        assertRejected(missingBaseline.controller().resumeInterruptedSession(SID, true),
            MonitoringRejectionReason.INVALID_SESSION_STATE)
        assertEquals(SessionStatus.INTERRUPTED, missingBaseline.sessions.getSession(SID)?.status)
        assertTrue(missingBaseline.scheduler.scheduled.isEmpty())
    }

    @Test fun rejectsResumeWithWrongModeOrMissingSession() = runBlocking<Unit> {
        val inactive = Harness(mode = OperatingMode.INACTIVE)
        assertRejected(inactive.controller().resumeInterruptedSession(SID, true),
            MonitoringRejectionReason.NO_ACTIVE_FULL_SESSION)
        val missing = Harness(modeSessionId = "missing")
        assertRejected(missing.controller().resumeInterruptedSession("missing", true),
            MonitoringRejectionReason.INVALID_SESSION_STATE)
    }

    @Test fun concurrentAcceptanceAndResumeReturnRejectionsWithoutScheduling() = runBlocking<Unit> {
        for (failedTransition in listOf(SessionStatus.PREPARING, SessionStatus.READY)) {
            val h = Harness()
            h.baseline()
            val repository = object : SessionRepository by h.sessions {
                override suspend fun updateSession(sessionId: String, expectedStatus: SessionStatus, updated: RepairSession) =
                    if (expectedStatus == failedTransition) false else h.sessions.updateSession(sessionId, expectedStatus, updated)
            }
            val result = h.controller(repository).acceptPartialBaselineAfterOwnerConfirmation(SID, true)
            assertRejected(result, MonitoringRejectionReason.INVALID_SESSION_STATE)
            assertFalse((result as MonitoringCommandResult.Rejected).message.isNullOrBlank())
            assertTrue(h.scheduler.scheduled.isEmpty())
            assertEquals(failedTransition, h.sessions.getSession(SID)?.status)
        }
        val h = Harness()
        h.makeActive()
        h.controller().recover(RecoveryTrigger.PROCESS_RESTART)
        val repository = object : SessionRepository by h.sessions {
            override suspend fun updateSession(sessionId: String, expectedStatus: SessionStatus, updated: RepairSession) = false
        }
        assertRejected(h.controller(repository).resumeInterruptedSession(SID, true),
            MonitoringRejectionReason.INVALID_SESSION_STATE)
        assertEquals(SessionStatus.INTERRUPTED, h.sessions.getSession(SID)?.status)
        assertTrue(h.scheduler.scheduled.isEmpty())
    }

    @Test fun freshReadsPreserveReferencesWrittenBetweenTransitions() = runBlocking<Unit> {
        val h = Harness()
        h.baseline()
        val device = DeviceObservation("device-$SID", SID, "Maker", "Model", "14", 34, "1.0", BASE)
        val snapshot = PermissionSnapshot("permissions-$SID", SID, BASE, emptyList())
        val inventory = object : FileInventoryRepository by h.inventory {
            override suspend fun getBaselineScan(sessionId: String): ScanRun? {
                val run = h.inventory.getBaselineScan(sessionId)
                h.sessions.saveDeviceObservation(device)
                return run
            }
        }
        val repository = object : SessionRepository by h.sessions {
            override suspend fun updateSession(sessionId: String, expectedStatus: SessionStatus, updated: RepairSession): Boolean {
                val changed = h.sessions.updateSession(sessionId, expectedStatus, updated)
                if (changed && expectedStatus == SessionStatus.PREPARING) h.sessions.savePermissionSnapshot(snapshot)
                return changed
            }
        }
        val result = h.controller(repository, inventory).acceptPartialBaselineAfterOwnerConfirmation(SID, true)
            as MonitoringCommandResult.Success
        assertEquals(device.id, result.session?.deviceObservationId)
        assertEquals(snapshot.id, result.session?.initialPermissionSnapshotId)
        assertEquals(SessionStatus.ACTIVE, result.session?.status)
    }

    @Test fun processRestartInterruptsActiveSessionAndRecordsExactlyOneGap() = runBlocking<Unit> {
        val h = Harness()
        h.makeActive()
        val result = h.controller().recover(RecoveryTrigger.PROCESS_RESTART)
        assertEquals(SessionStatus.INTERRUPTED, h.sessions.getSession(SID)?.status)
        assertEquals(MonitoringStatus.MANUAL_RESUME_REQUIRED, result.status)
        val gap = h.evidence.getMonitoringGaps(RecordScope.Session(SID)).single()
        assertEquals(listOf(gap.id), result.gapIds)
        assertEquals(GapReason.PROCESS_RESTART, gap.reason)
        assertEquals(GapIntervalKnowledge.UNKNOWN, gap.intervalKnowledge)
        assertTrue(h.scheduler.scheduled.isEmpty())
        assertTrue(h.scheduler.cancelCount > 0)
    }

    @Test fun fakeControllerMirrorsAcceptanceAndResumeWithoutScheduling() = runBlocking<Unit> {
        val h = Harness()
        h.baseline()
        val controller = FakeMonitoringController(h.store, h.modes, h.sessions, h.inventory,
            h.scanner, h.capabilities, h.evidence, h.clock)
        assertRejected(controller.acceptPartialBaselineAfterOwnerConfirmation(SID, false),
            MonitoringRejectionReason.INVALID_SESSION_STATE)
        val accepted = controller.acceptPartialBaselineAfterOwnerConfirmation(SID, true) as MonitoringCommandResult.Success
        val active = requireNotNull(accepted.session)
        assertEquals(SessionStatus.ACTIVE, active.status)
        assertNotNull(active.partialBaselineAcceptedAtEpochMillis)
        assertTrue(h.sessions.updateSession(SID, SessionStatus.ACTIVE, active.copy(status = SessionStatus.INTERRUPTED)))
        assertRejected(controller.resumeInterruptedSession(SID, false), MonitoringRejectionReason.INVALID_SESSION_STATE)
        val resumed = controller.resumeInterruptedSession(SID, true) as MonitoringCommandResult.Success
        assertEquals(SessionStatus.ACTIVE, resumed.session?.status)
        assertEquals(active.partialBaselineAcceptedAtEpochMillis, resumed.session?.partialBaselineAcceptedAtEpochMillis)
        assertTrue(h.scheduler.scheduled.isEmpty())
    }

    private class RecordingScheduler : SessionScheduler {
        val scheduled = mutableListOf<Long?>()
        var cancelCount = 0
        override fun schedule(scanIntervalMinutes: Long?) { scheduled += scanIntervalMinutes }
        override fun cancel() { cancelCount++ }
    }

    private class Harness(
        mode: OperatingMode = OperatingMode.FULL_REPAIR_SESSION,
        modeSessionId: String = SID,
        interruptedWithoutBaseline: Boolean = false
    ) {
        private val initial = RepairSession(SID,
            if (interruptedWithoutBaseline) SessionStatus.INTERRUPTED else SessionStatus.PREPARING,
            BASE - 100L, BASE - 90L, null,
            MonitoringConfiguration(Fixtures.watchedApps, TARGETS, null, false))
        val store = FakeStore(FakeState(
            modeState = OperatingModeState(mode, if (mode == OperatingMode.FULL_REPAIR_SESSION) modeSessionId else null, BASE - 100L),
            sessions = if (interruptedWithoutBaseline) mapOf(SID to initial) else emptyMap()))
        val modes = FakeOperatingModeRepository(store)
        val sessions = FakeSessionRepository(store)
        val inventory = FakeFileInventoryRepository(store)
        val evidence = FakeEvidenceRepository(store)
        private val activity = FakeAppActivityRepository(store)
        private val checkpoints = FakeCollectorCheckpointRepository(store)
        private val settings = FakeStandbySettingsRepository(store)
        private val standbyRuns = FakeStandbyRunRepository(store)
        val scheduler = RecordingScheduler()
        private var now = BASE
        private var nextId = 0
        val clock = { now++ }
        private val newId = { "partial-${nextId++}" }
        val capabilities = FakeCapabilityChecker(clock)
        val scanner = FakeFileScanExecutor(inventory, clock)
        init {
            runBlocking {
                if (!interruptedWithoutBaseline) sessions.createSession(initial)
                inventory.replaceScanTargets(TARGETS)
            }
        }

        fun controller(repository: SessionRepository = sessions, selectedInventory: FileInventoryRepository = inventory): DefaultMonitoringController {
            val usage = UsageCollector(object : UsageEventSource {
                override fun queryEvents(fromInclusive: Long, toExclusive: Long) = emptyList<RawUsageEvent>()
            }, UsageAccessProbe { true }, activity, checkpoints, repository, evidence, clock, newId)
            val baseline = SessionBaselineCapturer(repository, capabilities,
                DeviceInfoSource { DeviceInfo("Test", "Model", "14", 34, "1.0") }, clock)
            return DefaultMonitoringController(modes, repository, selectedInventory, scanner, capabilities,
                evidence, clock, newId, object : StandbyScheduler {
                    override fun schedule(intervalMinutes: Long) {}
                    override fun cancel() {}
                }, settings, standbyRuns, scheduler, baseline,
                SessionRunner(modes, repository, selectedInventory, scanner, usage, evidence,
                    FileComparisonEngine(), SessionScanGate(), clock, newId))
        }

        suspend fun baseline(status: ScanStatus = ScanStatus.PARTIAL, completeTarget: Boolean = true): ScanRun {
            val outcomes = TARGETS.mapIndexed { index, target ->
                val state = when {
                    status == ScanStatus.COMPLETED -> TargetScanStatus.COMPLETE
                    status == ScanStatus.FAILED -> TargetScanStatus.FAILED
                    index == 0 && completeTarget -> TargetScanStatus.COMPLETE
                    else -> TargetScanStatus.UNAVAILABLE
                }
                TargetScanOutcome(target.id, state, 0, 0, if (state == TargetScanStatus.COMPLETE) null else "Target unavailable")
            }
            val run = ScanRun("baseline-$SID", SID, ScanType.BASELINE, status,
                BASE - 50L, BASE - 49L, BASE - 40L, TARGETS.map { it.id }, outcomes, 0, 0,
                if (status == ScanStatus.COMPLETED) null else "Incomplete baseline")
            inventory.saveScanResult(FileScanResult(run, emptyList()))
            return run
        }

        suspend fun makeReady() {
            val baseline = baseline(ScanStatus.COMPLETED)
            val preparing = requireNotNull(sessions.getSession(SID))
            assertTrue(sessions.updateSession(SID, SessionStatus.PREPARING,
                preparing.copy(status = SessionStatus.READY, baselineScanId = baseline.id)))
        }

        suspend fun makeActive() {
            makeReady()
            val ready = requireNotNull(sessions.getSession(SID))
            assertTrue(sessions.updateSession(SID, SessionStatus.READY, ready.copy(status = SessionStatus.ACTIVE)))
        }
    }

    private fun assertRejected(result: MonitoringCommandResult, reason: MonitoringRejectionReason) {
        assertTrue(result.toString(), result is MonitoringCommandResult.Rejected)
        assertEquals(reason, (result as MonitoringCommandResult.Rejected).reason)
    }

    private suspend inline fun <reified T : Throwable> expectFailure(block: suspend () -> Unit): T {
        try { block() } catch (failure: Throwable) {
            if (failure is T) return failure
            throw failure
        }
        throw AssertionError("Expected ${T::class.java.simpleName}")
    }

    companion object {
        private const val SID = Fixtures.SESSION_ID
        private const val BASE = Fixtures.REFERENCE_TIME
        private val TARGETS = listOf(
            ScanTarget("target-a", ScanTargetType.SAF_FOLDER, "A", "content://test/tree/a"),
            ScanTarget("target-b", ScanTargetType.SAF_FOLDER, "B", "content://test/tree/b"))
    }
}
