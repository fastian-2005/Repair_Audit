package com.alpha.repairaudit.di

import com.alpha.repairaudit.core.repository.*
import com.alpha.repairaudit.fake.FakeStore

/** Common interface-only dependency surface shared by production and debug fake composition. */
data class RepositoryDependencies(
    val sessions: SessionRepository,
    val appActivity: AppActivityRepository,
    val inventory: FileInventoryRepository,
    val evidence: EvidenceRepository,
    val usb: UsbObservationRepository,
    val operatingMode: OperatingModeRepository,
    val capabilities: CapabilityChecker,
    val scanExecutor: FileScanExecutor,
    val reports: ReportDataProvider,
    val monitoring: MonitoringController,
    val collectorCheckpoints: CollectorCheckpointRepository,
    val standbyRuns: StandbyRunRepository,
    val standbySettings: StandbySettingsRepository
)

data class DebugRepositorySelection(
    val repositories: RepositoryDependencies,
    /** Non-null only when the debug fake graph is selected. */
    val fakeStore: FakeStore?
)

/**
 * Debug-source-set switch. Production DI builds the same RepositoryDependencies from
 * ProductionDataLayer; a debug setting decides whether the fake or real set is injected.
 * This class is absent from release source sets, and production code never imports fakes.
 */
object DebugRepositorySelector {
    fun select(
        useFakes: Boolean,
        production: RepositoryDependencies,
        now: () -> Long
    ): DebugRepositorySelection {
        if (!useFakes) return DebugRepositorySelection(production, null)
        val graph = FakeDependencyGraph.create(now)
        return DebugRepositorySelection(
            RepositoryDependencies(
                graph.sessions, graph.appActivity, graph.inventory, graph.evidence, graph.usb,
                graph.operatingMode, graph.capabilities, graph.scanExecutor, graph.reports, graph.monitoring,
                graph.collectorCheckpoints, graph.standbyRuns, graph.standbySettings
            ),
            graph.store
        )
    }
}
