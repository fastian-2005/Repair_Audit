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
import com.alpha.repairaudit.monitoring.usb.UsbPowerCollector
import com.alpha.repairaudit.platform.capability.AndroidPlatformStateReader
import com.alpha.repairaudit.platform.capability.PlatformCapabilityProbe
import com.alpha.repairaudit.platform.device.AndroidDeviceInfoSource
import com.alpha.repairaudit.platform.device.SessionBaselineCapturer
import java.util.UUID
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

class MonitoringServices private constructor(private val appContext: Context) {
    private val clock: () -> Long = { System.currentTimeMillis() }
    private val newId: () -> String = { UUID.randomUUID().toString() }
    private val database = (appContext as RepairAuditApplication).container.database
    private val container = (appContext as RepairAuditApplication).container
    private val layer = container.productionDataLayer
    private val sessions = layer.sessions
    private val appActivity = layer.appActivity
    private val inventory = layer.fileInventory
    val reports = layer.reports
    /** Shared with the UI, background jobs and diagnostics. */
    val evidence = layer.evidence
    val integrityChain = RoomIntegrityChainRepository(database)
    private val usb = layer.usbObservations
    private val checkpoints = layer.collectorCheckpoints
    val standbyRuns = layer.standbyRuns
    val operatingMode = layer.operatingMode
    val standbySettings = layer.standbySettings
    val capabilities = layer.capabilities
    val baselineCapturer = SessionBaselineCapturer(
        sessions, capabilities, AndroidDeviceInfoSource(appContext), clock)
    private val scheduler = WorkManagerStandbyScheduler(appContext)
    private val sessionScheduler = WorkManagerSessionScheduler(appContext)
    private val sessionScanGate = SessionScanGate()
    private val collector = UsageCollector(
        AndroidUsageEventSource(appContext), AndroidUsageAccessProbe(appContext),
        appActivity, checkpoints, sessions, evidence, clock, newId)
    private val cleaner = StandbyRetentionCleaner(appActivity, usb, evidence, standbyRuns)

    /** The shared SAF/MediaStore scanner; delegation also supports later replacement. */
    @Volatile
    var fileScanExecutor: FileScanExecutor = layer.scanExecutor

    private val usbCollector = UsbPowerCollector(
        usb, evidence, UsbPowerCollector.androidSample(appContext), clock, newId)

    /** One experimental receiver, sharing the existing USB collector and repositories. */
    fun startUsbMonitoring(scope: kotlinx.coroutines.CoroutineScope) {
        scope.launch {
            val currentScope = java.util.concurrent.atomic.AtomicReference<com.alpha.repairaudit.core.model.RecordScope?>(null)
            val receiver = com.alpha.repairaudit.monitoring.usb.UsbStateReceiver(
                { currentScope.get() }, clock, newId, { observation ->
                    scope.launch {
                        val id = observation.sessionId
                        if (id == null || sessions.getSession(id)?.status in setOf(
                                com.alpha.repairaudit.core.model.SessionStatus.ACTIVE,
                                com.alpha.repairaudit.core.model.SessionStatus.INTERRUPTED)) {
                            usbCollector.record(observation)
                        }
                    }
                })
            try {
                operatingMode.observeModeState().map { state ->
                    when (state.mode) {
                        com.alpha.repairaudit.core.model.OperatingMode.INACTIVE -> null
                        com.alpha.repairaudit.core.model.OperatingMode.LIGHTWEIGHT_STANDBY -> com.alpha.repairaudit.core.model.RecordScope.Standby
                        com.alpha.repairaudit.core.model.OperatingMode.FULL_REPAIR_SESSION ->
                            state.sessionId?.let { com.alpha.repairaudit.core.model.RecordScope.Session(it) }
                    }
                }.distinctUntilChanged().collect { selected ->
                    receiver.unregister(appContext)
                    currentScope.set(selected)
                    if (selected != null) receiver.register(appContext)
                }
            } finally { receiver.unregister(appContext) }
        }
    }

    val standbyRunner = StandbyCollectionRunner(
        operatingMode, standbySettings, collector, standbyRuns, evidence, cleaner, AndroidRunResourceProbe(), clock, newId, usbCollector::collect)

    private val delegatingScanner = object : FileScanExecutor {
        override suspend fun execute(request: FileScanRequest): FileScanResult =
            fileScanExecutor.execute(request)
    }
    val sessionRunner = SessionRunner(
        operatingMode, sessions, inventory, delegatingScanner, collector, evidence,
        com.alpha.repairaudit.monitoring.files.FileChangeDetectionEngine(), sessionScanGate, clock, newId, usbCollector::collect)

    internal val defaultController = DefaultMonitoringController(
        operatingMode, sessions, inventory,
        delegatingScanner,
        capabilities, evidence, clock, newId, scheduler, standbySettings, standbyRuns,
        sessionScheduler, baselineCapturer, sessionRunner, container.packageMonitor)
    val controller: MonitoringController by lazy { container.monitoringController }
    val sessionCompletion: SessionCompletion = SessionCompletionService(
        operatingMode, sessions, inventory, appActivity, usb, evidence, reports, defaultController, clock)
    val integrityService = IntegrityService(
        sessions, inventory, appActivity, usb, evidence, integrityChain, KeystoreSigner(), clock)
    private val chainVerifier = ChainVerifier(integrityChain, evidence, KeystoreSigner())
    val sessionFlow: RepairSessionFlow by lazy {
        RepairSessionFlowService(controller, sessionCompletion, integrityService, chainVerifier, sessions)
    }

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
