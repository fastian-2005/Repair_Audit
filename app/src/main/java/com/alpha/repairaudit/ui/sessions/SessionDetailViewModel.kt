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
import com.alpha.repairaudit.core.model.ReportData
import com.alpha.repairaudit.core.model.ScanRun
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.repository.FileInventoryRepository
import com.alpha.repairaudit.core.repository.MonitoringController
import com.alpha.repairaudit.core.repository.ReportDataProvider
import com.alpha.repairaudit.core.repository.SessionRepository
import com.alpha.repairaudit.monitoring.scheduling.MonitoringScheduleStatus
import com.alpha.repairaudit.monitoring.scheduling.MonitoringScheduleStatusProvider
import com.alpha.repairaudit.monitoring.scheduling.WorkScheduleSummary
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
 * Immutable UI state for [SessionDetailScreen] (B3.5, B3.6).
 */
data class SessionDetailUiState(
    val isLoading: Boolean = true,
    val isProcessingAction: Boolean = false,
    val isFinishConfirmationVisible: Boolean = false,
    val sessionId: String = "",
    val session: RepairSession? = null,
    val modeState: OperatingModeState? = null,
    val presentation: SessionStatusPresentation? = null,
    val periodicScanSchedule: WorkScheduleSummary? = null,
    val healthItems: List<MonitoringHealth> = emptyList(),
    val gaps: List<MonitoringGap> = emptyList(),
    val scans: List<ScanRun> = emptyList(),
    val reportData: ReportData? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null
)

/**
 * Coordinates the detailed Session Status screen (B3.5) and session completion trigger (B3.6)
 * using shared repository, [MonitoringController], and live [MonitoringScheduleStatusProvider] interfaces.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionDetailViewModel(
    private val monitoringController: MonitoringController,
    private val sessionRepository: SessionRepository,
    private val fileInventoryRepository: FileInventoryRepository,
    private val reportDataProvider: ReportDataProvider,
    coroutineScope: CoroutineScope? = null,
    private val sessionCompletionCoordinator: SessionCompletionCoordinator? = null,
    private val scheduleStatusProvider: MonitoringScheduleStatusProvider? = null
) : ViewModel() {

    private val scope: CoroutineScope = coroutineScope ?: viewModelScope

    private val selectedSessionId = MutableStateFlow<String?>(null)

    private val _uiState = MutableStateFlow(SessionDetailUiState())
    val uiState: StateFlow<SessionDetailUiState> = _uiState.asStateFlow()

    init {
        observeSelectedSession()
    }

    fun loadSession(sessionId: String) {
        if (selectedSessionId.value == sessionId) return
        _uiState.value = SessionDetailUiState(
            isLoading = true,
            sessionId = sessionId
        )
        selectedSessionId.value = sessionId
    }

    private fun observeSelectedSession() {
        scope.launch {
            try {
                selectedSessionId
                    .flatMapLatest { sessionId ->
                        if (sessionId.isNullOrBlank()) {
                            flowOf(
                                SessionDetailUiState(
                                    isLoading = false,
                                    sessionId = ""
                                )
                            )
                        } else {
                            val sessionAndModeFlow = combine(
                                sessionRepository.observeSession(sessionId),
                                monitoringController.observeModeState(),
                                reportDataProvider.observeReportData(sessionId)
                            ) { session, modeState, reportData ->
                                Triple(session, modeState, reportData)
                            }
                            val telemetryFlow = combine(
                                monitoringController.observeMonitoringHealth(RecordScope.Session(sessionId)),
                                monitoringController.observeMonitoringGaps(RecordScope.Session(sessionId)),
                                fileInventoryRepository.observeScans(sessionId),
                                scheduleStatusProvider?.observeScheduleStatus() ?: flowOf(null)
                            ) { health, gaps, scans, scheduleStatus ->
                                TelemetryPayload(health, gaps, scans, scheduleStatus)
                            }
                            combine(sessionAndModeFlow, telemetryFlow) { left, right ->
                                val (session, modeState, reportData) = left
                                val presentation = session?.let {
                                    SessionStatusMapper.present(
                                        session = it,
                                        modeState = modeState,
                                        healthList = right.health,
                                        gapsList = right.gaps,
                                        scansList = right.scans
                                    )
                                }
                                val periodicSummary = right.scheduleStatus?.periodicFileScanWork
                                SessionDetailUiState(
                                    isLoading = false,
                                    isProcessingAction = _uiState.value.isProcessingAction,
                                    isFinishConfirmationVisible = _uiState.value.isFinishConfirmationVisible &&
                                        presentation?.canFinishSession == true,
                                    sessionId = sessionId,
                                    session = session,
                                    modeState = modeState,
                                    presentation = presentation,
                                    periodicScanSchedule = periodicSummary,
                                    healthItems = right.health,
                                    gaps = right.gaps,
                                    scans = right.scans,
                                    reportData = reportData,
                                    statusMessage = _uiState.value.statusMessage,
                                    errorMessage = _uiState.value.errorMessage
                                )
                            }
                        }
                    }
                    .collect { state ->
                        _uiState.value = state
                    }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = "Unable to observe session detail: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }
        }
    }

    fun onRequestFinishSession() {
        val state = _uiState.value
        if (state.session == null || state.presentation?.canFinishSession != true) {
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
     * Triggers Member A's completion workflow ([MonitoringController.endFullRepairSession])
     * after explicit owner confirmation (B3.6).
     */
    fun onConfirmFinishSession() {
        val state = _uiState.value
        val sessionId = state.session?.id ?: return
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
                            val partialNote = if (completed.isPartialReport) {
                                " (partial file coverage recorded)"
                            } else {
                                ""
                            }
                            _uiState.value = _uiState.value.copy(
                                isProcessingAction = false,
                                statusMessage = "Repair session completed and audit report saved$partialNote.",
                                errorMessage = completed.integrityWarning
                            )
                        }
                        is SessionCompletionResult.AwaitingFinalScan -> {
                            _uiState.value = _uiState.value.copy(
                                isProcessingAction = false,
                                statusMessage = "Final scan finished in AWAITING_FINAL_SCAN: ${completed.reason}"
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
                            val message = when (result.session?.status) {
                                SessionStatus.AWAITING_FINAL_SCAN ->
                                    "Final scan triggered; session is now AWAITING_FINAL_SCAN until report processing finishes."
                                SessionStatus.COMPLETED ->
                                    "Repair session completed and audit report generated."
                                else ->
                                    "Session completion requested."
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
                    errorMessage = "Failed to finish session: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }
        }
    }

    /**
     * Completes an `AWAITING_FINAL_SCAN` session recovered after interruption/restart.
     */
    fun onFinalizePendingReport() {
        val sessionId = _uiState.value.session?.id ?: return
        val coordinator = sessionCompletionCoordinator ?: return
        if (_uiState.value.isProcessingAction) return

        _uiState.value = _uiState.value.copy(
            isProcessingAction = true,
            statusMessage = null,
            errorMessage = null
        )
        scope.launch {
            try {
                when (val result = coordinator.finalizeAwaitingSession(sessionId)) {
                    is SessionCompletionResult.Completed -> {
                        _uiState.value = _uiState.value.copy(
                            isProcessingAction = false,
                            statusMessage = "Audit report generated and session marked COMPLETED.",
                            errorMessage = result.integrityWarning
                        )
                    }
                    is SessionCompletionResult.AwaitingFinalScan -> {
                        _uiState.value = _uiState.value.copy(
                            isProcessingAction = false,
                            errorMessage = result.reason
                        )
                    }
                    is SessionCompletionResult.Rejected -> {
                        _uiState.value = _uiState.value.copy(
                            isProcessingAction = false,
                            errorMessage = result.message
                                ?: "Unable to finalize report (${result.reason.name})."
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isProcessingAction = false,
                    errorMessage = "Failed to finalize report: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }
        }
    }

    fun onConfirmContinueBaseline() {
        val sessionId = _uiState.value.session?.id ?: return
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
                        _uiState.value = _uiState.value.copy(
                            isProcessingAction = false,
                            statusMessage = if (result.session?.status == SessionStatus.ACTIVE) {
                                "Baseline scan completed and session is now ACTIVE."
                            } else {
                                "Baseline scan remained incomplete; session stays PREPARING."
                            }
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

    private data class TelemetryPayload(
        val health: List<MonitoringHealth>,
        val gaps: List<MonitoringGap>,
        val scans: List<ScanRun>,
        val scheduleStatus: MonitoringScheduleStatus?
    )

    class Factory(
        private val monitoringController: MonitoringController,
        private val sessionRepository: SessionRepository,
        private val fileInventoryRepository: FileInventoryRepository,
        private val reportDataProvider: ReportDataProvider,
        private val sessionCompletionCoordinator: SessionCompletionCoordinator? = null,
        private val scheduleStatusProvider: MonitoringScheduleStatusProvider? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(SessionDetailViewModel::class.java)) {
                return SessionDetailViewModel(
                    monitoringController = monitoringController,
                    sessionRepository = sessionRepository,
                    fileInventoryRepository = fileInventoryRepository,
                    reportDataProvider = reportDataProvider,
                    sessionCompletionCoordinator = sessionCompletionCoordinator,
                    scheduleStatusProvider = scheduleStatusProvider
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
