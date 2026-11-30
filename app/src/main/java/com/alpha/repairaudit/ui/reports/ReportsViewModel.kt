package com.alpha.repairaudit.ui.reports

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.alpha.repairaudit.core.model.RepairSession
import com.alpha.repairaudit.core.model.ReportExportFormat
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.model.VerificationStatus
import com.alpha.repairaudit.core.repository.FileInventoryRepository
import com.alpha.repairaudit.core.repository.ReportDataProvider
import com.alpha.repairaudit.core.repository.SessionRepository
import com.alpha.repairaudit.reporting.AuditReportAssembler
import com.alpha.repairaudit.reporting.AuditReportDocument
import com.alpha.repairaudit.reporting.LocalExportResult
import com.alpha.repairaudit.reporting.LocalReportExporter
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
import java.io.File
import java.io.InputStream
import java.io.OutputStream

enum class ReportSectionFilter(val label: String) {
    ALL("All"),
    SUMMARY("Summary"),
    APP_ACTIVITY("App Activity"),
    FILE_INTEGRITY("File Integrity"),
    COVERAGE("Coverage"),
    LIMITATIONS("Limitations")
}

/**
 * Immutable UI state for B9.1–B9.7 – Audit Reports screen.
 */
data class ReportsUiState(
    val isLoading: Boolean = true,
    val isExporting: Boolean = false,
    val availableSessions: List<RepairSession> = emptyList(),
    val selectedSessionId: String? = null,
    val selectedFilter: ReportSectionFilter = ReportSectionFilter.ALL,
    val report: AuditReportDocument? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null
)

/**
 * ViewModel driving B9.1–B9.7 Audit Reports & local export.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReportsViewModel(
    private val exporter: LocalReportExporter,
    private val defaultLocalExportDir: File? = null,
    coroutineScope: CoroutineScope? = null
) : ViewModel() {

    private val scope: CoroutineScope = coroutineScope ?: viewModelScope
    private val requestedSessionId = MutableStateFlow<String?>(null)
    private val selectedFilter = MutableStateFlow(ReportSectionFilter.ALL)

    private val _uiState = MutableStateFlow(ReportsUiState())
    val uiState: StateFlow<ReportsUiState> = _uiState.asStateFlow()

    init {
        observeReports()
    }

    fun loadSession(sessionId: String?) {
        val normalized = sessionId?.takeIf { it.isNotBlank() }
        if (normalized != null && requestedSessionId.value != normalized) {
            requestedSessionId.value = normalized
            _uiState.value = _uiState.value.copy(
                statusMessage = null,
                errorMessage = null
            )
        }
    }

    fun selectSession(sessionId: String) {
        if (sessionId.isBlank()) return
        requestedSessionId.value = sessionId
        _uiState.value = _uiState.value.copy(
            statusMessage = null,
            errorMessage = null
        )
    }

    fun onSelectFilter(filter: ReportSectionFilter) {
        selectedFilter.value = filter
    }

    fun onExportToAppStorage(
        format: ReportExportFormat,
        overrideDirectory: File? = null
    ) {
        val sessionId = _uiState.value.selectedSessionId ?: return
        val dir = overrideDirectory ?: defaultLocalExportDir
        if (dir == null) {
            _uiState.value = _uiState.value.copy(
                errorMessage = "No local storage directory is configured for report export."
            )
            return
        }
        if (_uiState.value.isExporting) return

        _uiState.value = _uiState.value.copy(
            isExporting = true,
            statusMessage = null,
            errorMessage = null
        )

        scope.launch {
            try {
                when (val result = exporter.exportToLocalAppStorage(sessionId, format, dir)) {
                    is LocalExportResult.Success -> {
                        _uiState.value = _uiState.value.copy(
                            isExporting = false,
                            statusMessage = "Saved ${format.name} report locally (${result.bytesWritten} bytes) to ${result.destinationDescription} (SHA-256 ${result.metadata.sha256?.take(12)}...)."
                        )
                    }
                    is LocalExportResult.Failure -> {
                        _uiState.value = _uiState.value.copy(
                            isExporting = false,
                            errorMessage = result.reason
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isExporting = false,
                    errorMessage = "Export failed: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }
        }
    }

    fun onExportToDestination(
        format: ReportExportFormat,
        destinationUri: String,
        openOutputStream: () -> OutputStream?,
        openInputStream: (() -> InputStream?)? = null
    ) {
        val sessionId = _uiState.value.selectedSessionId ?: return
        if (_uiState.value.isExporting) return

        _uiState.value = _uiState.value.copy(
            isExporting = true,
            statusMessage = null,
            errorMessage = null
        )

        scope.launch {
            try {
                when (
                    val result = exporter.exportToDestinationStream(
                        sessionId = sessionId,
                        format = format,
                        destinationUri = destinationUri,
                        openOutputStream = openOutputStream,
                        openInputStream = openInputStream
                    )
                ) {
                    is LocalExportResult.Success -> {
                        _uiState.value = _uiState.value.copy(
                            isExporting = false,
                            statusMessage = when (result.metadata.verificationStatus) {
                                VerificationStatus.VERIFIED ->
                                    "Exported ${format.name} report locally (${result.bytesWritten} bytes). SHA-256 verified."
                                VerificationStatus.FAILED ->
                                    "Exported ${format.name} report locally, but post-write SHA-256 verification failed."
                                VerificationStatus.UNAVAILABLE ->
                                    "Exported ${format.name} report locally, but the destination could not be reopened for verification."
                                VerificationStatus.NOT_PERFORMED ->
                                    "Exported ${format.name} report locally. Post-write SHA-256 verification was not performed."
                            }
                        )
                    }
                    is LocalExportResult.Failure -> {
                        _uiState.value = _uiState.value.copy(
                            isExporting = false,
                            errorMessage = result.reason
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isExporting = false,
                    errorMessage = "Export failed: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }
        }
    }

    private fun observeReports() {
        scope.launch {
            try {
                combine(
                    exporter.observeSessions(),
                    requestedSessionId
                ) { sessions, requestedId ->
                    val ordered = sessions.sortedByDescending { it.createdAtEpochMillis }
                    val targetId = when {
                        requestedId != null -> requestedId
                        else -> ordered.firstOrNull { it.status == SessionStatus.COMPLETED }?.id
                            ?: ordered.firstOrNull { it.status in setOf(SessionStatus.ACTIVE, SessionStatus.AWAITING_FINAL_SCAN) }?.id
                            ?: ordered.firstOrNull()?.id
                    }
                    ordered to targetId
                }.flatMapLatest { (orderedSessions, targetSessionId) ->
                    val reportFlow = if (targetSessionId != null) {
                        exporter.observeReport(targetSessionId)
                    } else {
                        flowOf(null)
                    }
                    combine(reportFlow, selectedFilter) { reportDoc, filter ->
                        Triple(orderedSessions, targetSessionId, reportDoc to filter)
                    }
                }.collect { (orderedSessions, targetSessionId, reportAndFilter) ->
                    val (reportDoc, filter) = reportAndFilter
                    val current = _uiState.value
                    _uiState.value = current.copy(
                        isLoading = false,
                        availableSessions = orderedSessions,
                        selectedSessionId = targetSessionId,
                        selectedFilter = filter,
                        report = reportDoc
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = "Unable to load audit report: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }
        }
    }

    class Factory(
        private val context: Context,
        private val reportDataProvider: ReportDataProvider,
        private val sessionRepository: SessionRepository,
        private val fileInventoryRepository: FileInventoryRepository? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(ReportsViewModel::class.java)) {
                val exporter = LocalReportExporter(
                    reportDataProvider = reportDataProvider,
                    sessionRepository = sessionRepository,
                    fileInventoryRepository = fileInventoryRepository,
                    assembler = AuditReportAssembler(fileInventoryRepository = fileInventoryRepository)
                )
                return ReportsViewModel(
                    exporter = exporter,
                    defaultLocalExportDir = context.applicationContext.filesDir
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
