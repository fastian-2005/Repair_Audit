package com.alpha.repairaudit.monitoring.background

import android.content.Context
import com.alpha.repairaudit.RepairAuditApplication
import com.alpha.repairaudit.core.analysis.FileComparisonEngine
import com.alpha.repairaudit.core.model.FileScanRequest
import com.alpha.repairaudit.core.model.FileScanResult
import com.alpha.repairaudit.core.repository.FileScanExecutor
import com.alpha.repairaudit.core.repository.MonitoringController
import com.alpha.repairaudit.core.repository.SessionCompletion
import com.alpha.repairaudit.core.repository.RepairSessionFlow
import com.alpha.repairaudit.data.local.repository.*
import com.alpha.repairaudit.security.integrity.KeystoreSigner
import com.alpha.repairaudit.security.integrity.ChainVerifier
import com.alpha.repairaudit.monitoring.usage.AndroidUsageAccessProbe
import com.alpha.repairaudit.monitoring.usage.AndroidUsageEventSource
import com.alpha.repairaudit.monitoring.usage.UsageCollector
import com.alpha.repairaudit.platform.capability.AndroidPlatformStateReader
import com.alpha.repairaudit.platform.capability.PlatformCapabilityProbe
import com.alpha.repairaudit.platform.device.AndroidDeviceInfoSource
import com.alpha.repairaudit.platform.device.SessionBaselineCapturer
import java.util.UUID

class MonitoringServices private constructor(appContext: Context) {
    private val clock: () -> Long = { System.currentTimeMillis() }
    private val newId: () -> String = { UUID.randomUUID().toString() }
    private val database = (appContext as RepairAuditApplication).container.database
    private val sessions = RoomSessionRepository(database)
    private val appActivity = RoomAppActivityRepository(database)
    private val inventory = RoomFileInventoryRepository(database)
    val reports = RoomReportDataProvider(database)
    /** Exposed for the debug diagnostics screen and later steps. */
    val evidence = RoomEvidenceRepository(database)
    val integrityChain = RoomIntegrityChainRepository(database)
    private val usb = RoomUsbObservationRepository(database)
    private val checkpoints = RoomCollectorCheckpointRepository(database)
    /** Exposed for the debug diagnostics screen and later steps. */
    val standbyRuns = RoomStandbyRunRepository(database)
    /** Exposed for the debug diagnostics screen and later steps. */
    val operatingMode = DataStoreOperatingModeRepository(appContext.repairAuditDataStore)
    /** Exposed for the debug diagnostics screen and later steps. */
    val standbySettings = DataStoreStandbySettingsRepository(appContext.repairAuditDataStore)
    /** Exposed for the debug diagnostics screen and later steps. */
    val capabilities = DefaultCapabilityChecker(clock,
        PlatformCapabilityProbe(AndroidPlatformStateReader(appContext)) { id ->
            inventory.getScanTargets().firstOrNull { it.id == id }
        })
    val baselineCapturer = SessionBaselineCapturer(
        sessions, capabilities, AndroidDeviceInfoSource(appContext), clock)
    private val scheduler = WorkManagerStandbyScheduler(appContext)
    private val sessionScheduler = WorkManagerSessionScheduler(appContext)
    private val sessionScanGate = SessionScanGate()
    private val collector = UsageCollector(
        AndroidUsageEventSource(appContext), AndroidUsageAccessProbe(appContext),
        appActivity, checkpoints, sessions, evidence, clock, newId)
    private val cleaner = StandbyRetentionCleaner(appActivity, usb, evidence, standbyRuns)

    /** Member B's scanner is installed here at integration (Step 9). */
    @Volatile
    var fileScanExecutor: FileScanExecutor = UnavailableFileScanExecutor()

    val standbyRunner = StandbyCollectionRunner(
        operatingMode, standbySettings, collector, standbyRuns, evidence, cleaner, AndroidRunResourceProbe(), clock, newId)

    private val delegatingScanner = object : FileScanExecutor {
        override suspend fun execute(request: FileScanRequest): FileScanResult =
            fileScanExecutor.execute(request)
    }
    val sessionRunner = SessionRunner(
        operatingMode, sessions, inventory, delegatingScanner, collector, evidence,
        FileComparisonEngine(), sessionScanGate, clock, newId)

    private val defaultController = DefaultMonitoringController(
        operatingMode, sessions, inventory,
        delegatingScanner,
        capabilities, evidence, clock, newId, scheduler, standbySettings, standbyRuns,
        sessionScheduler, baselineCapturer, sessionRunner)
    val controller: MonitoringController = defaultController
    val sessionCompletion: SessionCompletion = SessionCompletionService(
        operatingMode, sessions, inventory, appActivity, usb, evidence, reports, defaultController, clock)
    val integrityService = IntegrityService(
        sessions, inventory, appActivity, usb, evidence, integrityChain, KeystoreSigner(), clock)
    private val chainVerifier = ChainVerifier(integrityChain, evidence, KeystoreSigner())
    val sessionFlow: RepairSessionFlow = RepairSessionFlowService(
        controller, sessionCompletion, integrityService, chainVerifier, sessions)

    companion object {
        private val instances = mutableMapOf<Context, MonitoringServices>()

        fun get(context: Context): MonitoringServices {
            val appContext = context.applicationContext
            return synchronized(instances) {
                instances.getOrPut(appContext) { MonitoringServices(appContext) }
            }
        }
    }
}
