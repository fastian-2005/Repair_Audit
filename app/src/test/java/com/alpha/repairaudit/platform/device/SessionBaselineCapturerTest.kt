package com.alpha.repairaudit.platform.device

import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.CapabilityChecker
import com.alpha.repairaudit.core.repository.SessionRepository
import com.alpha.repairaudit.fake.FakeCapabilityChecker
import com.alpha.repairaudit.fake.FakeSessionRepository
import com.alpha.repairaudit.fake.FakeState
import com.alpha.repairaudit.fake.FakeStore
import com.alpha.repairaudit.fixtures.RepairAuditFixtures as Fixtures
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SessionBaselineCapturerTest {
    @Test fun firstCaptureSavesAndLinksDeviceAndSnapshotWithEveryFrozenRequest() = runBlocking<Unit> {
        val frozenTargets = Fixtures.targets + Fixtures.mediaStoreTargets
        val session = Fixtures.session(SessionStatus.PREPARING)
            .copy(configuration = Fixtures.configuration(scanTargets = frozenTargets))
        val h = Harness(session)
        val result = h.capturer.capture(session.id)

        assertFalse(result.observationReused)
        assertFalse(result.snapshotReused)
        assertEquals(DeviceObservation("device-${session.id}", session.id,
            "Maker", "Model", "15", 35, "1.0-debug", Fixtures.REFERENCE_TIME), result.observation)
        assertEquals(1, h.store.state.value.devices.size)
        assertEquals(1, h.store.state.value.permissions.size)
        val saved = requireNotNull(h.sessions.getSession(session.id))
        assertEquals(result.observation.id, saved.deviceObservationId)
        assertEquals(result.snapshot.id, saved.initialPermissionSnapshotId)
        assertEquals(session.id, result.snapshot.sessionId)
        val expected = setOf(
            CapabilityId.USAGE_ACCESS, CapabilityId.POST_NOTIFICATIONS, CapabilityId.FOREGROUND_SERVICE_START,
            CapabilityId.BATTERY_OPTIMIZATION_EXEMPTION, CapabilityId.BACKGROUND_EXECUTION,
            CapabilityId.USB_CONNECTION_OBSERVATION, CapabilityId.EXPERIMENTAL_USB_MODE, CapabilityId.PACKAGE_LABEL_LOOKUP
        ).map { it to null }.toSet() + frozenTargets.map {
            (if (it.type == ScanTargetType.SAF_FOLDER) CapabilityId.SAF_FOLDER_ACCESS else CapabilityId.MEDIASTORE_ACCESS) to it.id
        }
        assertEquals(expected, result.snapshot.results.map { it.capability to it.targetId }.toSet())
        assertEquals(8 + frozenTargets.size, result.snapshot.results.size)
        assertEquals(1, h.deviceSaves)
        assertEquals(1, h.snapshotSaves)
    }

    @Test fun secondCaptureReusesRecordsWithoutAnyNewReadsOrSaves() = runBlocking<Unit> {
        val h = Harness(Fixtures.session(SessionStatus.PREPARING))
        val first = h.capturer.capture(h.session.id)
        val second = h.capturer.capture(h.session.id)
        assertEquals(first.observation, second.observation)
        assertEquals(first.snapshot, second.snapshot)
        assertTrue(second.observationReused)
        assertTrue(second.snapshotReused)
        assertEquals(1, h.deviceReads)
        assertEquals(1, h.deviceSaves)
        assertEquals(1, h.snapshotCaptures)
        assertEquals(1, h.snapshotSaves)
        assertEquals(1, h.store.state.value.devices.size)
        assertEquals(1, h.store.state.value.permissions.size)
    }

    @Test fun unknownSessionThrowsBeforeReadingOrSaving() = runBlocking<Unit> {
        val h = Harness(Fixtures.session(SessionStatus.PREPARING))
        expectFailure<IllegalArgumentException> { h.capturer.capture("missing") }
        assertEquals(0, h.deviceReads)
        assertEquals(0, h.deviceSaves)
        assertEquals(0, h.snapshotSaves)
    }

    @Test fun completedAndFailedSessionsAreRejectedBeforeReadingOrSaving() = runBlocking<Unit> {
        listOf(SessionStatus.COMPLETED, SessionStatus.FAILED).forEach { status ->
            val h = Harness(Fixtures.session(status))
            expectFailure<IllegalStateException> { h.capturer.capture(h.session.id) }
            assertEquals(0, h.deviceReads)
            assertEquals(0, h.deviceSaves)
            assertEquals(0, h.snapshotSaves)
        }
    }

    @Test fun allFiveUnfinishedStatusesAreAcceptedIncludingPreparingAndActive() = runBlocking<Unit> {
        listOf(SessionStatus.PREPARING, SessionStatus.READY, SessionStatus.ACTIVE,
            SessionStatus.INTERRUPTED, SessionStatus.AWAITING_FINAL_SCAN).forEach { status ->
            val h = Harness(Fixtures.session(status))
            val result = h.capturer.capture(h.session.id)
            assertEquals(h.session.id, result.observation.sessionId)
            assertEquals(h.session.id, result.snapshot.sessionId)
            assertEquals(1, h.deviceSaves)
            assertEquals(1, h.snapshotSaves)
        }
    }

    @Test fun failedSnapshotSaveLeavesDeviceSavedAndRetryReusesIt() = runBlocking<Unit> {
        val h = Harness(Fixtures.session(SessionStatus.PREPARING))
        val saveFailure = IllegalStateException("snapshot save failed")
        h.nextSnapshotFailure = saveFailure
        assertSame(saveFailure, expectFailure<IllegalStateException> { h.capturer.capture(h.session.id) })
        val savedDevice = h.store.state.value.devices.values.single()
        assertEquals(savedDevice.id, h.sessions.getSession(h.session.id)?.deviceObservationId)
        assertNull(h.sessions.getSession(h.session.id)?.initialPermissionSnapshotId)
        assertTrue(h.store.state.value.permissions.isEmpty())

        val retry = h.capturer.capture(h.session.id)
        assertEquals(savedDevice, retry.observation)
        assertTrue(retry.observationReused)
        assertFalse(retry.snapshotReused)
        assertEquals(1, h.deviceReads)
        assertEquals(1, h.deviceSaves)
        assertEquals(2, h.snapshotSaves)
        assertEquals(1, h.store.state.value.devices.size)
        assertEquals(1, h.store.state.value.permissions.size)
        assertEquals(retry.snapshot.id, h.sessions.getSession(h.session.id)?.initialPermissionSnapshotId)
    }

    private class Harness(val session: RepairSession) {
        val store = FakeStore(FakeState(sessions = mapOf(session.id to session)))
        private val delegate = FakeSessionRepository(store)
        private var time = Fixtures.REFERENCE_TIME
        private val clock = { time++ }
        var deviceReads = 0
        var deviceSaves = 0
        var snapshotCaptures = 0
        var snapshotSaves = 0
        var nextSnapshotFailure: Exception? = null
        val sessions = object : SessionRepository by delegate {
            override suspend fun saveDeviceObservation(observation: DeviceObservation) {
                deviceSaves++
                delegate.saveDeviceObservation(observation)
            }
            override suspend fun savePermissionSnapshot(snapshot: PermissionSnapshot) {
                snapshotSaves++
                nextSnapshotFailure?.let { nextSnapshotFailure = null; throw it }
                delegate.savePermissionSnapshot(snapshot)
            }
        }
        private val fakeCapabilities = FakeCapabilityChecker(clock)
        private val capabilities = object : CapabilityChecker by fakeCapabilities {
            override suspend fun captureSnapshot(sessionId: String?, requests: List<CapabilityRequest>): PermissionSnapshot {
                snapshotCaptures++
                return fakeCapabilities.captureSnapshot(sessionId, requests)
            }
        }
        val capturer = SessionBaselineCapturer(sessions, capabilities, DeviceInfoSource {
            deviceReads++
            DeviceInfo("Maker", "Model", "15", 35, "1.0-debug")
        }, clock)
    }

    private suspend inline fun <reified T : Throwable> expectFailure(block: suspend () -> Unit): T {
        try { block() } catch (failure: Throwable) {
            if (failure is T) return failure
            throw failure
        }
        throw AssertionError("Expected ${T::class.java.simpleName}")
    }
}
