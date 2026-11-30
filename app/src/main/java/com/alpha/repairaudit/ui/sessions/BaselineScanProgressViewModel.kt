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
import com.alpha.repairaudit.core.model.RecordReference
import com.alpha.repairaudit.core.model.ReportCoverage
import com.alpha.repairaudit.core.model.ScanRun
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.model.SourceRecordType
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
    val partialConfirmationScanRunId: String? = null,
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
            session?.status == SessionStatus.PREPARING &&
            baselineRun != null &&
            hasPartialFailures &&
            partialConfirmedByOwner &&
            partialConfirmationScanRunId == baselineRun.id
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
                                val partialConfirmation = baselineRun?.let { run ->
                                    evidenceList.firstOrNull {
                                        it.id == BaselineReceiptGenerator.partialConfirmationEvidenceId(run.id) &&
                                            it.details[BaselineReceiptGenerator.KEY_PARTIAL_CONFIRMED] == "true" &&
                                            it.sourceReference == RecordReference(SourceRecordType.SCAN_RUN, run.id)
                                    }
                                }
                                val partialConfirmed = partialConfirmation != null

                                val resolvedProgress = liveProgress
                                    ?.takeIf { it.sessionId == session?.id && it.scanRunId == baselineRun?.id }
                                    ?: baselineRun?.let { run ->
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
                                    partialConfirmationScanRunId = if (partialConfirmed) baselineRun?.id else null,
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
     * Opens the confirmation dialog that authorizes a retry, never acceptance of partial coverage.
     */
    fun onRequestPartialBaselineProceed() {
        val state = _uiState.value
        if (!state.canProceedWithPartialBaseline) {
            _uiState.value = state.copy(
                errorMessage = "Retry confirmation is only available when an incomplete baseline scan has completed."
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
     * Records confirmation for this scan and asks the controller to retry/reconcile the baseline.
     * The session is only started when the controller returns an ACTIVE session.
     */
    fun onConfirmPartialBaselineProceed() {
        val state = _uiState.value
        val sessionId = state.session?.id ?: return
        val baselineRunId = state.baselineRun?.id ?: return
        if (!state.isPartialConfirmationDialogVisible) {
            _uiState.value = state.copy(
                errorMessage = "Explicit owner confirmation is required before retrying an incomplete baseline."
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
                    .ifEmpty { listOf(                    "Owner authorized a retry after an incomplete baseline; missing/unhashed files remain unverified.") }

                receiptGenerator.recordPartialBaselineConfirmation(
                    sessionId = sessionId,
                    baselineScanRunId = baselineRunId,
                    limitations = limitations
                ) ?: throw IllegalStateException("The selected baseline scan is no longer available.")

                val latestBaseline = fileInventoryRepository.getBaselineScan(sessionId)
                if (latestBaseline?.id != baselineRunId) {
                    throw IllegalStateException("The baseline changed before confirmation could be applied. Review the current baseline and confirm it separately.")
                }

                val controllerResult = monitoringController.continuePartialBaselineAfterOwnerConfirmation(
                    sessionId = sessionId,
                    ownerConfirmed = true
                )

                when (controllerResult) {
                    is MonitoringCommandResult.Success -> {
                        val returnedSession = controllerResult.session
                            ?: sessionRepository.getSession(sessionId)
                        val active = returnedSession?.status == SessionStatus.ACTIVE
                        val presentation = returnedSession?.let {
                            loadBaselinePresentation(sessionId, it)
                        }
                        _uiState.value = _uiState.value.copy(
                            isProcessingAction = false,
                            session = returnedSession,
                            baselineRun = presentation?.baselineRun,
                            progress = presentation?.progress,
                            partialConfirmedByOwner = presentation?.partialConfirmedByOwner == true,
                            partialConfirmationScanRunId = presentation?.partialConfirmationScanRunId,
                            receipt = presentation?.receipt,
                            reportCoverage = presentation?.reportCoverage
                                ?: _uiState.value.reportCoverage,
                            statusMessage = if (active) {
                                "A complete selected-scope baseline is available and the session is ACTIVE. Coverage: ${presentation?.reportCoverage?.name ?: "not yet available"}."
                            } else {
                                "Retry authorization for baseline $baselineRunId was recorded, but no complete selected-scope baseline was produced. Session remains ${returnedSession?.status?.name ?: "PREPARING"} and monitoring has not started."
                            }
                        )
                    }
                    is MonitoringCommandResult.Rejected -> {
                        _uiState.value = _uiState.value.copy(
                            isProcessingAction = false,
                            partialConfirmedByOwner = _uiState.value.baselineRun?.id == baselineRunId,
                            partialConfirmationScanRunId = if (
                                _uiState.value.baselineRun?.id == baselineRunId
                            ) baselineRunId else null,
                            errorMessage = "Retry authorization for baseline $baselineRunId was recorded, but monitoring did not start: ${controllerResult.message ?: controllerResult.reason.name}"
                        )
                    }
                }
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
        val state = _uiState.value
        val sessionId = state.session?.id ?: return
        val baselineRunId = state.baselineRun?.id ?: return
        if (_uiState.value.isProcessingAction) return
        if (!state.canRetryBaseline) {
            _uiState.value = state.copy(
                errorMessage = "Retry requires an owner confirmation for the current partial baseline scan."
            )
            return
        }

        _uiState.value = _uiState.value.copy(
            isProcessingAction = true,
            statusMessage = null,
            errorMessage = null
        )
        scope.launch {
            try {
                val confirmation = evidenceRepository.getEvidenceById(
                    BaselineReceiptGenerator.partialConfirmationEvidenceId(baselineRunId)
                )
                if (
                    confirmation == null ||
                    confirmation.details[BaselineReceiptGenerator.KEY_PARTIAL_CONFIRMED] != "true" ||
                    confirmation.sourceReference != RecordReference(SourceRecordType.SCAN_RUN, baselineRunId) ||
                    fileInventoryRepository.getBaselineScan(sessionId)?.id != baselineRunId
                ) {
                    throw IllegalStateException("The current baseline has not been confirmed for retry.")
                }
                when (
                    val result = monitoringController.continuePartialBaselineAfterOwnerConfirmation(
                        sessionId = sessionId,
                        ownerConfirmed = true
                    )
                ) {
                    is MonitoringCommandResult.Success -> {
                        val returnedSession = result.session ?: sessionRepository.getSession(sessionId)
                        val active = returnedSession?.status == SessionStatus.ACTIVE
                        val presentation = returnedSession?.let {
                            loadBaselinePresentation(sessionId, it)
                        }
                        _uiState.value = _uiState.value.copy(
                            isProcessingAction = false,
                            session = returnedSession,
                            baselineRun = presentation?.baselineRun,
                            progress = presentation?.progress,
                            partialConfirmedByOwner = presentation?.partialConfirmedByOwner == true,
                            partialConfirmationScanRunId = presentation?.partialConfirmationScanRunId,
                            receipt = presentation?.receipt,
                            reportCoverage = presentation?.reportCoverage
                                ?: _uiState.value.reportCoverage,
                            statusMessage = if (active) {
                                "A complete selected-scope baseline is available and the session is ACTIVE. Coverage: ${presentation?.reportCoverage?.name ?: "not yet available"}."
                            } else {
                                "The retry did not produce a complete selected-scope baseline. Session remains ${returnedSession?.status?.name ?: "not active"} and has not started."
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
                    _uiState.value = _uiState.value.copy(
                        isProcessingAction = false,
                        receipt = receipt,
                        reportCoverage = receipt.scanCoverage,
                        statusMessage = "Baseline receipt ${receipt.receiptId} generated and linked to EvidenceRepository (${receipt.scanCoverage.name})."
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
        val explicit = scans.firstOrNull { it.id == explicitId }
        val latest = scans
            .filter { it.type == ScanType.BASELINE }
            .maxWithOrNull(
                compareBy<ScanRun> { it.requestedAtEpochMillis }
                    .thenBy { if (it.status == ScanStatus.PENDING) Long.MAX_VALUE else it.startedAtEpochMillis ?: Long.MIN_VALUE }
                    .thenBy { it.endedAtEpochMillis ?: Long.MIN_VALUE }
            )
        return if (session?.status == SessionStatus.PREPARING) {
            latest ?: explicit
        } else {
            explicit ?: latest
        }
    }

    private suspend fun loadBaselinePresentation(
        sessionId: String,
        session: RepairSession
    ): BaselinePresentation {
        val baselineRun = resolveBaselineRun(session, fileInventoryRepository.getScans(sessionId))
        val items = baselineRun?.let { fileInventoryRepository.getFileItems(it.id) }.orEmpty()
        val evidenceList = evidenceRepository.getEvidence(RecordScope.Session(sessionId))
        val partialConfirmed = baselineRun?.let { run ->
            evidenceList.any {
                it.id == BaselineReceiptGenerator.partialConfirmationEvidenceId(run.id) &&
                    it.details[BaselineReceiptGenerator.KEY_PARTIAL_CONFIRMED] == "true" &&
                    it.sourceReference == RecordReference(SourceRecordType.SCAN_RUN, run.id)
            }
        } == true
        val liveProgress = scanProgressTracker.getProgress(sessionId)
            ?.takeIf { it.sessionId == sessionId && it.scanRunId == baselineRun?.id }
        val progress = liveProgress ?: baselineRun?.let {
            reconstructProgressFromRun(session, it, items)
        }
        val receipt = if (baselineRun?.endedAtEpochMillis != null) {
            val isActive = session.status == SessionStatus.ACTIVE
            if (isActive) {
                receiptGenerator.generate(sessionId, persistEvidence = true)
            } else {
                BaselineReceiptGenerator.buildReceipt(
                    sessionTargets = session.configuration.scanTargets,
                    baselineRun = baselineRun,
                    items = items,
                    generatedAtEpochMillis = baselineRun.endedAtEpochMillis,
                    partialBaselineConfirmedByOwner = partialConfirmed,
                    evidenceRecordId = evidenceList.firstOrNull {
                        it.id == BaselineReceiptGenerator.receiptEvidenceId(baselineRun.id) ||
                            it.id == BaselineReceiptGenerator.partialConfirmationEvidenceId(baselineRun.id)
                    }?.id
                )
            }
        } else {
            null
        }
        val coverage = receipt?.scanCoverage ?: progress?.reportCoverage
            ?: ReportCoverage.COMPLETE_SELECTED_SCOPE
        return BaselinePresentation(
            baselineRun = baselineRun,
            progress = progress,
            partialConfirmedByOwner = partialConfirmed,
            partialConfirmationScanRunId = if (partialConfirmed) baselineRun?.id else null,
            receipt = receipt,
            reportCoverage = coverage
        )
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

    private data class BaselinePresentation(
        val baselineRun: ScanRun?,
        val progress: BaselineScanProgress?,
        val partialConfirmedByOwner: Boolean,
        val partialConfirmationScanRunId: String?,
        val receipt: BaselineFileMediaReceipt?,
        val reportCoverage: ReportCoverage
    )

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
