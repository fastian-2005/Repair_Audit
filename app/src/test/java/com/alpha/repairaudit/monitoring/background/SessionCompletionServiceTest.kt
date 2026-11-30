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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SessionCompletionServiceTest {
    @Test fun fullFlowSavesSummaryCompletesSessionAndRestoresBothModes() = runBlocking<Unit> {
        for (standby in listOf(false, true)) {
            val h = Harness(standbyInitially = standby)
            val session = h.startAndEnd()
            val result = h.service().completeSessionWithReport(session.id) as MonitoringCommandResult.Success
            val summary = requireNotNull(h.reports.getReportSummary(session.id))
            assertEquals(SessionStatus.COMPLETED, result.session?.status)
            assertEquals(summary.id, result.session?.reportId)
            assertEquals(summary.finalScanId, result.session?.finalScanId)
            assertEquals(ReportCoverage.COMPLETE_SELECTED_SCOPE, summary.coverage)
            assertEquals(if (standby) OperatingMode.LIGHTWEIGHT_STANDBY else OperatingMode.INACTIVE, result.modeState.mode)
            assertNull(result.modeState.sessionId)
            assertEquals(result.session, h.sessions.getSession(session.id))
            assertEquals(1, h.store.state.value.summaries.size)
            assertTrue(h.sessionScheduler.cancelCount > 0)
            if (standby) assertEquals(listOf(30L), h.standbyScheduler.scheduled)
            else assertTrue(h.standbyScheduler.scheduled.isEmpty())
        }
    }

    @Test fun disablingStandbyDuringSessionRestoresInactive() = runBlocking<Unit> {
        val h = Harness(standbyInitially = true)
        val session = h.startActive()
        h.modes.setStandbyEnabled(false)
        h.controller.endFullRepairSession(session.id)
        val result = h.service().completeSessionWithReport(session.id) as MonitoringCommandResult.Success
        assertEquals(OperatingMode.INACTIVE, result.modeState.mode)
        assertTrue(h.standbyScheduler.scheduled.isEmpty())
    }

    @Test fun activeSessionIsRejectedWithoutSavingAnything() = runBlocking<Unit> {
        val h = Harness()
        val session = h.startActive()
        val before = h.store.state.value
        assertRejected(h.service().completeSessionWithReport(session.id), MonitoringRejectionReason.INVALID_SESSION_STATE)
        assertEquals(before, h.store.state.value)
        assertNull(h.reports.getReportSummary(session.id))
    }

    @Test fun wrongModeAndWrongSessionIdUseNoActiveFullSession() = runBlocking<Unit> {
        val h = Harness()
        val session = h.startAndEnd()
        assertRejected(h.service().completeSessionWithReport("other"), MonitoringRejectionReason.NO_ACTIVE_FULL_SESSION)
        assertTrue(h.modes.updateOperatingMode(OperatingMode.FULL_REPAIR_SESSION, session.id,
            OperatingMode.INACTIVE, null, h.clock()))
        assertRejected(h.service().completeSessionWithReport(session.id), MonitoringRejectionReason.NO_ACTIVE_FULL_SESSION)
        assertTrue(h.store.state.value.summaries.isEmpty())
    }

    @Test fun matchingFullModeWithMissingSessionIsRejectedAsInvalidState() = runBlocking<Unit> {
        val h = Harness()
        assertTrue(h.modes.updateOperatingMode(OperatingMode.INACTIVE, null, OperatingMode.FULL_REPAIR_SESSION,
            "missing", h.clock()))
        assertRejected(h.service().completeSessionWithReport("missing"), MonitoringRejectionReason.INVALID_SESSION_STATE)
        assertTrue(h.store.state.value.summaries.isEmpty())
    }

    @Test fun onlyFailedFinalRunIsRejectedWithTheRetryMessage() = runBlocking<Unit> {
        val h = Harness(failFinal = true)
        val session = h.startAndEnd()
        assertEquals(listOf(ScanStatus.FAILED),
            h.inventory.getScans(session.id).filter { it.type == ScanType.FINAL }.map { it.status })
        val result = h.service().completeSessionWithReport(session.id)
        assertRejected(result, MonitoringRejectionReason.INVALID_SESSION_STATE)
        assertEquals(RETRY_MESSAGE, (result as MonitoringCommandResult.Rejected).message)
        assertEquals(SessionStatus.AWAITING_FINAL_SCAN, h.sessions.getSession(session.id)?.status)
        assertNull(h.reports.getReportSummary(session.id))
    }

    @Test fun partialFinalCanCompleteWithPartialReportCoverage() = runBlocking<Unit> {
        val h = Harness(partialFinal = true)
        val session = h.startAndEnd()
        val result = h.service().completeSessionWithReport(session.id) as MonitoringCommandResult.Success
        val summary = requireNotNull(h.reports.getReportSummary(session.id))
        assertEquals(SessionStatus.COMPLETED, result.session?.status)
        assertEquals(ReportCoverage.PARTIAL, summary.coverage)
        assertTrue(summary.limitations.contains("Final scan did not fully cover: B."))
    }

    @Test fun partialBaselineCannotReachCompletionThroughOwnerAcceptance() = runBlocking<Unit> {
        val h = Harness(partialBaseline = true)
        val preparing = h.controller.startFullRepairSession(
            StartRepairSessionRequest(Fixtures.watchedApps, TARGETS, null)) as MonitoringCommandResult.Success
        val session = requireNotNull(preparing.session)
        assertEquals(SessionStatus.PREPARING, session.status)
        assertRejected(h.controller.acceptPartialBaselineAfterOwnerConfirmation(session.id, true),
            MonitoringRejectionReason.INVALID_SESSION_STATE)
        assertRejected(h.controller.endFullRepairSession(session.id), MonitoringRejectionReason.NO_ACTIVE_FULL_SESSION)
        assertRejected(h.service().completeSessionWithReport(session.id), MonitoringRejectionReason.NO_ACTIVE_FULL_SESSION)
        assertNull(h.reports.getReportSummary(session.id))
        assertNull(h.sessions.getSession(session.id)?.partialBaselineAcceptedAtEpochMillis)
    }

    @Test fun finalSelectionUsesRequestedTimeThenIdAndIgnoresNewerFailedRuns() = runBlocking<Unit> {
        val h = Harness()
        val session = h.startAndEnd()
        val requestedAt = h.inventory.getScans(session.id).maxOf { it.requestedAtEpochMillis } + 100L
        h.saveFinal(session.id, "final-a", requestedAt, ScanStatus.COMPLETED)
        h.saveFinal(session.id, "final-z", requestedAt, ScanStatus.PARTIAL)
        h.saveFinal(session.id, "failed-newer", requestedAt + 100L, ScanStatus.FAILED)
        h.now = requestedAt + 200L
        val result = h.service().completeSessionWithReport(session.id) as MonitoringCommandResult.Success
        assertEquals("final-z", result.session?.finalScanId)
        assertEquals("final-z", h.reports.getReportSummary(session.id)?.finalScanId)
    }

    @Test fun existingSummaryPinsItsFinalScanAndIsNeverRebuilt() = runBlocking<Unit> {
        val h = Harness()
        val session = h.startAndEnd()
        val originalFinal = h.inventory.getScans(session.id).single { it.type == ScanType.FINAL }
        val saved = h.summary(session, originalFinal.id)
        h.reports.saveReportSummary(saved)
        h.saveFinal(session.id, "newer-final", originalFinal.requestedAtEpochMillis + 100L, ScanStatus.COMPLETED)
        h.now += 1_000L
        val guarded = object : FileInventoryRepository by h.inventory {
            override suspend fun getFindings(sessionId: String): List<FileChangeFinding> =
                error("A saved summary must not reload findings")
        }
        var saves = 0
        val reports = object : ReportDataProvider by h.reports {
            override suspend fun saveReportSummary(summary: ReportSummary) { saves++; h.reports.saveReportSummary(summary) }
        }
        val result = h.service(guarded, reports).completeSessionWithReport(session.id) as MonitoringCommandResult.Success
        assertEquals(saved, h.reports.getReportSummary(session.id))
        assertEquals(saved.generatedAtEpochMillis, h.reports.getReportSummary(session.id)?.generatedAtEpochMillis)
        assertEquals(saved.id, result.session?.reportId)
        assertEquals(originalFinal.id, result.session?.finalScanId)
        assertEquals(0, saves)
    }

    @Test fun existingSummaryWithoutFinalIdUsesTheSelectedFinalRun() = runBlocking<Unit> {
        val h = Harness()
        val session = h.startAndEnd()
        val final = h.inventory.getScans(session.id).single { it.type == ScanType.FINAL }
        val saved = h.summary(session, final.id).copy(finalScanId = null, coverage = ReportCoverage.PARTIAL)
        h.reports.saveReportSummary(saved)
        val result = h.service().completeSessionWithReport(session.id) as MonitoringCommandResult.Success
        assertEquals(final.id, result.session?.finalScanId)
        assertEquals(saved, h.reports.getReportSummary(session.id))
    }

    @Test fun failureBeforeCompletionCommitLeavesSummaryForRetry() = runBlocking<Unit> {
        val h = Harness()
        val session = h.startAndEnd()
        h.failBeforeCommit = true
        expectFailure<IllegalStateException> { h.service().completeSessionWithReport(session.id) }
        val saved = requireNotNull(h.reports.getReportSummary(session.id))
        assertEquals(SessionStatus.AWAITING_FINAL_SCAN, h.sessions.getSession(session.id)?.status)
        assertEquals(OperatingMode.FULL_REPAIR_SESSION, h.modes.getModeState().mode)
        h.now += 1_000L
        val result = h.service().completeSessionWithReport(session.id) as MonitoringCommandResult.Success
        assertEquals(SessionStatus.COMPLETED, result.session?.status)
        assertEquals(saved, h.reports.getReportSummary(session.id))
        assertEquals(saved.id, result.session?.reportId)
    }

    @Test fun failureAfterCompletionCommitRequiresControllerRecovery() = runBlocking<Unit> {
        val h = Harness()
        val session = h.startAndEnd()
        h.failModeRestore = true
        expectFailure<IllegalStateException> { h.service().completeSessionWithReport(session.id) }
        val saved = requireNotNull(h.reports.getReportSummary(session.id))
        assertEquals(SessionStatus.COMPLETED, h.sessions.getSession(session.id)?.status)
        assertEquals(OperatingMode.FULL_REPAIR_SESSION, h.modes.getModeState().mode)
        assertRejected(h.service().completeSessionWithReport(session.id), MonitoringRejectionReason.INVALID_SESSION_STATE)
        h.controller.recover(RecoveryTrigger.MANUAL)
        assertEquals(OperatingMode.INACTIVE, h.modes.getModeState().mode)
        assertEquals(saved, h.reports.getReportSummary(session.id))
    }

    @Test fun secondCallAfterCompletionIsRejectedByTheModeFirstPrecondition() = runBlocking<Unit> {
        val h = Harness()
        val session = h.startAndEnd()
        h.service().completeSessionWithReport(session.id)
        val before = h.store.state.value
        assertRejected(h.service().completeSessionWithReport(session.id), MonitoringRejectionReason.NO_ACTIVE_FULL_SESSION)
        assertEquals(before, h.store.state.value)
    }

    @Test fun reportCompletionLoadsMetadataAndSourcesWithoutLoadingFileItems() = runBlocking<Unit> {
        val h = Harness()
        val session = h.startAndEnd()
        val inventory = object : FileInventoryRepository by h.inventory {
            override suspend fun getFileItems(scanRunId: String): List<FileScanItem> = error("File items must not be loaded")
            override suspend fun getSessionFileItems(sessionId: String): List<FileScanItem> = error("File items must not be loaded")
            override suspend fun getFileItem(id: String): FileScanItem? = error("File items must not be loaded")
            override suspend fun getScanResult(scanRunId: String): FileScanResult? = error("Scan inventories must not be loaded")
        }
        val reports = object : ReportDataProvider by h.reports {
            override suspend fun getReportData(sessionId: String): ReportData? = error("Aggregate report data loads file items")
        }
        val result = h.service(inventory, reports).completeSessionWithReport(session.id)
        assertTrue(result.toString(), result is MonitoringCommandResult.Success)
    }

    @Test fun repositoryFailureAndCancellationPropagateWithoutCompletingSession() = runBlocking<Unit> {
        val h = Harness()
        val session = h.startAndEnd()
        val failure = IllegalStateException("Report persistence failed")
        val failingReports = object : ReportDataProvider by h.reports {
            override suspend fun saveReportSummary(summary: ReportSummary) { throw failure }
        }
        assertSame(failure, expectFailure<IllegalStateException> {
            h.service(reportProvider = failingReports).completeSessionWithReport(session.id)
        })
        val cancellation = CancellationException("Cancelled")
        val cancellingReports = object : ReportDataProvider by h.reports {
            override suspend fun saveReportSummary(summary: ReportSummary) { throw cancellation }
        }
        assertSame(cancellation, expectFailure<CancellationException> {
            h.service(reportProvider = cancellingReports).completeSessionWithReport(session.id)
        })
        assertEquals(SessionStatus.AWAITING_FINAL_SCAN, h.sessions.getSession(session.id)?.status)
        assertNull(h.reports.getReportSummary(session.id))
    }

    @Test fun completionTimeNeverPrecedesTheFinalScanRequest() = runBlocking<Unit> {
        val h = Harness()
        val session = h.startAndEnd()
        val requestedAt = requireNotNull(session.finalScanRequestedAtEpochMillis)
        h.now = requestedAt - 1L
        val result = h.service().completeSessionWithReport(session.id) as MonitoringCommandResult.Success
        assertEquals(requestedAt, result.session?.endedAtEpochMillis)
    }

    @Test fun fakeCompletionMirrorsFullFlowAndBothModeRestorationsWithoutScheduling() = runBlocking<Unit> {
        for (standby in listOf(false, true)) {
            val h = Harness(standbyInitially = standby)
            val session = h.startAndEnd()
            val beforeStandby = h.standbyScheduler.cancelCount to h.standbyScheduler.scheduled.toList()
            val beforeSession = h.sessionScheduler.cancelCount to h.sessionScheduler.scheduled.toList()
            val result = h.fake().completeSessionWithReport(session.id) as MonitoringCommandResult.Success
            val summary = requireNotNull(h.reports.getReportSummary(session.id))
            assertEquals(SessionStatus.COMPLETED, result.session?.status)
            assertEquals(summary.id, result.session?.reportId)
            assertEquals(if (standby) OperatingMode.LIGHTWEIGHT_STANDBY else OperatingMode.INACTIVE, result.modeState.mode)
            assertEquals(beforeStandby, h.standbyScheduler.cancelCount to h.standbyScheduler.scheduled.toList())
            assertEquals(beforeSession, h.sessionScheduler.cancelCount to h.sessionScheduler.scheduled.toList())
        }
    }

    @Test fun fakeCompletionRejectsActiveSessionWithoutSaving() = runBlocking<Unit> {
        val h = Harness()
        val session = h.startActive()
        assertRejected(h.fake().completeSessionWithReport(session.id), MonitoringRejectionReason.INVALID_SESSION_STATE)
        assertNull(h.reports.getReportSummary(session.id))
    }

    @Test fun fakeCompletionRejectsOnlyFailedFinalRunsWithTheSameMessage() = runBlocking<Unit> {
        val h = Harness(failFinal = true)
        val session = h.startAndEnd()
        val result = h.fake().completeSessionWithReport(session.id)
        assertRejected(result, MonitoringRejectionReason.INVALID_SESSION_STATE)
        assertEquals(RETRY_MESSAGE, (result as MonitoringCommandResult.Rejected).message)
        assertNull(h.reports.getReportSummary(session.id))
    }

    private class RecordingStandby : StandbyScheduler {
        val scheduled = mutableListOf<Long>()
        var cancelCount = 0
        override fun schedule(intervalMinutes: Long) { scheduled += intervalMinutes }
        override fun cancel() { cancelCount++ }
    }

    private class RecordingSession : SessionScheduler {
        val scheduled = mutableListOf<Long?>()
        var cancelCount = 0
        override fun schedule(scanIntervalMinutes: Long?) { scheduled += scanIntervalMinutes }
        override fun cancel() { cancelCount++ }
    }

    private class Harness(
        standbyInitially: Boolean = false,
        private val partialBaseline: Boolean = false,
        private val partialFinal: Boolean = false,
        private val failFinal: Boolean = false
    ) {
        val store = FakeStore(FakeState(
            modeState = OperatingModeState(if (standbyInitially) OperatingMode.LIGHTWEIGHT_STANDBY else OperatingMode.INACTIVE,
                null, BASE), standbyEnabled = standbyInitially))
        private val modeRecords = FakeOperatingModeRepository(store)
        private val sessionRecords = FakeSessionRepository(store)
        var failBeforeCommit = false
        var failModeRestore = false
        val modes = object : OperatingModeRepository by modeRecords {
            override suspend fun updateOperatingMode(
                expectedMode: OperatingMode, expectedSessionId: String?, newMode: OperatingMode,
                newSessionId: String?, updatedAtEpochMillis: Long
            ): Boolean {
                if (failModeRestore && expectedMode == OperatingMode.FULL_REPAIR_SESSION && newMode != OperatingMode.FULL_REPAIR_SESSION) {
                    failModeRestore = false
                    return false
                }
                return modeRecords.updateOperatingMode(expectedMode, expectedSessionId, newMode, newSessionId, updatedAtEpochMillis)
            }
        }
        val sessions = object : SessionRepository by sessionRecords {
            override suspend fun completeSession(
                sessionId: String, finalScanId: String, reportId: String, endedAtEpochMillis: Long
            ): RepairSession {
                if (failBeforeCommit) { failBeforeCommit = false; throw IllegalStateException("Completion write failed") }
                return sessionRecords.completeSession(sessionId, finalScanId, reportId, endedAtEpochMillis)
            }
        }
        val inventory = FakeFileInventoryRepository(store)
        private val activity = FakeAppActivityRepository(store)
        private val usb = FakeUsbObservationRepository(store)
        private val evidence = FakeEvidenceRepository(store)
        private val checkpoints = FakeCollectorCheckpointRepository(store)
        val reports = FakeReportDataProvider(store, activity, inventory, evidence, usb, sessions)
        val standbyScheduler = RecordingStandby()
        val sessionScheduler = RecordingSession()
        var now = BASE
        private var nextId = 0
        val clock = { now++ }
        private val newId = { "completion-${nextId++}" }
        private val capabilities = FakeCapabilityChecker(clock).apply {
            setStatus(CapabilityId.USAGE_ACCESS, CapabilityStatus.GRANTED)
            TARGETS.forEach { setStatus(CapabilityId.SAF_FOLDER_ACCESS, CapabilityStatus.GRANTED, it.id) }
        }
        private val ordinaryScanner = FakeFileScanExecutor(inventory, clock)
        private val scanner = object : FileScanExecutor {
            override suspend fun execute(request: FileScanRequest): FileScanResult {
                val status = when {
                    request.type == ScanType.BASELINE && partialBaseline -> ScanStatus.PARTIAL
                    request.type == ScanType.FINAL && failFinal -> ScanStatus.FAILED
                    request.type == ScanType.FINAL && partialFinal -> ScanStatus.PARTIAL
                    else -> null
                }
                if (status == null) return ordinaryScanner.execute(request)
                val result = terminal(request.scanRunId, request.sessionId, request.type,
                    request.requestedAtEpochMillis, status, maxOf(clock(), request.requestedAtEpochMillis))
                inventory.saveScanResult(result)
                return result
            }
        }
        private val usage = UsageCollector(object : UsageEventSource {
            override fun queryEvents(fromInclusive: Long, toExclusive: Long) = emptyList<RawUsageEvent>()
        }, UsageAccessProbe { true }, activity, checkpoints, sessions, evidence, clock, newId)
        private val runner = SessionRunner(modes, sessions, inventory, scanner, usage, evidence,
            com.alpha.repairaudit.monitoring.files.FileChangeDetectionEngine(), SessionScanGate(), clock, newId)
        private val baseline = SessionBaselineCapturer(sessions, capabilities,
            DeviceInfoSource { DeviceInfo("Test", "Model", "14", 34, "1.0") }, clock)
        val controller = DefaultMonitoringController(modes, sessions, inventory, scanner, capabilities, evidence,
            clock, newId, standbyScheduler, FakeStandbySettingsRepository(store), FakeStandbyRunRepository(store),
            sessionScheduler, baseline, runner)

        fun service(selectedInventory: FileInventoryRepository = inventory, reportProvider: ReportDataProvider = reports) =
            SessionCompletionService(modes, sessions, selectedInventory, activity, usb, evidence, reportProvider, controller, clock)

        fun fake() = FakeSessionCompletion(store, modes, sessions, inventory, evidence, reports, clock)

        suspend fun startActive(): RepairSession {
            val result = controller.startFullRepairSession(StartRepairSessionRequest(Fixtures.watchedApps, TARGETS, null))
                as MonitoringCommandResult.Success
            val session = requireNotNull(result.session)
            check(session.status == SessionStatus.ACTIVE)
            return session
        }

        suspend fun startAndEnd(): RepairSession {
            val session = startActive()
            return requireNotNull((controller.endFullRepairSession(session.id) as MonitoringCommandResult.Success).session)
        }

        suspend fun saveFinal(sessionId: String, id: String, requested: Long, status: ScanStatus) {
            inventory.saveScanResult(terminal(id, sessionId, ScanType.FINAL, requested, status, requested + 1L))
        }

        fun summary(session: RepairSession, finalId: String) = ReportSummary(
            "report-${session.id}", session.id, clock(), session.configuration, session.baselineScanId, finalId,
            ReportCoverage.COMPLETE_SELECTED_SCOPE, 0, 0, 0, EvidenceClassification.entries.associateWith { 0 },
            listOf("App activity comes from Android UsageStats events; it shows which apps were in the foreground, not what happened inside them.",
                "File changes are inferred from differences between scans; they do not show who acted or when."))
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
        private const val BASE = Fixtures.REFERENCE_TIME
        private const val RETRY_MESSAGE = "Final scan has not completed; end the session again to retry."
        private const val ACCEPTANCE_LIMITATION =
            "The owner accepted an incomplete baseline; files added or changed in uncovered targets cannot be identified, and removals are not assessed while coverage is partial."
        private val TARGETS = listOf(
            ScanTarget("target-a", ScanTargetType.SAF_FOLDER, "A", "content://test/tree/a"),
            ScanTarget("target-b", ScanTargetType.SAF_FOLDER, "B", "content://test/tree/b"))

        private fun terminal(
            id: String, sessionId: String, type: ScanType, requested: Long, status: ScanStatus, started: Long
        ): FileScanResult {
            val outcomes = TARGETS.mapIndexed { index, target ->
                val targetStatus = when {
                    status == ScanStatus.COMPLETED -> TargetScanStatus.COMPLETE
                    status == ScanStatus.FAILED -> TargetScanStatus.FAILED
                    index == 0 -> TargetScanStatus.COMPLETE
                    else -> TargetScanStatus.UNAVAILABLE
                }
                TargetScanOutcome(target.id, targetStatus, 0, 0,
                    if (targetStatus == TargetScanStatus.COMPLETE) null else "Target unavailable")
            }
            return FileScanResult(ScanRun(id, sessionId, type, status, requested, started, started + 1L,
                TARGETS.map { it.id }, outcomes, 0, 0, if (status == ScanStatus.COMPLETED) null else "Incomplete scan"), emptyList())
        }
    }
}
