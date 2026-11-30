package com.alpha.repairaudit.monitoring.files

import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.FileScanRequest
import com.alpha.repairaudit.core.model.FileScanResult
import com.alpha.repairaudit.core.model.ReportCoverage
import com.alpha.repairaudit.core.model.ScanRun
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.TargetScanOutcome
import com.alpha.repairaudit.core.repository.FileInventoryRepository
import com.alpha.repairaudit.core.repository.FileScanExecutor
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreAccessManager
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Summary of a completed baseline scan (B6.2) broken down by enumeration and hashing outcome.
 */
data class BaselineScanSummary(
    val totalEnumerated: Int,
    val totalHashed: Int,
    val hashFailedCount: Int,
    val unavailableCount: Int,
    val hashStatusCounts: Map<FileHashStatus, Int>,
    val targetOutcomes: List<TargetScanOutcome>,
    val overallStatus: ScanStatus
) {
    /** True when enumeration finished and every file was hashed successfully. */
    val isFullyHashed: Boolean get() = totalEnumerated > 0 && totalHashed == totalEnumerated
}

/**
 * Production [FileScanExecutor] backed by [FileInventoryEngine] (B7.1) and [IncrementalScanner] (B7.2).
 *
 * Responsibilities:
 * - Idempotently handles retries for already-terminal [FileScanRequest.scanRunId] values.
 * - Transitions PENDING -> RUNNING metadata in Member A's [FileInventoryRepository] (B6.6).
 * - Supplies prior session inventory to [FileInventoryEngine] for incremental [ScanType.PERIODIC]
 *   and [ScanType.RECOVERY] scans while performing full hashing for [ScanType.BASELINE] and [ScanType.FINAL].
 * - Publishes live progress to [ScanProgressTracker] (B6.7) and atomically persists the
 *   terminal [FileScanResult] through [FileInventoryRepository.saveScanResult] (B6.6).
 */
class LocalFileScanExecutor(
    private val safFolderManager: SafFolderManager,
    private val mediaStoreAccessManager: MediaStoreAccessManager,
    private val inventoryRepository: FileInventoryRepository,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val mediaStoreLimit: Int = Int.MAX_VALUE,
    private val metadataCollector: FileMetadataCollector = FileMetadataCollector(),
    private val progressTracker: ScanProgressTracker? = null,
    private val incrementalPolicy: IncrementalScanPolicy = IncrementalScanPolicy(),
    private val inventoryEngine: FileInventoryEngine = FileInventoryEngine(
        safFolderManager = safFolderManager,
        mediaStoreAccessManager = mediaStoreAccessManager,
        metadataCollector = metadataCollector,
        incrementalScanner = IncrementalScanner(incrementalPolicy),
        incrementalPolicy = incrementalPolicy,
        clock = clock,
        mediaStoreLimit = mediaStoreLimit
    )
) : FileScanExecutor {

    override suspend fun execute(request: FileScanRequest): FileScanResult =
        executeDetailed(request).scanResult

    /**
     * Executes [request] via [FileInventoryEngine], persisting the terminal [FileScanResult]
     * and returning rich engine metadata (including [IncrementalScanStats] and target summaries).
     */
    suspend fun executeDetailed(
        request: FileScanRequest,
        forceFullScan: Boolean = false
    ): FileInventoryEngineResult {
        currentCoroutineContext().ensureActive()

        // Idempotency guard: if this scanRunId already reached a terminal state, return it cleanly.
        val existingRun = inventoryRepository.getScanRun(request.scanRunId)
        if (existingRun != null && existingRun.status in TERMINAL_SCAN_STATUSES) {
            val terminalResult = inventoryRepository.getScanResult(request.scanRunId)
                ?: FileScanResult(
                    run = existingRun,
                    items = inventoryRepository.getFileItems(request.scanRunId)
                )
            val coverage = when {
                existingRun.status == ScanStatus.FAILED && existingRun.itemCount == 0 -> ReportCoverage.UNAVAILABLE
                existingRun.status == ScanStatus.COMPLETED &&
                    terminalResult.items.none { it.hashStatus != FileHashStatus.SUCCESS } ->
                    ReportCoverage.COMPLETE_SELECTED_SCOPE
                else -> ReportCoverage.PARTIAL
            }
            return FileInventoryEngineResult(
                scanResult = terminalResult,
                targetSummaries = emptyList(),
                incrementalStats = IncrementalScanStats(
                    incrementalModeActive = false,
                    totalEvaluated = terminalResult.items.size,
                    reusedHashCount = 0,
                    rehashedNewFileCount = 0,
                    rehashedMetadataOrTimestampChangedCount = 0,
                    retriedPriorFailureCount = 0,
                    fullScanHashedCount = 0
                ),
                errors = emptyList(),
                reportCoverage = coverage
            )
        }

        val startedAt = existingRun?.startedAtEpochMillis ?: maxOf(clock(), request.requestedAtEpochMillis)

        // Transition PENDING/new -> RUNNING in Member A's FileInventoryRepository (B6.6).
        // Avoid rewriting if already RUNNING with the exact same metadata.
        if (existingRun == null || existingRun.status == ScanStatus.PENDING) {
            inventoryRepository.saveScanRun(
                ScanRun(
                    id = request.scanRunId,
                    sessionId = request.sessionId,
                    type = request.type,
                    status = ScanStatus.RUNNING,
                    requestedAtEpochMillis = request.requestedAtEpochMillis,
                    startedAtEpochMillis = startedAt,
                    endedAtEpochMillis = null,
                    targetIds = request.targets.map { it.id }
                )
            )
        }

        val priorItems = if (!forceFullScan && incrementalPolicy.allowsIncrementalFor(request.type)) {
            loadPriorSessionItems(request.sessionId, excludeScanRunId = request.scanRunId)
        } else {
            emptyList()
        }

        val engineResult = inventoryEngine.collectInventory(
            request = request,
            priorItems = priorItems,
            forceFullScan = forceFullScan,
            progressTracker = progressTracker,
            startedAtOverride = startedAt,
            onCancelledPartialResult = { cancelledResult ->
                inventoryRepository.saveScanResult(cancelledResult.scanResult)
            }
        )

        inventoryRepository.saveScanResult(engineResult.scanResult)
        return engineResult
    }

    /**
     * Builds a [BaselineScanSummary] from a completed [FileScanResult] (B6.2).
     */
    fun summarizeResult(result: FileScanResult): BaselineScanSummary =
        inventoryEngine.summarizeResult(result)

    private suspend fun loadPriorSessionItems(
        sessionId: String,
        excludeScanRunId: String
    ) = inventoryRepository.getSessionFileItems(sessionId)
        .filter { it.scanRunId != excludeScanRunId }

    private companion object {
        val TERMINAL_SCAN_STATUSES = setOf(
            ScanStatus.COMPLETED,
            ScanStatus.PARTIAL,
            ScanStatus.FAILED,
            ScanStatus.CANCELLED
        )
    }
}
