package com.alpha.repairaudit.fake

import com.alpha.repairaudit.core.model.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** One canonical in-memory state shared by every fake repository. */
data class FakeState(
    val sessions: Map<String, RepairSession> = emptyMap(),
    val currentTargets: List<ScanTarget> = emptyList(),
    val watchedApps: List<WatchedApp> = emptyList(),
    val modeState: OperatingModeState = OperatingModeState(OperatingMode.INACTIVE, null, 0L),
    val standbyEnabled: Boolean = false,
    val appEvents: Map<String, AppActivityEvent> = emptyMap(),
    val scans: Map<String, ScanRun> = emptyMap(),
    val fileItems: Map<String, FileScanItem> = emptyMap(),
    val findings: Map<String, FileChangeFinding> = emptyMap(),
    val evidence: Map<String, EvidenceRecord> = emptyMap(),
    val health: Map<String, MonitoringHealth> = emptyMap(),
    val gaps: Map<String, MonitoringGap> = emptyMap(),
    val usb: Map<String, UsbConnectionObservation> = emptyMap(),
    val devices: Map<String, DeviceObservation> = emptyMap(),
    val permissions: Map<String, PermissionSnapshot> = emptyMap(),
    val summaries: Map<String, ReportSummary> = emptyMap(),
    val exports: Map<String, ReportExportMetadata> = emptyMap(),
    val checkpoints: Map<String, CollectorCheckpoint> = emptyMap(),
    val standbyRuns: Map<String, StandbyRun> = emptyMap(),
    val standbyIntervalMinutes: Long = StandbyDefaults.DEFAULT_INTERVAL_MINUTES
)

class FakeStore(initial: FakeState = FakeState()) {
    private val mutex = Mutex()
    private val mutable = MutableStateFlow(initial)
    val state: StateFlow<FakeState> = mutable

    internal suspend fun snapshot(): FakeState = mutable.value

    internal suspend fun update(transform: (FakeState) -> FakeState) {
        mutex.withLock { mutable.value = transform(mutable.value) }
    }

    internal suspend fun <T> transaction(block: (FakeState) -> Pair<FakeState, T>): T = mutex.withLock {
        val (next, result) = block(mutable.value)
        mutable.value = next
        result
    }
}
