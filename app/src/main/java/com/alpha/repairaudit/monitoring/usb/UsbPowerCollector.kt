package com.alpha.repairaudit.monitoring.usb

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.EvidenceRepository
import com.alpha.repairaudit.core.repository.UsbObservationRepository
import kotlinx.coroutines.sync.withLock

/** Public battery power samples. A sticky sample has no event time and identifies no USB data activity. */
class UsbPowerCollector(
    private val usb: UsbObservationRepository,
    private val evidence: EvidenceRepository,
    private val sample: () -> Boolean?,
    private val clock: () -> Long,
    private val newId: () -> String
) {
    private val mutex = kotlinx.coroutines.sync.Mutex()

    suspend fun record(observation: UsbConnectionObservation) = mutex.withLock {
        val scope = observation.sessionId?.let { RecordScope.Session(it) } ?: RecordScope.Standby
        val previous = usb.getObservations(scope).filter {
            it.modeSource == observation.modeSource ||
                observation.modeSource != UsbModeSource.PUBLIC_SIGNAL && it.modeSource != UsbModeSource.PUBLIC_SIGNAL
        }.maxByOrNull { it.collectedAtEpochMillis }
        val unchanged = previous != null && previous.copy(id = observation.id,
            eventAtEpochMillis = observation.eventAtEpochMillis, collectedAtEpochMillis = observation.collectedAtEpochMillis,
            details = observation.details) == observation
        val saved = if (unchanged) requireNotNull(previous) else observation
        usb.saveObservations(listOf(saved))
        evidence.saveEvidence(listOf(EvidenceRecord(
            id = "ev-usb-${saved.id}", sessionId = saved.sessionId,
            eventAtEpochMillis = saved.eventAtEpochMillis, collectedAtEpochMillis = saved.collectedAtEpochMillis,
            source = saved.source, type = EvidenceType.USB_CONNECTION, operatingMode = saved.operatingMode,
            belongsToRepairSession = saved.belongsToRepairSession, classification = saved.classification,
            sourceReference = RecordReference(SourceRecordType.USB_OBSERVATION, saved.id),
            details = mapOf("state" to saved.connectionState.name, "modeSource" to saved.modeSource.name))))
    }

    suspend fun collect(scope: RecordScope) {
        val now = clock()
        val sessionId = (scope as? RecordScope.Session)?.sessionId
        val mode = if (sessionId == null) OperatingMode.LIGHTWEIGHT_STANDBY else OperatingMode.FULL_REPAIR_SESSION
        val present = sample()
        val details = if (present == null) "Public USB power state is unavailable."
            else "Public battery broadcast reports USB power present=$present; sampled current state, change time unknown. Experimental USB_STATE delivery may be unavailable; power does not identify configured/MTP/PTP/ADB state."
        if (present != null) {
            val previous = usb.getObservations(scope).filter { it.modeSource == UsbModeSource.PUBLIC_SIGNAL }.maxByOrNull { it.collectedAtEpochMillis }
            if (previous == null || previous.usbPowerPresent != present || previous.modeSource != UsbModeSource.PUBLIC_SIGNAL) {
                record(UsbConnectionObservation(
                    id = newId(), sessionId = sessionId, operatingMode = mode,
                    belongsToRepairSession = sessionId != null,
                    connectionState = if (present) UsbConnectionState.CONNECTION_SIGNAL else UsbConnectionState.DISCONNECTION_SIGNAL,
                    usbPowerPresent = present, configured = null, mtpEnabled = null, ptpEnabled = null,
                    modeSource = UsbModeSource.PUBLIC_SIGNAL, source = EvidenceSource.USB_STATE_BROADCAST,
                    eventAtEpochMillis = null, collectedAtEpochMillis = now,
                    connectionCapability = CapabilityStatus.LIMITED, modeCapability = CapabilityStatus.UNAVAILABLE,
                    classification = EvidenceClassification.OBSERVED, details = details))
            }
        }
        evidence.saveMonitoringHealth(MonitoringHealth(newId(), mode, sessionId, CollectorType.USB,
            if (present == null) MonitoringStatus.PAUSED_BY_SYSTEM else MonitoringStatus.RUNNING,
            now, now.takeIf { present != null }, details))
    }

    companion object {
        fun androidSample(context: Context): () -> Boolean? = {
            val battery = context.applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val plugged = battery?.takeIf { it.hasExtra(BatteryManager.EXTRA_PLUGGED) }
                ?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)
            plugged?.takeIf { it >= 0 }?.let { it and BatteryManager.BATTERY_PLUGGED_USB != 0 }
        }
    }
}
