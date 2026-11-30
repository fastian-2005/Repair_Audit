package com.alpha.repairaudit.ui.checklist

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.alpha.repairaudit.core.model.CapabilityStatus
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.RepairSession
import com.alpha.repairaudit.core.model.ScanRun
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.repository.FileInventoryRepository
import com.alpha.repairaudit.core.repository.OperatingModeRepository
import com.alpha.repairaudit.core.repository.SessionRepository
import com.alpha.repairaudit.monitoring.files.FolderAccessStatus
import com.alpha.repairaudit.monitoring.files.SafFolderManager
import com.alpha.repairaudit.monitoring.files.mediastore.MediaCategory
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreAccessManager
import com.alpha.repairaudit.monitoring.files.mediastore.PermissionAccessLevel
import com.alpha.repairaudit.ui.permissions.PermissionStatusChecker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * High-level status for each pre-repair checklist section.
 */
enum class ChecklistItemState {
    READY,
    WARNING,
    ATTENTION_REQUIRED
}

/**
 * Immutable UI state for [PreRepairChecklistScreen] (B4.6).
 */
data class PreRepairChecklistUiState(
    val isLoading: Boolean = true,
    val permissionReadinessState: ChecklistItemState = ChecklistItemState.ATTENTION_REQUIRED,
    val permissionSummary: String = "Checking permissions...",
    val grantedCapabilitiesCount: Int = 0,
    val restrictedCapabilitiesCount: Int = 0,
    val missingCriticalCapabilitiesCount: Int = 0,
    val scopeState: ChecklistItemState = ChecklistItemState.WARNING,
    val scopeSummary: String = "Checking selected scope...",
    val safFoldersTotal: Int = 0,
    val safFoldersUsable: Int = 0,
    val accessibleMediaCategoriesCount: Int = 0,
    val partialMediaCategoriesCount: Int = 0,
    val standbyAndSessionState: ChecklistItemState = ChecklistItemState.READY,
    val operatingMode: OperatingMode = OperatingMode.INACTIVE,
    val isStandbyEnabled: Boolean = false,
    val currentSessionId: String? = null,
    val currentSessionStatus: SessionStatus? = null,
    val baselineScanId: String? = null,
    val hasValidActiveBaseline: Boolean = false,
    val standbyAndSessionSummary: String = "",
    val hasSavedBaselineReceiptExternally: Boolean = false,
    val acknowledgesScopeOrPermissionWarnings: Boolean = false,
    val errorMessage: String? = null
) {
    val requiresWarningAcknowledgment: Boolean
        get() = permissionReadinessState != ChecklistItemState.READY ||
            scopeState != ChecklistItemState.READY

    val canProceedToHandover: Boolean
        get() = !isLoading &&
            hasValidActiveBaseline &&
            hasSavedBaselineReceiptExternally &&
            (!requiresWarningAcknowledgment || acknowledgesScopeOrPermissionWarnings)
}

/**
 * One-shot navigation actions from [PreRepairChecklistViewModel].
 */
sealed interface PreRepairChecklistAction {
    data object OpenPermissionReadiness : PreRepairChecklistAction
    data object OpenSafFolders : PreRepairChecklistAction
    data object OpenMediaStoreScope : PreRepairChecklistAction
    data object ProceedToRepairSessions : PreRepairChecklistAction
}

/**
 * ViewModel aggregating permission readiness, monitoring scope, standby/session state,
 * and external baseline receipt confirmation before technician handover (B4.6).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PreRepairChecklistViewModel(
    private val permissionStatusChecker: PermissionStatusChecker,
    private val safFolderManager: SafFolderManager,
    private val mediaStoreAccessManager: MediaStoreAccessManager,
    private val operatingModeRepository: OperatingModeRepository,
    private val sessionRepository: SessionRepository,
    private val fileInventoryRepository: FileInventoryRepository,
    coroutineScope: CoroutineScope? = null
) : ViewModel() {

    private val scope: CoroutineScope = coroutineScope ?: viewModelScope

    private val _uiState = MutableStateFlow(PreRepairChecklistUiState())
    val uiState: StateFlow<PreRepairChecklistUiState> = _uiState.asStateFlow()

    private val _actions = MutableSharedFlow<PreRepairChecklistAction>(extraBufferCapacity = 4)
    val actions: SharedFlow<PreRepairChecklistAction> = _actions.asSharedFlow()

    init {
        observeLiveStatus()
        refreshChecklist()
    }

    private fun observeLiveStatus() {
        scope.launch {
            combine(
                operatingModeRepository.observeModeState(),
                operatingModeRepository.observeStandbyEnabled(),
                sessionRepository.observeCurrentSession()
            ) { modeState, standbyEnabled, currentSession ->
                Triple(modeState.mode, standbyEnabled, currentSession)
            }.flatMapLatest { (mode, standbyEnabled, currentSession) ->
                val scans = currentSession?.let {
                    fileInventoryRepository.observeScans(it.id)
                } ?: flowOf<List<ScanRun>>(emptyList())
                scans.map { scanRuns ->
                    val baseline = currentSession?.baselineScanId?.let { baselineId ->
                        scanRuns.firstOrNull { it.id == baselineId }
                    }
                    ChecklistLiveState(mode, standbyEnabled, currentSession, baseline)
                }
            }.collect { live ->
                updateModeAndSessionFields(
                    live.mode,
                    live.standbyEnabled,
                    live.session,
                    live.baselineRun
                )
            }
        }
    }

    fun refreshChecklist() {
        scope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, errorMessage = null)
            try {
                val report = permissionStatusChecker.checkAll()
                val safFolders = safFolderManager.getMonitoredFoldersWithStatus()
                val mediaMap = mediaStoreAccessManager.checkAllCategoriesAccess()
                val modeState = operatingModeRepository.getModeState()
                val standbyEnabled = operatingModeRepository.isStandbyEnabled()
                val currentSession = sessionRepository.getCurrentSession()
                val baselineRun = currentSession?.baselineScanId?.let {
                    fileInventoryRepository.getScanRun(it)
                }
                val hasValidBaseline = hasCompleteActiveBaseline(
                    mode = modeState.mode,
                    session = currentSession,
                    baselineRun = baselineRun
                )

                val missingCritical = report.items.count {
                    it.isCriticalForFullSession &&
                        (it.status == CapabilityStatus.DENIED || it.status == CapabilityStatus.UNAVAILABLE)
                }
                val restrictedCount = report.limitedCount
                val permState = when {
                    missingCritical > 0 -> ChecklistItemState.ATTENTION_REQUIRED
                    restrictedCount > 0 || report.deniedCount > 0 -> ChecklistItemState.WARNING
                    else -> ChecklistItemState.READY
                }
                val permSummary = when (permState) {
                    ChecklistItemState.READY ->
                        "All ${report.grantedCount} checked capabilities are available."
                    ChecklistItemState.WARNING ->
                        "${report.grantedCount} available, $restrictedCount restricted, ${report.deniedCount} optional missing."
                    ChecklistItemState.ATTENTION_REQUIRED ->
                        "$missingCritical critical capability requirement(s) missing or unavailable ($restrictedCount restricted)."
                }

                val safTotal = safFolders.size
                val safUsable = safFolders.count { it.accessStatus is FolderAccessStatus.Accessible }
                val fullMedia = mediaMap.values.count { it.accessLevel == PermissionAccessLevel.FULL }
                val partialMedia = mediaMap.values.count { it.accessLevel == PermissionAccessLevel.PARTIAL }

                val scopeState = when {
                    safTotal == 0 && fullMedia == 0 && partialMedia == 0 -> ChecklistItemState.ATTENTION_REQUIRED
                    safUsable < safTotal || partialMedia > 0 || fullMedia < MediaCategory.entries.size -> ChecklistItemState.WARNING
                    else -> ChecklistItemState.READY
                }
                val scopeSummary = buildString {
                    append("SAF folders: $safUsable/$safTotal usable. ")
                    append("MediaStore: $fullMedia full, $partialMedia partial of ${MediaCategory.entries.size} categories.")
                }

                val (modeCheckState, modeSummary) = buildModeAndSessionSummary(
                    mode = modeState.mode,
                    standbyEnabled = standbyEnabled,
                    session = currentSession,
                    baselineRun = baselineRun
                )

                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    permissionReadinessState = permState,
                    permissionSummary = permSummary,
                    grantedCapabilitiesCount = report.grantedCount,
                    restrictedCapabilitiesCount = restrictedCount,
                    missingCriticalCapabilitiesCount = missingCritical,
                    scopeState = scopeState,
                    scopeSummary = scopeSummary,
                    safFoldersTotal = safTotal,
                    safFoldersUsable = safUsable,
                    accessibleMediaCategoriesCount = fullMedia,
                    partialMediaCategoriesCount = partialMedia,
                    standbyAndSessionState = modeCheckState,
                    operatingMode = modeState.mode,
                    isStandbyEnabled = standbyEnabled,
                    currentSessionId = currentSession?.id,
                    currentSessionStatus = currentSession?.status,
                    baselineScanId = currentSession?.baselineScanId,
                    hasValidActiveBaseline = hasValidBaseline,
                    standbyAndSessionSummary = modeSummary
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = "Failed to refresh pre-repair checklist: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }
        }
    }

    private fun updateModeAndSessionFields(
        mode: OperatingMode,
        standbyEnabled: Boolean,
        session: RepairSession?,
        baselineRun: ScanRun?
    ) {
        val (modeState, summary) = buildModeAndSessionSummary(mode, standbyEnabled, session, baselineRun)
        _uiState.value = _uiState.value.copy(
            standbyAndSessionState = modeState,
            operatingMode = mode,
            isStandbyEnabled = standbyEnabled,
            currentSessionId = session?.id,
            currentSessionStatus = session?.status,
            baselineScanId = session?.baselineScanId,
            hasValidActiveBaseline = hasCompleteActiveBaseline(mode, session, baselineRun),
            standbyAndSessionSummary = summary
        )
    }

    private fun buildModeAndSessionSummary(
        mode: OperatingMode,
        standbyEnabled: Boolean,
        session: RepairSession?,
        baselineRun: ScanRun?
    ): Pair<ChecklistItemState, String> {
        val standbyLabel = if (standbyEnabled) "Enabled (WorkManager lightweight only)" else "Disabled"
        return when {
            hasCompleteActiveBaseline(mode, session, baselineRun) ->
                ChecklistItemState.READY to
                    "Active Full Repair Session (${session?.id}, status ${session?.status?.name}) with baseline ${session?.baselineScanId}. Standby preference: $standbyLabel."
            mode == OperatingMode.FULL_REPAIR_SESSION && session != null ->
                ChecklistItemState.ATTENTION_REQUIRED to
                    "Session ${session.id} is ${session.status.name}, but there is no complete selected-scope baseline attached to an ACTIVE session. Handover is blocked until the baseline is complete."
            mode == OperatingMode.LIGHTWEIGHT_STANDBY ->
                ChecklistItemState.WARNING to
                    "Device is in Lightweight Standby (WorkManager only; full-session file scanning does not run in standby). Start a Full Repair Session and capture a baseline scan before handover."
            else ->
                ChecklistItemState.WARNING to
                    "Mode: INACTIVE. Lightweight standby: $standbyLabel. Start a Full Repair Session and record a baseline scan before handing over the device."
        }
    }

    private fun hasCompleteActiveBaseline(
        mode: OperatingMode,
        session: RepairSession?,
        baselineRun: ScanRun?
    ): Boolean {
        val selectedTargetIds = session?.configuration?.scanTargets?.map { it.id }.orEmpty()
        return mode == OperatingMode.FULL_REPAIR_SESSION &&
            session != null &&
            baselineRun != null &&
            session.status == SessionStatus.ACTIVE &&
            !session.baselineScanId.isNullOrBlank() &&
            baselineRun.id == session.baselineScanId &&
            baselineRun.sessionId == session.id &&
            baselineRun.type == ScanType.BASELINE &&
            baselineRun.endedAtEpochMillis != null &&
            baselineRun.isCompleteSelectedScope &&
            baselineRun.targetIds.toSet() == selectedTargetIds.toSet() &&
            baselineRun.targetIds.size == selectedTargetIds.size
    }

    fun onExternalReceiptSavedChanged(saved: Boolean) {
        _uiState.value = _uiState.value.copy(hasSavedBaselineReceiptExternally = saved)
    }

    fun onAcknowledgeWarningsChanged(acknowledged: Boolean) {
        _uiState.value = _uiState.value.copy(acknowledgesScopeOrPermissionWarnings = acknowledged)
    }

    fun onResolvePermissionsClick() {
        _actions.tryEmit(PreRepairChecklistAction.OpenPermissionReadiness)
    }

    fun onConfigureSafFoldersClick() {
        _actions.tryEmit(PreRepairChecklistAction.OpenSafFolders)
    }

    fun onConfigureMediaStoreClick() {
        _actions.tryEmit(PreRepairChecklistAction.OpenMediaStoreScope)
    }

    fun onConfirmHandoverReady() {
        if (_uiState.value.canProceedToHandover) {
            _actions.tryEmit(PreRepairChecklistAction.ProceedToRepairSessions)
        }
    }

    private data class ChecklistLiveState(
        val mode: OperatingMode,
        val standbyEnabled: Boolean,
        val session: RepairSession?,
        val baselineRun: ScanRun?
    )

    class Factory(
        private val context: Context,
        private val inventoryRepository: FileInventoryRepository,
        private val operatingModeRepository: OperatingModeRepository,
        private val sessionRepository: SessionRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(PreRepairChecklistViewModel::class.java)) {
                val appContext = context.applicationContext
                return PreRepairChecklistViewModel(
                    permissionStatusChecker = PermissionStatusChecker.create(appContext, inventoryRepository),
                    safFolderManager = SafFolderManager.create(appContext, inventoryRepository),
                    mediaStoreAccessManager = MediaStoreAccessManager.create(appContext),
                    operatingModeRepository = operatingModeRepository,
                    sessionRepository = sessionRepository,
                    fileInventoryRepository = inventoryRepository
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
