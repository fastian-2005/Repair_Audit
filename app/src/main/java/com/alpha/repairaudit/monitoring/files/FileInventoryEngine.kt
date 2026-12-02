package com.alpha.repairaudit.monitoring.files

import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.FileScanItem
import com.alpha.repairaudit.core.model.FileScanRequest
import com.alpha.repairaudit.core.model.FileScanResult
import com.alpha.repairaudit.core.model.ReportCoverage
import com.alpha.repairaudit.core.model.ScanRun
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.TargetScanOutcome
import com.alpha.repairaudit.core.model.TargetScanStatus
import com.alpha.repairaudit.core.model.TargetAccessCoverage
import com.alpha.repairaudit.monitoring.files.mediastore.MediaCategory
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreAccessManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Per-target summary collected by [FileInventoryEngine] (B7.1), capturing enumeration/hashing
 * counts, incremental reuse stats, and whether target-level access/provider availability was lost.
 */
data class EngineTargetSummary(
    val target: ScanTarget,
    val outcome: TargetScanOutcome,
    val accessLost: Boolean,
    val reusedHashCount: Int,
    val newlyHashedCount: Int,
    val failedCount: Int,
    val note: String? = null
)

/**
 * Complete output produced by [FileInventoryEngine.collectInventory] (B7.1).
 */
data class FileInventoryEngineResult(
    val scanResult: FileScanResult,
    val targetSummaries: List<EngineTargetSummary>,
    val incrementalStats: IncrementalScanStats,
    val errors: List<ScanProgressError>,
    val reportCoverage: ReportCoverage
)

/**
 * Reusable File Inventory Engine (B7.1) shared across baseline, periodic, recovery, final, and
 * diagnostic inventory scans.
 *
 * Centralizes:
 * - Target-level SAF & MediaStore accessibility validation
 * - File/document enumeration and metadata collection
 * - Incremental hash-reuse decisions via [IncrementalScanner] (B7.2)
 * - Streaming SHA-256 calculation for new/changed/unverified items
 * - Canonical [FileScanItem] mapping via [FileScanItemMapper]
 * - Progress reporting via [ScanProgressTracker]
 */
class FileInventoryEngine(
    private val safFolderManager: SafFolderManager,
    private val mediaStoreAccessManager: MediaStoreAccessManager,
    private val metadataCollector: FileMetadataCollector = FileMetadataCollector(),
    private val incrementalScanner: IncrementalScanner = IncrementalScanner(),
    private val incrementalPolicy: IncrementalScanPolicy = IncrementalScanPolicy(),
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val mediaStoreLimit: Int = Int.MAX_VALUE
) {

    /**
     * Collects a complete inventory snapshot for [request], optionally reusing verified hashes
     * from [priorItems] when [incrementalPolicy] allows incremental scanning for `request.type`
     * and [forceFullScan] is false.
     */
    suspend fun collectInventory(
        request: FileScanRequest,
        priorItems: List<FileScanItem> = emptyList(),
        forceFullScan: Boolean = false,
        progressTracker: ScanProgressTracker? = null,
        startedAtOverride: Long? = null,
        onCancelledPartialResult: (suspend (FileInventoryEngineResult) -> Unit)? = null
    ): FileInventoryEngineResult {
        currentCoroutineContext().ensureActive()

        val startedAt = startedAtOverride ?: maxOf(clock(), request.requestedAtEpochMillis)
        val incrementalActive = !forceFullScan &&
            incrementalPolicy.allowsIncrementalFor(request.type) &&
            priorItems.isNotEmpty()
        val lookupIndex = if (incrementalActive) {
            IncrementalLookupIndex.fromPriorItems(priorItems)
        } else {
            IncrementalLookupIndex.EMPTY
        }
        val effectiveScanner = if (forceFullScan) {
            IncrementalScanner(
                incrementalPolicy.copy(incrementalScanTypes = emptySet())
            )
        } else {
            incrementalScanner
        }

        val collectedItems = mutableListOf<FileScanItem>()
        val targetOutcomes = mutableListOf<TargetScanOutcome>()
        val targetSummaries = mutableListOf<EngineTargetSummary>()
        val targetNotes = mutableListOf<String>()
        val progressErrors = mutableListOf<ScanProgressError>()

        var completedTargets = 0
        var accumulatedDiscovered = 0
        var accumulatedScanned = 0
        var accumulatedHashed = 0
        var accumulatedFailed = 0
        var currentActiveTarget: ScanTarget? = null
        val partialTargetItems = mutableListOf<FileScanItem>()

        val statsTracker = MutableIncrementalStats(incrementalActive)

        progressTracker?.publish(
            BaselineScanProgress(
                sessionId = request.sessionId,
                scanRunId = request.scanRunId,
                phase = ScanProgressPhase.ENUMERATING,
                currentTargetName = request.targets.firstOrNull()?.displayName,
                completedTargets = 0,
                totalTargets = request.targets.size,
                updatedAtEpochMillis = startedAt
            )
        )

        try {
            for (target in request.targets) {
                currentCoroutineContext().ensureActive()
                currentActiveTarget = target
                partialTargetItems.clear()

                progressTracker?.publish(
                    BaselineScanProgress(
                        sessionId = request.sessionId,
                        scanRunId = request.scanRunId,
                        phase = ScanProgressPhase.ENUMERATING,
                        currentTargetName = target.displayName,
                        completedTargets = completedTargets,
                        totalTargets = request.targets.size,
                        discoveredFilesCount = accumulatedDiscovered,
                        scannedFilesCount = accumulatedScanned,
                        hashedFilesCount = accumulatedHashed,
                        failedFilesCount = accumulatedFailed,
                        errors = progressErrors.toList(),
                        reportCoverage = deriveCoverage(progressErrors, accumulatedFailed, accumulatedDiscovered, isTerminal = false),
                        updatedAtEpochMillis = maxOf(clock(), startedAt)
                    )
                )

                val targetExec = scanTarget(
                    request = request,
                    target = target,
                    lookupIndex = lookupIndex,
                    scanner = effectiveScanner,
                    statsTracker = statsTracker,
                    partialTargetItems = partialTargetItems,
                    onTargetProgress = { targetScanned, targetDiscovered, currentFileName, targetHashedSoFar, targetFailedSoFar ->
                        val currentDiscovered = accumulatedDiscovered + targetDiscovered
                        val currentScanned = accumulatedScanned + targetScanned
                        val currentHashed = accumulatedHashed + targetHashedSoFar
                        val currentFailed = accumulatedFailed + targetFailedSoFar
                        progressTracker?.publish(
                            BaselineScanProgress(
                                sessionId = request.sessionId,
                                scanRunId = request.scanRunId,
                                phase = if (targetDiscovered > 0) ScanProgressPhase.HASHING else ScanProgressPhase.ENUMERATING,
                                currentTargetName = target.displayName,
                                completedTargets = completedTargets,
                                totalTargets = request.targets.size,
                                discoveredFilesCount = currentDiscovered,
                                scannedFilesCount = currentScanned,
                                hashedFilesCount = currentHashed,
                                failedFilesCount = currentFailed,
                                currentFileName = currentFileName,
                                errors = progressErrors.toList(),
                                reportCoverage = deriveCoverage(progressErrors, currentFailed, currentDiscovered, isTerminal = false),
                                updatedAtEpochMillis = maxOf(clock(), startedAt)
                            )
                        )
                    }
                )

                targetOutcomes.add(targetExec.outcome)
                targetSummaries.add(targetExec.summary)
                collectedItems.addAll(targetExec.items)
                currentActiveTarget = null
                partialTargetItems.clear()
                completedTargets++
                accumulatedDiscovered += targetExec.outcome.enumeratedCount
                accumulatedScanned += targetExec.items.size
                accumulatedHashed += targetExec.outcome.hashedCount
                val targetFailedItems = targetExec.items.count { it.hashStatus != FileHashStatus.SUCCESS }
                accumulatedFailed += targetFailedItems

                val note = targetExec.summary.note
                if (!note.isNullOrBlank()) {
                    targetNotes.add(note)
                    if (targetExec.outcome.status != TargetScanStatus.COMPLETE) {
                        progressErrors.add(
                            ScanProgressError(
                                targetId = target.id,
                                targetName = target.displayName,
                                message = targetExec.outcome.details ?: note
                            )
                        )
                    }
                }
                targetExec.items.filter { it.hashStatus != FileHashStatus.SUCCESS }.forEach { failedItem ->
                    progressErrors.add(
                        ScanProgressError(
                            targetId = target.id,
                            targetName = target.displayName,
                            itemName = failedItem.displayName,
                            documentUri = failedItem.documentUri,
                            hashStatus = failedItem.hashStatus,
                            accessStatus = failedItem.accessStatus,
                            message = failedItem.details ?: "${failedItem.hashStatus.name} (${failedItem.accessStatus.name})"
                        )
                    )
                }
            }
        } catch (ce: CancellationException) {
            withContext(NonCancellable) {
                val cancelledAt = maxOf(clock(), startedAt)
                val completedIds = targetOutcomes.mapTo(mutableSetOf()) { it.targetId }

                val activeTarget = currentActiveTarget
                if (activeTarget != null && activeTarget.id !in completedIds) {
                    val activeItems = partialTargetItems.toList()
                    collectedItems.addAll(activeItems)
                    val activeHashed = activeItems.count { it.hashStatus == FileHashStatus.SUCCESS }
                    val activeOutcomeStatus = if (activeItems.isNotEmpty()) {
                        TargetScanStatus.PARTIAL
                    } else {
                        TargetScanStatus.UNAVAILABLE
                    }
                    val activeCancelMsg = "Scan cancelled during '${activeTarget.displayName}'; ${activeItems.size} item(s) collected before cancellation."
                    val activeOutcome = TargetScanOutcome(
                        targetId = activeTarget.id,
                        status = activeOutcomeStatus,
                        enumeratedCount = activeItems.size,
                        hashedCount = activeHashed,
                        details = activeCancelMsg,
                        accessCoverage = TargetAccessCoverage.UNKNOWN
                    )
                    targetOutcomes.add(activeOutcome)
                    targetSummaries.add(
                        EngineTargetSummary(
                            target = activeTarget,
                            outcome = activeOutcome,
                            accessLost = false,
                            reusedHashCount = 0,
                            newlyHashedCount = activeHashed,
                            failedCount = activeItems.size - activeHashed,
                            note = activeCancelMsg
                        )
                    )
                    progressErrors.add(
                        ScanProgressError(
                            targetId = activeTarget.id,
                            targetName = activeTarget.displayName,
                            message = activeCancelMsg
                        )
                    )
                    completedIds.add(activeTarget.id)
                }

                for (remainingTarget in request.targets) {
                    if (remainingTarget.id !in completedIds) {
                        val msg = "Scan cancelled before '${remainingTarget.displayName}' could be scanned."
                        val outcome = TargetScanOutcome(
                            targetId = remainingTarget.id,
                            status = TargetScanStatus.UNAVAILABLE,
                            enumeratedCount = 0,
                            hashedCount = 0,
                            details = msg,
                            accessCoverage = TargetAccessCoverage.UNKNOWN
                        )
                        targetOutcomes.add(outcome)
                        targetSummaries.add(
                            EngineTargetSummary(
                                target = remainingTarget,
                                outcome = outcome,
                                accessLost = false,
                                reusedHashCount = 0,
                                newlyHashedCount = 0,
                                failedCount = 0,
                                note = msg
                            )
                        )
                        progressErrors.add(
                            ScanProgressError(
                                targetId = remainingTarget.id,
                                targetName = remainingTarget.displayName,
                                message = msg
                            )
                        )
                    }
                }

                val totalCollected = collectedItems.size
                val totalCollectedHashed = collectedItems.count { it.hashStatus == FileHashStatus.SUCCESS }
                val totalCollectedFailed = collectedItems.count { it.hashStatus != FileHashStatus.SUCCESS }
                val cancelSummary = "Scan cancelled; partial inventory preserved ($totalCollected item(s) across $completedTargets/${request.targets.size} completed target(s))."
                val cancelledRun = ScanRun(
                    id = request.scanRunId,
                    sessionId = request.sessionId,
                    type = request.type,
                    status = ScanStatus.CANCELLED,
                    requestedAtEpochMillis = request.requestedAtEpochMillis,
                    startedAtEpochMillis = startedAt,
                    endedAtEpochMillis = cancelledAt,
                    targetIds = request.targets.map { it.id },
                    targetOutcomes = targetOutcomes,
                    itemCount = totalCollected,
                    hashedCount = totalCollectedHashed,
                    details = cancelSummary
                )
                val cancelledCoverage = if (totalCollected > 0) {
                    ReportCoverage.PARTIAL
                } else {
                    ReportCoverage.UNAVAILABLE
                }
                progressTracker?.publish(
                    BaselineScanProgress(
                        sessionId = request.sessionId,
                        scanRunId = request.scanRunId,
                        phase = ScanProgressPhase.CANCELLED,
                        currentTargetName = null,
                        completedTargets = completedTargets,
                        totalTargets = request.targets.size,
                        discoveredFilesCount = totalCollected,
                        scannedFilesCount = totalCollected,
                        hashedFilesCount = totalCollectedHashed,
                        failedFilesCount = totalCollectedFailed,
                        currentFileName = null,
                        errors = progressErrors.toList(),
                        reportCoverage = cancelledCoverage,
                        updatedAtEpochMillis = cancelledAt
                    )
                )
                val cancelledResult = FileInventoryEngineResult(
                    scanResult = FileScanResult(run = cancelledRun, items = collectedItems),
                    targetSummaries = targetSummaries,
                    incrementalStats = statsTracker.toStats(),
                    errors = progressErrors.toList(),
                    reportCoverage = cancelledCoverage
                )
                onCancelledPartialResult?.invoke(cancelledResult)
            }
            throw ce
        }

        val endedAt = maxOf(clock(), startedAt)
        val totalEnumerated = targetOutcomes.sumOf { it.enumeratedCount }
        val totalHashed = targetOutcomes.sumOf { it.hashedCount }
        val allComplete = targetOutcomes.all { it.status == TargetScanStatus.COMPLETE }
        val allUnavailableOrFailed = targetOutcomes.all {
            it.status == TargetScanStatus.UNAVAILABLE || it.status == TargetScanStatus.FAILED
        }

        val terminalStatus = when {
            allComplete -> ScanStatus.COMPLETED
            allUnavailableOrFailed && totalEnumerated == 0 -> ScanStatus.FAILED
            else -> ScanStatus.PARTIAL
        }

        val summaryDetails = when (terminalStatus) {
            ScanStatus.COMPLETED -> null
            ScanStatus.FAILED, ScanStatus.PARTIAL -> targetNotes.joinToString("; ")
                .ifBlank { "One or more selected scan targets were incomplete or unavailable." }
            else -> null
        }

        val run = ScanRun(
            id = request.scanRunId,
            sessionId = request.sessionId,
            type = request.type,
            status = terminalStatus,
            requestedAtEpochMillis = request.requestedAtEpochMillis,
            startedAtEpochMillis = startedAt,
            endedAtEpochMillis = endedAt,
            targetIds = request.targets.map { it.id },
            targetOutcomes = targetOutcomes,
            itemCount = totalEnumerated,
            hashedCount = totalHashed,
            details = summaryDetails
        )

        val scanResult = FileScanResult(run = run, items = collectedItems)
        val terminalCoverage = when {
            terminalStatus == ScanStatus.FAILED && totalEnumerated == 0 -> ReportCoverage.UNAVAILABLE
            terminalStatus == ScanStatus.COMPLETED &&
                run.isCompleteSelectedScope &&
                accumulatedFailed == 0 -> ReportCoverage.COMPLETE_SELECTED_SCOPE
            else -> ReportCoverage.PARTIAL
        }
        val terminalPhase = when (terminalStatus) {
            ScanStatus.FAILED -> ScanProgressPhase.FAILED
            ScanStatus.PARTIAL -> ScanProgressPhase.PARTIAL
            ScanStatus.COMPLETED ->
                if (accumulatedFailed > 0) ScanProgressPhase.PARTIAL else ScanProgressPhase.COMPLETED
            else -> ScanProgressPhase.PARTIAL
        }

        progressTracker?.publish(
            BaselineScanProgress(
                sessionId = request.sessionId,
                scanRunId = request.scanRunId,
                phase = terminalPhase,
                currentTargetName = null,
                completedTargets = request.targets.size,
                totalTargets = request.targets.size,
                discoveredFilesCount = totalEnumerated,
                scannedFilesCount = collectedItems.size,
                hashedFilesCount = totalHashed,
                failedFilesCount = accumulatedFailed,
                currentFileName = null,
                errors = progressErrors.toList(),
                reportCoverage = terminalCoverage,
                updatedAtEpochMillis = endedAt
            )
        )

        return FileInventoryEngineResult(
            scanResult = scanResult,
            targetSummaries = targetSummaries,
            incrementalStats = statsTracker.toStats(),
            errors = progressErrors.toList(),
            reportCoverage = terminalCoverage
        )
    }

    /**
     * Builds a [BaselineScanSummary] from a completed [FileScanResult].
     */
    fun summarizeResult(result: FileScanResult): BaselineScanSummary {
        val items = result.items
        val hashStatusCounts = items.groupingBy { it.hashStatus }.eachCount()
        val totalHashed = hashStatusCounts[FileHashStatus.SUCCESS] ?: 0
        val hashFailedCount = items.count {
            it.hashStatus != FileHashStatus.SUCCESS && it.hashStatus != FileHashStatus.NOT_ATTEMPTED
        }
        val unavailableCount = items.count { it.accessStatus != FileAccessStatus.READABLE }
        return BaselineScanSummary(
            totalEnumerated = items.size,
            totalHashed = totalHashed,
            hashFailedCount = hashFailedCount,
            unavailableCount = unavailableCount,
            hashStatusCounts = hashStatusCounts,
            targetOutcomes = result.run.targetOutcomes,
            overallStatus = result.run.status
        )
    }

    private suspend fun scanTarget(
        request: FileScanRequest,
        target: ScanTarget,
        lookupIndex: IncrementalLookupIndex,
        scanner: IncrementalScanner,
        statsTracker: MutableIncrementalStats,
        partialTargetItems: MutableList<FileScanItem>,
        onTargetProgress: (
            scannedCount: Int,
            discoveredCount: Int,
            currentFileName: String?,
            hashedSoFar: Int,
            failedSoFar: Int
        ) -> Unit
    ): TargetExecutionOutput {
        return when (target.type) {
            ScanTargetType.SAF_FOLDER -> scanSafTarget(request, target, lookupIndex, scanner, statsTracker, partialTargetItems, onTargetProgress)
            ScanTargetType.MEDIASTORE_IMAGES,
            ScanTargetType.MEDIASTORE_VIDEO,
            ScanTargetType.MEDIASTORE_AUDIO -> scanMediaStoreTarget(request, target, lookupIndex, scanner, statsTracker, partialTargetItems, onTargetProgress)
            ScanTargetType.MEDIASTORE_FILES -> {
                val detail = "MediaStore.Files is unsupported in V1; select SAF folders instead."
                val outcome = TargetScanOutcome(
                    targetId = target.id,
                    status = TargetScanStatus.UNAVAILABLE,
                    enumeratedCount = 0,
                    hashedCount = 0,
                    details = detail,
                    accessCoverage = TargetAccessCoverage.UNAVAILABLE
                )
                TargetExecutionOutput(
                    outcome = outcome,
                    summary = EngineTargetSummary(
                        target = target,
                        outcome = outcome,
                        accessLost = true,
                        reusedHashCount = 0,
                        newlyHashedCount = 0,
                        failedCount = 0,
                        note = "${target.displayName}: $detail"
                    ),
                    items = emptyList()
                )
            }
        }
    }

    private suspend fun scanSafTarget(
        request: FileScanRequest,
        target: ScanTarget,
        lookupIndex: IncrementalLookupIndex,
        scanner: IncrementalScanner,
        statsTracker: MutableIncrementalStats,
        partialTargetItems: MutableList<FileScanItem>,
        onTargetProgress: (Int, Int, String?, Int, Int) -> Unit
    ): TargetExecutionOutput {
        return try {
            val accessStatus = safFolderManager.checkTargetAccess(target)
            if (accessStatus !is FolderAccessStatus.Accessible) {
                val reason = when (accessStatus) {
                    is FolderAccessStatus.PermissionRevoked -> accessStatus.reason
                    is FolderAccessStatus.TargetUnavailable -> accessStatus.reason
                    is FolderAccessStatus.Error -> accessStatus.message
                    FolderAccessStatus.Accessible -> ""
                }.ifBlank { "SAF folder permission or target is unavailable." }
                val outcome = TargetScanOutcome(
                    targetId = target.id,
                    status = TargetScanStatus.UNAVAILABLE,
                    enumeratedCount = 0,
                    hashedCount = 0,
                    details = reason,
                    accessCoverage = TargetAccessCoverage.UNAVAILABLE
                )
                return TargetExecutionOutput(
                    outcome = outcome,
                    summary = EngineTargetSummary(
                        target = target,
                        outcome = outcome,
                        accessLost = true,
                        reusedHashCount = 0,
                        newlyHashedCount = 0,
                        failedCount = 0,
                        note = "${target.displayName}: $reason"
                    ),
                    items = emptyList()
                )
            }

            var hashedSoFar = 0
            var failedSoFar = 0
            var targetReusedCount = 0
            var targetNewlyHashedCount = 0

            val (enumResult, inspectedFiles) = safFolderManager.inspectTargetFiles(
                target = target,
                priorHashProvider = { enumFile, metadata ->
                    val candidate = IncrementalCandidate(
                        targetId = target.id,
                        documentUri = enumFile.documentUri,
                        providerItemId = metadata.documentId.ifBlank { null },
                        displayName = metadata.displayName,
                        mimeType = metadata.mimeType,
                        sizeBytes = metadata.sizeBytes,
                        modifiedAtEpochMillis = metadata.modifiedAtEpochMillis,
                        isTrashedHint = null,
                        isDirectory = enumFile.isDirectory,
                        accessStatus = metadata.accessStatus
                    )
                    when (val decision = scanner.evaluate(candidate, lookupIndex, request.type)) {
                        is IncrementalDecision.ReusePriorHash -> {
                            statsTracker.recordDecision(decision)
                            targetReusedCount++
                            decision.reusedHashInfo
                        }
                        is IncrementalDecision.RequiresExamination -> {
                            statsTracker.recordDecision(decision)
                            if (!enumFile.isDirectory) targetNewlyHashedCount++
                            null
                        }
                    }
                },
                onProgress = { scanned, total, inspected ->
                    if (inspected != null) {
                        if (inspected.hashResult.hashStatus == FileHashStatus.SUCCESS) {
                            hashedSoFar++
                        } else {
                            failedSoFar++
                        }
                    }
                    onTargetProgress(
                        scanned,
                        total,
                        inspected?.metadata?.displayName,
                        hashedSoFar,
                        failedSoFar
                    )
                },
                onItemInspected = { index, inspected ->
                    partialTargetItems.add(
                        FileScanItemMapper.mapSafInspectedFile(
                            id = "${request.scanRunId}:${target.id}:saf:$index",
                            scanRunId = request.scanRunId,
                            sessionId = request.sessionId,
                            targetId = target.id,
                            inspected = inspected,
                            scannedAtEpochMillis = maxOf(clock(), request.requestedAtEpochMillis)
                        ).item
                    )
                }
            )

            val scannedAt = maxOf(clock(), request.requestedAtEpochMillis)
            val items = if (partialTargetItems.size == inspectedFiles.size) {
                partialTargetItems.toList()
            } else {
                inspectedFiles.mapIndexed { index, inspected ->
                    FileScanItemMapper.mapSafInspectedFile(
                        id = "${request.scanRunId}:${target.id}:saf:$index",
                        scanRunId = request.scanRunId,
                        sessionId = request.sessionId,
                        targetId = target.id,
                        inspected = inspected,
                        scannedAtEpochMillis = scannedAt
                    ).item
                }
            }

            val hashedCount = items.count { it.hashStatus == FileHashStatus.SUCCESS }
            val failedCount = items.count { it.hashStatus != FileHashStatus.SUCCESS }
            val outcomeStatus = when {
                enumResult.isComplete -> TargetScanStatus.COMPLETE
                items.isEmpty() && enumResult.errors.any { it.isFatal } -> TargetScanStatus.FAILED
                else -> TargetScanStatus.PARTIAL
            }
            val detail = if (outcomeStatus == TargetScanStatus.COMPLETE) {
                null
            } else {
                enumResult.errors.joinToString("; ") { it.reason }
                    .ifBlank { "SAF folder enumeration was incomplete." }
            }
            val outcome = TargetScanOutcome(
                targetId = target.id,
                status = outcomeStatus,
                enumeratedCount = items.size,
                hashedCount = hashedCount,
                details = detail,
                accessCoverage = if (enumResult.isComplete) {
                    TargetAccessCoverage.COMPLETE
                } else {
                    TargetAccessCoverage.UNKNOWN
                }
            )
            TargetExecutionOutput(
                outcome = outcome,
                summary = EngineTargetSummary(
                    target = target,
                    outcome = outcome,
                    accessLost = !enumResult.isComplete,
                    reusedHashCount = targetReusedCount,
                    newlyHashedCount = targetNewlyHashedCount,
                    failedCount = failedCount,
                    note = detail?.let { "${target.displayName}: $it" }
                ),
                items = items
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            val detail = "SAF scan failed: ${ex.localizedMessage ?: ex::class.java.simpleName}"
            val outcome = TargetScanOutcome(
                targetId = target.id,
                status = TargetScanStatus.FAILED,
                enumeratedCount = 0,
                hashedCount = 0,
                details = detail,
                accessCoverage = TargetAccessCoverage.UNKNOWN
            )
            TargetExecutionOutput(
                outcome = outcome,
                summary = EngineTargetSummary(
                    target = target,
                    outcome = outcome,
                    accessLost = true,
                    reusedHashCount = 0,
                    newlyHashedCount = 0,
                    failedCount = 0,
                    note = "${target.displayName}: $detail"
                ),
                items = emptyList()
            )
        }
    }

    private suspend fun scanMediaStoreTarget(
        request: FileScanRequest,
        target: ScanTarget,
        lookupIndex: IncrementalLookupIndex,
        scanner: IncrementalScanner,
        statsTracker: MutableIncrementalStats,
        partialTargetItems: MutableList<FileScanItem>,
        onTargetProgress: (Int, Int, String?, Int, Int) -> Unit
    ): TargetExecutionOutput {
        val category = MediaCategory.fromScanTargetType(target.type)
            ?: return TargetScanOutcome(
                targetId = target.id,
                status = TargetScanStatus.UNAVAILABLE,
                enumeratedCount = 0,
                hashedCount = 0,
                details = "Unsupported MediaStore target type.",
                accessCoverage = TargetAccessCoverage.UNAVAILABLE
            ).let { outcome ->
                TargetExecutionOutput(
                    outcome = outcome,
                    summary = EngineTargetSummary(
                        target = target,
                        outcome = outcome,
                        accessLost = true,
                        reusedHashCount = 0,
                        newlyHashedCount = 0,
                        failedCount = 0,
                        note = "${target.displayName}: Unsupported MediaStore target type."
                    ),
                    items = emptyList()
                )
            }

        return try {
            var targetReusedCount = 0
            var targetNewlyHashedCount = 0

            val scanResult = mediaStoreAccessManager.scanCategoryWithHashes(
                category = category,
                limit = mediaStoreLimit,
                pageSize = 250,
                priorHashProvider = { mediaItem ->
                    val candidate = IncrementalCandidate(
                        targetId = target.id,
                        documentUri = mediaItem.documentUri,
                        providerItemId = mediaItem.mediaId?.ifBlank { null },
                        displayName = mediaItem.displayName?.ifBlank { null },
                        mimeType = mediaItem.mimeType?.ifBlank { null },
                        sizeBytes = mediaItem.sizeBytes?.takeIf { it >= 0L },
                        modifiedAtEpochMillis = mediaItem.dateModifiedEpochMillis?.takeIf { it >= 0L },
                        isTrashedHint = mediaItem.isTrashed,
                        isDirectory = false,
                        accessStatus = mediaItem.accessStatus
                    )
                    when (val decision = scanner.evaluate(candidate, lookupIndex, request.type)) {
                        is IncrementalDecision.ReusePriorHash -> {
                            statsTracker.recordDecision(decision)
                            targetReusedCount++
                            decision.reusedHashInfo
                        }
                        is IncrementalDecision.RequiresExamination -> {
                            statsTracker.recordDecision(decision)
                            targetNewlyHashedCount++
                            null
                        }
                    }
                },
                onProgress = { processed, total ->
                    onTargetProgress(processed, total, null, 0, 0)
                },
                onRescanStarted = {
                    // A new consistency pass replaces this target's items from the earlier pass.
                    partialTargetItems.clear()
                    targetReusedCount = 0
                    targetNewlyHashedCount = 0
                },
                onItemProcessed = { index, item ->
                    partialTargetItems.add(
                        FileScanItemMapper.mapMediaStoreItem(
                            id = "${request.scanRunId}:${target.id}:media:$index",
                            scanRunId = request.scanRunId,
                            sessionId = request.sessionId,
                            targetId = target.id,
                            item = item,
                            scannedAtEpochMillis = maxOf(clock(), request.requestedAtEpochMillis),
                            metadataCollector = metadataCollector
                        ).item
                    )
                }
            )

            val scannedAt = maxOf(clock(), request.requestedAtEpochMillis)
            val items = if (partialTargetItems.size == scanResult.items.size) {
                partialTargetItems.toList()
            } else {
                scanResult.items.mapIndexed { index, item ->
                    FileScanItemMapper.mapMediaStoreItem(
                        id = "${request.scanRunId}:${target.id}:media:$index",
                        scanRunId = request.scanRunId,
                        sessionId = request.sessionId,
                        targetId = target.id,
                        item = item,
                        scannedAtEpochMillis = scannedAt,
                        metadataCollector = metadataCollector
                    ).item
                }
            }
            val hashedCount = items.count { it.hashStatus == FileHashStatus.SUCCESS }
            val failedCount = items.count { it.hashStatus != FileHashStatus.SUCCESS }

            val outcomeStatus = when {
                scanResult.isEnumerationComplete -> TargetScanStatus.COMPLETE
                items.isNotEmpty() || scanResult.isTruncated -> TargetScanStatus.PARTIAL
                else -> TargetScanStatus.UNAVAILABLE
            }
            val detail = buildList {
                if (outcomeStatus != TargetScanStatus.COMPLETE) {
                    add(scanResult.errors.joinToString("; ")
                        .ifBlank { "MediaStore scan for ${category.name} was incomplete or unavailable." })
                }
                if (scanResult.accessCoverage == TargetAccessCoverage.PARTIAL) {
                    add("MediaStore enumeration succeeded for user-selected items only; category access coverage is PARTIAL.")
                }
                addAll(scanResult.consistencyWarnings)
            }.joinToString("; ").ifBlank { null }
            val outcome = TargetScanOutcome(
                targetId = target.id,
                status = outcomeStatus,
                enumeratedCount = items.size,
                hashedCount = hashedCount,
                details = detail,
                accessCoverage = scanResult.accessCoverage
            )
            TargetExecutionOutput(
                outcome = outcome,
                summary = EngineTargetSummary(
                    target = target,
                    outcome = outcome,
                    accessLost = outcomeStatus != TargetScanStatus.COMPLETE,
                    reusedHashCount = targetReusedCount,
                    newlyHashedCount = targetNewlyHashedCount,
                    failedCount = failedCount,
                    note = detail?.let { "${target.displayName}: $it" }
                ),
                items = items
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            val detail = "MediaStore scan failed: ${ex.localizedMessage ?: ex::class.java.simpleName}"
            val outcome = TargetScanOutcome(
                targetId = target.id,
                status = TargetScanStatus.FAILED,
                enumeratedCount = 0,
                hashedCount = 0,
                details = detail,
                accessCoverage = TargetAccessCoverage.UNKNOWN
            )
            TargetExecutionOutput(
                outcome = outcome,
                summary = EngineTargetSummary(
                    target = target,
                    outcome = outcome,
                    accessLost = true,
                    reusedHashCount = 0,
                    newlyHashedCount = 0,
                    failedCount = 0,
                    note = "${target.displayName}: $detail"
                ),
                items = emptyList()
            )
        }
    }

    private fun deriveCoverage(
        errors: List<ScanProgressError>,
        failedCount: Int,
        discoveredCount: Int,
        isTerminal: Boolean
    ): ReportCoverage {
        if (isTerminal && discoveredCount == 0 && errors.isNotEmpty()) {
            return ReportCoverage.UNAVAILABLE
        }
        return if (!isTerminal || errors.isNotEmpty() || failedCount > 0) {
            ReportCoverage.PARTIAL
        } else {
            ReportCoverage.COMPLETE_SELECTED_SCOPE
        }
    }

    private data class TargetExecutionOutput(
        val outcome: TargetScanOutcome,
        val summary: EngineTargetSummary,
        val items: List<FileScanItem>
    )

    private class MutableIncrementalStats(
        private val incrementalModeActive: Boolean
    ) {
        private var totalEvaluated = 0
        private var reusedHashCount = 0
        private var rehashedNewFileCount = 0
        private var rehashedMetadataOrTimestampChangedCount = 0
        private var retriedPriorFailureCount = 0
        private var fullScanHashedCount = 0

        fun recordDecision(decision: IncrementalDecision) {
            totalEvaluated++
            when (decision) {
                is IncrementalDecision.ReusePriorHash -> reusedHashCount++
                is IncrementalDecision.RequiresExamination -> when (decision.reason) {
                    IncrementalReason.FULL_SCAN_REQUIRED -> fullScanHashedCount++
                    IncrementalReason.NEW_FILE -> rehashedNewFileCount++
                    IncrementalReason.PRIOR_HASH_UNSUCCESSFUL -> retriedPriorFailureCount++
                    IncrementalReason.SIZE_MISSING_OR_CHANGED,
                    IncrementalReason.MODIFIED_TIMESTAMP_MISSING_OR_CHANGED,
                    IncrementalReason.METADATA_CHANGED -> rehashedMetadataOrTimestampChangedCount++
                    IncrementalReason.CURRENT_ITEM_INACCESSIBLE,
                    IncrementalReason.METADATA_AND_SIZE_UNCHANGED -> Unit
                }
            }
        }

        fun toStats(): IncrementalScanStats = IncrementalScanStats(
            incrementalModeActive = incrementalModeActive,
            totalEvaluated = totalEvaluated,
            reusedHashCount = reusedHashCount,
            rehashedNewFileCount = rehashedNewFileCount,
            rehashedMetadataOrTimestampChangedCount = rehashedMetadataOrTimestampChangedCount,
            retriedPriorFailureCount = retriedPriorFailureCount,
            fullScanHashedCount = fullScanHashedCount
        )
    }
}
