package com.alpha.repairaudit.monitoring.usb

import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.fake.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class UsbPowerCollectorTest {
    @Test fun repeatedSamplesDoNotDuplicateObservationsAndHaveNoEventTime() = runBlocking {
        val store = FakeStore()
        val usb = FakeUsbObservationRepository(store)
        var now = 100L
        var id = 0
        val collector = UsbPowerCollector(usb, FakeEvidenceRepository(store), { true }, { now++ }, { "usb-${id++}" })
        collector.collect(RecordScope.Standby)
        collector.collect(RecordScope.Standby)
        val record = usb.getObservations(RecordScope.Standby).single()
        assertNull(record.eventAtEpochMillis)
        assertEquals(true, record.usbPowerPresent)
        assertEquals(CapabilityStatus.UNAVAILABLE, record.modeCapability)
        assertFalse(record.belongsToRepairSession)
        assertNull(record.sessionId)
    }

    @Test fun changedPowerStateAndIndependentScopesArePreserved() = runBlocking {
        val session = RepairSession("session", SessionStatus.PREPARING, 1L, null, null,
            MonitoringConfiguration(emptyList(), emptyList(), null, false))
        val store = FakeStore(FakeState(sessions = mapOf(session.id to session)))
        val usb = FakeUsbObservationRepository(store)
        var power = true
        var now = 100L
        var id = 0
        val collector = UsbPowerCollector(usb, FakeEvidenceRepository(store), { power }, { now++ }, { "usb-${id++}" })
        collector.collect(RecordScope.Standby)
        collector.collect(RecordScope.Session(session.id))
        power = false
        collector.collect(RecordScope.Standby)
        assertEquals(2, usb.getObservations(RecordScope.Standby).size)
        val full = usb.getObservations(RecordScope.Session(session.id)).single()
        assertTrue(full.belongsToRepairSession)
        assertEquals(OperatingMode.FULL_REPAIR_SESSION, full.operatingMode)
    }

    @Test fun unavailablePowerProducesHealthWithoutFabricatingAnObservation() = runBlocking {
        val store = FakeStore()
        val usb = FakeUsbObservationRepository(store)
        val evidence = FakeEvidenceRepository(store)
        UsbPowerCollector(usb, evidence, { null }, { 100L }, { "health" }).collect(RecordScope.Standby)
        assertTrue(usb.getObservations(RecordScope.Standby).isEmpty())
        val health = evidence.getMonitoringHealth(RecordScope.Standby).single()
        assertEquals(MonitoringStatus.PAUSED_BY_SYSTEM, health.status)
        assertNull(health.lastSuccessfulCollectionAtEpochMillis)
    }

    @Test fun cancellationPropagates() = runBlocking {
        val store = FakeStore()
        val failure = CancellationException("cancelled")
        try {
            UsbPowerCollector(FakeUsbObservationRepository(store), FakeEvidenceRepository(store),
                { throw failure }, { 100L }, { "id" }).collect(RecordScope.Standby)
            fail("Expected cancellation")
        } catch (actual: CancellationException) {
            assertSame(failure, actual)
        }
    }
}
