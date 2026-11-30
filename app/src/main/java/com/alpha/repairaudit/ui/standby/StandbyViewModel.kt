package com.alpha.repairaudit.ui.standby

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.alpha.repairaudit.core.model.CollectorType
import com.alpha.repairaudit.core.model.MonitoringCommandResult
import com.alpha.repairaudit.core.model.MonitoringGap
import com.alpha.repairaudit.core.model.MonitoringHealth
import com.alpha.repairaudit.core.model.MonitoringRejectionReason
import com.alpha.repairaudit.core.model.MonitoringStatus
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.OperatingModeState
import com.alpha.repairaudit.core.model.RecordScope
import com.alpha.repairaudit.core.repository.MonitoringController
import com.alpha.repairaudit.core.repository.OperatingModeRepository
import com.alpha.repairaudit.monitoring.scheduling.MonitoringScheduleStatus
import com.alpha.repairaudit.monitoring.scheduling.MonitoringScheduleStatusProvider
import com.alpha.repairaudit.ui.navigation.SetupStateStore
import com.alpha.repairaudit.ui.navigation.SetupStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * Coordinates Lightweight Standby settings (B3.1) and status/delays/gaps display (B3.2)
 * using [MonitoringController], [OperatingModeRepository], and live [MonitoringScheduleStatusProvider].
 */
class StandbyViewModel(
    private val monitoringController: MonitoringController,
    private val operatingModeRepository: OperatingModeRepository,
    private val setupStateStore: SetupStateStore,
    private val clock: () -> Long = { System.currentTimeMillis() },
    coroutineScope: CoroutineScope? = null,
    private val scheduleStatusProvider: MonitoringScheduleStatusProvider? = null
) : ViewModel() {

    private val scope: CoroutineScope = coroutineScope ?: viewModelScope

    private val _uiState = MutableStateFlow(StandbyUiState())
    val uiState: StateFlow<StandbyUiState> = _uiState.asStateFlow()

    init {
        observeStandbyState()
    }

    private fun observeStandbyState() {
        scope.launch {
            try {
                val scheduleFlow: Flow<MonitoringScheduleStatus?> =
                    scheduleStatusProvider?.observeScheduleStatus() ?: flowOf(null)

                val baseFlow = combine(
                    monitoringController.observeModeState(),
                    operatingModeRepository.observeStandbyEnabled(),
                    setupStateStore.observeSetupStatus(),
                    scheduleFlow
                ) { modeState, standbyEnabled, setupStatus, scheduleStatus ->
                    StandbyBaseInput(
                        modeState = modeState,
                        standbyEnabled = standbyEnabled,
                        setupStatus = setupStatus,
                        scheduleStatus = scheduleStatus
                    )
                }

                combine(
                    baseFlow,
                    monitoringController.observeMonitoringHealth(RecordScope.Standby),
                    monitoringController.observeMonitoringGaps(RecordScope.Standby)
                ) { base, healthList, gapsList ->
                    buildUiState(
                        modeState = base.modeState,
                        standbyEnabled = base.standbyEnabled,
                        setupStatus = base.setupStatus,
                        scheduleStatus = base.scheduleStatus,
                        healthList = healthList,
                        gapsList = gapsList
                    )
                }.collect { computed ->
                    _uiState.value = computed.copy(
                        isUpdating = _uiState.value.isUpdating,
                        statusMessage = _uiState.value.statusMessage,
                        errorMessage = _uiState.value.errorMessage
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = "Unable to observe standby state: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }
        }
    }

    private fun buildUiState(
        modeState: OperatingModeState,
        standbyEnabled: Boolean,
        setupStatus: SetupStatus,
        scheduleStatus: MonitoringScheduleStatus?,
        healthList: List<MonitoringHealth>,
        gapsList: List<MonitoringGap>
    ): StandbyUiState {
        val latestPerCollector = healthList
            .groupBy { it.collector }
            .mapValues { (_, items) -> items.maxByOrNull { it.checkedAtEpochMillis }!! }

        val systemPaused = modeState.mode == OperatingMode.LIGHTWEIGHT_STANDBY &&
            latestPerCollector.values.any {
                it.status == MonitoringStatus.PAUSED_BY_SYSTEM ||
                    it.status == MonitoringStatus.INTERRUPTED ||
                    it.status == MonitoringStatus.MANUAL_RESUME_REQUIRED
            }

        val standbyWorkScheduled = scheduleStatus?.standbyWork?.isScheduled
        val workNotActuallyScheduled = standbyWorkScheduled == false

        val (displayState, pauseReason) = when {
            modeState.mode == OperatingMode.FULL_REPAIR_SESSION && standbyEnabled ->
                StandbyDisplayState.PAUSED to StandbyPauseReason.ACTIVE_FULL_SESSION
            modeState.mode == OperatingMode.FULL_REPAIR_SESSION ->
                StandbyDisplayState.DISABLED to StandbyPauseReason.NONE
            modeState.mode == OperatingMode.LIGHTWEIGHT_STANDBY && workNotActuallyScheduled ->
                StandbyDisplayState.PAUSED to StandbyPauseReason.SYSTEM_PAUSED
            modeState.mode == OperatingMode.LIGHTWEIGHT_STANDBY && systemPaused ->
                StandbyDisplayState.PAUSED to StandbyPauseReason.SYSTEM_PAUSED
            modeState.mode == OperatingMode.LIGHTWEIGHT_STANDBY ->
                StandbyDisplayState.ENABLED to StandbyPauseReason.NONE
            setupStatus.isStandbyPausedByOwner ->
                StandbyDisplayState.PAUSED to StandbyPauseReason.OWNER_PAUSED
            standbyEnabled ->
                StandbyDisplayState.PAUSED to StandbyPauseReason.SYSTEM_PAUSED
            else ->
                StandbyDisplayState.DISABLED to StandbyPauseReason.NONE
        }

        val latestSuccess = healthList
            .mapNotNull { it.lastSuccessfulCollectionAtEpochMillis }
            .maxOrNull()
        val latestCheck = healthList
            .maxOfOrNull { it.checkedAtEpochMillis }

        val hasVerifiedCollection = latestSuccess != null &&
            latestPerCollector[CollectorType.USAGE]?.status == MonitoringStatus.RUNNING

        val now = clock()
        val currentLag = if (displayState != StandbyDisplayState.DISABLED && latestSuccess != null && now >= latestSuccess) {
            now - latestSuccess
        } else {
            null
        }

        val collectorItems = latestPerCollector.values
            .sortedBy { it.collector.ordinal }
            .map { health ->
                val delay = health.lastSuccessfulCollectionAtEpochMillis?.let { lastOk ->
                    (health.checkedAtEpochMillis - lastOk).takeIf { it > 0L }
                }
                StandbyCollectorHealthItem(
                    collector = health.collector,
                    status = health.status,
                    checkedAtEpochMillis = health.checkedAtEpochMillis,
                    lastSuccessfulCollectionAtEpochMillis = health.lastSuccessfulCollectionAtEpochMillis,
                    observedDelayMillis = delay,
                    details = health.details
                )
            }

        val healthDelays = healthList.mapNotNull { health ->
            val lastOk = health.lastSuccessfulCollectionAtEpochMillis ?: return@mapNotNull null
            val delta = health.checkedAtEpochMillis - lastOk
            if (delta > 0L) {
                StandbyDelayObservation(
                    sourceLabel = "${health.collector.name} check lag",
                    delayMillis = delta,
                    observedAtEpochMillis = health.checkedAtEpochMillis
                )
            } else {
                null
            }
        }

        val gapItems = gapsList
            .sortedByDescending { it.detectedAtEpochMillis }
            .map { gap ->
                val duration = if (gap.startedAtEpochMillis != null && gap.endedAtEpochMillis != null) {
                    (gap.endedAtEpochMillis - gap.startedAtEpochMillis).coerceAtLeast(0L)
                } else {
                    null
                }
                StandbyGapItem(
                    id = gap.id,
                    collector = gap.collector,
                    reason = gap.reason,
                    recoveryState = gap.recoveryState,
                    intervalKnowledge = gap.intervalKnowledge,
                    startedAtEpochMillis = gap.startedAtEpochMillis,
                    endedAtEpochMillis = gap.endedAtEpochMillis,
                    detectedAtEpochMillis = gap.detectedAtEpochMillis,
                    durationMillis = duration,
                    details = gap.details
                )
            }

        val gapDelays = gapItems.mapNotNull { gap ->
            val duration = gap.durationMillis ?: return@mapNotNull null
            if (duration > 0L) {
                StandbyDelayObservation(
                    sourceLabel = "${gap.reason.name} (${gap.collector.name})",
                    delayMillis = duration,
                    observedAtEpochMillis = gap.detectedAtEpochMillis
                )
            } else {
                null
            }
        }

        val allDelays = (gapDelays + healthDelays)
            .sortedByDescending { it.observedAtEpochMillis }
        val maxDelay = allDelays.maxOfOrNull { it.delayMillis }

        return StandbyUiState(
            isLoading = false,
            displayState = displayState,
            pauseReason = pauseReason,
            operatingMode = modeState.mode,
            standbyPreferenceEnabled = standbyEnabled,
            isOwnerPaused = setupStatus.isStandbyPausedByOwner,
            activeFullSessionId = modeState.sessionId,
            isWorkScheduled = standbyWorkScheduled,
            workScheduleLabel = scheduleStatus?.standbyWork?.stateLabel ?: "Not monitored",
            hasVerifiedCollection = hasVerifiedCollection,
            latestSuccessfulCollectionAtEpochMillis = latestSuccess,
            latestHealthCheckAtEpochMillis = latestCheck,
            currentLagSinceLastSuccessMillis = currentLag,
            maxRecordedDelayMillis = maxDelay,
            delayObservations = allDelays,
            collectorHealthItems = collectorItems,
            gaps = gapItems
        )
    }

    /**
     * Enables Lightweight Standby through [MonitoringController].
     */
    fun enableStandby() {
        scope.launch {
            _uiState.value = _uiState.value.copy(
                isUpdating = true,
                statusMessage = null,
                errorMessage = null
            )
            try {
                when (val result = monitoringController.startLightweightStandby()) {
                    is MonitoringCommandResult.Success -> {
                        setupStateStore.setStandbyPausedByOwner(false)
                        _uiState.value = _uiState.value.copy(
                            isUpdating = false,
                            statusMessage = "Lightweight standby enabled and WorkManager periodic schedule requested."
                        )
                    }
                    is MonitoringCommandResult.Rejected -> {
                        val reasonMessage = result.message ?: when (result.reason) {
                            MonitoringRejectionReason.FULL_SESSION_ACTIVE,
                            MonitoringRejectionReason.FULL_SESSION_ALREADY_ACTIVE ->
                                "Cannot enable Lightweight standby while a Full Repair Session is active."
                            else -> "Request rejected: ${result.reason.name}"
                        }
                        _uiState.value = _uiState.value.copy(
                            isUpdating = false,
                            errorMessage = reasonMessage
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isUpdating = false,
                    errorMessage = "Failed to enable standby: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }
        }
    }

    /**
     * Pauses Lightweight Standby: stops standby execution via [MonitoringController] while
     * recording an owner-paused state so it is clearly distinguished from Disabled.
     */
    fun pauseStandby() {
        scope.launch {
            val currentMode = _uiState.value.operatingMode
            if (currentMode == OperatingMode.FULL_REPAIR_SESSION) {
                _uiState.value = _uiState.value.copy(
                    statusMessage = "Lightweight standby is already paused while the Full Repair Session is active.",
                    errorMessage = null
                )
                return@launch
            }

            _uiState.value = _uiState.value.copy(
                isUpdating = true,
                statusMessage = null,
                errorMessage = null
            )
            try {
                when (val result = monitoringController.stopLightweightStandby()) {
                    is MonitoringCommandResult.Success -> {
                        setupStateStore.setStandbyPausedByOwner(true)
                        _uiState.value = _uiState.value.copy(
                            isUpdating = false,
                            statusMessage = "Lightweight standby paused. Periodic WorkManager runs are stopped until you resume."
                        )
                    }
                    is MonitoringCommandResult.Rejected -> {
                        _uiState.value = _uiState.value.copy(
                            isUpdating = false,
                            errorMessage = result.message ?: "Unable to pause standby (${result.reason.name})."
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isUpdating = false,
                    errorMessage = "Failed to pause standby: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }
        }
    }

    /**
     * Disables Lightweight Standby via [MonitoringController] and clears owner-pause flag.
     */
    fun disableStandby() {
        scope.launch {
            _uiState.value = _uiState.value.copy(
                isUpdating = true,
                statusMessage = null,
                errorMessage = null
            )
            try {
                when (val result = monitoringController.stopLightweightStandby()) {
                    is MonitoringCommandResult.Success -> {
                        setupStateStore.setStandbyPausedByOwner(false)
                        val note = if (result.modeState.mode == OperatingMode.FULL_REPAIR_SESSION) {
                            "Standby preference disabled; active Full Repair Session continues uninterrupted."
                        } else {
                            "Lightweight standby disabled."
                        }
                        _uiState.value = _uiState.value.copy(
                            isUpdating = false,
                            statusMessage = note
                        )
                    }
                    is MonitoringCommandResult.Rejected -> {
                        _uiState.value = _uiState.value.copy(
                            isUpdating = false,
                            errorMessage = result.message ?: "Unable to disable standby (${result.reason.name})."
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isUpdating = false,
                    errorMessage = "Failed to disable standby: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }
        }
    }

    fun clearMessages() {
        _uiState.value = _uiState.value.copy(statusMessage = null, errorMessage = null)
    }

    private data class StandbyBaseInput(
        val modeState: OperatingModeState,
        val standbyEnabled: Boolean,
        val setupStatus: SetupStatus,
        val scheduleStatus: MonitoringScheduleStatus?
    )

    class Factory(
        private val monitoringController: MonitoringController,
        private val operatingModeRepository: OperatingModeRepository,
        private val setupStateStore: SetupStateStore,
        private val scheduleStatusProvider: MonitoringScheduleStatusProvider? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(StandbyViewModel::class.java)) {
                return StandbyViewModel(
                    monitoringController = monitoringController,
                    operatingModeRepository = operatingModeRepository,
                    setupStateStore = setupStateStore,
                    scheduleStatusProvider = scheduleStatusProvider
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
