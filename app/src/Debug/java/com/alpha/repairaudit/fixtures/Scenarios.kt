package com.alpha.repairaudit.fixtures

import com.alpha.repairaudit.core.model.*

/** Named, reusable scenario aggregates for previews and ViewModel demos. */
object Scenarios {
    data class Scenario(
        val session: RepairSession? = null,
        val baseline: FileScanResult? = null,
        val comparison: FileScanResult? = null,
        val findings: List<FileChangeFinding> = emptyList(),
        val appActivity: List<AppActivityEvent> = emptyList(),
        val health: List<MonitoringHealth> = emptyList(),
        val gaps: List<MonitoringGap> = emptyList(),
        val usb: List<UsbConnectionObservation> = emptyList(),
        val capabilities: List<CapabilityResult> = emptyList(),
        val permissions: PermissionSnapshot? = null,
        val device: DeviceObservation? = null,
        val evidence: List<EvidenceRecord> = emptyList(),
        val report: ReportSummary? = null,
        val exports: List<ReportExportMetadata> = emptyList()
    )

    fun cleanSession(): Scenario {
        val baseId = "clean-baseline"
        val finalId = "clean-final"
        val baseItems = listOf(
            RepairAuditFixtures.fileItem("clean-a-base", baseId, name = "notes.txt"),
            RepairAuditFixtures.fileItem("clean-b-base", baseId, name = "photo.jpg")
        )
        val finalItems = listOf(
            RepairAuditFixtures.fileItem("clean-a-final", finalId, name = "notes.txt"),
            RepairAuditFixtures.fileItem("clean-b-final", finalId, name = "photo.jpg")
        )
        val baseline = RepairAuditFixtures.scanRun(baseId, ScanType.BASELINE, ScanStatus.COMPLETED, 2)
        val final = RepairAuditFixtures.scanRun(finalId, ScanType.FINAL, ScanStatus.COMPLETED, 2)
        val s = RepairAuditFixtures.session(SessionStatus.COMPLETED).copy(baselineScanId = baseId, finalScanId = finalId)
        return Scenario(s, FileScanResult(baseline, baseItems), FileScanResult(final, finalItems),
            appActivity = listOf(RepairAuditFixtures.appEvent()), health = listOf(RepairAuditFixtures.monitoringHealth()),
            permissions = RepairAuditFixtures.permissionSnapshot(), device = RepairAuditFixtures.deviceObservation(),
            evidence = listOf(RepairAuditFixtures.evidenceRecord()),
            report = RepairAuditFixtures.reportSummary(baselineId = baseId, finalId = finalId),
            exports = listOf(RepairAuditFixtures.reportExport()))
    }

    fun fileChangesSession(): Scenario {
        val data = RepairAuditFixtures.fileChangesScenario()
        return Scenario(data.session, data.baseline, data.comparison, data.findings,
            appActivity = listOf(RepairAuditFixtures.appEvent()), health = listOf(RepairAuditFixtures.monitoringHealth()))
    }

    fun partialScanSession(): Scenario {
        val partial = RepairAuditFixtures.partialScanScenario()
        val baselineId = "baseline-for-partial"
        val targetIds = listOf("target-complete", "target-partial", "target-unavailable")
        val priorItem = RepairAuditFixtures.fileItem("prior-unavailable-target", baselineId,
            targetIds[2], "previously-visible.txt")
        val baselineRun = RepairAuditFixtures.scanRun(baselineId, ScanType.BASELINE,
            ScanStatus.COMPLETED, 1, 1, targetIds,
            targetIds.map { TargetScanOutcome(it, TargetScanStatus.COMPLETE,
                if (it == targetIds[2]) 1 else 0, if (it == targetIds[2]) 1 else 0) })
        val baseline = FileScanResult(baselineRun, listOf(priorItem))
        val session = RepairAuditFixtures.session(SessionStatus.ACTIVE).copy(baselineScanId = baselineId)
        return Scenario(session, baseline, partial,
            appActivity = listOf(RepairAuditFixtures.appEvent()),
            gaps = listOf(RepairAuditFixtures.monitoringGap()),
            permissions = RepairAuditFixtures.permissionSnapshot())
    }

    fun interruptedSession(): Scenario = Scenario(
        session = RepairAuditFixtures.session(SessionStatus.READY).copy(status = SessionStatus.INTERRUPTED),
        appActivity = listOf(RepairAuditFixtures.appEvent()),
        health = listOf(RepairAuditFixtures.monitoringHealth().copy(status = MonitoringStatus.INTERRUPTED)),
        gaps = listOf(RepairAuditFixtures.monitoringGap())
    )

    fun standbyHistory(nowEpochMillis: Long = RepairAuditFixtures.REFERENCE_TIME) = Scenario(
        appActivity = RepairAuditFixtures.standbyHistory(nowEpochMillis),
        health = listOf(RepairAuditFixtures.monitoringHealth(null, OperatingMode.LIGHTWEIGHT_STANDBY)),
        gaps = listOf(RepairAuditFixtures.monitoringGap(null, OperatingMode.LIGHTWEIGHT_STANDBY))
    )

    fun usbObservations() = Scenario(usb = RepairAuditFixtures.usbObservations())
    fun allScanTargetTypes() = RepairAuditFixtures.targets + RepairAuditFixtures.mediaStoreTargets
    fun capabilities() = Scenario(capabilities = RepairAuditFixtures.capabilityResults(),
        permissions = RepairAuditFixtures.permissionSnapshot())
    fun sessionLifecycle(): Map<SessionStatus, RepairSession> = SessionStatus.values().associateWith {
        RepairAuditFixtures.session(it, "lifecycle-${it.name.lowercase()}")
    }
    fun largeInventory5k() = LargeInventoryFactory.create(5_000, "large-5k")
    fun largeInventory50k() = LargeInventoryFactory.create(50_000, "large-50k")
}
