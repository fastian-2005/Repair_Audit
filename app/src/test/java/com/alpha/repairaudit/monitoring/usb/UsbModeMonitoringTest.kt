package com.alpha.repairaudit.monitoring.usb

import android.app.Application
import android.content.Intent
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.fake.*
import com.alpha.repairaudit.data.local.mapper.EntityMappers.toEntity
import com.alpha.repairaudit.data.local.mapper.EntityMappers.toModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class UsbModeMonitoringTest {
    @Test fun adbOnlyMissingExtrasAndStickyTimestampsRemainHonest() {
        val o = UsbStateParser.parse(UsbStateExtras(null, null, null, null, true),
            RecordScope.Standby, 100, true, "a")
        assertTrue(o.adbEnabled!!)
        assertNull(o.mtpEnabled)
        assertEquals(CapabilityStatus.LIMITED, o.modeCapability)
        assertEquals(EvidenceClassification.OBSERVED, o.classification)
        assertNull(o.eventAtEpochMillis)
        assertNull(o.sessionId)
        assertFalse(o.belongsToRepairSession)
        assertEquals(o, o.toEntity().toModel())
        val legacySource = o.copy(connectionState = UsbConnectionState.CONNECTION_SIGNAL, usbPowerPresent = true)
        val legacy = legacySource.toEntity().copy(payload = org.json.JSONObject(legacySource.toEntity().payload).removeAdb())
        assertNull(legacy.toModel().adbEnabled)
    }
    private fun org.json.JSONObject.removeAdb(): String { remove("adb"); return toString() }

    @Test fun dynamicReceiverRejectsWrongTypesAndUnknownActions() {
        val received = mutableListOf<UsbConnectionObservation>()
        val receiver = UsbStateReceiver({ RecordScope.Standby }, { 100 }, { "a" }, received::add)
        val context = RuntimeEnvironment.getApplication()
        receiver.onReceive(context, Intent("unrelated").putExtra("adb", true))
        assertTrue(received.isEmpty())
        receiver.onReceive(context, Intent(UsbStateParser.ACTION).putExtra("connected", "true").putExtra("mtp", 1))
        assertNull(received.single().usbPowerPresent)
        assertNull(received.single().mtpEnabled)
        assertEquals(EvidenceClassification.UNAVAILABLE, received.single().classification)
        receiver.onReceive(context, Intent(UsbStateParser.ACTION).putExtra("configured", true).putExtra("adb", false))
        assertEquals(true, received.last().configured)
        assertEquals(false, received.last().adbEnabled)
        receiver.unregister(context) // Safe when never registered.
    }

    @Test fun transitionsDuplicatesAndPublicSamplesUseOneCollectorWithoutOverwritingModes() = runBlocking {
        val store = FakeStore()
        val usb = FakeUsbObservationRepository(store)
        val evidence = FakeEvidenceRepository(store)
        var sequence = 0
        val collector = UsbPowerCollector(usb, evidence, { true }, { 100L + sequence++ }, { "id-${sequence++}" })
        val original = UsbStateParser.parse(UsbStateExtras(true, true, true, false, false),
            RecordScope.Standby, 100, false, "first")
        collector.record(original)
        collector.record(original.copy(id = "duplicate", collectedAtEpochMillis = 101))
        collector.collect(RecordScope.Standby)
        collector.collect(RecordScope.Standby)
        collector.record(original.copy(id = "ptp", mtpEnabled = false, ptpEnabled = true, collectedAtEpochMillis = 200))
        collector.record(original.copy(id = "adb", adbEnabled = true, collectedAtEpochMillis = 201))
        collector.record(UsbStateParser.parse(UsbStateExtras(false, false, false, false, false),
            RecordScope.Standby, 300, false, "disconnected"))
        val rows = usb.getObservations(RecordScope.Standby)
        assertEquals(5, rows.size) // Initial mode, public power, PTP, ADB, disconnect.
        assertEquals(5, evidence.getEvidence(RecordScope.Standby).size)
        assertEquals(UsbConnectionState.DISCONNECTION_SIGNAL, rows.last().connectionState)
        assertTrue(rows.all { !it.belongsToRepairSession && it.sessionId == null })
    }

    @Test fun roomAndReportRoundTripPreservesExperimentalModeFields() = runBlocking {
        val db = androidx.room.Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(),
            com.alpha.repairaudit.data.local.AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            val session = RepairSession("usb-session", SessionStatus.PREPARING, 1, null, null,
                MonitoringConfiguration(emptyList(), emptyList(), null, false))
            com.alpha.repairaudit.data.local.repository.RoomSessionRepository(db).createSession(session)
            val repo = com.alpha.repairaudit.data.local.repository.RoomUsbObservationRepository(db)
            val evidence = com.alpha.repairaudit.data.local.repository.RoomEvidenceRepository(db)
            val collector = UsbPowerCollector(repo, evidence, { null }, { 100 }, { "unused" })
            val o = UsbStateParser.parse(UsbStateExtras(true, true, true, false, true),
                RecordScope.Session(session.id), 100, false, "stored")
            collector.record(o)
            assertEquals(o, repo.getObservation(o.id))
            val data = com.alpha.repairaudit.data.local.repository.RoomReportDataProvider(db).getReportData(session.id)!!
            val report = com.alpha.repairaudit.reporting.AuditReportAssembler(clock = { 100 }).assemble(data)
            assertEquals(true, report.monitoringCoverage.usbObservations.single().adbEnabled)
            val json = com.alpha.repairaudit.reporting.AuditReportSerializer.toJson(report, 100)
            val exported = org.json.JSONObject(json).getJSONObject("monitoringCoverage").getJSONArray("usbObservations").getJSONObject(0)
            assertTrue(exported.getBoolean("adbEnabled"))
            assertTrue(exported.getBoolean("configured"))
            val text = com.alpha.repairaudit.reporting.AuditReportSerializer.toPlainTextReport(report, 100)
            assertFalse(text.contains("ADB=true"))
            assertTrue(text.contains("File sharing was available"))
            assertTrue(text.contains("does not confirm that any files were copied"))
        } finally { db.close() }
    }

    @Test fun unavailableDoesNotInventDisconnectedOrDisabledModes() = runBlocking {
        val store = FakeStore()
        val usb = FakeUsbObservationRepository(store)
        val collector = UsbPowerCollector(usb, FakeEvidenceRepository(store), { null }, { 100 }, { "unused" })
        val missing = UsbStateParser.parse(UsbStateExtras(null, null, null, null, null),
            RecordScope.Standby, 100, false, "unknown")
        collector.record(missing)
        collector.record(missing.copy(id = "duplicate", collectedAtEpochMillis = 200))
        val row = usb.getObservations(RecordScope.Standby).single()
        assertEquals(UsbConnectionState.UNKNOWN, row.connectionState)
        assertEquals(CapabilityStatus.UNAVAILABLE, row.modeCapability)
        assertNull(row.adbEnabled)
        assertNull(row.configured)
    }
}
