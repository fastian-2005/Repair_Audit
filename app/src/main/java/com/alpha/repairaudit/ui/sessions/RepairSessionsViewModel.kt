package com.alpha.repairaudit.ui.sessions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.alpha.repairaudit.core.model.MonitoringCommandResult
import com.alpha.repairaudit.core.model.MonitoringGap
import com.alpha.repairaudit.core.model.MonitoringHealth
import com.alpha.repairaudit.core.model.OperatingModeState
import com.alpha.repairaudit.core.model.RecordScope
import com.alpha.repairaudit.core.model.RecoveryTrigger
import com.alpha.repairaudit.core.model.RepairSession
import com.alpha.repairaudit.core.model.ScanRun
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.repository.FileInventoryRepository
import com.alpha.repairaudit.core.repository.MonitoringController
import com.alpha.repairaudit.core.repository.SessionRepository
import com.alpha.repairaudit.reporting.SessionCompletionCoordinator
import com.alpha.repairaudit.reporting.SessionCompletionResult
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
 * Immutable UI state for [RepairSessionsScreen] (B3.5, B3.6).
 */
data class RepairSessionsUiState(
    val isLoading: Boolean = true,
    val isProcessingAction: Boolean = false,
    val isFinishConfirmationVisible: Boolean = false,
    val modeState: OperatingModeState? = null,
    val currentSession: RepairSession? = null,
    val currentPresentation: SessionStatusPresentation? = null,
    val currentHealth: List<MonitoringHealth> = emptyList(),
    val currentGaps: List<MonitoringGap> = emptyList(),
    val currentScans: List<ScanRun> = emptyList(),
    val sessions: List<SessionListItemUiModel> = emptyList(),
    val statusMessage: String? = null,
    val errorMessage: String? = null
) {
    val historicalSessions: List<SessionListItemUiModel>
        get() = sessions.filter { it.session.id != currentSession?.id }
}

/**
 * Coordinates the Repair Sessions overview screen (B3.5) and session completion trigger (B3.6)
 * strictly through Member A's [MonitoringController], [SessionRepository], and [FileInventoryRepository].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RepairSessionsViewModel(
    private val monitoringController: MonitoringController,
    private val sessionRepository: SessionRepository,
    private val fileInventoryRepository: FileInventoryRepository,
    coroutineScope: CoroutineScope? = null,
    private val sessionCompletionCoordinator: SessionCompletionCoordinator? = null
) : ViewModel() {

    private val scope: CoroutineScope = coroutineScope ?: viewModelScope

    private val _uiState = MutableStateFlow(RepairSessionsUiState())
    val uiState: StateFlow<RepairSessionsUiState> = _uiState.asStateFlow()

    init {
        observeSessions()
    }

    private fun observeSessions() {
        scope.launch {
            try {
                val currentSessionDetailsFlow = sessionRepository.observeCurrentSession()
                    .flatMapLatest { current ->
                        if (current == null) {
                            flowOf(CurrentSessionTelemetry())
                        } else {
                            combine(
                                monitoringController.observeMonitoringHealth(RecordScope.Session(current.id)),
                                monitoringController.observeMonitoringGaps(RecordScope.Session(current.id)),
                                fileInventoryRepository.observeScans(current.id)
                            ) { health, gaps, scans ->
                                CurrentSessionTelemetry(
                                    session = current,
                                    health = health,
                                    gaps = gaps,
                                    scans = scans
                                )
                            }
                        }
                    }

                combine(
                    monitoringController.observeModeState(),
                    sessionRepository.observeSessions(),
                    currentSessionDetailsFlow
                ) { modeState, allSessions, telemetry ->
                    val current = telemetry.session
                    val currentPresentation = current?.let {
                        SessionStatusMapper.present(
                            session = it,
                            modeState = modeState,
                            healthList = telemetry.health,
                            gapsList = telemetry.gaps,
                            scansList = telemetry.scans
                        )
                    }
                    val listItems = allSessions
                        .sortedByDescending { it.createdAtEpochMillis }
                        .map { session ->
                            val presentation = if (session.id == current?.id && currentPresentation != null) {
                                currentPresentation
                            } else {
                                SessionStatusMapper.present(
                                    session = session,
                                    modeState = modeState
                                )
                            }
                            SessionListItemUiModel(
                                session = session,
                                presentation = presentation
                            )
                        }

                    RepairSessionsUiState(
                        isLoading = false,
                        isProcessingAction = _uiState.value.isProcessingAction,
                        isFinishConfirmationVisible = _uiState.value.isFinishConfirmationVisible &&
                            currentPresentation?.canFinishSession == true,
                        modeState = modeState,
                        currentSession = current,
                        currentPresentation = currentPresentation,
                        currentHealth = telemetry.health,
                        currentGaps = telemetry.gaps,
                        currentScans = telemetry.scans,
                        sessions = listItems,
                        statusMessage = _uiState.value.statusMessage,
                        errorMessage = _uiState.value.errorMessage
                    )
                }.collect { next ->
                    _uiState.value = next
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = "Unable to observe repair sessions: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }
        }
    }

    fun onRequestFinishCurrentSession() {
        val state = _uiState.value
        val current = state.currentSession
        if (current == null || state.currentPresentation?.canFinishSession != true) {
            _uiState.value = state.copy(
                errorMessage = "Only an active or interrupted repair session can be finished."
            )
            return
        }
        _uiState.value = state.copy(
            isFinishConfirmationVisible = true,
            statusMessage = null,
            errorMessage = null
        )
    }

    fun onDismissFinishConfirmation() {
        _uiState.value = _uiState.value.copy(isFinishConfirmationVisible = false)
    }

    /**
     * Triggers Member A's agreed completion workflow ([MonitoringController.endFullRepairSession])
     * after explicit confirmation (B3.6).
     */
    fun onConfirmFinishCurrentSession() {
        val state = _uiState.value
        val sessionId = state.currentSession?.id ?: return
        if (state.isProcessingAction) return

        _uiState.value = state.copy(
            isFinishConfirmationVisible = false,
            isProcessingAction = true,
            statusMessage = null,
            errorMessage = null
        )

        scope.launch {
            try {
                if (sessionCompletionCoordinator != null) {
                    when (val completed = sessionCompletionCoordinator.finishAndFinalizeSession(sessionId)) {
                        is SessionCompletionResult.Completed -> {
                            _uiState.value = _uiState.value.copy(
                                isProcessingAction = false,
                                statusMessage = "Session $sessionId completed and audit report generated.",
                                errorMessage = completed.integrityWarning
                            )
                        }
                        is SessionCompletionResult.AwaitingFinalScan -> {
                            _uiState.value = _uiState.value.copy(
                                isProcessingAction = false,
                                statusMessage = "Session $sessionId moved to AWAITING_FINAL_SCAN: ${completed.reason}"
                            )
                        }
                        is SessionCompletionResult.Rejected -> {
                            _uiState.value = _uiState.value.copy(
                                isProcessingAction = false,
                                errorMessage = completed.message
                                    ?: "Unable to finish session (${completed.reason.name})."
                            )
                        }
                    }
                } else {
                    when (val result = monitoringController.endFullRepairSession(sessionId)) {
                        is MonitoringCommandResult.Success -> {
                            val updatedStatus = result.session?.status
                            val msg = when (updatedStatus) {
                                SessionStatus.AWAITING_FINAL_SCAN ->
                                    "Session $sessionId moved to AWAITING_FINAL_SCAN and the final file scan was triggered. Waiting for report generation to finalize completion."
                                SessionStatus.COMPLETED ->
                                    "Session $sessionId completed and audit report generated."
                                else ->
                                    "Session completion requested for $sessionId."
                            }
                            _uiState.value = _uiState.value.copy(
                                isProcessingAction = false,
                                statusMessage = msg
                            )
                        }
                        is MonitoringCommandResult.Rejected -> {
                            _uiState.value = _uiState.value.copy(
                                isProcessingAction = false,
                                errorMessage = result.message
                                    ?: "Unable to finish session (${result.reason.name})."
                            )
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isProcessingAction = false,
                    errorMessage = "Failed to trigger session completion: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }
        }
    }

    fun onConfirmContinueBaseline() {
        val sessionId = _uiState.value.currentSession?.id ?: return
        if (_uiState.value.isProcessingAction) return

        _uiState.value = _uiState.value.copy(
            isProcessingAction = true,
            statusMessage = null,
            errorMessage = null
        )
        scope.launch {
            try {
                when (
                    val result = monitoringController.continuePartialBaselineAfterOwnerConfirmation(
                        sessionId = sessionId,
                        ownerConfirmed = true
                    )
                ) {
                    is MonitoringCommandResult.Success -> {
                        val message = if (result.session?.status == SessionStatus.ACTIVE) {
                            "Baseline scan completed and session $sessionId is now ACTIVE."
                        } else {
                            "Baseline scan remained incomplete; session stays PREPARING."
                        }
                        _uiState.value = _uiState.value.copy(
                            isProcessingAction = false,
                            statusMessage = message
                        )
                    }
                    is MonitoringCommandResult.Rejected -> {
                        _uiState.value = _uiState.value.copy(
                            isProcessingAction = false,
                            errorMessage = result.message
                                ?: "Unable to retry baseline (${result.reason.name})."
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isProcessingAction = false,
                    errorMessage = "Failed to retry baseline: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }
        }
    }

    fun onReconcileRecovery() {
        if (_uiState.value.isProcessingAction) return
        _uiState.value = _uiState.value.copy(
            isProcessingAction = true,
            statusMessage = null,
            errorMessage = null
        )
        scope.launch {
            try {
                val outcome = monitoringController.recover(RecoveryTrigger.MANUAL)
                _uiState.value = _uiState.value.copy(
                    isProcessingAction = false,
                    statusMessage = "Recovery checked (${outcome.status.name}): ${outcome.details ?: "State reconciled."}"
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isProcessingAction = false,
                    errorMessage = "Recovery check failed: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }
        }
    }

    fun clearMessages() {
        _uiState.value = _uiState.value.copy(statusMessage = null, errorMessage = null)
    }

    private data class CurrentSessionTelemetry(
        val session: RepairSession? = null,
        val health: List<MonitoringHealth> = emptyList(),
        val gaps: List<MonitoringGap> = emptyList(),
        val scans: List<ScanRun> = emptyList()
    )

    class Factory(
        private val monitoringController: MonitoringController,
        private val sessionRepository: SessionRepository,
        private val fileInventoryRepository: FileInventoryRepository,
        private val sessionCompletionCoordinator: SessionCompletionCoordinator? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(RepairSessionsViewModel::class.java)) {
                return RepairSessionsViewModel(
                    monitoringController = monitoringController,
                    sessionRepository = sessionRepository,
                    fileInventoryRepository = fileInventoryRepository,
                    sessionCompletionCoordinator = sessionCompletionCoordinator
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
