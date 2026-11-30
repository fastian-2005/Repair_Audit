package com.alpha.repairaudit.monitoring.files

import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.EvidenceRecord
import com.alpha.repairaudit.core.model.EvidenceSource
import com.alpha.repairaudit.core.model.EvidenceType
import com.alpha.repairaudit.core.model.FileScanRequest
import com.alpha.repairaudit.core.model.FileScanResult
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.RecordReference
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.model.SourceRecordType
import com.alpha.repairaudit.core.repository.EvidenceRepository
import com.alpha.repairaudit.core.repository.FileInventoryRepository
import com.alpha.repairaudit.core.repository.FileScanExecutor
import com.alpha.repairaudit.core.repository.OperatingModeRepository
import com.alpha.repairaudit.core.repository.SessionRepository
import kotlinx.coroutines.CancellationException
import java.util.UUID

/**
 * Agreed periodic file-scanning operation interface exposed by Member B for invocation by
 * Member A's background scheduler during Full repair-session mode (B7.3).
 *
 * Member A owns WorkManager / periodic scheduling; Member B owns this file-scanning and
 * incremental analysis operation.
 */
interface PeriodicFileScanOperation {
    suspend fun runPeriodicScan(
        sessionId: String,
        requestedScanRunId: String? = null
    ): PeriodicScanOutcome
}

/**
 * Outcome of invoking [PeriodicFileScanOperation.runPeriodicScan].
 */
sealed interface PeriodicScanOutcome {
    data class Executed(
        val scanResult: FileScanResult,
        val incrementalStats: IncrementalScanStats?,
        val analysis: FileAuditAnalysisResult?,
        val evidenceRecordId: String?
    ) : PeriodicScanOutcome

    data class Skipped(
        val reason: String
    ) : PeriodicScanOutcome
}

/**
 * Coordinates periodic file scans (B7.3) using:
 * - [OperatingModeRepository] & [SessionRepository] to ensure scans run only for an active/interrupted
 *   Full repair session with frozen selected targets.
 * - [FileScanExecutor] (typically [LocalFileScanExecutor] backed by [FileInventoryEngine] and
 *   [IncrementalScanner]) to perform incremental scanning and persist results into [FileInventoryRepository].
 * - [FileChangeDetectionEngine] to compare against baseline & prior scans (B7.4–B7.8) and persist
 *   findings into [FileInventoryRepository.saveFindings].
 * - [EvidenceRepository] (optional) to record an immutable `FILE_SCAN` summary with incremental stats.
 */
class PeriodicScanCoordinator(
    private val operatingModeRepository: OperatingModeRepository,
    private val sessionRepository: SessionRepository,
    private val inventoryRepository: FileInventoryRepository,
    private val scanExecutor: FileScanExecutor,
    private val evidenceRepository: EvidenceRepository? = null,
    private val changeDetectionEngine: FileChangeDetectionEngine = FileChangeDetectionEngine(),
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val idGenerator: () -> String = { UUID.randomUUID().toString() }
) : PeriodicFileScanOperation {

    override suspend fun runPeriodicScan(
        sessionId: String,
        requestedScanRunId: String?
    ): PeriodicScanOutcome {
        val modeState = operatingModeRepository.getModeState()
        if (modeState.mode != OperatingMode.FULL_REPAIR_SESSION || modeState.sessionId != sessionId) {
            return PeriodicScanOutcome.Skipped(
                "Periodic file scan skipped: device is not in FULL_REPAIR_SESSION for '$sessionId'."
            )
        }

        val session = sessionRepository.getSession(sessionId)
            ?: return PeriodicScanOutcome.Skipped(
                "Periodic file scan skipped: repair session '$sessionId' does not exist."
            )

        if (session.status !in ELIGIBLE_SESSION_STATUSES) {
            return PeriodicScanOutcome.Skipped(
                "Periodic file scan skipped: session '$sessionId' is in state ${session.status.name}."
            )
        }

        val frozenTargets = session.configuration.scanTargets
        if (frozenTargets.isEmpty()) {
            return PeriodicScanOutcome.Skipped(
                "Periodic file scan skipped: session '$sessionId' has no selected scan targets."
            )
        }

        val requestedAt = clock()
        val scanRunId = requestedScanRunId?.takeIf { it.isNotBlank() }
            ?: "periodic-$sessionId-${idGenerator()}"

        val request = FileScanRequest(
            scanRunId = scanRunId,
            sessionId = sessionId,
            type = ScanType.PERIODIC,
            targets = frozenTargets,
            requestedAtEpochMillis = requestedAt
        )

        var incrementalStats: IncrementalScanStats? = null
        val scanResult = try {
            if (scanExecutor is LocalFileScanExecutor) {
                scanExecutor.executeDetailed(request).also { detailed ->
                    incrementalStats = detailed.incrementalStats
                }.scanResult
            } else {
                scanExecutor.execute(request)
            }
        } catch (ce: CancellationException) {
            throw ce
        }

        val baselineResult = resolveBaselineResult(sessionId, session.baselineScanId)
        val previousResult = resolvePreviousResult(sessionId, baselineResult?.run?.id, scanResult.run.id)

        val analysis = if (baselineResult != null && baselineResult.run.endedAtEpochMillis != null) {
            val computed = changeDetectionEngine.analyze(
                sessionTargets = frozenTargets,
                baseline = baselineResult,
                current = scanResult,
                previous = previousResult,
                comparedAtEpochMillis = scanResult.run.endedAtEpochMillis ?: clock()
            )
            if (computed.repositoryFindings.isNotEmpty()) {
                val existingIds = inventoryRepository.getFindings(sessionId).mapTo(mutableSetOf()) { it.id }
                val newFindings = computed.repositoryFindings.filterNot { it.id in existingIds }
                if (newFindings.isNotEmpty()) {
                    inventoryRepository.saveFindings(newFindings)
                }
            }
            computed
        } else {
            null
        }

        val evidenceId = if (evidenceRepository != null) {
            persistPeriodicEvidence(
                evidenceRepository = evidenceRepository,
                scanResult = scanResult,
                incrementalStats = incrementalStats,
                analysis = analysis
            )
        } else {
            null
        }

        return PeriodicScanOutcome.Executed(
            scanResult = scanResult,
            incrementalStats = incrementalStats,
            analysis = analysis,
            evidenceRecordId = evidenceId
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
        baselineId: String?,
        currentScanId: String
    ): FileScanResult? {
        val priorRun = inventoryRepository.getScans(sessionId)
            .filter {
                it.id != currentScanId &&
                    it.id != baselineId &&
                    it.endedAtEpochMillis != null &&
                    it.status in setOf(ScanStatus.COMPLETED, ScanStatus.PARTIAL)
            }
            .maxByOrNull { it.requestedAtEpochMillis }
            ?: return null
        return inventoryRepository.getScanResult(priorRun.id)
    }

    private suspend fun persistPeriodicEvidence(
        evidenceRepository: EvidenceRepository,
        scanResult: FileScanResult,
        incrementalStats: IncrementalScanStats?,
        analysis: FileAuditAnalysisResult?
    ): String {
        val run = scanResult.run
        val evidenceId = "evidence-periodic-scan-${run.id}"
        val existing = evidenceRepository.getEvidenceById(evidenceId)
        if (existing != null) return existing.id

        val classification = when (run.status) {
            ScanStatus.COMPLETED -> EvidenceClassification.OBSERVED
            ScanStatus.PARTIAL -> if (run.itemCount > 0) EvidenceClassification.OBSERVED else EvidenceClassification.UNAVAILABLE
            else -> EvidenceClassification.UNAVAILABLE
        }
        val details = buildMap {
            put("scanType", run.type.name)
            put("scanStatus", run.status.name)
            put("discoveredCount", run.itemCount.toString())
            put("hashedCount", run.hashedCount.toString())
            incrementalStats?.let { stats ->
                put("incrementalActive", stats.incrementalModeActive.toString())
                put("reusedHashCount", stats.reusedHashCount.toString())
                put("rehashedCount", (stats.rehashedNewFileCount + stats.rehashedMetadataOrTimestampChangedCount + stats.retriedPriorFailureCount).toString())
            }
            analysis?.let { diff ->
                put("addedCount", diff.additions.size.toString())
                put("likelyRemovedCount", diff.likelyRemovedCount.toString())
                put("accessLostCount", diff.accessLostCount.toString())
                put("modifiedCount", diff.modifications.size.toString())
                put("likelyMovedOrRenamedCount", diff.likelyMovesOrRenames.size.toString())
                put("duplicateGroupCount", diff.duplicateGroups.size.toString())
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
        val ELIGIBLE_SESSION_STATUSES = setOf(
            SessionStatus.ACTIVE,
            SessionStatus.INTERRUPTED
        )
    }
}
