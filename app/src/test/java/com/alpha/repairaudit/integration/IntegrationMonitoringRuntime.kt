package com.alpha.repairaudit.integration

import com.alpha.repairaudit.core.analysis.FileComparisonEngine
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.*
import com.alpha.repairaudit.data.local.ProductionDataLayer
import com.alpha.repairaudit.data.local.repository.DefaultMonitoringController
import com.alpha.repairaudit.monitoring.background.SessionRunner
import com.alpha.repairaudit.monitoring.background.SessionScanGate
import com.alpha.repairaudit.monitoring.mode.*
import com.alpha.repairaudit.monitoring.usage.*
import com.alpha.repairaudit.platform.device.*
import java.util.UUID

/** Runs the production controller/repositories with deterministic platform adapters and no device scheduler. */
internal fun integrationController(layer: ProductionDataLayer, clock: () -> Long): DefaultMonitoringController =
    integrationController(layer.operatingMode, layer.sessions, layer.fileInventory, layer.scanExecutor,
        layer.capabilities, layer.evidence, clock, { UUID.randomUUID().toString() }, layer.appActivity,
        layer.collectorCheckpoints, layer.standbySettings, layer.standbyRuns)

internal fun integrationController(
    modes: OperatingModeRepository, sessions: SessionRepository, inventory: FileInventoryRepository,
    scanner: FileScanExecutor, capabilities: CapabilityChecker, evidence: EvidenceRepository,
    clock: () -> Long, newId: () -> String, appActivity: AppActivityRepository,
    checkpoints: CollectorCheckpointRepository, settings: StandbySettingsRepository, runs: StandbyRunRepository
): DefaultMonitoringController {
    val usage = UsageCollector(object : UsageEventSource {
        override fun queryEvents(fromInclusive: Long, toExclusive: Long) = emptyList<RawUsageEvent>()
    }, UsageAccessProbe { true }, appActivity, checkpoints, sessions, evidence, clock, newId)
    val runner = SessionRunner(modes, sessions, inventory, scanner, usage, evidence,
        com.alpha.repairaudit.monitoring.files.FileChangeDetectionEngine(), SessionScanGate(), clock, newId)
    return DefaultMonitoringController(modes, sessions, inventory, scanner, capabilities, evidence, clock, newId,
        object : StandbyScheduler {
            override fun schedule(intervalMinutes: Long) {}
            override fun cancel() {}
        }, settings, runs, object : SessionScheduler {
            override fun schedule(scanIntervalMinutes: Long?) {}
            override fun cancel() {}
        }, SessionBaselineCapturer(sessions, capabilities,
            DeviceInfoSource { DeviceInfo("Test", "Model", "14", 34, "1.0") }, clock), runner)
}
