package com.alpha.repairaudit.ui.sessions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.alpha.repairaudit.core.model.FileChangeFinding
import com.alpha.repairaudit.core.model.RepairSession
import com.alpha.repairaudit.core.model.ScanRun
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.repository.FileInventoryRepository
import com.alpha.repairaudit.core.repository.SessionRepository
import com.alpha.repairaudit.monitoring.files.FileAuditAnalysisResult
import com.alpha.repairaudit.monitoring.files.FileChangeDetectionEngine
import com.alpha.repairaudit.monitoring.files.FinalComparisonOutcome
import com.alpha.repairaudit.monitoring.files.FinalFileScanOperation
import com.alpha.repairaudit.monitoring.files.IncrementalScanStats
import com.alpha.repairaudit.monitoring.files.PeriodicFileScanOperation
import com.alpha.repairaudit.monitoring.files.PeriodicScanOutcome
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
 * Category filter for the File Changes & Findings screen (B8.3).
 */
enum class FileChangeFilter(val label: String) {
    ALL("All"),
    ADDED("Added"),
    REMOVED("Removed"),
    MODIFIED("Modified"),
    RENAMES_MOVES("Renames/Moves"),
    DUPLICATES("Duplicates"),
    ARTIFACTS("Media/APK"),
    UNAVAILABLE("Unavailable")
}

/**
 * Immutable UI state for the File Changes & Duplicate Detection screen (B7.4–B7.8, B8.3).
 */
data class FileChangesUiState(
    val isLoading: Boolean = true,
    val isRunningPeriodicScan: Boolean = false,
    val sessionId: String = "",
    val session: RepairSession? = null,
    val scans: List<ScanRun> = emptyList(),
    val latestScan: ScanRun? = null,
    val latestCancelledScan: ScanRun? = null,
    val analysis: FileAuditAnalysisResult? = null,
    val persistedFindings: List<FileChangeFinding> = emptyList(),
    val selectedFilter: FileChangeFilter = FileChangeFilter.ALL,
    val lastIncrementalStats: IncrementalScanStats? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null
) {
    val canRunPeriodicScan: Boolean
        get() = !isLoading &&
            !isRunningPeriodicScan &&
            session?.status in setOf(SessionStatus.ACTIVE, SessionStatus.INTERRUPTED) &&
            !session?.baselineScanId.isNullOrBlank()
}

/**
 * ViewModel driving the File Changes & Duplicate Detection screen (B7.4–B7.8).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FileChangesViewModel(
    private val sessionRepository: SessionRepository,
    private val fileInventoryRepository: FileInventoryRepository,
    private val periodicScanOperation: PeriodicFileScanOperation? = null,
    private val changeDetectionEngine: FileChangeDetectionEngine = FileChangeDetectionEngine(),
    coroutineScope: CoroutineScope? = null,
    private val finalScanOperation: FinalFileScanOperation? = null
) : ViewModel() {

    private val scope: CoroutineScope = coroutineScope ?: viewModelScope
    private val selectedSessionId = MutableStateFlow<String?>(null)
    private val preparedFinalScanIds = mutableSetOf<String>()

    private val _uiState = MutableStateFlow(FileChangesUiState())
    val uiState: StateFlow<FileChangesUiState> = _uiState.asStateFlow()

    init {
        observeChanges()
    }

    fun loadSession(sessionId: String) {
        if (selectedSessionId.value == sessionId) return
        _uiState.value = FileChangesUiState(
            isLoading = true,
            sessionId = sessionId
        )
        selectedSessionId.value = sessionId
    }

    fun onSelectFilter(filter: FileChangeFilter) {
        _uiState.value = _uiState.value.copy(selectedFilter = filter)
    }

    private fun observeChanges() {
        scope.launch {
            try {
                selectedSessionId
                    .flatMapLatest { sessionId ->
                        if (sessionId.isNullOrBlank()) {
                            flowOf<ObservedChangesPayload>(ObservedChangesPayload.Empty)
                        } else {
                            combine(
                                sessionRepository.observeSession(sessionId),
                                fileInventoryRepository.observeScans(sessionId),
                                fileInventoryRepository.observeFindings(sessionId)
                            ) { session, scans, findings ->
                                ObservedChangesPayload.Loaded(
                                    session = session,
                                    scans = scans,
                                    findings = findings
                                )
                            }
                        }
                    }
                    .collect { payload ->
                        when (payload) {
                            ObservedChangesPayload.Empty -> {
                                _uiState.value = FileChangesUiState(isLoading = false)
                            }
                            is ObservedChangesPayload.Loaded -> {
                                val session = payload.session
                                val scans = payload.scans.sortedBy { it.requestedAtEpochMillis }
                                val terminalScans = scans.filter {
                                    it.endedAtEpochMillis != null &&
                                        it.status in setOf(ScanStatus.COMPLETED, ScanStatus.PARTIAL)
                                }

                                val baselineRun = session?.baselineScanId?.let { explicitId ->
                                    terminalScans.firstOrNull { it.id == explicitId }
                                } ?: terminalScans.lastOrNull { it.type == ScanType.BASELINE }

                                val latestRun = terminalScans.lastOrNull()
                                val previousRun = if (latestRun != null && baselineRun != null && latestRun.id != baselineRun.id) {
                                    terminalScans
                                        .filter { it.id != latestRun.id && it.id != baselineRun.id }
                                        .lastOrNull()
                                } else {
                                    null
                                }

                                val latestCancelledRun = scans.lastOrNull()?.takeIf { it.status == ScanStatus.CANCELLED }

                                val analysis = if (session != null && baselineRun != null && latestRun != null) {
                                    if (latestRun.type == ScanType.FINAL &&
                                        finalScanOperation != null &&
                                        preparedFinalScanIds.add(latestRun.id)
                                    ) {
                                        when (val outcome = finalScanOperation.prepareBaselineComparison(session.id, latestRun.id)) {
                                            is FinalComparisonOutcome.Prepared -> outcome.analysis
                                            is FinalComparisonOutcome.Unavailable -> null
                                        }
                                    } else {
                                        val baselineResult = fileInventoryRepository.getScanResult(baselineRun.id)
                                        val latestResult = fileInventoryRepository.getScanResult(latestRun.id)
                                        val previousResult = previousRun?.let { fileInventoryRepository.getScanResult(it.id) }
                                        if (baselineResult != null && latestResult != null) {
                                            changeDetectionEngine.analyze(
                                                sessionTargets = session.configuration.scanTargets,
                                                baseline = baselineResult,
                                                current = latestResult,
                                                previous = previousResult
                                            )
                                        } else {
                                            null
                                        }
                                    }
                                } else {
                                    null
                                }

                                val current = _uiState.value
                                _uiState.value = current.copy(
                                    isLoading = false,
                                    sessionId = session?.id ?: (selectedSessionId.value ?: ""),
                                    session = session,
                                    scans = scans,
                                    latestScan = latestRun,
                                    latestCancelledScan = latestCancelledRun,
                                    analysis = analysis,
                                    persistedFindings = payload.findings.sortedByDescending { it.comparedAtEpochMillis }
                                )
                            }
                        }
                    }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = "Unable to analyze file inventory changes: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }
        }
    }

    /**
     * Triggers an incremental periodic file scan via [PeriodicFileScanOperation] (B7.3)
     * and refreshes comparison & duplicate findings.
     */
    fun onRunPeriodicScanNow() {
        val state = _uiState.value
        val sessionId = state.session?.id ?: state.sessionId
        val operation = periodicScanOperation
        if (operation == null || sessionId.isBlank() || state.isRunningPeriodicScan) return

        _uiState.value = state.copy(
            isRunningPeriodicScan = true,
            statusMessage = null,
            errorMessage = null
        )

        scope.launch {
            try {
                when (val outcome = operation.runPeriodicScan(sessionId)) {
                    is PeriodicScanOutcome.Executed -> {
                        val stats = outcome.incrementalStats
                        val statsSummary = if (stats != null && stats.incrementalModeActive) {
                            " Reused ${stats.reusedHashCount} unchanged hash(es), hashed ${stats.rehashedNewFileCount + stats.rehashedMetadataOrTimestampChangedCount + stats.retriedPriorFailureCount} file(s)."
                        } else {
                            ""
                        }
                        _uiState.value = _uiState.value.copy(
                            isRunningPeriodicScan = false,
                            lastIncrementalStats = stats,
                            analysis = outcome.analysis ?: _uiState.value.analysis,
                            statusMessage = "Periodic scan ${outcome.scanResult.run.status.name} (${outcome.scanResult.run.itemCount} items).$statsSummary"
                        )
                    }
                    is PeriodicScanOutcome.Skipped -> {
                        _uiState.value = _uiState.value.copy(
                            isRunningPeriodicScan = false,
                            errorMessage = outcome.reason
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isRunningPeriodicScan = false,
                    errorMessage = "Periodic scan failed: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }
        }
    }

    private sealed interface ObservedChangesPayload {
        data object Empty : ObservedChangesPayload
        data class Loaded(
            val session: RepairSession?,
            val scans: List<ScanRun>,
            val findings: List<FileChangeFinding>
        ) : ObservedChangesPayload
    }

    class Factory(
        private val sessionRepository: SessionRepository,
        private val fileInventoryRepository: FileInventoryRepository,
        private val periodicScanOperation: PeriodicFileScanOperation? = null,
        private val finalScanOperation: FinalFileScanOperation? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(FileChangesViewModel::class.java)) {
                return FileChangesViewModel(
                    sessionRepository = sessionRepository,
                    fileInventoryRepository = fileInventoryRepository,
                    periodicScanOperation = periodicScanOperation,
                    finalScanOperation = finalScanOperation
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
