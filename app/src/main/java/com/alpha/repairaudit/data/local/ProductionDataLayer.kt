package com.alpha.repairaudit.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.alpha.repairaudit.data.local.repository.*
import com.alpha.repairaudit.core.repository.FileScanExecutor

/** Explicit production wiring; Android collectors and the Member B scanner are injected from their owners. */
class ProductionDataLayer(
    database: AppDatabase,
    operatingModeDataStore: DataStore<Preferences>,
    fileScanExecutor: FileScanExecutor,
    capabilityProbe: CapabilityProbe,
    clock: () -> Long,
    idFactory: () -> String,
    private val monitoringFactory: (ProductionDataLayer) -> DefaultMonitoringController
) {
    val sessions = RoomSessionRepository(database)
    val appActivity = RoomAppActivityRepository(database)
    val fileInventory = RoomFileInventoryRepository(database)
    val evidence = RoomEvidenceRepository(database)
    val usbObservations = RoomUsbObservationRepository(database)
    val reports = RoomReportDataProvider(database)
    val operatingMode = DataStoreOperatingModeRepository(operatingModeDataStore)
    val collectorCheckpoints = RoomCollectorCheckpointRepository(database)
    val standbyRuns = RoomStandbyRunRepository(database)
    val standbySettings = DataStoreStandbySettingsRepository(operatingModeDataStore)
    val capabilities = DefaultCapabilityChecker(clock, capabilityProbe)
    val scanExecutor: FileScanExecutor = fileScanExecutor
    /** The application supplies one shared controller and its runtime dependencies lazily. */
    val monitoring: DefaultMonitoringController by lazy { monitoringFactory(this) }
}
