package com.alpha.repairaudit.ui.dashboard

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.alpha.repairaudit.core.model.AppActivityEvent
import com.alpha.repairaudit.core.model.CapabilityStatus
import com.alpha.repairaudit.core.model.CollectorType
import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.FileChangeFinding
import com.alpha.repairaudit.core.model.FileChangeType
import com.alpha.repairaudit.core.model.MonitoringGap
import com.alpha.repairaudit.core.model.MonitoringHealth
import com.alpha.repairaudit.core.model.MonitoringStatus
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.OperatingModeState
import com.alpha.repairaudit.core.model.RecordScope
import com.alpha.repairaudit.core.model.RepairSession
import com.alpha.repairaudit.core.model.ScanRun
import com.alpha.repairaudit.core.model.UsbConnectionObservation
import com.alpha.repairaudit.core.model.UsbConnectionState
import com.alpha.repairaudit.core.repository.AppActivityRepository
import com.alpha.repairaudit.core.repository.FileInventoryRepository
import com.alpha.repairaudit.core.repository.MonitoringController
import com.alpha.repairaudit.core.repository.OperatingModeRepository
import com.alpha.repairaudit.core.repository.SessionRepository
import com.alpha.repairaudit.core.repository.UsbObservationRepository
import com.alpha.repairaudit.monitoring.scheduling.MonitoringScheduleStatus
import com.alpha.repairaudit.monitoring.scheduling.MonitoringScheduleStatusProvider
import com.alpha.repairaudit.ui.permissions.PermissionReadinessReport
import com.alpha.repairaudit.ui.permissions.PermissionStatusChecker
import com.alpha.repairaudit.ui.permissions.ReadinessLevel
import com.alpha.repairaudit.ui.sessions.SessionFormatters.displayName
import com.alpha.repairaudit.ui.sessions.SessionStatusMapper
import com.alpha.repairaudit.ui.sessions.SessionStatusPresentation
import com.alpha.repairaudit.ui.timeline.ActivityTimelineViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

enum class RecentActivityCategory(val label: String) {
    MONITORING_GAP("Monitoring Gap"),
    FILE_CHANGE("File Change"),
    USB_SIGNAL("USB Signal"),
    SCREEN_KEYGUARD("Screen / Keyguard"),
    APP_ACTIVITY("App Activity")
}

data class DashboardRecentActivityItem(
    val id: String,
    val category: RecentActivityCategory,
    val title: String,
    val summary: String,
    val timestampEpochMillis: Long,
    val requiresAttention: Boolean,
    val classification: EvidenceClassification = EvidenceClassification.OBSERVED,
    val findingId: String? = null,
    val baselineScanId: String? = null,
    val comparisonScanId: String? = null
)

/**
 * Immutable UI state for the main Dashboard screen (B8.1).
 */
data class DashboardUiState(
    val isLoading: Boolean = true,
    val operatingModeState: OperatingModeState = OperatingModeState(
        mode = OperatingMode.INACTIVE,
        sessionId = null,
        updatedAtEpochMillis = 0L
    ),
    val standbyPreferenceEnabled: Boolean = false,
    val scheduleStatus: MonitoringScheduleStatus? = null,
    val hasVerifiedStandbyCollection: Boolean = false,
    val activeOrLatestSession: RepairSession? = null,
    val sessionPresentation: SessionStatusPresentation? = null,
    val readinessLevel: ReadinessLevel = ReadinessLevel.ACTION_REQUIRED,
    val grantedCapabilityCount: Int = 0,
    val restrictedCapabilityCount: Int = 0,
    val missingCriticalCapabilityCount: Int = 0,
    val missingCriticalTitles: List<String> = emptyList(),
    val unavailableCollectorCount: Int = 0,
    val activeGapCount: Int = 0,
    val unobservableWarning: String? = null,
    val recentActivity: List<DashboardRecentActivityItem> = emptyList(),
    val errorMessage: String? = null
)

/**
 * ViewModel backing B8.1 – Main Dashboard.
 * Aggregates current operating mode, active/latest repair-session status, permission & collector
 * monitoring readiness, and important recent activity.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DashboardViewModel(
    private val operatingModeRepository: OperatingModeRepository,
    private val sessionRepository: SessionRepository,
    private val monitoringController: MonitoringController,
    private val appActivityRepository: AppActivityRepository,
    private val fileInventoryRepository: FileInventoryRepository,
    private val usbObservationRepository: UsbObservationRepository? = null,
    private val permissionStatusChecker: PermissionStatusChecker? = null,
    coroutineScope: CoroutineScope? = null,
    private val scheduleStatusProvider: MonitoringScheduleStatusProvider? = null
) : ViewModel() {

    private val scope: CoroutineScope = coroutineScope ?: viewModelScope
    private val refreshTick = MutableStateFlow(0)

    private val _uiState = MutableStateFlow(DashboardUiState())
    val uiState: StateFlow<DashboardUiState> = _uiState.asStateFlow()

    init {
        observeDashboard()
    }

    fun refresh() {
        refreshTick.value += 1
    }

    private fun observeDashboard() {
        scope.launch {
            try {
                combine(
                    operatingModeRepository.observeModeState(),
                    operatingModeRepository.observeStandbyEnabled(),
                    sessionRepository.observeSessions(),
                    refreshTick
                ) { modeState, standbyEnabled, sessions, _ ->
                    val targetSession = modeState.sessionId?.let { activeId ->
                        sessions.firstOrNull { it.id == activeId }
                    } ?: sessions.maxByOrNull { it.createdAtEpochMillis }

                    val recordScope = if (targetSession != null) {
                        RecordScope.Session(targetSession.id)
                    } else {
                        RecordScope.Standby
                    }

                    DashboardBaseInputs(
                        modeState = modeState,
                        standbyEnabled = standbyEnabled,
                        targetSession = targetSession,
                        recordScope = recordScope
                    )
                }.flatMapLatest { base ->
                    val healthFlow = monitoringController.observeMonitoringHealth(base.recordScope)
                    val gapsFlow = monitoringController.observeMonitoringGaps(base.recordScope)
                    val eventsFlow = appActivityRepository.observeEvents(base.recordScope)
                    val usbFlow = usbObservationRepository?.observeObservations(base.recordScope)
                        ?: flowOf(emptyList())
                    val scansFlow = base.targetSession?.let {
                        fileInventoryRepository.observeScans(it.id)
                    } ?: flowOf(emptyList())
                    val findingsFlow = base.targetSession?.let {
                        fileInventoryRepository.observeFindings(it.id)
                    } ?: flowOf(emptyList())
                    val scheduleFlow = scheduleStatusProvider?.observeScheduleStatus()
                        ?: flowOf(null)

                    combine(
                        healthFlow,
                        gapsFlow,
                        eventsFlow,
                        usbFlow,
                        scansFlow,
                        findingsFlow,
                        scheduleFlow
                    ) { values ->
                        @Suppress("UNCHECKED_CAST")
                        DashboardPayload(
                            base = base,
                            health = values[0] as List<MonitoringHealth>,
                            gaps = values[1] as List<MonitoringGap>,
                            appEvents = values[2] as List<AppActivityEvent>,
                            usbEvents = values[3] as List<UsbConnectionObservation>,
                            scans = values[4] as List<ScanRun>,
                            findings = values[5] as List<FileChangeFinding>,
                            scheduleStatus = values[6] as MonitoringScheduleStatus?
                        )
                    }
                }.collect { payload ->
                    val readinessReport = try {
                        permissionStatusChecker?.checkAll()
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Exception) {
                        null
                    }
                    _uiState.value = buildUiState(payload, readinessReport)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = "Unable to load dashboard status: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }
        }
    }

    private fun buildUiState(
        payload: DashboardPayload,
        readinessReport: PermissionReadinessReport?
    ): DashboardUiState {
        val base = payload.base
        val session = base.targetSession
        val sessionPresentation = session?.let {
            SessionStatusMapper.present(
                session = it,
                modeState = base.modeState,
                healthList = payload.health,
                gapsList = payload.gaps,
                scansList = payload.scans
            )
        }

        val items = readinessReport?.items.orEmpty()
        val grantedCount = items.count { it.status == CapabilityStatus.GRANTED }
        val restrictedCount = items.count { it.status == CapabilityStatus.LIMITED }
        val missingCritical = items.filter {
            it.isCriticalForFullSession &&
                (it.status == CapabilityStatus.DENIED || it.status == CapabilityStatus.UNAVAILABLE)
        }
        val anyRestrictedOrMissing = items.any {
            it.status in setOf(
                CapabilityStatus.LIMITED,
                CapabilityStatus.DENIED,
                CapabilityStatus.UNAVAILABLE
            )
        }
        val readinessLevel = when {
            readinessReport == null -> ReadinessLevel.ACTION_REQUIRED
            missingCritical.isNotEmpty() -> ReadinessLevel.ACTION_REQUIRED
            anyRestrictedOrMissing -> ReadinessLevel.READY_WITH_RESTRICTIONS
            else -> ReadinessLevel.READY_FULL
        }

        val latestByCollector = payload.health
            .groupBy { it.collector }
            .mapValues { (_, list) -> list.maxByOrNull { it.checkedAtEpochMillis }!! }
        val unavailableCollectors = CollectorType.entries.count { collector ->
            val h = latestByCollector[collector]
            h == null || h.status in setOf(
                MonitoringStatus.NOT_RUNNING,
                MonitoringStatus.STOPPED,
                MonitoringStatus.INTERRUPTED,
                MonitoringStatus.PAUSED_BY_SYSTEM,
                MonitoringStatus.MANUAL_RESUME_REQUIRED,
                MonitoringStatus.RECOVERY_PENDING
            )
        }
        val activeGaps = payload.gaps.size

        val unobservableWarning = when {
            base.modeState.mode == OperatingMode.INACTIVE ->
                "Monitoring is currently INACTIVE; activity is not being observed."
            missingCritical.isNotEmpty() ->
                "Missing critical access (${missingCritical.joinToString { it.title }}); observation is incomplete."
            activeGaps > 0 ->
                "$activeGaps monitoring gap(s) recorded; unobservable intervals are never fabricated."
            else -> null
        }

        val usageHealth = latestByCollector[CollectorType.USAGE]
        val hasVerifiedStandbyCollection = base.modeState.mode == OperatingMode.LIGHTWEIGHT_STANDBY &&
            usageHealth?.status == MonitoringStatus.RUNNING &&
            usageHealth.lastSuccessfulCollectionAtEpochMillis != null

        val recentActivity = buildRecentActivity(payload)

        return DashboardUiState(
            isLoading = false,
            operatingModeState = base.modeState,
            standbyPreferenceEnabled = base.standbyEnabled,
            scheduleStatus = payload.scheduleStatus,
            hasVerifiedStandbyCollection = hasVerifiedStandbyCollection,
            activeOrLatestSession = session,
            sessionPresentation = sessionPresentation,
            readinessLevel = readinessLevel,
            grantedCapabilityCount = grantedCount,
            restrictedCapabilityCount = restrictedCount,
            missingCriticalCapabilityCount = missingCritical.size,
            missingCriticalTitles = missingCritical.map { it.title },
            unavailableCollectorCount = unavailableCollectors,
            activeGapCount = activeGaps,
            unobservableWarning = unobservableWarning,
            recentActivity = recentActivity,
            errorMessage = null
        )
    }

    private fun buildRecentActivity(payload: DashboardPayload): List<DashboardRecentActivityItem> {
        val labelMap = payload.base.targetSession?.configuration?.watchedApps
            ?.mapNotNull { app -> app.appLabelSnapshot?.takeIf { it.isNotBlank() }?.let { app.packageName to it } }
            ?.toMap()
            .orEmpty()

        val gapItems = payload.gaps.map { gap ->
            DashboardRecentActivityItem(
                id = "gap-${gap.id}",
                category = RecentActivityCategory.MONITORING_GAP,
                title = "${gap.reason.displayName()} (${gap.collector.displayName()})",
                summary = gap.details ?: "Recovery: ${gap.recoveryState.name}",
                timestampEpochMillis = gap.detectedAtEpochMillis,
                requiresAttention = true,
                classification = EvidenceClassification.UNAVAILABLE
            )
        }

        val findingItems = payload.findings.map { finding ->
            val qualifier = if (finding.classification == EvidenceClassification.INFERRED) {
                "inferred — not confirmed"
            } else {
                finding.classification.name.lowercase()
            }
            DashboardRecentActivityItem(
                id = "finding-${finding.id}",
                category = RecentActivityCategory.FILE_CHANGE,
                title = "File ${finding.type.name.lowercase().replace('_', ' ')} ($qualifier)",
                summary = finding.explanation,
                timestampEpochMillis = finding.changeAtEpochMillis ?: finding.comparedAtEpochMillis,
                requiresAttention = finding.type != FileChangeType.DUPLICATE,
                classification = finding.classification,
                findingId = finding.id,
                baselineScanId = finding.baselineScanId,
                comparisonScanId = finding.comparisonScanId
            )
        }

        val usbItems = payload.usbEvents.map { usb ->
            val label = when (usb.connectionState) {
                UsbConnectionState.CONNECTION_SIGNAL -> "USB Connection Signal"
                UsbConnectionState.DISCONNECTION_SIGNAL -> "USB Disconnection Signal"
                UsbConnectionState.UNKNOWN -> "USB Status Observation"
            }
            DashboardRecentActivityItem(
                id = "usb-${usb.id}",
                category = RecentActivityCategory.USB_SIGNAL,
                title = label,
                summary = usb.details ?: "Power=${usb.usbPowerPresent ?: "unknown"} (file transfer not proven)",
                timestampEpochMillis = usb.eventAtEpochMillis ?: usb.collectedAtEpochMillis,
                requiresAttention = usb.connectionState == UsbConnectionState.CONNECTION_SIGNAL,
                classification = usb.classification
            )
        }

        val appItems = payload.appEvents.map { event ->
            val (typeLabel, isScreenOrKeyguard) = ActivityTimelineViewModel.describeEventType(
                eventType = event.eventType,
                platformEventType = event.platformEventType
            )
            val appLabel = event.appLabelSnapshot?.takeIf { it.isNotBlank() }
                ?: labelMap[event.packageName]
                ?: if (isScreenOrKeyguard) "System Screen / Keyguard" else event.packageName
            DashboardRecentActivityItem(
                id = "app-${event.id}",
                category = if (isScreenOrKeyguard) {
                    RecentActivityCategory.SCREEN_KEYGUARD
                } else {
                    RecentActivityCategory.APP_ACTIVITY
                },
                title = "$appLabel — $typeLabel",
                summary = "${event.packageName}${if (event.wasWatched) " (Watched)" else ""}",
                timestampEpochMillis = event.eventAtEpochMillis,
                requiresAttention = event.wasWatched && !isScreenOrKeyguard,
                classification = event.classification
            )
        }

        return (gapItems + findingItems + usbItems + appItems)
            .sortedByDescending { it.timestampEpochMillis }
            .take(8)
    }

    private data class DashboardBaseInputs(
        val modeState: OperatingModeState,
        val standbyEnabled: Boolean,
        val targetSession: RepairSession?,
        val recordScope: RecordScope
    )

    private data class DashboardPayload(
        val base: DashboardBaseInputs,
        val health: List<MonitoringHealth>,
        val gaps: List<MonitoringGap>,
        val appEvents: List<AppActivityEvent>,
        val usbEvents: List<UsbConnectionObservation>,
        val scans: List<ScanRun>,
        val findings: List<FileChangeFinding>,
        val scheduleStatus: MonitoringScheduleStatus?
    )

    class Factory(
        private val context: Context,
        private val operatingModeRepository: OperatingModeRepository,
        private val sessionRepository: SessionRepository,
        private val monitoringController: MonitoringController,
        private val appActivityRepository: AppActivityRepository,
        private val fileInventoryRepository: FileInventoryRepository,
        private val usbObservationRepository: UsbObservationRepository? = null,
        private val scheduleStatusProvider: MonitoringScheduleStatusProvider? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(DashboardViewModel::class.java)) {
                return DashboardViewModel(
                    operatingModeRepository = operatingModeRepository,
                    sessionRepository = sessionRepository,
                    monitoringController = monitoringController,
                    appActivityRepository = appActivityRepository,
                    fileInventoryRepository = fileInventoryRepository,
                    usbObservationRepository = usbObservationRepository,
                    permissionStatusChecker = PermissionStatusChecker.create(
                        context.applicationContext,
                        fileInventoryRepository
                    ),
                    scheduleStatusProvider = scheduleStatusProvider
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
