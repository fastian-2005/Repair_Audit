package com.alpha.repairaudit.repository

import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.MonitoringController
import com.alpha.repairaudit.fake.*
import com.alpha.repairaudit.fixtures.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class FakeRepositoryTest {
    private suspend fun provisionActiveSession(
        sessions: FakeSessionRepository, inventory: FakeFileInventoryRepository,
        id: String = RepairAuditFixtures.SESSION_ID
    ) {
        val preparing = RepairAuditFixtures.session(SessionStatus.PREPARING, id)
        sessions.createSession(preparing)
        val startedAt = RepairAuditFixtures.REFERENCE_TIME - RepairAuditFixtures.hours(2)
        val baselineId = "baseline-$id"
        val targetId = preparing.configuration.scanTargets.single().id
        val baseline = ScanRun(baselineId, id, ScanType.BASELINE, ScanStatus.COMPLETED,
            startedAt, startedAt, startedAt + 1, listOf(targetId),
            listOf(TargetScanOutcome(targetId, TargetScanStatus.COMPLETE, 0, 0)), 0, 0)
        inventory.saveScanResult(FileScanResult(baseline, emptyList()))
        val ready = preparing.copy(status = SessionStatus.READY, startedAtEpochMillis = startedAt, baselineScanId = baselineId)
        assertTrue(sessions.updateSession(id, SessionStatus.PREPARING, ready))
        assertTrue(sessions.updateSession(id, SessionStatus.READY, ready.copy(status = SessionStatus.ACTIVE)))
    }

    @Test fun scanCompletedWhenEnumerationCompleteDespiteHashFailures() = runBlocking {
        val store = FakeStore(); val sessions = FakeSessionRepository(store); val inventory = FakeFileInventoryRepository(store)
        provisionActiveSession(sessions, inventory)
        val id = "scan-test"
        val items = (0 until 100).map { i ->
            if (i < 98) RepairAuditFixtures.fileItem("item-$i", id)
            else RepairAuditFixtures.fileItem("item-$i", id, hash = null, hashStatus = FileHashStatus.READ_ERROR,
                access = FileAccessStatus.READ_ERROR)
        }
        val run = ScanRun(id, RepairAuditFixtures.SESSION_ID, ScanType.FINAL, ScanStatus.COMPLETED,
            1, 2, 3, listOf(RepairAuditFixtures.TARGET_ID),
            listOf(TargetScanOutcome(RepairAuditFixtures.TARGET_ID, TargetScanStatus.COMPLETE, 100, 98)), 100, 98)
        inventory.saveScanResult(FileScanResult(run, items))
        assertEquals(100, inventory.getFileItems(id).size)
        assertEquals(ScanStatus.COMPLETED, inventory.getScanRun(id)?.status)
    }

    @Test fun strictStandbyCutoffDoesNotDeleteSessionEvents() = runBlocking {
        val store = FakeStore(); val sessions = FakeSessionRepository(store); val inventory = FakeFileInventoryRepository(store)
        val repository = FakeAppActivityRepository(store)
        provisionActiveSession(sessions, inventory)
        val now = RepairAuditFixtures.REFERENCE_TIME
        repository.saveEvents(RepairAuditFixtures.standbyHistory(now) + RepairAuditFixtures.appEvent("session-event"))
        assertEquals(2, repository.deleteExpiredStandbyEvents(now))
        assertNotNull(repository.getEvent("session-event"))
        assertEquals(4, repository.getEvents(RecordScope.Standby).size)
    }

    @Test fun fakeSessionPreventsSecondNonterminalSession() = runBlocking {
        val store = FakeStore()
        val repository = FakeSessionRepository(store)
        repository.createSession(RepairAuditFixtures.session(SessionStatus.PREPARING))
        try {
            repository.createSession(RepairAuditFixtures.session(SessionStatus.PREPARING, "second"))
            fail("Second active session should be rejected")
        } catch (_: IllegalArgumentException) { }
    }
    @Test fun partialBaselineContinuationIsExposedThroughMonitoringControllerInterface() = runBlocking {
        val sessionId = "interface-continuation-session"
        val initialNow = RepairAuditFixtures.REFERENCE_TIME + 10L
        var now = initialNow
        val store = FakeStore(FakeState(modeState = OperatingModeState(
            OperatingMode.LIGHTWEIGHT_STANDBY, null, now), standbyEnabled = true))
        val sessions = FakeSessionRepository(store)
        val modes = FakeOperatingModeRepository(store)
        val inventory = FakeFileInventoryRepository(store)
        val evidence = FakeEvidenceRepository(store)
        val session = RepairAuditFixtures.session(SessionStatus.PREPARING, sessionId)
        sessions.createSession(session)
        val partial = ScanRun("partial-baseline-$sessionId", sessionId, ScanType.BASELINE, ScanStatus.PARTIAL,
            now, now, now + 1, listOf(RepairAuditFixtures.TARGET_ID),
            listOf(TargetScanOutcome(RepairAuditFixtures.TARGET_ID, TargetScanStatus.PARTIAL, 0, 0,
                "Enumeration was incomplete")), 0, 0, "Partial baseline")
        inventory.saveScanResult(FileScanResult(partial, emptyList()))
        val scanner = FakeFileScanExecutor(inventory) { now++ }
        val concrete = FakeMonitoringController(store, modes, sessions, inventory, scanner,
            FakeCapabilityChecker({ now++ }), evidence) { now++ }

        // The call site intentionally sees only the shared interface, not FakeMonitoringController.
        val controller: MonitoringController = concrete
        assertTrue(controller.continuePartialBaselineAfterOwnerConfirmation(sessionId, false)
            is MonitoringCommandResult.Rejected)
        assertEquals(SessionStatus.PREPARING, sessions.getSession(sessionId)?.status)

        assertTrue(controller.continuePartialBaselineAfterOwnerConfirmation(sessionId, true)
            is MonitoringCommandResult.Success)
        val updated = sessions.getSession(sessionId)
        assertEquals(SessionStatus.ACTIVE, updated?.status)
        assertEquals("baseline-retry-${initialNow + 1}", updated?.baselineScanId)
        assertEquals(OperatingMode.FULL_REPAIR_SESSION, modes.getModeState().mode)
    }

}
