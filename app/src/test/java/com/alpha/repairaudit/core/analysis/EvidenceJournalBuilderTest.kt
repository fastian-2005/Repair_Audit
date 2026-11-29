package com.alpha.repairaudit.core.analysis

import com.alpha.repairaudit.core.model.*
import org.junit.Assert.*
import org.junit.Test

class EvidenceJournalBuilderTest {
    @Test fun repeatedBuildsAreDeterministicAndIdsAreStable() {
        val first = EvidenceJournalBuilder.build(inputs())
        val second = EvidenceJournalBuilder.build(inputs())
        assertEquals(first, second)
        assertEquals(first.map { it.id }.distinct().size, first.size)
        assertTrue(first.any { it.id == "ev-app-app-1" })
        assertTrue(first.any { it.id == "ev-session-$SESSION-SESSION_CREATED" })
    }

    @Test fun journalPreservesSourceClassificationsAndNeverClaimsUsbTransfer() {
        val records = EvidenceJournalBuilder.build(inputs())
        assertTrue(records.any { it.type == EvidenceType.APP_ACTIVITY && it.classification == EvidenceClassification.OBSERVED })
        assertTrue(records.any { it.type == EvidenceType.FILE_CHANGE && it.classification == EvidenceClassification.INFERRED })
        assertTrue(records.any { it.type == EvidenceType.USB_CONNECTION && it.classification == EvidenceClassification.UNAVAILABLE })
        assertTrue(records.any { it.type == EvidenceType.MONITORING_GAP && it.classification == EvidenceClassification.UNAVAILABLE })
        assertTrue(records.filter { it.type == EvidenceType.USB_CONNECTION }
            .flatMap { it.details.values }.none { it.contains("transfer", true) || it.contains("copied", true) })
    }

    @Test fun standbySourceRowsAreExcludedAndRecordsAreInEventOrder() {
        val records = EvidenceJournalBuilder.build(inputs(includeStandby = true))
        assertFalse(records.any { it.id.endsWith("standby-event") || it.id.endsWith("standby-usb") })
        assertEquals(records.sortedWith(compareBy<EvidenceRecord> { it.eventAtEpochMillis ?: it.collectedAtEpochMillis }
            .thenBy { it.collectedAtEpochMillis }.thenBy { it.id }), records)
        assertTrue(records.all {
            it.operatingMode == OperatingMode.FULL_REPAIR_SESSION &&
                it.belongsToRepairSession && it.sessionId == SESSION
        })
    }

    private fun inputs(includeStandby: Boolean = false): EvidenceJournalInputs {
        val session = RepairSession(
            SESSION, SessionStatus.ACTIVE, 1L, 2L, null,
            MonitoringConfiguration(emptyList(), listOf(target()), null, false),
            baselineScanId = "baseline")
        val activity = AppActivityEvent("app-1", "org.example.app", "Hidden Label",
            AppActivityType.FOREGROUND, null, 10L, 11L,
            operatingMode = OperatingMode.FULL_REPAIR_SESSION, sessionId = SESSION, belongsToRepairSession = true)
        val unavailableUsb = UsbConnectionObservation(
            "usb-1", SESSION, OperatingMode.FULL_REPAIR_SESSION, true, UsbConnectionState.UNKNOWN,
            null, null, null, null, UsbModeSource.UNAVAILABLE, EvidenceSource.USB_STATE_BROADCAST,
            null, 12L, CapabilityStatus.UNAVAILABLE, CapabilityStatus.UNAVAILABLE, EvidenceClassification.UNAVAILABLE)
        val finding = FileChangeFinding("finding-1", SESSION, FileChangeType.ADDED, "baseline", "final",
            emptyList(), listOf("item-final"), EvidenceClassification.INFERRED, "change inferred", 20L)
        val baseline = scan("baseline", ScanType.BASELINE, 3L)
        val final = scan("final", ScanType.FINAL, 21L)
        val gap = MonitoringGap("gap-1", OperatingMode.FULL_REPAIR_SESSION, SESSION, CollectorType.USAGE,
            15L, null, 18L, GapReason.PROCESS_RESTART, EvidenceSource.MONITORING_SCHEDULER,
            GapRecoveryState.PENDING, GapIntervalKnowledge.OPEN_OR_END_UNKNOWN)
        val standbyApp = if (includeStandby) activity.copy(id = "standby-event",
            operatingMode = OperatingMode.LIGHTWEIGHT_STANDBY, sessionId = null, belongsToRepairSession = false) else null
        val standbyUsb = if (includeStandby) unavailableUsb.copy(id = "standby-usb",
            operatingMode = OperatingMode.LIGHTWEIGHT_STANDBY, sessionId = null, belongsToRepairSession = false) else null
        val standbyGap = if (includeStandby) gap.copy(id = "standby-gap",
            operatingMode = OperatingMode.LIGHTWEIGHT_STANDBY, sessionId = null) else null
        val standbyHealth = if (includeStandby) MonitoringHealth(
            "standby-health", OperatingMode.LIGHTWEIGHT_STANDBY, null, CollectorType.USAGE,
            MonitoringStatus.RUNNING, 13L, 12L) else null
        return EvidenceJournalInputs(session,
            listOfNotNull(activity, standbyApp), listOfNotNull(unavailableUsb, standbyUsb),
            listOf(finding), listOfNotNull(gap, standbyGap), listOfNotNull(standbyHealth),
            listOf(baseline, final), emptyList(), null)
    }

    private fun target() = ScanTarget("target", ScanTargetType.SAF_FOLDER, "Docs", "content://test/tree")

    private fun scan(id: String, type: ScanType, at: Long) = ScanRun(
        id, SESSION, type, ScanStatus.COMPLETED, at - 2, at - 1, at, listOf("target"),
        listOf(TargetScanOutcome("target", TargetScanStatus.COMPLETE, 0, 0)), 0, 0)

    companion object { private const val SESSION = "session-journal" }
}
