package com.alpha.repairaudit.monitoring.files

import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.EvidenceRecord
import com.alpha.repairaudit.core.model.EvidenceSource
import com.alpha.repairaudit.core.model.EvidenceType
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.FileScanRequest
import com.alpha.repairaudit.core.model.FileScanResult
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.RecordReference
import com.alpha.repairaudit.core.model.RepairSession
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.model.SourceRecordType
import com.alpha.repairaudit.core.model.TargetScanStatus
import com.alpha.repairaudit.core.repository.EvidenceRepository
import com.alpha.repairaudit.core.repository.FileInventoryRepository
import com.alpha.repairaudit.core.repository.FileScanExecutor
import com.alpha.repairaudit.core.repository.OperatingModeRepository
import com.alpha.repairaudit.core.repository.SessionRepository
import kotlinx.coroutines.CancellationException
import java.util.UUID

/**
 * Coordinates the final inventory scan when Full repair-session mode ends (B7.14) and prepares
 * the final file state for comparison against the original baseline.
 */
interface FinalFileScanOperation {
    suspend fun runFinalScan(
        sessionId: String,
        requestedScanRunId: String? = null
    ): FinalScanOutcome

    suspend fun prepareBaselineComparison(
        sessionId: String,
        finalScanId: String
    ): FinalComparisonOutcome
}

/**
 * Explicit validation classification for a final inventory scan (B7.14).
 */
enum class FinalScanValidationCategory {
    /** 1. Successfully completed scan covering all selected targets with one or more files. */
    COMPLETED_WITH_FILES,

    /** 2 & 3. Successfully completed scan where all selected targets are accessible and genuinely empty (zero files). */
    COMPLETED_EMPTY_ACCESSIBLE_TARGETS,

    /**
     * Multi-target partial scan where at least one selected target completed full enumeration while
     * one or more other targets were inaccessible or incomplete. Never qualifies as a complete report.
     */
    PARTIAL_WITH_MIXED_TARGET_COVERAGE,

    /** 4. Scan failed or produced no usable inventory because selected targets were inaccessible. */
    INACCESSIBLE_TARGETS,

    /** 5. Scan failed or was incomplete because enumeration failed, was truncated, or lacked required verification. */
    ENUMERATION_FAILED_OR_INCOMPLETE,

    /** 6. Scan was explicitly cancelled before completion. */
    CANCELLED,

    /** 7. Scan never executed, is non-terminal, is missing, or produced no valid result. */
    NOT_EXECUTED_OR_INVALID
}

/**
 * Detailed validation result distinguishing valid (including genuinely empty accessible targets)
 * final scans from cancelled, inaccessible, failed/incomplete, and unexecuted scans (B7.14).
 */
data class FinalScanValidationResult(
    val category: FinalScanValidationCategory,
    val isValidForComparison: Boolean,
    val isCompleteSelectedScope: Boolean,
    val isEmptyInventory: Boolean,
    val accessibleTargetIds: Set<String>,
    val emptyAccessibleTargetIds: Set<String>,
    val inaccessibleTargetIds: Set<String>,
    val incompleteEnumerationTargetIds: Set<String>,
    val reason: String? = null
)

/**
 * Outcome of [FinalFileScanOperation.runFinalScan].
 */
sealed interface FinalScanOutcome {
    data class Executed(
        val scanResult: FileScanResult,
        val analysis: FileAuditAnalysisResult?,
        val evidenceRecordId: String?,
        val comparisonUnavailableReason: String? = null,
        val validation: FinalScanValidationResult? = null
    ) : FinalScanOutcome

    data class Skipped(
        val reason: String
    ) : FinalScanOutcome
}

/**
 * Outcome of [FinalFileScanOperation.prepareBaselineComparison].
 */
sealed interface FinalComparisonOutcome {
    data class Prepared(
        val analysis: FileAuditAnalysisResult,
        val savedFindingsCount: Int,
        val evidenceRecordId: String?,
        val validation: FinalScanValidationResult? = null
    ) : FinalComparisonOutcome

    data class Unavailable(
        val reason: String,
        val evidenceRecordId: String? = null,
        val validation: FinalScanValidationResult? = null
    ) : FinalComparisonOutcome
}

/**
 * Executes and analyzes the final inventory scan (B7.14):
 * - Enforces full enumeration and fresh cryptographic SHA-256 hashing (`forceFullScan = true`) for
 *   [ScanType.FINAL] so return-from-repair audits never trust stale timestamps or sizes alone.
 * - Accepts genuinely empty accessible folders (`ScanStatus.COMPLETED` with all targets `COMPLETE`
 *   and zero files) as valid final inventories.
 * - Rejects cancelled scans, unexecuted/non-terminal scans, scans where selected targets were
 *   inaccessible, and scans where enumeration failed or was incomplete without any complete target.
 * - Preserves `PARTIAL` multi-target coverage safely without ever misrepresenting it as a complete
 *   final inventory or treating inaccessible targets as empty folders.
 * - Compares the final file state against the original baseline (and optional prior periodic scan)
 *   via [FileChangeDetectionEngine], persisting [com.alpha.repairaudit.core.model.FileChangeFinding]
 *   records and a [EvidenceType.FILE_SCAN] summary.
 */
class FinalScanCoordinator(
    private val operatingModeRepository: OperatingModeRepository,
    private val sessionRepository: SessionRepository,
    private val inventoryRepository: FileInventoryRepository,
    private val scanExecutor: FileScanExecutor,
    private val evidenceRepository: EvidenceRepository? = null,
    private val changeDetectionEngine: FileChangeDetectionEngine = FileChangeDetectionEngine(),
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val idGenerator: () -> String = { UUID.randomUUID().toString() }
) : FinalFileScanOperation {

    override suspend fun runFinalScan(
        sessionId: String,
        requestedScanRunId: String?
    ): FinalScanOutcome {
        val modeState = operatingModeRepository.getModeState()
        if (modeState.mode != OperatingMode.FULL_REPAIR_SESSION || modeState.sessionId != sessionId) {
            return FinalScanOutcome.Skipped(
                "Final file scan skipped: device is not in FULL_REPAIR_SESSION for '$sessionId'."
            )
        }

        val session = sessionRepository.getSession(sessionId)
            ?: return FinalScanOutcome.Skipped(
                "Final file scan skipped: repair session '$sessionId' does not exist."
            )

        if (session.status !in ELIGIBLE_SESSION_STATUSES) {
            return FinalScanOutcome.Skipped(
                "Final file scan skipped: session '$sessionId' is in state ${session.status.name}."
            )
        }

        if (session.baselineScanId.isNullOrBlank()) {
            return FinalScanOutcome.Skipped(
                "Final file scan skipped: session '$sessionId' does not have a completed baseline scan."
            )
        }

        val frozenTargets = session.configuration.scanTargets
        if (frozenTargets.isEmpty()) {
            return FinalScanOutcome.Skipped(
                "Final file scan skipped: session '$sessionId' has no selected scan targets."
            )
        }

        val requestedAt = clock()
        val scanRunId = requestedScanRunId?.takeIf { it.isNotBlank() }
            ?: "final-$sessionId-${idGenerator()}"

        val request = FileScanRequest(
            scanRunId = scanRunId,
            sessionId = sessionId,
            type = ScanType.FINAL,
            targets = frozenTargets,
            requestedAtEpochMillis = requestedAt
        )

        val scanResult = try {
            if (scanExecutor is LocalFileScanExecutor) {
                scanExecutor.executeDetailed(request, forceFullScan = true).scanResult
            } else {
                scanExecutor.execute(request)
            }
        } catch (ce: CancellationException) {
            throw ce
        }

        return when (val comparison = prepareBaselineComparison(sessionId, scanResult.run.id)) {
            is FinalComparisonOutcome.Prepared -> FinalScanOutcome.Executed(
                scanResult = scanResult,
                analysis = comparison.analysis,
                evidenceRecordId = comparison.evidenceRecordId,
                validation = comparison.validation
            )
            is FinalComparisonOutcome.Unavailable -> FinalScanOutcome.Executed(
                scanResult = scanResult,
                analysis = null,
                evidenceRecordId = comparison.evidenceRecordId,
                comparisonUnavailableReason = comparison.reason,
                validation = comparison.validation
            )
        }
    }

    /**
     * Classifies [finalResult] against [session]'s selected targets into one of the explicit
     * [FinalScanValidationCategory] outcomes (B7.14).
     */
    fun validateFinalScan(
        session: RepairSession,
        finalResult: FileScanResult?
    ): FinalScanValidationResult {
        val expectedTargetIds = session.configuration.scanTargets.map { it.id }.toSet()

        if (finalResult == null) {
            return FinalScanValidationResult(
                category = FinalScanValidationCategory.NOT_EXECUTED_OR_INVALID,
                isValidForComparison = false,
                isCompleteSelectedScope = false,
                isEmptyInventory = true,
                accessibleTargetIds = emptySet(),
                emptyAccessibleTargetIds = emptySet(),
                inaccessibleTargetIds = emptySet(),
                incompleteEnumerationTargetIds = expectedTargetIds,
                reason = "Final scan result is missing or has not reached a terminal state."
            )
        }

        val run = finalResult.run
        if (run.sessionId != session.id || run.type != ScanType.FINAL) {
            return FinalScanValidationResult(
                category = FinalScanValidationCategory.NOT_EXECUTED_OR_INVALID,
                isValidForComparison = false,
                isCompleteSelectedScope = false,
                isEmptyInventory = finalResult.items.isEmpty(),
                accessibleTargetIds = emptySet(),
                emptyAccessibleTargetIds = emptySet(),
                inaccessibleTargetIds = emptySet(),
                incompleteEnumerationTargetIds = expectedTargetIds,
                reason = "Scan '${run.id}' does not belong to session '${session.id}' as a FINAL scan."
            )
        }

        val effectiveExpectedTargets = expectedTargetIds.ifEmpty { run.targetIds.toSet() }
        val outcomesById = run.targetOutcomes.associateBy { it.targetId }
        val accessibleTargets = effectiveExpectedTargets.filter { id ->
            outcomesById[id]?.status == TargetScanStatus.COMPLETE
        }.toSet()
        val emptyAccessibleTargets = effectiveExpectedTargets.filter { id ->
            val outcome = outcomesById[id]
            outcome?.status == TargetScanStatus.COMPLETE && outcome.enumeratedCount == 0
        }.toSet()
        val inaccessibleTargets = effectiveExpectedTargets.filter { id ->
            outcomesById[id]?.status == TargetScanStatus.UNAVAILABLE
        }.toSet()
        val incompleteTargets = effectiveExpectedTargets.filter { id ->
            val status = outcomesById[id]?.status
            status == null || status == TargetScanStatus.PARTIAL || status == TargetScanStatus.FAILED
        }.toSet()

        if (run.status == ScanStatus.CANCELLED) {
            return FinalScanValidationResult(
                category = FinalScanValidationCategory.CANCELLED,
                isValidForComparison = false,
                isCompleteSelectedScope = false,
                isEmptyInventory = finalResult.items.isEmpty(),
                accessibleTargetIds = accessibleTargets,
                emptyAccessibleTargetIds = emptyAccessibleTargets,
                inaccessibleTargetIds = inaccessibleTargets,
                incompleteEnumerationTargetIds = effectiveExpectedTargets - accessibleTargets,
                reason = "Final scan '${run.id}' was cancelled and cannot be represented as a complete final inventory."
            )
        }

        if (run.status == ScanStatus.PENDING ||
            run.status == ScanStatus.RUNNING ||
            run.startedAtEpochMillis == null ||
            run.endedAtEpochMillis == null ||
            run.targetIds.isEmpty() ||
            run.targetOutcomes.isEmpty() ||
            finalResult.items.size != run.itemCount
        ) {
            return FinalScanValidationResult(
                category = FinalScanValidationCategory.NOT_EXECUTED_OR_INVALID,
                isValidForComparison = false,
                isCompleteSelectedScope = false,
                isEmptyInventory = finalResult.items.isEmpty(),
                accessibleTargetIds = accessibleTargets,
                emptyAccessibleTargetIds = emptyAccessibleTargets,
                inaccessibleTargetIds = inaccessibleTargets,
                incompleteEnumerationTargetIds = effectiveExpectedTargets - accessibleTargets,
                reason = "Final scan '${run.id}' never executed to a valid terminal state (${run.status.name})."
            )
        }

        val coveredTargetIds = run.targetOutcomes.map { it.targetId }.toSet()
        if (run.targetIds.toSet() != effectiveExpectedTargets || coveredTargetIds != effectiveExpectedTargets) {
            return FinalScanValidationResult(
                category = FinalScanValidationCategory.ENUMERATION_FAILED_OR_INCOMPLETE,
                isValidForComparison = false,
                isCompleteSelectedScope = false,
                isEmptyInventory = finalResult.items.isEmpty(),
                accessibleTargetIds = accessibleTargets,
                emptyAccessibleTargetIds = emptyAccessibleTargets,
                inaccessibleTargetIds = inaccessibleTargets,
                incompleteEnumerationTargetIds = effectiveExpectedTargets - accessibleTargets,
                reason = "Final scan '${run.id}' did not enumerate every selected target for session '${session.id}'."
            )
        }

        if (run.status == ScanStatus.FAILED) {
            val allInaccessible = inaccessibleTargets == effectiveExpectedTargets
            return FinalScanValidationResult(
                category = if (allInaccessible) {
                    FinalScanValidationCategory.INACCESSIBLE_TARGETS
                } else {
                    FinalScanValidationCategory.ENUMERATION_FAILED_OR_INCOMPLETE
                },
                isValidForComparison = false,
                isCompleteSelectedScope = false,
                isEmptyInventory = finalResult.items.isEmpty(),
                accessibleTargetIds = accessibleTargets,
                emptyAccessibleTargetIds = emptyAccessibleTargets,
                inaccessibleTargetIds = inaccessibleTargets,
                incompleteEnumerationTargetIds = effectiveExpectedTargets - accessibleTargets,
                reason = run.details ?: if (allInaccessible) {
                    "Final scan '${run.id}' could not access the selected targets."
                } else {
                    "Final scan '${run.id}' failed during enumeration."
                }
            )
        }

        val unhashedAccessibleFiles = finalResult.items.filter { item ->
            item.accessStatus == FileAccessStatus.READABLE &&
                item.mimeType != DIRECTORY_MIME_TYPE &&
                (item.hashStatus != FileHashStatus.SUCCESS || item.sha256.isNullOrBlank())
        }
        if (unhashedAccessibleFiles.isNotEmpty()) {
            return FinalScanValidationResult(
                category = FinalScanValidationCategory.ENUMERATION_FAILED_OR_INCOMPLETE,
                isValidForComparison = false,
                isCompleteSelectedScope = false,
                isEmptyInventory = false,
                accessibleTargetIds = accessibleTargets,
                emptyAccessibleTargetIds = emptyAccessibleTargets,
                inaccessibleTargetIds = inaccessibleTargets,
                incompleteEnumerationTargetIds = effectiveExpectedTargets,
                reason = "Final scan '${run.id}' contains ${unhashedAccessibleFiles.size} accessible file(s) without verified SHA-256 hashes."
            )
        }

        if (run.status == ScanStatus.COMPLETED) {
            if (accessibleTargets != effectiveExpectedTargets) {
                val allInaccessible = accessibleTargets.isEmpty() && inaccessibleTargets == effectiveExpectedTargets
                return FinalScanValidationResult(
                    category = if (allInaccessible) {
                        FinalScanValidationCategory.INACCESSIBLE_TARGETS
                    } else {
                        FinalScanValidationCategory.ENUMERATION_FAILED_OR_INCOMPLETE
                    },
                    isValidForComparison = false,
                    isCompleteSelectedScope = false,
                    isEmptyInventory = finalResult.items.isEmpty(),
                    accessibleTargetIds = accessibleTargets,
                    emptyAccessibleTargetIds = emptyAccessibleTargets,
                    inaccessibleTargetIds = inaccessibleTargets,
                    incompleteEnumerationTargetIds = effectiveExpectedTargets - accessibleTargets,
                    reason = "Final scan '${run.id}' reported COMPLETED without complete outcomes for all selected targets."
                )
            }

            return if (finalResult.items.isEmpty()) {
                FinalScanValidationResult(
                    category = FinalScanValidationCategory.COMPLETED_EMPTY_ACCESSIBLE_TARGETS,
                    isValidForComparison = true,
                    isCompleteSelectedScope = true,
                    isEmptyInventory = true,
                    accessibleTargetIds = accessibleTargets,
                    emptyAccessibleTargetIds = emptyAccessibleTargets,
                    inaccessibleTargetIds = emptySet(),
                    incompleteEnumerationTargetIds = emptySet()
                )
            } else {
                FinalScanValidationResult(
                    category = FinalScanValidationCategory.COMPLETED_WITH_FILES,
                    isValidForComparison = true,
                    isCompleteSelectedScope = true,
                    isEmptyInventory = false,
                    accessibleTargetIds = accessibleTargets,
                    emptyAccessibleTargetIds = emptyAccessibleTargets,
                    inaccessibleTargetIds = emptySet(),
                    incompleteEnumerationTargetIds = emptySet()
                )
            }
        }

        // Remaining terminal status: ScanStatus.PARTIAL
        if (accessibleTargets.isEmpty()) {
            val allInaccessible = inaccessibleTargets == effectiveExpectedTargets
            return FinalScanValidationResult(
                category = if (allInaccessible) {
                    FinalScanValidationCategory.INACCESSIBLE_TARGETS
                } else {
                    FinalScanValidationCategory.ENUMERATION_FAILED_OR_INCOMPLETE
                },
                isValidForComparison = false,
                isCompleteSelectedScope = false,
                isEmptyInventory = finalResult.items.isEmpty(),
                accessibleTargetIds = emptySet(),
                emptyAccessibleTargetIds = emptySet(),
                inaccessibleTargetIds = inaccessibleTargets,
                incompleteEnumerationTargetIds = incompleteTargets,
                reason = run.details ?: if (allInaccessible) {
                    "Final scan '${run.id}' could not access any selected target."
                } else {
                    "Final scan '${run.id}' had failed or incomplete enumeration across all selected targets."
                }
            )
        }

        return FinalScanValidationResult(
            category = FinalScanValidationCategory.PARTIAL_WITH_MIXED_TARGET_COVERAGE,
            isValidForComparison = true,
            isCompleteSelectedScope = false,
            isEmptyInventory = finalResult.items.isEmpty(),
            accessibleTargetIds = accessibleTargets,
            emptyAccessibleTargetIds = emptyAccessibleTargets,
            inaccessibleTargetIds = inaccessibleTargets,
            incompleteEnumerationTargetIds = incompleteTargets,
            reason = run.details ?: "Final scan '${run.id}' completed with partial target coverage; unavailable targets are preserved as UNAVAILABLE."
        )
    }

    override suspend fun prepareBaselineComparison(
        sessionId: String,
        finalScanId: String
    ): FinalComparisonOutcome {
        val session = sessionRepository.getSession(sessionId)
            ?: return FinalComparisonOutcome.Unavailable("Repair session '$sessionId' does not exist.")

        val finalResult = inventoryRepository.getScanResult(finalScanId)
        val validation = validateFinalScan(session, finalResult)

        if (!validation.isValidForComparison || finalResult == null) {
            val shouldPersistTerminalEvidence = finalResult != null &&
                validation.category != FinalScanValidationCategory.NOT_EXECUTED_OR_INVALID
            val evidenceId = if (shouldPersistTerminalEvidence) {
                evidenceRepository?.let { repo ->
                    persistFinalEvidence(
                        evidenceRepository = repo,
                        finalResult = finalResult,
                        validation = validation,
                        analysis = null
                    )
                }
            } else {
                null
            }
            return FinalComparisonOutcome.Unavailable(
                reason = validation.reason ?: "Final scan '$finalScanId' cannot be used for baseline comparison.",
                evidenceRecordId = evidenceId,
                validation = validation
            )
        }

        val baselineResult = resolveBaselineResult(sessionId, session.baselineScanId)
            ?: return FinalComparisonOutcome.Unavailable(
                reason = "Original baseline scan for session '$sessionId' is unavailable for comparison.",
                validation = validation
            )

        val previousResult = resolvePreviousResult(
            sessionId = sessionId,
            baselineId = baselineResult.run.id,
            finalScanId = finalResult.run.id
        )

        val analysis = changeDetectionEngine.analyze(
            sessionTargets = session.configuration.scanTargets,
            baseline = baselineResult,
            current = finalResult,
            previous = previousResult,
            comparedAtEpochMillis = finalResult.run.endedAtEpochMillis ?: clock()
        )

        val existingIds = inventoryRepository.getFindings(sessionId).mapTo(mutableSetOf()) { it.id }
        val newFindings = analysis.repositoryFindings.filterNot { it.id in existingIds }
        if (newFindings.isNotEmpty()) {
            inventoryRepository.saveFindings(newFindings)
        }

        val evidenceId = evidenceRepository?.let { repo ->
            persistFinalEvidence(
                evidenceRepository = repo,
                finalResult = finalResult,
                validation = validation,
                analysis = analysis
            )
        }

        return FinalComparisonOutcome.Prepared(
            analysis = analysis,
            savedFindingsCount = newFindings.size,
            evidenceRecordId = evidenceId,
            validation = validation
        )
    }

    private suspend fun resolveBaselineResult(
        sessionId: String,
        explicitBaselineId: String?
    ): FileScanResult? {
        if (!explicitBaselineId.isNullOrBlank()) {
            inventoryRepository.getScanResult(explicitBaselineId)?.let { return it }
        }
        val baselineRun = inventoryRepository.getBaselineScan(sessionId)
            ?: inventoryRepository.getScans(sessionId)
                .filter { it.type == ScanType.BASELINE && it.endedAtEpochMillis != null }
                .maxByOrNull { it.requestedAtEpochMillis }
            ?: return null
        return inventoryRepository.getScanResult(baselineRun.id)
    }

    private suspend fun resolvePreviousResult(
        sessionId: String,
        baselineId: String,
        finalScanId: String
    ): FileScanResult? {
        val priorRun = inventoryRepository.getScans(sessionId)
            .filter {
                it.id != finalScanId &&
                    it.id != baselineId &&
                    it.endedAtEpochMillis != null &&
                    it.status in setOf(ScanStatus.COMPLETED, ScanStatus.PARTIAL)
            }
            .maxByOrNull { it.requestedAtEpochMillis }
            ?: return null
        return inventoryRepository.getScanResult(priorRun.id)
    }

    private suspend fun persistFinalEvidence(
        evidenceRepository: EvidenceRepository,
        finalResult: FileScanResult,
        validation: FinalScanValidationResult,
        analysis: FileAuditAnalysisResult?
    ): String {
        val run = finalResult.run
        val evidenceId = "evidence-final-scan-${run.id}"
        val existing = evidenceRepository.getEvidenceById(evidenceId)
        if (existing != null) return existing.id

        val classification = when {
            !validation.isValidForComparison -> EvidenceClassification.UNAVAILABLE
            run.status == ScanStatus.COMPLETED -> EvidenceClassification.OBSERVED
            run.status == ScanStatus.PARTIAL ->
                if (run.itemCount > 0) EvidenceClassification.OBSERVED else EvidenceClassification.UNAVAILABLE
            else -> EvidenceClassification.UNAVAILABLE
        }
        val details = buildMap {
            put("scanType", run.type.name)
            put("scanStatus", run.status.name)
            put("validationCategory", validation.category.name)
            put("isEmptyAccessibleInventory", (validation.category == FinalScanValidationCategory.COMPLETED_EMPTY_ACCESSIBLE_TARGETS).toString())
            put("discoveredCount", run.itemCount.toString())
            put("hashedCount", run.hashedCount.toString())
            put("isCompleteSelectedScope", validation.isCompleteSelectedScope.toString())
            put("accessibleTargetCount", validation.accessibleTargetIds.size.toString())
            put("inaccessibleTargetCount", validation.inaccessibleTargetIds.size.toString())
            put("incompleteTargetCount", validation.incompleteEnumerationTargetIds.size.toString())
            run.details?.let { put("scanDetails", it) }
            validation.reason?.let { put("validationReason", it) }
            analysis?.let { diff ->
                put("addedCount", diff.additions.size.toString())
                put("likelyRemovedCount", diff.likelyRemovedCount.toString())
                put("accessLostCount", diff.accessLostCount.toString())
                put("modifiedCount", diff.modifications.size.toString())
                put("likelyMovedOrRenamedCount", diff.likelyMovesOrRenames.size.toString())
                put("duplicateGroupCount", diff.duplicateGroups.size.toString())
                put("screenshotOrRecordingCount", diff.screenshotOrRecordingFindings.size.toString())
                put("downloadOrApkCount", diff.downloadOrApkFindings.size.toString())
                put("unavailableItemCount", diff.unavailableItems.size.toString())
            }
        }
        val record = EvidenceRecord(
            id = evidenceId,
            sessionId = run.sessionId,
            eventAtEpochMillis = run.endedAtEpochMillis ?: run.requestedAtEpochMillis,
            collectedAtEpochMillis = clock(),
            source = EvidenceSource.FILE_SCANNER,
            type = EvidenceType.FILE_SCAN,
            operatingMode = OperatingMode.FULL_REPAIR_SESSION,
            belongsToRepairSession = true,
            classification = classification,
            sourceReference = RecordReference(SourceRecordType.SCAN_RUN, run.id),
            supportingReferences = emptyList(),
            details = details
        )
        evidenceRepository.saveEvidence(listOf(record))
        return evidenceId
    }

    private companion object {
        const val DIRECTORY_MIME_TYPE = "vnd.android.document/directory"
        val ELIGIBLE_SESSION_STATUSES = setOf(
            SessionStatus.ACTIVE,
            SessionStatus.INTERRUPTED,
            SessionStatus.AWAITING_FINAL_SCAN
        )
    }
}
