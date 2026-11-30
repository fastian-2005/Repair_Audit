package com.alpha.repairaudit.ui.health

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.alpha.repairaudit.core.model.CapabilityId
import com.alpha.repairaudit.core.model.CapabilityStatus
import com.alpha.repairaudit.core.model.CollectorType
import com.alpha.repairaudit.core.model.GapIntervalKnowledge
import com.alpha.repairaudit.core.model.GapReason
import com.alpha.repairaudit.core.model.GapRecoveryState
import com.alpha.repairaudit.core.model.MonitoringGap
import com.alpha.repairaudit.core.model.MonitoringHealth
import com.alpha.repairaudit.core.model.MonitoringStatus
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.OperatingModeState
import com.alpha.repairaudit.core.model.PermissionSnapshot
import com.alpha.repairaudit.core.model.RecordScope
import com.alpha.repairaudit.core.model.RecoveryTrigger
import com.alpha.repairaudit.core.model.RepairSession
import com.alpha.repairaudit.core.repository.FileInventoryRepository
import com.alpha.repairaudit.core.repository.MonitoringController
import com.alpha.repairaudit.core.repository.OperatingModeRepository
import com.alpha.repairaudit.core.repository.SessionRepository
import com.alpha.repairaudit.ui.permissions.CheckedPermissionItem
import com.alpha.repairaudit.ui.permissions.PermissionReadinessReport
import com.alpha.repairaudit.ui.permissions.PermissionResolutionAction
import com.alpha.repairaudit.ui.permissions.PermissionStatusChecker
import com.alpha.repairaudit.ui.sessions.SessionFormatters.displayName
import com.alpha.repairaudit.ui.standby.StandbyFormatters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch

/**
 * Scope selector for the Monitoring Health screen (B8.4).
 */
enum class MonitoringHealthScope(val label: String) {
    SESSION("Session"),
    STANDBY("Standby")
}

data class CollectorHealthDisplayItem(
    val collector: CollectorType,
    val status: MonitoringStatus?,
    val isUnavailable: Boolean,
    val unavailabilityReason: String?,
    val checkedAtEpochMillis: Long?,
    val lastSuccessfulCollectionAtEpochMillis: Long?,
    val observedDelayMillis: Long?,
    val details: String?
)

data class PermissionLossNotice(
    val title: String,
    val capability: CapabilityId?,
    val baselineStatus: CapabilityStatus?,
    val currentStatus: CapabilityStatus,
    val lostSinceBaseline: Boolean,
    val reason: String,
    val resolutionAction: PermissionResolutionAction
)

data class CollectionDelayItem(
    val sourceLabel: String,
    val delayMillis: Long,
    val observedAtEpochMillis: Long,
    val details: String?
)

data class MonitoringGapDisplayItem(
    val id: String,
    val collector: CollectorType,
    val reason: GapReason,
    val recoveryState: GapRecoveryState,
    val intervalKnowledge: GapIntervalKnowledge,
    val startedAtEpochMillis: Long?,
    val endedAtEpochMillis: Long?,
    val detectedAtEpochMillis: Long,
    val durationMillis: Long?,
    val details: String?,
    val unobservableStatement: String
)

/**
 * Immutable UI state for [MonitoringHealthScreen] (B8.4).
 */
data class MonitoringHealthUiState(
    val isLoading: Boolean = true,
    val isRecovering: Boolean = false,
    val selectedScope: MonitoringHealthScope = MonitoringHealthScope.SESSION,
    val activeSessionId: String? = null,
    val targetSession: RepairSession? = null,
    val canSwitchToStandby: Boolean = true,
    val operatingModeState: OperatingModeState = OperatingModeState(
        mode = OperatingMode.INACTIVE,
        sessionId = null,
        updatedAtEpochMillis = 0L
    ),
    val standbyEnabled: Boolean = false,
    val canObserveFullActivity: Boolean = false,
    val unobservableHeadline: String = "Checking monitoring health...",
    val unobservableReasons: List<String> = emptyList(),
    val collectorItems: List<CollectorHealthDisplayItem> = emptyList(),
    val unavailableCollectors: List<CollectorHealthDisplayItem> = emptyList(),
    val permissionLosses: List<PermissionLossNotice> = emptyList(),
    val collectionDelays: List<CollectionDelayItem> = emptyList(),
    val monitoringGaps: List<MonitoringGapDisplayItem> = emptyList(),
    val latestHealthCheckAtEpochMillis: Long? = null,
    val latestSuccessfulCollectionAtEpochMillis: Long? = null,
    val currentElapsedSinceSuccessMillis: Long? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null
)

/**
 * ViewModel backing B8.4 – Monitoring Health Screen.
 * Surfaces collector availability, permission losses, collection delays, monitoring gaps,
 * and explicit statements whenever activity could not be observed.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MonitoringHealthViewModel(
    private val operatingModeRepository: OperatingModeRepository,
    private val sessionRepository: SessionRepository,
    private val monitoringController: MonitoringController,
    private val permissionStatusChecker: PermissionStatusChecker? = null,
    coroutineScope: CoroutineScope? = null,
    private val clock: () -> Long = { System.currentTimeMillis() }
) : ViewModel() {

    private val scope: CoroutineScope = coroutineScope ?: viewModelScope
    private val requestedSessionId = MutableStateFlow<String?>(null)
    private val scopeChoice = MutableStateFlow(MonitoringHealthScope.SESSION)
    private val refreshTick = MutableStateFlow(0)

    private val _uiState = MutableStateFlow(MonitoringHealthUiState())
    val uiState: StateFlow<MonitoringHealthUiState> = _uiState.asStateFlow()

    init {
        observeHealth()
    }

    fun loadSession(sessionId: String?) {
        val normalized = sessionId?.takeIf { it.isNotBlank() }
        if (requestedSessionId.value != normalized) {
            requestedSessionId.value = normalized
            if (normalized != null) {
                scopeChoice.value = MonitoringHealthScope.SESSION
            }
        }
    }

    fun selectScope(scopeOption: MonitoringHealthScope) {
        if (requestedSessionId.value != null && scopeOption == MonitoringHealthScope.STANDBY) {
            return
        }
        scopeChoice.value = scopeOption
    }

    fun refresh() {
        refreshTick.value += 1
    }

    fun onRunManualRecovery() {
        val current = _uiState.value
        if (current.isRecovering) return
        _uiState.value = current.copy(isRecovering = true, statusMessage = null, errorMessage = null)

        scope.launch {
            try {
                val outcome = monitoringController.recover(RecoveryTrigger.MANUAL)
                _uiState.value = _uiState.value.copy(
                    isRecovering = false,
                    statusMessage = "Recovery check completed (${outcome.status.name}; ${outcome.gapIds.size} gap(s) referenced). ${outcome.details ?: ""}".trim()
                )
                refreshTick.value += 1
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isRecovering = false,
                    errorMessage = "Recovery check failed: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }
        }
    }

    private fun observeHealth() {
        scope.launch {
            try {
                combine(
                    operatingModeRepository.observeModeState(),
                    operatingModeRepository.observeStandbyEnabled(),
                    sessionRepository.observeSessions(),
                    requestedSessionId,
                    scopeChoice,
                    refreshTick
                ) { values ->
                    val modeState = values[0] as OperatingModeState
                    val standbyEnabled = values[1] as Boolean
                    @Suppress("UNCHECKED_CAST")
                    val sessions = values[2] as List<RepairSession>
                    val explicitId = values[3] as String?
                    val selectedScope = values[4] as MonitoringHealthScope

                    val targetSession = when {
                        explicitId != null -> sessions.firstOrNull { it.id == explicitId }
                        else -> sessions.firstOrNull { it.id == modeState.sessionId }
                            ?: sessions.maxByOrNull { it.createdAtEpochMillis }
                    }

                    val effectiveScope = when {
                        explicitId != null -> MonitoringHealthScope.SESSION
                        selectedScope == MonitoringHealthScope.SESSION && targetSession != null -> MonitoringHealthScope.SESSION
                        else -> MonitoringHealthScope.STANDBY
                    }

                    val recordScope: RecordScope = if (effectiveScope == MonitoringHealthScope.SESSION && targetSession != null) {
                        RecordScope.Session(targetSession.id)
                    } else {
                        RecordScope.Standby
                    }

                    ScopeInputs(
                        modeState = modeState,
                        standbyEnabled = standbyEnabled,
                        targetSession = targetSession,
                        effectiveScope = effectiveScope,
                        recordScope = recordScope,
                        canSwitchToStandby = explicitId == null
                    )
                }.flatMapLatest { inputs ->
                    combine(
                        monitoringController.observeMonitoringHealth(inputs.recordScope),
                        monitoringController.observeMonitoringGaps(inputs.recordScope)
                    ) { health, gaps ->
                        Triple(inputs, health, gaps)
                    }
                }.collect { (inputs, health, gaps) ->
                    val readinessReport = try {
                        permissionStatusChecker?.checkAll()
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Exception) {
                        null
                    }
                    val snapshots = if (inputs.effectiveScope == MonitoringHealthScope.SESSION && inputs.targetSession != null) {
                        try {
                            sessionRepository.getPermissionSnapshots(inputs.targetSession.id)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Exception) {
                            emptyList()
                        }
                    } else {
                        emptyList()
                    }

                    val nextState = buildUiState(
                        previous = _uiState.value,
                        inputs = inputs,
                        healthList = health,
                        gapList = gaps,
                        readinessReport = readinessReport,
                        baselineSnapshot = snapshots.minByOrNull { it.capturedAtEpochMillis },
                        nowEpochMillis = clock()
                    )
                    _uiState.value = nextState
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = "Unable to observe monitoring health: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }
        }
    }

    private fun buildUiState(
        previous: MonitoringHealthUiState,
        inputs: ScopeInputs,
        healthList: List<MonitoringHealth>,
        gapList: List<MonitoringGap>,
        readinessReport: PermissionReadinessReport?,
        baselineSnapshot: PermissionSnapshot?,
        nowEpochMillis: Long
    ): MonitoringHealthUiState {
        val checkedByCap = readinessReport?.items?.associateBy { it.capability }.orEmpty()
        val latestHealthByCollector = healthList
            .groupBy { it.collector }
            .mapValues { (_, items) -> items.maxByOrNull { it.checkedAtEpochMillis }!! }

        val collectorItems = CollectorType.entries.map { collector ->
            val snapshot = latestHealthByCollector[collector]
            val observedDelay = snapshot?.lastSuccessfulCollectionAtEpochMillis?.let { last ->
                (snapshot.checkedAtEpochMillis - last).takeIf { it >= 0L }
            }
            val capabilityIssue = capabilityIssueForCollector(collector, checkedByCap)
            val statusUnavailable = snapshot == null || snapshot.status in setOf(
                MonitoringStatus.NOT_RUNNING,
                MonitoringStatus.STOPPED,
                MonitoringStatus.INTERRUPTED,
                MonitoringStatus.PAUSED_BY_SYSTEM,
                MonitoringStatus.MANUAL_RESUME_REQUIRED,
                MonitoringStatus.RECOVERY_PENDING
            )
            val isUnavailable = capabilityIssue != null || statusUnavailable
            val reason = when {
                capabilityIssue != null -> capabilityIssue
                snapshot == null -> when {
                    inputs.modeState.mode == OperatingMode.INACTIVE ->
                        "Monitoring is currently INACTIVE; no health check recorded in this scope."
                    else ->
                        "No recent health check reported for ${collector.displayName()} in this scope."
                }
                snapshot.status == MonitoringStatus.NOT_RUNNING || snapshot.status == MonitoringStatus.STOPPED ->
                    snapshot.details ?: "${collector.displayName()} is ${snapshot.status.name.lowercase().replace('_', ' ')}."
                snapshot.status == MonitoringStatus.INTERRUPTED ||
                    snapshot.status == MonitoringStatus.PAUSED_BY_SYSTEM ||
                    snapshot.status == MonitoringStatus.MANUAL_RESUME_REQUIRED ||
                    snapshot.status == MonitoringStatus.RECOVERY_PENDING ->
                    snapshot.details ?: "${collector.displayName()} status is ${snapshot.status.name}."
                else -> null
            }
            CollectorHealthDisplayItem(
                collector = collector,
                status = snapshot?.status,
                isUnavailable = isUnavailable,
                unavailabilityReason = reason,
                checkedAtEpochMillis = snapshot?.checkedAtEpochMillis,
                lastSuccessfulCollectionAtEpochMillis = snapshot?.lastSuccessfulCollectionAtEpochMillis,
                observedDelayMillis = observedDelay,
                details = snapshot?.details
            )
        }

        val unavailableCollectors = collectorItems.filter { it.isUnavailable }

        val permissionLosses = buildPermissionLosses(
            checkedByCap = checkedByCap,
            baselineSnapshot = baselineSnapshot,
            gaps = gapList
        )

        val collectionDelays = buildList {
            collectorItems.forEach { item ->
                val delay = item.observedDelayMillis
                if (delay != null && delay > 0L && item.checkedAtEpochMillis != null) {
                    add(
                        CollectionDelayItem(
                            sourceLabel = "${item.collector.displayName()} lag at check",
                            delayMillis = delay,
                            observedAtEpochMillis = item.checkedAtEpochMillis,
                            details = "Elapsed between last successful collection and health check."
                        )
                    )
                }
            }
            gapList.filter { it.reason == GapReason.SYSTEM_DELAYED_WORK }.forEach { gap ->
                val duration = if (gap.startedAtEpochMillis != null && gap.endedAtEpochMillis != null) {
                    (gap.endedAtEpochMillis!! - gap.startedAtEpochMillis!!).coerceAtLeast(0L)
                } else {
                    (gap.detectedAtEpochMillis - (gap.startedAtEpochMillis ?: gap.detectedAtEpochMillis)).coerceAtLeast(0L)
                }
                add(
                    CollectionDelayItem(
                        sourceLabel = "System delayed work (${gap.collector.displayName()})",
                        delayMillis = duration,
                        observedAtEpochMillis = gap.detectedAtEpochMillis,
                        details = gap.details ?: "${gap.intervalKnowledge.displayName()}."
                    )
                )
            }
        }.sortedByDescending { it.observedAtEpochMillis }

        val monitoringGaps = gapList
            .sortedByDescending { it.detectedAtEpochMillis }
            .map { gap ->
                val duration = if (gap.startedAtEpochMillis != null && gap.endedAtEpochMillis != null) {
                    (gap.endedAtEpochMillis!! - gap.startedAtEpochMillis!!).coerceAtLeast(0L)
                } else {
                    null
                }
                val statement = when (gap.intervalKnowledge) {
                    GapIntervalKnowledge.EXACT ->
                        "Activity could not be observed from ${StandbyFormatters.formatTimestamp(gap.startedAtEpochMillis)} to ${StandbyFormatters.formatTimestamp(gap.endedAtEpochMillis)}."
                    GapIntervalKnowledge.ESTIMATED ->
                        "Estimated unobservable window from ${StandbyFormatters.formatTimestamp(gap.startedAtEpochMillis)} to ${StandbyFormatters.formatTimestamp(gap.endedAtEpochMillis)}."
                    GapIntervalKnowledge.OPEN_OR_END_UNKNOWN ->
                        "Unobservable since ${StandbyFormatters.formatTimestamp(gap.startedAtEpochMillis)}; gap end is open or unknown."
                    GapIntervalKnowledge.UNKNOWN ->
                        "Monitoring was interrupted, and the exact unobservable interval is unknown (never reconstructed)."
                }
                MonitoringGapDisplayItem(
                    id = gap.id,
                    collector = gap.collector,
                    reason = gap.reason,
                    recoveryState = gap.recoveryState,
                    intervalKnowledge = gap.intervalKnowledge,
                    startedAtEpochMillis = gap.startedAtEpochMillis,
                    endedAtEpochMillis = gap.endedAtEpochMillis,
                    detectedAtEpochMillis = gap.detectedAtEpochMillis,
                    durationMillis = duration,
                    details = gap.details,
                    unobservableStatement = statement
                )
            }

        val latestHealthCheck = healthList.maxOfOrNull { it.checkedAtEpochMillis }
        val latestSuccess = healthList.mapNotNull { it.lastSuccessfulCollectionAtEpochMillis }.maxOrNull()
        val elapsedSinceSuccess = latestSuccess?.let { (nowEpochMillis - it).coerceAtLeast(0L) }

        val unobservableReasons = buildList {
            if (inputs.modeState.mode == OperatingMode.INACTIVE) {
                add(
                    if (inputs.standbyEnabled) {
                        "Operating mode is INACTIVE even though standby preference is enabled; background monitoring is not currently running."
                    } else {
                        "Operating mode is INACTIVE and Lightweight Standby is disabled; the app is not observing background activity."
                    }
                )
            }
            unavailableCollectors.forEach { item ->
                add("${item.collector.displayName()} unavailable: ${item.unavailabilityReason ?: item.status?.name ?: "No signal"}")
            }
            permissionLosses.forEach { loss ->
                val prefix = if (loss.lostSinceBaseline) "Permission lost after baseline" else "Missing/restricted permission"
                add("$prefix (${loss.title}): ${loss.reason}")
            }
            monitoringGaps.forEach { gap ->
                add("${gap.reason.displayName()}: ${gap.unobservableStatement}")
            }
        }.distinct()

        val canObserveFull = inputs.modeState.mode != OperatingMode.INACTIVE &&
            unavailableCollectors.isEmpty() &&
            permissionLosses.none { it.lostSinceBaseline || it.currentStatus == CapabilityStatus.DENIED || it.currentStatus == CapabilityStatus.UNAVAILABLE } &&
            monitoringGaps.none { it.recoveryState != GapRecoveryState.RECOVERED }

        val headline = when {
            inputs.modeState.mode == OperatingMode.INACTIVE ->
                "Activity Not Observed (Monitoring Inactive)"
            unobservableReasons.isEmpty() ->
                "Monitoring Healthy — Selected Collectors Active"
            unavailableCollectors.isNotEmpty() || permissionLosses.isNotEmpty() ->
                "Observation Limited — Unavailable Collectors or Permission Loss"
            else ->
                "Monitoring Gaps or Delays Recorded"
        }

        return previous.copy(
            isLoading = false,
            selectedScope = inputs.effectiveScope,
            activeSessionId = inputs.targetSession?.id,
            targetSession = inputs.targetSession,
            canSwitchToStandby = inputs.canSwitchToStandby,
            operatingModeState = inputs.modeState,
            standbyEnabled = inputs.standbyEnabled,
            canObserveFullActivity = canObserveFull,
            unobservableHeadline = headline,
            unobservableReasons = unobservableReasons,
            collectorItems = collectorItems,
            unavailableCollectors = unavailableCollectors,
            permissionLosses = permissionLosses,
            collectionDelays = collectionDelays,
            monitoringGaps = monitoringGaps,
            latestHealthCheckAtEpochMillis = latestHealthCheck,
            latestSuccessfulCollectionAtEpochMillis = latestSuccess,
            currentElapsedSinceSuccessMillis = elapsedSinceSuccess
        )
    }

    private fun capabilityIssueForCollector(
        collector: CollectorType,
        checkedByCap: Map<CapabilityId, CheckedPermissionItem>
    ): String? {
        if (checkedByCap.isEmpty()) return null
        return when (collector) {
            CollectorType.USAGE -> {
                val usage = checkedByCap[CapabilityId.USAGE_ACCESS]
                if (usage != null && usage.status in setOf(CapabilityStatus.DENIED, CapabilityStatus.UNAVAILABLE, CapabilityStatus.UNSUPPORTED)) {
                    "Usage Access is ${usage.status.name}: ${usage.details}"
                } else {
                    null
                }
            }
            CollectorType.USB -> {
                val usb = checkedByCap[CapabilityId.USB_CONNECTION_OBSERVATION]
                if (usb != null && usb.status in setOf(CapabilityStatus.UNSUPPORTED, CapabilityStatus.UNAVAILABLE, CapabilityStatus.DENIED)) {
                    "USB observation is ${usb.status.name}: ${usb.details}"
                } else {
                    null
                }
            }
            CollectorType.FILE_SCAN -> {
                val saf = checkedByCap[CapabilityId.SAF_FOLDER_ACCESS]
                val media = checkedByCap[CapabilityId.MEDIASTORE_ACCESS]
                val safBlocked = saf != null && saf.status in setOf(CapabilityStatus.DENIED, CapabilityStatus.UNAVAILABLE)
                val mediaBlocked = media != null && media.status in setOf(CapabilityStatus.DENIED, CapabilityStatus.UNAVAILABLE)
                when {
                    safBlocked && mediaBlocked ->
                        "Both SAF folder access and MediaStore permissions are ${saf!!.status.name}/${media!!.status.name}."
                    saf != null && saf.status == CapabilityStatus.LIMITED ->
                        "SAF folder scope is partially revoked or unavailable (${saf.details})."
                    media != null && media.status == CapabilityStatus.LIMITED ->
                        "MediaStore access is limited to user-selected items (${media.details})."
                    else -> null
                }
            }
            CollectorType.SESSION_CONTROLLER -> {
                val bg = checkedByCap[CapabilityId.BACKGROUND_EXECUTION]
                if (bg != null && bg.status in setOf(CapabilityStatus.DENIED, CapabilityStatus.LIMITED)) {
                    "Background WorkManager execution is ${bg.status.name}: ${bg.details}"
                } else {
                    null
                }
            }
        }
    }

    private fun buildPermissionLosses(
        checkedByCap: Map<CapabilityId, CheckedPermissionItem>,
        baselineSnapshot: PermissionSnapshot?,
        gaps: List<MonitoringGap>
    ): List<PermissionLossNotice> {
        val notices = mutableListOf<PermissionLossNotice>()
        val seenCaps = mutableSetOf<CapabilityId>()

        // 1. Compare session baseline PermissionSnapshot vs current live state
        baselineSnapshot?.results?.forEach { baselineResult ->
            val currentItem = checkedByCap[baselineResult.capability] ?: return@forEach
            val degraded = (baselineResult.status == CapabilityStatus.GRANTED &&
                currentItem.status in setOf(CapabilityStatus.DENIED, CapabilityStatus.LIMITED, CapabilityStatus.UNAVAILABLE)) ||
                (baselineResult.status == CapabilityStatus.LIMITED &&
                    currentItem.status in setOf(CapabilityStatus.DENIED, CapabilityStatus.UNAVAILABLE))
            if (degraded) {
                seenCaps += baselineResult.capability
                notices += PermissionLossNotice(
                    title = currentItem.title,
                    capability = baselineResult.capability,
                    baselineStatus = baselineResult.status,
                    currentStatus = currentItem.status,
                    lostSinceBaseline = true,
                    reason = "Degraded from ${baselineResult.status.name} at baseline to ${currentItem.status.name}. ${currentItem.details}",
                    resolutionAction = currentItem.resolutionAction
                )
            }
        }

        // 2. Include current critical or background restrictions not already listed
        checkedByCap.values.forEach { item ->
            if (item.capability in seenCaps) return@forEach
            if (item.status == CapabilityStatus.UNSUPPORTED && !item.isCriticalForFullSession) return@forEach
            if (item.status in setOf(CapabilityStatus.DENIED, CapabilityStatus.LIMITED, CapabilityStatus.UNAVAILABLE)) {
                seenCaps += item.capability
                notices += PermissionLossNotice(
                    title = item.title,
                    capability = item.capability,
                    baselineStatus = baselineSnapshot?.resultOf(item.capability)?.status,
                    currentStatus = item.status,
                    lostSinceBaseline = false,
                    reason = "${item.details} ${item.functionalImpact}".trim(),
                    resolutionAction = item.resolutionAction
                )
            }
        }

        // 3. Include permission/storage loss gaps recorded during monitoring
        val permissionGapReasons = setOf(
            GapReason.PERMISSION_REVOKED,
            GapReason.PERMISSION_LOST,
            GapReason.STORAGE_ACCESS_LOST,
            GapReason.PROVIDER_UNAVAILABLE
        )
        gaps.filter { it.reason in permissionGapReasons }.forEach { gap ->
            val mappedAction = when (gap.reason) {
                GapReason.PERMISSION_REVOKED, GapReason.PERMISSION_LOST ->
                    if (gap.collector == CollectorType.USAGE) PermissionResolutionAction.OPEN_USAGE_ACCESS
                    else PermissionResolutionAction.OPEN_APP_SETTINGS
                GapReason.STORAGE_ACCESS_LOST, GapReason.PROVIDER_UNAVAILABLE ->
                    PermissionResolutionAction.OPEN_SAF_FOLDERS
                else -> PermissionResolutionAction.NONE
            }
            notices += PermissionLossNotice(
                title = "${gap.reason.displayName()} (${gap.collector.displayName()})",
                capability = null,
                baselineStatus = null,
                currentStatus = CapabilityStatus.DENIED,
                lostSinceBaseline = true,
                reason = gap.details ?: "Permission or provider access loss recorded at ${StandbyFormatters.formatTimestamp(gap.detectedAtEpochMillis)}.",
                resolutionAction = mappedAction
            )
        }

        return notices
    }

    private data class ScopeInputs(
        val modeState: OperatingModeState,
        val standbyEnabled: Boolean,
        val targetSession: RepairSession?,
        val effectiveScope: MonitoringHealthScope,
        val recordScope: RecordScope,
        val canSwitchToStandby: Boolean
    )

    class Factory(
        private val context: Context,
        private val operatingModeRepository: OperatingModeRepository,
        private val sessionRepository: SessionRepository,
        private val monitoringController: MonitoringController,
        private val inventoryRepository: FileInventoryRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(MonitoringHealthViewModel::class.java)) {
                return MonitoringHealthViewModel(
                    operatingModeRepository = operatingModeRepository,
                    sessionRepository = sessionRepository,
                    monitoringController = monitoringController,
                    permissionStatusChecker = PermissionStatusChecker.create(
                        context.applicationContext,
                        inventoryRepository
                    )
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
