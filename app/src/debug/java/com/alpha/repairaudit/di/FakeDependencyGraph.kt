package com.alpha.repairaudit.di

import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.fake.*
import com.alpha.repairaudit.monitoring.background.IntegrityService
import com.alpha.repairaudit.security.integrity.ChainVerifier

/** One factory so preview/UI tests never accidentally create isolated copies of fake state. */
data class FakeDependencyGraph(
    val store: FakeStore,
    val sessions: FakeSessionRepository,
    val appActivity: FakeAppActivityRepository,
    val inventory: FakeFileInventoryRepository,
    val evidence: FakeEvidenceRepository,
    val usb: FakeUsbObservationRepository,
    val operatingMode: FakeOperatingModeRepository,
    val capabilities: FakeCapabilityChecker,
    val scanExecutor: FakeFileScanExecutor,
    val reports: FakeReportDataProvider,
    val monitoring: FakeMonitoringController,
    val sessionCompletion: FakeSessionCompletion,
    val collectorCheckpoints: FakeCollectorCheckpointRepository,
    val standbyRuns: FakeStandbyRunRepository,
    val standbySettings: FakeStandbySettingsRepository,
    val integrityChain: FakeIntegrityChainRepository,
    val signer: FakeSigner,
    val integrity: IntegrityService,
    val chainVerifier: ChainVerifier,
    val sessionFlow: FakeRepairSessionFlow
) {
    companion object {
        fun create(now: () -> Long): FakeDependencyGraph {
            val store = FakeStore()
            val session = FakeSessionRepository(store)
            val app = FakeAppActivityRepository(store)
            val inventory = FakeFileInventoryRepository(store)
            val evidence = FakeEvidenceRepository(store)
            val usb = FakeUsbObservationRepository(store)
            val mode = FakeOperatingModeRepository(store)
            val capabilities = FakeCapabilityChecker(now)
            val scanner = FakeFileScanExecutor(inventory, now)
            val reports = FakeReportDataProvider(store, app, inventory, evidence, usb, session)
            val monitoring = FakeMonitoringController(store, mode, session, inventory, scanner, capabilities, evidence, now)
            val sessionCompletion = FakeSessionCompletion(store, mode, session, inventory, evidence, reports, now)
            val checkpoints = FakeCollectorCheckpointRepository(store)
            val standbyRuns = FakeStandbyRunRepository(store)
            val standbySettings = FakeStandbySettingsRepository(store)
            val integrityChain = FakeIntegrityChainRepository()
            val signer = FakeSigner()
            val integrity = IntegrityService(session, inventory, app, usb, evidence, integrityChain, signer, now)
            val chainVerifier = ChainVerifier(integrityChain, evidence, signer)
            val sessionFlow = FakeRepairSessionFlow(
                monitoring, sessionCompletion, integrity, chainVerifier, session)
            return FakeDependencyGraph(store, session, app, inventory, evidence, usb, mode,
                capabilities, scanner, reports, monitoring, sessionCompletion, checkpoints, standbyRuns, standbySettings,
                integrityChain, signer, integrity, chainVerifier, sessionFlow)
        }
    }
}
