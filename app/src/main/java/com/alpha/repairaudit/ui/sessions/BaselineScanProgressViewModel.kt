package com.alpha.repairaudit.ui.sessions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.alpha.repairaudit.core.model.EvidenceRecord
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.FileScanItem
import com.alpha.repairaudit.core.model.MonitoringCommandResult
import com.alpha.repairaudit.core.model.RecordScope
import com.alpha.repairaudit.core.model.RepairSession
import com.alpha.repairaudit.core.model.ReportCoverage
import com.alpha.repairaudit.core.model.ScanRun
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.model.TargetScanStatus
import com.alpha.repairaudit.core.repository.EvidenceRepository
import com.alpha.repairaudit.core.repository.FileInventoryRepository
import com.alpha.repairaudit.core.repository.MonitoringController
import com.alpha.repairaudit.core.repository.SessionRepository
import com.alpha.repairaudit.monitoring.files.BaselineFileMediaReceipt
import com.alpha.repairaudit.monitoring.files.BaselineReceiptGenerator
import com.alpha.repairaudit.monitoring.files.BaselineScanProgress
import com.alpha.repairaudit.monitoring.files.ScanProgressError
import com.alpha.repairaudit.monitoring.files.ScanProgressPhase
import com.alpha.repairaudit.monitoring.files.ScanProgressTracker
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
 * UI state for the Baseline Scan Progress & Receipt screen (B6.7, B6.8).
 */
data class BaselineScanProgressUiState(
    val isLoading: Boolean = true,
    val isProcessingAction: Boolean = false,
    val isPartialConfirmationDialogVisible: Boolean = false,
    val sessionId: String = "",
    val session: RepairSession? = null,
    val baselineRun: ScanRun? = null,
    val progress: BaselineScanProgress? = null,
    val receipt: BaselineFileMediaReceipt? = null,
    val partialConfirmedByOwner: Boolean = false,
    val reportCoverage: ReportCoverage = ReportCoverage.COMPLETE_SELECTED_SCOPE,
    val statusMessage: String? = null,
    val errorMessage: String? = null
) {
    val hasPartialFailures: Boolean
        get() = progress?.hasPartialFailures == true ||
            baselineRun?.status == ScanStatus.PARTIAL ||
            baselineRun?.targetOutcomes?.any { it.status != TargetScanStatus.COMPLETE } == true

    val canProceedWithPartialBaseline: Boolean
        get() = !isLoading &&
            !isProcessingAction &&
            hasPartialFailures &&
            baselineRun != null &&
            baselineRun.status in setOf(ScanStatus.PARTIAL, ScanStatus.COMPLETED) &&
            baselineRun.endedAtEpochMillis != null &&
            baselineRun.itemCount > 0 &&
            !partialConfirmedByOwner

    val canRetryBaseline: Boolean
        get() = !isLoading &&
            !isProcessingAction &&
            session?.status == SessionStatus.PREPARING
}

/**
 * ViewModel driving B6.7 (Scan Progress UI + explicit partial-baseline confirmation)
 * and B6.8 (Baseline File/Media Receipt generation & EvidenceRepository integration).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BaselineScanProgressViewModel(
    private val monitoringController: MonitoringController,
    private val sessionRepository: SessionRepository,
    private val fileInventoryRepository: FileInventoryRepository,
    private val evidenceRepository: EvidenceRepository,
    private val scanProgressTracker: ScanProgressTracker,
    private val receiptGenerator: BaselineReceiptGenerator = BaselineReceiptGenerator(
        sessionRepository = sessionRepository,
        inventoryRepository = fileInventoryRepository,
        evidenceRepository = evidenceRepository
    ),
    coroutineScope: CoroutineScope? = null
) : ViewModel() {

    private val scope: CoroutineScope = coroutineScope ?: viewModelScope

    private val selectedSessionId = MutableStateFlow<String?>(null)

    private val _uiState = MutableStateFlow(BaselineScanProgressUiState())
    val uiState: StateFlow<BaselineScanProgressUiState> = _uiState.asStateFlow()

    init {
        observeProgress()
    }

    fun loadSession(sessionId: String) {
        if (selectedSessionId.value == sessionId) return
        _uiState.value = BaselineScanProgressUiState(
            isLoading = true,
            sessionId = sessionId
        )
        selectedSessionId.value = sessionId
    }

    private fun observeProgress() {
        scope.launch {
            try {
                selectedSessionId
                    .flatMapLatest { sessionId ->
                        if (sessionId.isNullOrBlank()) {
                            flowOf<ObservedScanPayload>(ObservedScanPayload.Empty)
                        } else {
                            combine(
                                sessionRepository.observeSession(sessionId),
                                fileInventoryRepository.observeScans(sessionId),
                                scanProgressTracker.observeProgress(sessionId),
                                evidenceRepository.observeEvidence(RecordScope.Session(sessionId))
                            ) { session, scans, liveProgress, evidenceList ->
                                ObservedScanPayload.Loaded(
                                    session = session,
                                    scans = scans,
                                    liveProgress = liveProgress,
                                    evidenceList = evidenceList
                                )
                            }
                        }
                    }
                    .collect { payload ->
                        when (payload) {
                            ObservedScanPayload.Empty -> {
                                _uiState.value = BaselineScanProgressUiState(isLoading = false)
                            }
                            is ObservedScanPayload.Loaded -> {
                                val session = payload.session
                                val scans = payload.scans
                                val liveProgress = payload.liveProgress
                                val evidenceList = payload.evidenceList

                                val baselineRun = resolveBaselineRun(session, scans)
                                val items = baselineRun?.let { fileInventoryRepository.getFileItems(it.id) }.orEmpty()
                                val partialConfirmed = evidenceList.any {
                                    it.details[BaselineReceiptGenerator.KEY_PARTIAL_CONFIRMED] == "true"
                                }

                                val resolvedProgress = liveProgress ?: baselineRun?.let { run ->
                                    reconstructProgressFromRun(session, run, items)
                                }

                                val endedAt = baselineRun?.endedAtEpochMillis
                                val resolvedCoverage = when {
                                    partialConfirmed -> ReportCoverage.PARTIAL
                                    baselineRun != null && endedAt != null ->
                                        BaselineReceiptGenerator.resolveCoverage(
                                            baselineRun = baselineRun,
                                            items = items,
                                            partialBaselineConfirmedByOwner = false
                                        )
                                    resolvedProgress != null -> resolvedProgress.reportCoverage
                                    else -> ReportCoverage.COMPLETE_SELECTED_SCOPE
                                }

                                val receipt = if (session != null && baselineRun != null && endedAt != null) {
                                    BaselineReceiptGenerator.buildReceipt(
                                        sessionTargets = session.configuration.scanTargets,
                                        baselineRun = baselineRun,
                                        items = items,
                                        generatedAtEpochMillis = endedAt,
                                        partialBaselineConfirmedByOwner = partialConfirmed,
                                        evidenceRecordId = evidenceList.firstOrNull {
                                            it.id == BaselineReceiptGenerator.receiptEvidenceId(baselineRun.id) ||
                                                it.id == BaselineReceiptGenerator.partialConfirmationEvidenceId(baselineRun.id)
                                        }?.id
                                    ).let { built ->
                                        if (partialConfirmed) built.copy(scanCoverage = ReportCoverage.PARTIAL) else built
                                    }
                                } else {
                                    null
                                }

                                val current = _uiState.value
                                _uiState.value = current.copy(
                                    isLoading = false,
                                    sessionId = session?.id ?: (selectedSessionId.value ?: ""),
                                    session = session,
                                    baselineRun = baselineRun,
                                    progress = resolvedProgress,
                                    receipt = receipt,
                                    partialConfirmedByOwner = partialConfirmed,
                                    reportCoverage = resolvedCoverage,
                                    isPartialConfirmationDialogVisible = current.isPartialConfirmationDialogVisible &&
                                        !partialConfirmed
                                )
                            }
                        }
                    }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = "Unable to observe scan progress: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }
        }
    }

    /**
     * Opens the explicit confirmation dialog required before proceeding with a partial baseline (B6.7).
     */
    fun onRequestPartialBaselineProceed() {
        val state = _uiState.value
        if (!state.canProceedWithPartialBaseline) {
            _uiState.value = state.copy(
                errorMessage = "Partial baseline proceed confirmation is only available when a partial baseline scan has completed."
            )
            return
        }
        _uiState.value = state.copy(
            isPartialConfirmationDialogVisible = true,
            statusMessage = null,
            errorMessage = null
        )
    }

    fun onDismissPartialBaselineProceed() {
        _uiState.value = _uiState.value.copy(isPartialConfirmationDialogVisible = false)
    }

    /**
     * Confirms proceeding with the partial baseline (B6.7):
     * 1. Records an immutable owner confirmation [EvidenceRecord] marking report coverage [ReportCoverage.PARTIAL].
     * 2. Notifies Member A's [MonitoringController.continuePartialBaselineAfterOwnerConfirmation].
     * 3. Generates & persists the updated [BaselineFileMediaReceipt] with [ReportCoverage.PARTIAL].
     */
    fun onConfirmPartialBaselineProceed() {
        val state = _uiState.value
        val sessionId = state.session?.id ?: return
        val baselineRunId = state.baselineRun?.id ?: return
        if (!state.isPartialConfirmationDialogVisible) {
            _uiState.value = state.copy(
                errorMessage = "Explicit owner confirmation is required before proceeding with a partial baseline."
            )
            return
        }
        if (state.isProcessingAction) return

        _uiState.value = state.copy(
            isPartialConfirmationDialogVisible = false,
            isProcessingAction = true,
            statusMessage = null,
            errorMessage = null
        )

        scope.launch {
            try {
                val limitations = state.progress?.errors
                    ?.map { "${it.targetName}: ${it.message}" }
                    .orEmpty()
                    .ifEmpty { listOf("Partial baseline confirmed by device owner; missing/unhashed files remain unverified.") }

                receiptGenerator.recordPartialBaselineConfirmation(
                    sessionId = sessionId,
                    baselineScanRunId = baselineRunId,
                    limitations = limitations
                )

                val controllerResult = monitoringController.continuePartialBaselineAfterOwnerConfirmation(
                    sessionId = sessionId,
                    ownerConfirmed = true
                )

                val updatedReceipt = receiptGenerator.generate(
                    sessionId = sessionId,
                    persistEvidence = true
                )?.copy(
                    scanCoverage = ReportCoverage.PARTIAL,
                    partialBaselineConfirmedByOwner = true
                )

                val statusMsg = when (controllerResult) {
                    is MonitoringCommandResult.Success ->
                        "Owner confirmed partial baseline. Report coverage is marked PARTIAL."
                    is MonitoringCommandResult.Rejected ->
                        "Partial baseline confirmation recorded (Report coverage marked PARTIAL). ${controllerResult.message ?: ""}".trim()
                }

                _uiState.value = _uiState.value.copy(
                    isProcessingAction = false,
                    partialConfirmedByOwner = true,
                    reportCoverage = ReportCoverage.PARTIAL,
                    receipt = updatedReceipt ?: _uiState.value.receipt?.copy(
                        scanCoverage = ReportCoverage.PARTIAL,
                        partialBaselineConfirmedByOwner = true
                    ),
                    statusMessage = statusMsg
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isProcessingAction = false,
                    errorMessage = "Failed to confirm partial baseline: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }
        }
    }

    /**
     * Triggers Member A's baseline retry workflow with explicit owner confirmation.
     */
    fun onRetryBaselineScan() {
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
                        val updatedReceipt = receiptGenerator.generate(sessionId, persistEvidence = true)
                        _uiState.value = _uiState.value.copy(
                            isProcessingAction = false,
                            receipt = updatedReceipt ?: _uiState.value.receipt,
                            statusMessage = if (result.session?.status == SessionStatus.ACTIVE) {
                                "Baseline retry completed and session is now ACTIVE."
                            } else {
                                "Baseline retry finished; review scan coverage and errors."
                            }
                        )
                    }
                    is MonitoringCommandResult.Rejected -> {
                        _uiState.value = _uiState.value.copy(
                            isProcessingAction = false,
                            errorMessage = result.message ?: "Unable to retry baseline (${result.reason.name})."
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isProcessingAction = false,
                    errorMessage = "Baseline retry failed: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }
        }
    }

    /**
     * Explicitly generates & persists the B6.8 file/media baseline receipt into Member A's [EvidenceRepository].
     */
    fun onGenerateAndPersistReceipt() {
        val sessionId = _uiState.value.session?.id ?: _uiState.value.sessionId
        if (sessionId.isBlank() || _uiState.value.isProcessingAction) return

        _uiState.value = _uiState.value.copy(
            isProcessingAction = true,
            statusMessage = null,
            errorMessage = null
        )
        scope.launch {
            try {
                val receipt = receiptGenerator.generate(sessionId = sessionId, persistEvidence = true)
                if (receipt == null) {
                    _uiState.value = _uiState.value.copy(
                        isProcessingAction = false,
                        errorMessage = "Baseline scan must finish before generating a baseline receipt."
                    )
                } else {
                    val effectiveCoverage = if (_uiState.value.partialConfirmedByOwner) {
                        ReportCoverage.PARTIAL
                    } else {
                        receipt.scanCoverage
                    }
                    _uiState.value = _uiState.value.copy(
                        isProcessingAction = false,
                        receipt = receipt.copy(scanCoverage = effectiveCoverage),
                        reportCoverage = effectiveCoverage,
                        statusMessage = "Baseline receipt ${receipt.receiptId} generated and linked to EvidenceRepository (${effectiveCoverage.name})."
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isProcessingAction = false,
                    errorMessage = "Failed to generate baseline receipt: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }
        }
    }

    private fun resolveBaselineRun(session: RepairSession?, scans: List<ScanRun>): ScanRun? {
        val explicitId = session?.baselineScanId
        if (!explicitId.isNullOrBlank()) {
            scans.firstOrNull { it.id == explicitId }?.let { return it }
        }
        return scans
            .filter { it.type == ScanType.BASELINE }
            .maxByOrNull { it.requestedAtEpochMillis }
    }

    private fun reconstructProgressFromRun(
        session: RepairSession?,
        run: ScanRun,
        items: List<FileScanItem>
    ): BaselineScanProgress {
        val targetNames = session?.configuration?.scanTargets?.associate { it.id to it.displayName }.orEmpty()
        val failedItems = items.filter { it.hashStatus != FileHashStatus.SUCCESS }
        val targetErrors = run.targetOutcomes
            .filter { it.status != TargetScanStatus.COMPLETE }
            .map { outcome ->
                ScanProgressError(
                    targetId = outcome.targetId,
                    targetName = targetNames[outcome.targetId] ?: outcome.targetId,
                    message = outcome.details ?: "Target ${outcome.status.name}"
                )
            }
        val itemErrors = failedItems.map { item ->
            ScanProgressError(
                targetId = item.targetId,
                targetName = targetNames[item.targetId] ?: item.targetId,
                itemName = item.displayName,
                documentUri = item.documentUri,
                hashStatus = item.hashStatus,
                accessStatus = item.accessStatus,
                message = item.details ?: "${item.hashStatus.name} (${item.accessStatus.name})"
            )
        }
        val allErrors = targetErrors + itemErrors
        val coverage = if (run.endedAtEpochMillis != null) {
            BaselineReceiptGenerator.resolveCoverage(run, items)
        } else {
            ReportCoverage.COMPLETE_SELECTED_SCOPE
        }
        val phase = when (run.status) {
            ScanStatus.PENDING -> ScanProgressPhase.IDLE
            ScanStatus.RUNNING -> ScanProgressPhase.HASHING
            ScanStatus.COMPLETED ->
                if (failedItems.isEmpty()) ScanProgressPhase.COMPLETED else ScanProgressPhase.PARTIAL
            ScanStatus.PARTIAL -> ScanProgressPhase.PARTIAL
            ScanStatus.FAILED -> ScanProgressPhase.FAILED
            ScanStatus.CANCELLED -> ScanProgressPhase.CANCELLED
        }
        return BaselineScanProgress(
            sessionId = run.sessionId,
            scanRunId = run.id,
            phase = phase,
            currentTargetName = null,
            completedTargets = run.targetOutcomes.size,
            totalTargets = run.targetIds.size,
            discoveredFilesCount = if (items.isNotEmpty()) items.size else run.itemCount,
            scannedFilesCount = items.size,
            hashedFilesCount = run.hashedCount,
            failedFilesCount = failedItems.size,
            errors = allErrors,
            reportCoverage = coverage,
            updatedAtEpochMillis = run.endedAtEpochMillis ?: run.startedAtEpochMillis ?: run.requestedAtEpochMillis
        )
    }

    private sealed interface ObservedScanPayload {
        data object Empty : ObservedScanPayload
        data class Loaded(
            val session: RepairSession?,
            val scans: List<ScanRun>,
            val liveProgress: BaselineScanProgress?,
            val evidenceList: List<EvidenceRecord>
        ) : ObservedScanPayload
    }

    class Factory(
        private val monitoringController: MonitoringController,
        private val sessionRepository: SessionRepository,
        private val fileInventoryRepository: FileInventoryRepository,
        private val evidenceRepository: EvidenceRepository,
        private val scanProgressTracker: ScanProgressTracker
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(BaselineScanProgressViewModel::class.java)) {
                return BaselineScanProgressViewModel(
                    monitoringController = monitoringController,
                    sessionRepository = sessionRepository,
                    fileInventoryRepository = fileInventoryRepository,
                    evidenceRepository = evidenceRepository,
                    scanProgressTracker = scanProgressTracker
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
