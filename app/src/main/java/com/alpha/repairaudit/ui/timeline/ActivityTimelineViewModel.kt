package com.alpha.repairaudit.ui.timeline

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.alpha.repairaudit.core.model.AppActivityEvent
import com.alpha.repairaudit.core.model.AppActivityType
import com.alpha.repairaudit.core.model.CollectorType
import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.EvidenceSource
import com.alpha.repairaudit.core.model.GapIntervalKnowledge
import com.alpha.repairaudit.core.model.GapReason
import com.alpha.repairaudit.core.model.GapRecoveryState
import com.alpha.repairaudit.core.model.MonitoringGap
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.OperatingModeState
import com.alpha.repairaudit.core.model.RecordScope
import com.alpha.repairaudit.core.model.RepairSession
import com.alpha.repairaudit.core.model.UsbConnectionObservation
import com.alpha.repairaudit.core.model.UsbConnectionState
import com.alpha.repairaudit.core.model.WatchedApp
import com.alpha.repairaudit.core.repository.AppActivityRepository
import com.alpha.repairaudit.core.repository.MonitoringController
import com.alpha.repairaudit.core.repository.OperatingModeRepository
import com.alpha.repairaudit.core.repository.SessionRepository
import com.alpha.repairaudit.core.repository.UsbObservationRepository
import com.alpha.repairaudit.ui.sessions.SessionFormatters
import com.alpha.repairaudit.ui.sessions.SessionFormatters.displayName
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

/**
 * Filter categories on the Activity Timeline screen (B8.2).
 */
enum class TimelineFilter(val label: String) {
    ALL("All"),
    APP_ACTIVITY("App Activity"),
    SCREEN_KEYGUARD("Screen & Keyguard"),
    USB("USB Signals"),
    GAPS("Monitoring Gaps")
}

/**
 * Active query scope shown in [ActivityTimelineScreen].
 */
enum class TimelineScopeOption(val label: String) {
    SESSION("Session"),
    STANDBY("Standby")
}

/**
 * Unified chronological entry displayed in [ActivityTimelineScreen].
 */
sealed interface TimelineEntry {
    val id: String
    val timestampEpochMillis: Long

    data class AppEvent(
        override val id: String,
        override val timestampEpochMillis: Long,
        val collectedAtEpochMillis: Long,
        val packageName: String,
        val appLabel: String,
        val eventType: AppActivityType,
        val eventTypeLabel: String,
        val platformEventType: Int?,
        val isScreenOrKeyguardEvent: Boolean,
        val wasWatched: Boolean,
        val source: EvidenceSource,
        val classification: EvidenceClassification
    ) : TimelineEntry

    data class PackageEvent(val event: com.alpha.repairaudit.core.model.PackageChangeEvent) : TimelineEntry {
        override val id: String get() = event.id
        override val timestampEpochMillis: Long get() = event.eventAtEpochMillis ?: event.collectedAtEpochMillis
    }

    data class UsbEvent(
        override val id: String,
        override val timestampEpochMillis: Long,
        val collectedAtEpochMillis: Long,
        val connectionState: UsbConnectionState,
        val title: String,
        val usbPowerPresent: Boolean?,
        val mtpEnabled: Boolean?,
        val ptpEnabled: Boolean?,
        val classification: EvidenceClassification,
        val details: String?,
        val configured: Boolean? = null,
        val adbEnabled: Boolean? = null,
        val modeCapability: com.alpha.repairaudit.core.model.CapabilityStatus = com.alpha.repairaudit.core.model.CapabilityStatus.UNAVAILABLE
    ) : TimelineEntry

    data class GapEvent(
        override val id: String,
        override val timestampEpochMillis: Long,
        val collector: CollectorType,
        val reason: GapReason,
        val recoveryState: GapRecoveryState,
        val intervalKnowledge: GapIntervalKnowledge,
        val startedAtEpochMillis: Long?,
        val endedAtEpochMillis: Long?,
        val details: String?
    ) : TimelineEntry
}

/**
 * Immutable UI state for [ActivityTimelineScreen] (B8.2).
 */
data class ActivityTimelineUiState(
    val isLoading: Boolean = true,
    val selectedScope: TimelineScopeOption = TimelineScopeOption.SESSION,
    val canSwitchToStandby: Boolean = true,
    val activeSession: RepairSession? = null,
    val operatingMode: OperatingMode = OperatingMode.INACTIVE,
    val selectedFilter: TimelineFilter = TimelineFilter.ALL,
    val newestFirst: Boolean = true,
    val allEntries: List<TimelineEntry> = emptyList(),
    val filteredEntries: List<TimelineEntry> = emptyList(),
    val appActivityCount: Int = 0,
    val screenKeyguardCount: Int = 0,
    val usbObservationCount: Int = 0,
    val gapCount: Int = 0,
    val sessionWindowStartEpochMillis: Long? = null,
    val preSessionStandbyEntries: List<TimelineEntry> = emptyList(),
    val showPreSessionStandbyContext: Boolean = false,
    val errorMessage: String? = null
) {
    val hasScreenKeyguardObservations: Boolean
        get() = screenKeyguardCount > 0

    val preSessionStandbyCount: Int
        get() = preSessionStandbyEntries.size
}

/**
 * ViewModel driving B8.2 – Activity Timeline.
 * Reads [AppActivityEvent]s, optional [UsbConnectionObservation]s, and [MonitoringGap]s
 * from Member A's repositories within an explicit [RecordScope] so session and standby history
 * never mix silently.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ActivityTimelineViewModel(
    private val appActivityRepository: AppActivityRepository,
    private val sessionRepository: SessionRepository,
    private val operatingModeRepository: OperatingModeRepository,
    private val usbObservationRepository: UsbObservationRepository? = null,
    private val monitoringController: MonitoringController? = null,
    coroutineScope: CoroutineScope? = null,
    private val packageChangeRepository: com.alpha.repairaudit.core.repository.PackageChangeRepository? = null
) : ViewModel() {

    private val scope: CoroutineScope = coroutineScope ?: viewModelScope
    private val requestedSessionId = MutableStateFlow<String?>(null)
    private val scopeChoice = MutableStateFlow(TimelineScopeOption.SESSION)
    private val selectedFilter = MutableStateFlow(TimelineFilter.ALL)
    private val newestFirst = MutableStateFlow(true)
    private val showPreSessionStandbyContext = MutableStateFlow(false)

    private val _uiState = MutableStateFlow(ActivityTimelineUiState())
    val uiState: StateFlow<ActivityTimelineUiState> = _uiState.asStateFlow()

    init {
        observeTimeline()
    }

    fun loadSession(sessionId: String?) {
        val normalized = sessionId?.takeIf { it.isNotBlank() }
        if (requestedSessionId.value != normalized) {
            requestedSessionId.value = normalized
            if (normalized != null) {
                scopeChoice.value = TimelineScopeOption.SESSION
            }
        }
    }

    fun selectScope(option: TimelineScopeOption) {
        if (requestedSessionId.value != null && option == TimelineScopeOption.STANDBY) return
        scopeChoice.value = option
    }

    fun onSelectFilter(filter: TimelineFilter) {
        selectedFilter.value = filter
    }

    fun onToggleSortOrder() {
        newestFirst.value = !newestFirst.value
    }

    fun onTogglePreSessionStandbyContext() {
        showPreSessionStandbyContext.value = !showPreSessionStandbyContext.value
    }

    private fun observeTimeline() {
        scope.launch {
            try {
                combine(
                    operatingModeRepository.observeModeState(),
                    sessionRepository.observeSessions(),
                    appActivityRepository.observeWatchedApps(),
                    requestedSessionId,
                    scopeChoice
                ) { modeState, sessions, globalWatchedApps, explicitId, chosenScope ->
                    val targetSession = when {
                        explicitId != null -> sessions.firstOrNull { it.id == explicitId }
                        else -> sessions.firstOrNull { it.id == modeState.sessionId }
                            ?: sessions.maxByOrNull { it.createdAtEpochMillis }
                    }

                    val effectiveScope = when {
                        explicitId != null -> TimelineScopeOption.SESSION
                        chosenScope == TimelineScopeOption.SESSION && targetSession != null -> TimelineScopeOption.SESSION
                        else -> TimelineScopeOption.STANDBY
                    }

                    val recordScope: RecordScope = if (effectiveScope == TimelineScopeOption.SESSION &&
                        (explicitId != null || targetSession != null)
                    ) {
                        RecordScope.Session(explicitId ?: targetSession!!.id)
                    } else {
                        RecordScope.Standby
                    }

                    TimelineScopeInput(
                        modeState = modeState,
                        targetSession = targetSession,
                        globalWatchedApps = globalWatchedApps,
                        effectiveScope = effectiveScope,
                        recordScope = recordScope,
                        canSwitchToStandby = explicitId == null
                    )
                }.flatMapLatest { input ->
                    val eventsFlow = appActivityRepository.observeEvents(input.recordScope)
                    val usbFlow = usbObservationRepository?.observeObservations(input.recordScope)
                        ?: flowOf(emptyList())
                    val gapsFlow = monitoringController?.observeMonitoringGaps(input.recordScope)
                        ?: flowOf(emptyList())

                    // B8.7: Observe pre-session standby records strictly within RecordScope.Standby
                    // so they can appear as context without entering the session evidence window.
                    val standbyAppsFlow = if (input.effectiveScope == TimelineScopeOption.SESSION) {
                        appActivityRepository.observeEvents(RecordScope.Standby)
                    } else {
                        flowOf(emptyList())
                    }
                    val standbyUsbFlow = if (input.effectiveScope == TimelineScopeOption.SESSION && usbObservationRepository != null) {
                        usbObservationRepository.observeObservations(RecordScope.Standby)
                    } else {
                        flowOf(emptyList())
                    }
                    val standbyGapsFlow = if (input.effectiveScope == TimelineScopeOption.SESSION && monitoringController != null) {
                        monitoringController.observeMonitoringGaps(RecordScope.Standby)
                    } else {
                        flowOf(emptyList())
                    }

                    combine(
                        eventsFlow,
                        usbFlow,
                        gapsFlow,
                        standbyAppsFlow,
                        standbyUsbFlow,
                        standbyGapsFlow,
                        selectedFilter,
                        newestFirst,
                        showPreSessionStandbyContext,
                        (input.recordScope as? RecordScope.Session)?.let { packageChangeRepository?.observeEvents(it.sessionId) } ?: flowOf(emptyList<com.alpha.repairaudit.core.model.PackageChangeEvent>())
                    ) { values ->
                        @Suppress("UNCHECKED_CAST")
                        TimelinePayload(
                            input = input,
                            appEvents = values[0] as List<AppActivityEvent>,
                            usbEvents = values[1] as List<UsbConnectionObservation>,
                            gaps = values[2] as List<MonitoringGap>,
                            standbyAppEvents = values[3] as List<AppActivityEvent>,
                            standbyUsbEvents = values[4] as List<UsbConnectionObservation>,
                            standbyGaps = values[5] as List<MonitoringGap>,
                            filter = values[6] as TimelineFilter,
                            newestFirst = values[7] as Boolean,
                            showPreSessionStandbyContext = values[8] as Boolean,
                            packageEvents = values[9] as List<com.alpha.repairaudit.core.model.PackageChangeEvent>
                        )
                    }
                }.collect { payload ->
                    val labelMap = buildMap<String, String> {
                        payload.input.globalWatchedApps.forEach { app ->
                            app.appLabelSnapshot?.takeIf { it.isNotBlank() }?.let { put(app.packageName, it) }
                        }
                        payload.input.targetSession?.configuration?.watchedApps?.forEach { app ->
                            app.appLabelSnapshot?.takeIf { it.isNotBlank() }?.let { put(app.packageName, it) }
                        }
                    }

                    val mappedAppEvents = payload.appEvents.map { mapAppEvent(it, labelMap) }
                    val mappedUsbEvents = payload.usbEvents.map(::mapUsbEvent)
                    val mappedGaps = payload.gaps.map(::mapGapEvent)

                    val combined = (mappedAppEvents + mappedUsbEvents + mappedGaps + payload.packageEvents.map { TimelineEntry.PackageEvent(it) }).let { items ->
                        if (payload.newestFirst) {
                            items.sortedByDescending { it.timestampEpochMillis }
                        } else {
                            items.sortedBy { it.timestampEpochMillis }
                        }
                    }

                    val sessionWindowStart = payload.input.targetSession?.let {
                        it.startedAtEpochMillis ?: it.createdAtEpochMillis
                    }
                    val preSessionStandby = if (payload.input.effectiveScope == TimelineScopeOption.SESSION &&
                        sessionWindowStart != null
                    ) {
                        val rawStandby = payload.standbyAppEvents.map { mapAppEvent(it, labelMap) } +
                            payload.standbyUsbEvents.map(::mapUsbEvent) +
                            payload.standbyGaps.map(::mapGapEvent)
                        rawStandby
                            .filter { it.timestampEpochMillis < sessionWindowStart }
                            .let { items ->
                                if (payload.newestFirst) {
                                    items.sortedByDescending { it.timestampEpochMillis }
                                } else {
                                    items.sortedBy { it.timestampEpochMillis }
                                }
                            }
                    } else {
                        emptyList()
                    }

                    val filtered = applyFilter(combined, payload.filter)
                    val screenKeyguardCount = mappedAppEvents.count { it.isScreenOrKeyguardEvent }
                    val appActivityCount = mappedAppEvents.count { !it.isScreenOrKeyguardEvent }

                    _uiState.value = ActivityTimelineUiState(
                        isLoading = false,
                        selectedScope = payload.input.effectiveScope,
                        canSwitchToStandby = payload.input.canSwitchToStandby,
                        activeSession = payload.input.targetSession,
                        operatingMode = payload.input.modeState.mode,
                        selectedFilter = payload.filter,
                        newestFirst = payload.newestFirst,
                        allEntries = combined,
                        filteredEntries = filtered,
                        appActivityCount = appActivityCount,
                        screenKeyguardCount = screenKeyguardCount,
                        usbObservationCount = mappedUsbEvents.size,
                        gapCount = mappedGaps.size,
                        sessionWindowStartEpochMillis = sessionWindowStart,
                        preSessionStandbyEntries = preSessionStandby,
                        showPreSessionStandbyContext = payload.showPreSessionStandbyContext,
                        errorMessage = null
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = "Unable to load activity timeline: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }
        }
    }

    private fun applyFilter(
        entries: List<TimelineEntry>,
        filter: TimelineFilter
    ): List<TimelineEntry> = when (filter) {
        TimelineFilter.ALL -> entries
        TimelineFilter.APP_ACTIVITY -> entries.filterIsInstance<TimelineEntry.AppEvent>().filter { !it.isScreenOrKeyguardEvent }
        TimelineFilter.SCREEN_KEYGUARD -> entries.filterIsInstance<TimelineEntry.AppEvent>().filter { it.isScreenOrKeyguardEvent }
        TimelineFilter.USB -> entries.filterIsInstance<TimelineEntry.UsbEvent>()
        TimelineFilter.GAPS -> entries.filterIsInstance<TimelineEntry.GapEvent>()
    }

    private fun mapAppEvent(
        event: AppActivityEvent,
        labelLookup: Map<String, String>
    ): TimelineEntry.AppEvent {
        val (eventTypeLabel, isScreenOrKeyguard) = describeEventType(
            eventType = event.eventType,
            platformEventType = event.platformEventType
        )
        val resolvedLabel = event.appLabelSnapshot?.takeIf { it.isNotBlank() }
            ?: labelLookup[event.packageName]
            ?: if (isScreenOrKeyguard && (event.packageName == "android" || event.packageName == "com.android.systemui")) {
                "Android System (Screen / Keyguard)"
            } else {
                event.packageName
            }

        return TimelineEntry.AppEvent(
            id = event.id,
            timestampEpochMillis = event.eventAtEpochMillis,
            collectedAtEpochMillis = event.collectedAtEpochMillis,
            packageName = event.packageName,
            appLabel = resolvedLabel,
            eventType = event.eventType,
            eventTypeLabel = eventTypeLabel,
            platformEventType = event.platformEventType,
            isScreenOrKeyguardEvent = isScreenOrKeyguard,
            wasWatched = event.wasWatched,
            source = event.source,
            classification = event.classification
        )
    }

    private fun mapUsbEvent(observation: UsbConnectionObservation): TimelineEntry.UsbEvent {
        val title = when (observation.connectionState) {
            UsbConnectionState.CONNECTION_SIGNAL -> "USB Connection Signal"
            UsbConnectionState.DISCONNECTION_SIGNAL -> "USB Disconnection Signal"
            UsbConnectionState.UNKNOWN -> "USB Status Check"
        }
        return TimelineEntry.UsbEvent(
            id = observation.id,
            timestampEpochMillis = observation.eventAtEpochMillis ?: observation.collectedAtEpochMillis,
            collectedAtEpochMillis = observation.collectedAtEpochMillis,
            connectionState = observation.connectionState,
            title = title,
            usbPowerPresent = observation.usbPowerPresent,
            mtpEnabled = observation.mtpEnabled,
            ptpEnabled = observation.ptpEnabled,
            classification = observation.classification,
            details = observation.details,
            configured = observation.configured,
            adbEnabled = observation.adbEnabled,
            modeCapability = observation.modeCapability
        )
    }

    private fun mapGapEvent(gap: MonitoringGap): TimelineEntry.GapEvent {
        return TimelineEntry.GapEvent(
            id = gap.id,
            timestampEpochMillis = gap.startedAtEpochMillis ?: gap.detectedAtEpochMillis,
            collector = gap.collector,
            reason = gap.reason,
            recoveryState = gap.recoveryState,
            intervalKnowledge = gap.intervalKnowledge,
            startedAtEpochMillis = gap.startedAtEpochMillis,
            endedAtEpochMillis = gap.endedAtEpochMillis,
            details = gap.details
        )
    }

    companion object {
        // Android android.app.usage.UsageEvents.Event platform integer constants
        const val PLATFORM_EVENT_ACTIVITY_RESUMED = 1
        const val PLATFORM_EVENT_ACTIVITY_PAUSED = 2
        const val PLATFORM_EVENT_SCREEN_INTERACTIVE = 15
        const val PLATFORM_EVENT_SCREEN_NON_INTERACTIVE = 16
        const val PLATFORM_EVENT_KEYGUARD_SHOWN = 17
        const val PLATFORM_EVENT_KEYGUARD_HIDDEN = 18
        const val PLATFORM_EVENT_ACTIVITY_STOPPED = 23
        const val PLATFORM_EVENT_DEVICE_SHUTDOWN = 26
        const val PLATFORM_EVENT_DEVICE_STARTUP = 27

        fun describeEventType(
            eventType: AppActivityType,
            platformEventType: Int?
        ): Pair<String, Boolean> {
            return when (platformEventType) {
                PLATFORM_EVENT_SCREEN_INTERACTIVE -> "Screen Interactive (On)" to true
                PLATFORM_EVENT_SCREEN_NON_INTERACTIVE -> "Screen Non-Interactive (Off)" to true
                PLATFORM_EVENT_KEYGUARD_SHOWN -> "Keyguard Shown (Locked)" to true
                PLATFORM_EVENT_KEYGUARD_HIDDEN -> "Keyguard Hidden (Unlocked)" to true
                PLATFORM_EVENT_DEVICE_SHUTDOWN -> "Device Shutdown" to false
                PLATFORM_EVENT_DEVICE_STARTUP -> "Device Startup" to false
                PLATFORM_EVENT_ACTIVITY_RESUMED -> "Activity Resumed" to false
                PLATFORM_EVENT_ACTIVITY_PAUSED -> "Activity Paused" to false
                PLATFORM_EVENT_ACTIVITY_STOPPED -> "Activity Stopped" to false
                else -> when (eventType) {
                    AppActivityType.FOREGROUND -> "Moved to Foreground" to false
                    AppActivityType.BACKGROUND -> "Moved to Background" to false
                    AppActivityType.RESUMED -> "Activity Resumed" to false
                    AppActivityType.PAUSED -> "Activity Paused" to false
                    AppActivityType.STOPPED -> "Activity Stopped" to false
                    AppActivityType.SCREEN_INTERACTIVE -> "Screen Interactive (On)" to true
                    AppActivityType.SCREEN_NON_INTERACTIVE -> "Screen Non-Interactive (Off)" to true
                    AppActivityType.KEYGUARD_SHOWN -> "Keyguard Shown (Locked)" to true
                    AppActivityType.KEYGUARD_HIDDEN -> "Keyguard Hidden (Unlocked)" to true
                    AppActivityType.OTHER -> "Other Usage Event" to false
                }
            }
        }
    }

    private data class TimelineScopeInput(
        val modeState: OperatingModeState,
        val targetSession: RepairSession?,
        val globalWatchedApps: List<WatchedApp>,
        val effectiveScope: TimelineScopeOption,
        val recordScope: RecordScope,
        val canSwitchToStandby: Boolean
    )

    private data class TimelinePayload(
        val input: TimelineScopeInput,
        val appEvents: List<AppActivityEvent>,
        val usbEvents: List<UsbConnectionObservation>,
        val gaps: List<MonitoringGap>,
        val standbyAppEvents: List<AppActivityEvent>,
        val standbyUsbEvents: List<UsbConnectionObservation>,
        val standbyGaps: List<MonitoringGap>,
        val filter: TimelineFilter,
        val newestFirst: Boolean,
        val showPreSessionStandbyContext: Boolean,
        val packageEvents: List<com.alpha.repairaudit.core.model.PackageChangeEvent>
    )

    class Factory(
        private val appActivityRepository: AppActivityRepository,
        private val sessionRepository: SessionRepository,
        private val operatingModeRepository: OperatingModeRepository,
        private val usbObservationRepository: UsbObservationRepository? = null,
        private val monitoringController: MonitoringController? = null,
        private val packageChangeRepository: com.alpha.repairaudit.core.repository.PackageChangeRepository? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(ActivityTimelineViewModel::class.java)) {
                return ActivityTimelineViewModel(
                    appActivityRepository = appActivityRepository,
                    sessionRepository = sessionRepository,
                    operatingModeRepository = operatingModeRepository,
                    usbObservationRepository = usbObservationRepository,
                    monitoringController = monitoringController,
                    packageChangeRepository = packageChangeRepository
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
