package com.alpha.repairaudit.ui.evidence

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.alpha.repairaudit.core.model.AppActivityEvent
import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.EvidenceRecord
import com.alpha.repairaudit.core.model.EvidenceSource
import com.alpha.repairaudit.core.model.FileChangeFinding
import com.alpha.repairaudit.core.model.FileScanItem
import com.alpha.repairaudit.core.model.MonitoringGap
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.RecordReference
import com.alpha.repairaudit.core.model.RecordScope
import com.alpha.repairaudit.core.model.RepairSession
import com.alpha.repairaudit.core.model.ScanRun
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.SourceRecordType
import com.alpha.repairaudit.core.model.UsbConnectionObservation
import com.alpha.repairaudit.core.repository.AppActivityRepository
import com.alpha.repairaudit.core.repository.EvidenceRepository
import com.alpha.repairaudit.core.repository.FileInventoryRepository
import com.alpha.repairaudit.core.repository.SessionRepository
import com.alpha.repairaudit.core.repository.UsbObservationRepository
import com.alpha.repairaudit.monitoring.files.FileChangeDetectionEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class EvidenceTimestampDetail(
    val label: String,
    val epochMillis: Long?,
    val fallbackNote: String? = null
)

data class EvidenceDetailRequest(
    val sessionId: String?,
    val findingId: String? = null,
    val evidenceId: String? = null,
    val baselineScanId: String? = null,
    val comparisonScanId: String? = null
)

/**
 * Immutable UI state for B8.6 – Evidence Details screen.
 */
data class EvidenceDetailUiState(
    val isLoading: Boolean = true,
    val sessionId: String? = null,
    val finding: FileChangeFinding? = null,
    val primaryEvidenceRecord: EvidenceRecord? = null,
    val supportingEvidenceRecords: List<EvidenceRecord> = emptyList(),
    val relevantScanRuns: List<ScanRun> = emptyList(),
    val baselineFileItems: List<FileScanItem> = emptyList(),
    val comparisonFileItems: List<FileScanItem> = emptyList(),
    val supportingAppEvents: List<AppActivityEvent> = emptyList(),
    val supportingUsbObservations: List<UsbConnectionObservation> = emptyList(),
    val overlappingMonitoringGaps: List<MonitoringGap> = emptyList(),
    val session: RepairSession? = null,
    val targetNames: Map<String, String> = emptyMap(),
    val headline: String = "Evidence Details",
    val summaryExplanation: String = "",
    val classification: EvidenceClassification = EvidenceClassification.UNAVAILABLE,
    val source: EvidenceSource? = null,
    val operatingMode: OperatingMode? = null,
    val timestampDetails: List<EvidenceTimestampDetail> = emptyList(),
    val errorMessage: String? = null
) {
    val hasContent: Boolean
        get() = finding != null || primaryEvidenceRecord != null
}

/**
 * ViewModel backing B8.6 – Evidence Details.
 * Loads an individual finding or [EvidenceRecord] along with its supporting information,
 * timestamps, source metadata, file items, and relevant [ScanRun] records.
 */
class EvidenceDetailViewModel(
    private val sessionRepository: SessionRepository,
    private val fileInventoryRepository: FileInventoryRepository,
    private val evidenceRepository: EvidenceRepository,
    private val appActivityRepository: AppActivityRepository? = null,
    private val usbObservationRepository: UsbObservationRepository? = null,
    private val changeDetectionEngine: FileChangeDetectionEngine = FileChangeDetectionEngine(),
    coroutineScope: CoroutineScope? = null
) : ViewModel() {

    private val scope: CoroutineScope = coroutineScope ?: viewModelScope
    private var lastRequest: EvidenceDetailRequest? = null

    private val _uiState = MutableStateFlow(EvidenceDetailUiState())
    val uiState: StateFlow<EvidenceDetailUiState> = _uiState.asStateFlow()

    fun loadDetail(
        sessionId: String?,
        findingId: String? = null,
        evidenceId: String? = null,
        baselineScanId: String? = null,
        comparisonScanId: String? = null
    ) {
        val request = EvidenceDetailRequest(
            sessionId = sessionId?.takeIf { it.isNotBlank() },
            findingId = findingId?.takeIf { it.isNotBlank() },
            evidenceId = evidenceId?.takeIf { it.isNotBlank() },
            baselineScanId = baselineScanId?.takeIf { it.isNotBlank() },
            comparisonScanId = comparisonScanId?.takeIf { it.isNotBlank() }
        )
        if (lastRequest == request && !_uiState.value.isLoading) return
        lastRequest = request

        _uiState.value = EvidenceDetailUiState(
            isLoading = true,
            sessionId = request.sessionId
        )

        scope.launch {
            try {
                val session = request.sessionId?.let { sessionRepository.getSession(it) }
                val targetNames = session?.configuration?.scanTargets
                    ?.associate { it.id to it.displayName }
                    .orEmpty()
                val recordScope: RecordScope = if (request.sessionId != null) {
                    RecordScope.Session(request.sessionId)
                } else {
                    RecordScope.Standby
                }

                // 1. Resolve Finding (persisted or reconstructed from baseline vs comparison scans)
                var resolvedFinding = request.findingId?.let { fileInventoryRepository.getFinding(it) }
                if (resolvedFinding == null &&
                    request.findingId != null &&
                    request.sessionId != null
                ) {
                    resolvedFinding = reconstructFindingFromScans(
                        session = session,
                        sessionId = request.sessionId,
                        findingId = request.findingId,
                        explicitBaselineScanId = request.baselineScanId,
                        explicitComparisonScanId = request.comparisonScanId
                    )
                }

                // 2. Resolve primary & supporting EvidenceRecords
                var primaryRecord = request.evidenceId?.let { evidenceRepository.getEvidenceById(it) }
                val effectiveFindingId = resolvedFinding?.id ?: request.findingId
                val allScopedEvidence = evidenceRepository.getEvidence(recordScope)
                if (primaryRecord == null && effectiveFindingId != null) {
                    primaryRecord = allScopedEvidence.firstOrNull {
                        it.sourceReference == RecordReference(SourceRecordType.FILE_CHANGE, effectiveFindingId)
                    }
                }
                if (resolvedFinding == null &&
                    primaryRecord?.sourceReference?.type == SourceRecordType.FILE_CHANGE
                ) {
                    val refId = primaryRecord.sourceReference.id
                    resolvedFinding = fileInventoryRepository.getFinding(refId)
                        ?: request.sessionId?.let { sid ->
                            reconstructFindingFromScans(
                                session = session,
                                sessionId = sid,
                                findingId = refId,
                                explicitBaselineScanId = request.baselineScanId,
                                explicitComparisonScanId = request.comparisonScanId
                            )
                        }
                }

                val supportingIds = buildSet {
                    resolvedFinding?.supportingEvidenceIds?.let { addAll(it) }
                }
                val supportingEvidenceByRef = buildList {
                    if (effectiveFindingId != null) {
                        add(RecordReference(SourceRecordType.FILE_CHANGE, effectiveFindingId))
                    }
                    primaryRecord?.let { addAll(it.supportingReferences) }
                }
                val refMatchedRecords = if (supportingEvidenceByRef.isNotEmpty()) {
                    evidenceRepository.getEvidenceByReferences(recordScope, supportingEvidenceByRef)
                } else {
                    emptyList()
                }
                val idMatchedRecords = supportingIds.mapNotNull { evidenceRepository.getEvidenceById(it) }
                val scanLinkedRecords = resolvedFinding?.let { f ->
                    allScopedEvidence.filter { ev ->
                        ev.sourceReference.type == SourceRecordType.SCAN_RUN &&
                            (ev.sourceReference.id == f.baselineScanId || ev.sourceReference.id == f.comparisonScanId)
                    }
                }.orEmpty()

                val supportingEvidenceRecords = (idMatchedRecords + refMatchedRecords + scanLinkedRecords)
                    .distinctBy { it.id }
                    .filter { it.id != primaryRecord?.id }

                // 3. Resolve Relevant ScanRuns
                val requestedScanIds = buildSet {
                    resolvedFinding?.let {
                        add(it.baselineScanId)
                        add(it.comparisonScanId)
                    }
                    request.baselineScanId?.let { add(it) }
                    request.comparisonScanId?.let { add(it) }
                    primaryRecord?.supportingReferences
                        ?.filter { it.type == SourceRecordType.SCAN_RUN }
                        ?.forEach { add(it.id) }
                    if (primaryRecord?.sourceReference?.type == SourceRecordType.SCAN_RUN) {
                        add(primaryRecord.sourceReference.id)
                    }
                }
                val relevantScans = requestedScanIds
                    .mapNotNull { fileInventoryRepository.getScanRun(it) }
                    .sortedBy { it.requestedAtEpochMillis }

                // 4. Resolve Baseline & Comparison FileScanItems
                val baselineItems = resolvedFinding?.baselineItemIds
                    ?.mapNotNull { fileInventoryRepository.getFileItem(it) }
                    .orEmpty()
                val comparisonItemIds = buildList {
                    resolvedFinding?.comparisonItemIds?.let { addAll(it) }
                    if (primaryRecord?.sourceReference?.type == SourceRecordType.FILE_ITEM) {
                        add(primaryRecord.sourceReference.id)
                    }
                }.distinct()
                val comparisonItems = comparisonItemIds.mapNotNull { fileInventoryRepository.getFileItem(it) }

                // 5. Resolve referenced / overlapping AppActivity, USB observations & MonitoringGaps
                val allRefs = buildList {
                    primaryRecord?.let {
                        add(it.sourceReference)
                        addAll(it.supportingReferences)
                    }
                    supportingEvidenceRecords.forEach { ev ->
                        add(ev.sourceReference)
                        addAll(ev.supportingReferences)
                    }
                }.distinct()

                val referencedAppIds = allRefs
                    .filter { it.type == SourceRecordType.APP_ACTIVITY }
                    .map { it.id }
                    .toSet()
                val supportingAppEvents = if (appActivityRepository != null) {
                    val direct = referencedAppIds.mapNotNull { appActivityRepository.getEvent(it) }
                    if (direct.isNotEmpty()) {
                        direct
                    } else if (resolvedFinding != null) {
                        val baselineScan = relevantScans.firstOrNull { it.id == resolvedFinding.baselineScanId }
                        val comparisonScan = relevantScans.firstOrNull { it.id == resolvedFinding.comparisonScanId }
                        val startWindow = baselineScan?.startedAtEpochMillis ?: baselineScan?.requestedAtEpochMillis
                        val endWindow = comparisonScan?.endedAtEpochMillis ?: resolvedFinding.comparedAtEpochMillis
                        if (startWindow != null) {
                            appActivityRepository.getEvents(recordScope)
                                .filter { it.eventAtEpochMillis in startWindow..endWindow }
                                .sortedByDescending { it.eventAtEpochMillis }
                                .take(5)
                        } else {
                            emptyList()
                        }
                    } else {
                        emptyList()
                    }
                } else {
                    emptyList()
                }

                val referencedUsbIds = allRefs
                    .filter { it.type == SourceRecordType.USB_OBSERVATION }
                    .map { it.id }
                    .toSet()
                val supportingUsb = if (usbObservationRepository != null && referencedUsbIds.isNotEmpty()) {
                    referencedUsbIds.mapNotNull { usbObservationRepository.getObservation(it) }
                } else {
                    emptyList()
                }

                val allGaps = evidenceRepository.getMonitoringGaps(recordScope)
                val referencedGapIds = allRefs
                    .filter { it.type == SourceRecordType.MONITORING_GAP }
                    .map { it.id }
                    .toSet()
                val overlappingGaps = if (referencedGapIds.isNotEmpty()) {
                    allGaps.filter { it.id in referencedGapIds }
                } else {
                    allGaps
                }.sortedByDescending { it.detectedAtEpochMillis }

                val classification = resolvedFinding?.classification
                    ?: primaryRecord?.classification
                    ?: EvidenceClassification.UNAVAILABLE

                val headline = when {
                    resolvedFinding != null ->
                        "${resolvedFinding.type.name.replace('_', ' ')} (${classification.presentation().shortLabel})"
                    primaryRecord != null ->
                        "${primaryRecord.type.name.replace('_', ' ')} Record"
                    else -> "Evidence Record Not Found"
                }

                val summaryExplanation = when {
                    resolvedFinding != null -> resolvedFinding.explanation
                    primaryRecord != null -> "Evidence record ${primaryRecord.id} from ${primaryRecord.source.name}."
                    else -> "No persisted or computed finding matched this reference in the current session."
                }

                val timestampDetails = buildTimestampDetails(
                    finding = resolvedFinding,
                    primaryRecord = primaryRecord,
                    scans = relevantScans,
                    baselineItems = baselineItems,
                    comparisonItems = comparisonItems
                )

                _uiState.value = EvidenceDetailUiState(
                    isLoading = false,
                    sessionId = request.sessionId,
                    finding = resolvedFinding,
                    primaryEvidenceRecord = primaryRecord,
                    supportingEvidenceRecords = supportingEvidenceRecords,
                    relevantScanRuns = relevantScans,
                    baselineFileItems = baselineItems,
                    comparisonFileItems = comparisonItems,
                    supportingAppEvents = supportingAppEvents,
                    supportingUsbObservations = supportingUsb,
                    overlappingMonitoringGaps = overlappingGaps,
                    session = session,
                    targetNames = targetNames,
                    headline = headline,
                    summaryExplanation = summaryExplanation,
                    classification = classification,
                    source = primaryRecord?.source ?: if (resolvedFinding != null) EvidenceSource.FILE_COMPARISON else null,
                    operatingMode = primaryRecord?.operatingMode ?: if (request.sessionId != null) OperatingMode.FULL_REPAIR_SESSION else OperatingMode.LIGHTWEIGHT_STANDBY,
                    timestampDetails = timestampDetails,
                    errorMessage = null
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = "Unable to load evidence details: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }
        }
    }

    private suspend fun reconstructFindingFromScans(
        session: RepairSession?,
        sessionId: String,
        findingId: String,
        explicitBaselineScanId: String?,
        explicitComparisonScanId: String?
    ): FileChangeFinding? {
        val scans = fileInventoryRepository.getScans(sessionId).sortedBy { it.requestedAtEpochMillis }
        val baselineId = explicitBaselineScanId
            ?: session?.baselineScanId
            ?: scans.lastOrNull { it.type == ScanType.BASELINE }?.id
            ?: return null
        val comparisonId = explicitComparisonScanId
            ?: scans.lastOrNull { it.id != baselineId && it.endedAtEpochMillis != null }?.id
            ?: return null
        if (baselineId == comparisonId) return null

        val baselineResult = fileInventoryRepository.getScanResult(baselineId) ?: return null
        val comparisonResult = fileInventoryRepository.getScanResult(comparisonId) ?: return null
        val targets = session?.configuration?.scanTargets
            ?: fileInventoryRepository.getScanTargets()

        val analysis = changeDetectionEngine.analyze(
            sessionTargets = targets,
            baseline = baselineResult,
            current = comparisonResult
        )
        return analysis.repositoryFindings.firstOrNull { it.id == findingId }
    }

    private fun buildTimestampDetails(
        finding: FileChangeFinding?,
        primaryRecord: EvidenceRecord?,
        scans: List<ScanRun>,
        baselineItems: List<FileScanItem>,
        comparisonItems: List<FileScanItem>
    ): List<EvidenceTimestampDetail> = buildList {
        if (finding != null) {
            add(EvidenceTimestampDetail("Comparison Computed At", finding.comparedAtEpochMillis))
            add(
                EvidenceTimestampDetail(
                    label = "Actual Change Time",
                    epochMillis = finding.changeAtEpochMillis,
                    fallbackNote = "Not established (scan comparison infers difference between scans, not exact change moment)"
                )
            )
        }
        if (primaryRecord != null) {
            add(
                EvidenceTimestampDetail(
                    label = "Evidence Event Time",
                    epochMillis = primaryRecord.eventAtEpochMillis,
                    fallbackNote = "Not recorded separately"
                )
            )
            add(EvidenceTimestampDetail("Evidence Collected At", primaryRecord.collectedAtEpochMillis))
        }
        scans.forEach { scan ->
            add(EvidenceTimestampDetail("${scan.type.name} Scan Requested (${scan.id.take(10)})", scan.requestedAtEpochMillis))
            add(EvidenceTimestampDetail("${scan.type.name} Scan Ended (${scan.id.take(10)})", scan.endedAtEpochMillis))
        }
        baselineItems.firstOrNull()?.let { item ->
            add(EvidenceTimestampDetail("Baseline Item Scanned (${item.displayName ?: item.id})", item.scannedAtEpochMillis))
            add(EvidenceTimestampDetail("Baseline Item File Modified", item.modifiedAtEpochMillis))
        }
        comparisonItems.firstOrNull()?.let { item ->
            add(EvidenceTimestampDetail("Comparison Item Scanned (${item.displayName ?: item.id})", item.scannedAtEpochMillis))
            add(EvidenceTimestampDetail("Comparison Item File Modified", item.modifiedAtEpochMillis))
        }
    }

    class Factory(
        private val sessionRepository: SessionRepository,
        private val fileInventoryRepository: FileInventoryRepository,
        private val evidenceRepository: EvidenceRepository,
        private val appActivityRepository: AppActivityRepository? = null,
        private val usbObservationRepository: UsbObservationRepository? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(EvidenceDetailViewModel::class.java)) {
                return EvidenceDetailViewModel(
                    sessionRepository = sessionRepository,
                    fileInventoryRepository = fileInventoryRepository,
                    evidenceRepository = evidenceRepository,
                    appActivityRepository = appActivityRepository,
                    usbObservationRepository = usbObservationRepository
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
