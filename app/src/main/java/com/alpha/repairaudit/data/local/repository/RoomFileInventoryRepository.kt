package com.alpha.repairaudit.data.local.repository

import androidx.room.withTransaction
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.FileInventoryRepository
import com.alpha.repairaudit.data.local.AppDatabase
import com.alpha.repairaudit.data.local.entity.*
import com.alpha.repairaudit.data.local.mapper.EntityMappers.toEntity
import com.alpha.repairaudit.data.local.mapper.EntityMappers.referencesToEntities
import com.alpha.repairaudit.data.local.mapper.EntityMappers.toModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class RoomFileInventoryRepository(private val db: AppDatabase) : FileInventoryRepository {
    private suspend fun legacySafTargetIds(sessionId: String): Set<String> =
        db.sessionConfig().targets(sessionId)
            .filter { it.type == ScanTargetType.SAF_FOLDER.name }
            .mapTo(mutableSetOf()) { it.targetId }

    private suspend fun ScanRunEntity.toModelWithLegacyScope(): ScanRun =
        toModel(legacySafTargetIds(sessionId))

    override fun observeScanTargets(): Flow<List<ScanTarget>> = db.selectedScanTargets().observeAll().map { rows -> rows.map {
        ScanTarget(it.id, enumValueOf(it.type), it.displayName, it.uri)
    } }
    override suspend fun getScanTargets() = db.selectedScanTargets().getAll().map {
        ScanTarget(it.id, enumValueOf(it.type), it.displayName, it.uri)
    }
    override suspend fun replaceScanTargets(targets: List<ScanTarget>) = db.withTransaction {
        require(targets.map { it.id }.distinct().size == targets.size)
        db.selectedScanTargets().clear()
        if (targets.isNotEmpty()) db.selectedScanTargets().insertAll(targets.map {
            SelectedScanTargetEntity(it.id, it.type.name, it.displayName, it.uri)
        })
    }

    override suspend fun saveScanRun(run: ScanRun) = db.withTransaction {
        val session = requireNotNull(db.sessions().get(run.sessionId)?.toModel()) { "Unknown repair session" }
        require(run.targetIds.toSet() == session.configuration.scanTargets.map { it.id }.toSet()) {
            "Scan targets must match the immutable session selection"
        }
        require(run.status in setOf(ScanStatus.PENDING, ScanStatus.RUNNING))
        val existing = db.scanRuns().get(run.id)
        if (existing == null) db.scanRuns().insert(run.toEntity()) else {
            val prior = existing.toModelWithLegacyScope()
            require(prior.sessionId == run.sessionId && prior.type == run.type && prior.targetIds == run.targetIds &&
                prior.requestedAtEpochMillis == run.requestedAtEpochMillis)
            require(prior == run || (prior.status == ScanStatus.PENDING && run.status == ScanStatus.RUNNING))
            if (prior != run) db.scanRuns().update(run.toEntity())
        }
    }

    override suspend fun saveScanResult(result: FileScanResult) = db.withTransaction {
        val run = result.run
        val session = requireNotNull(db.sessions().get(run.sessionId)?.toModel()) { "Unknown repair session" }
        require(run.targetIds.toSet() == session.configuration.scanTargets.map { it.id }.toSet()) {
            "Scan targets must match the immutable session selection"
        }
        val existing = db.scanRuns().get(run.id)
        if (existing != null) {
            val prior = existing.toModelWithLegacyScope()
            require(prior.sessionId == run.sessionId && prior.type == run.type && prior.targetIds == run.targetIds &&
                prior.requestedAtEpochMillis == run.requestedAtEpochMillis)
            if (prior.status in setOf(ScanStatus.COMPLETED, ScanStatus.PARTIAL, ScanStatus.FAILED, ScanStatus.CANCELLED)) {
                require(prior == run) { "Terminal scan run is immutable" }
                val priorItems = loadItemsByRun(run.id)
                require(priorItems == result.items) { "Terminal inventory is immutable" }
                return@withTransaction
            }
            require(prior.status in setOf(ScanStatus.PENDING, ScanStatus.RUNNING))
            db.scanRuns().update(run.toEntity())
        } else db.scanRuns().insert(run.toEntity())

        val targetRows = result.run.targetOutcomes.map {
            ScanRunTargetEntity(run.id, it.targetId, run.sessionId, it.status.name,
                it.enumeratedCount, it.hashedCount, it.details)
        }
        if (targetRows.isNotEmpty()) db.scanRunTargets().insertAll(targetRows)
        // Bounded batches cap Binder/SQLite statement pressure for inventories with 50k+ entries.
        result.items.chunked(500).forEach { batch -> db.fileItems().insertAll(batch.map { it.toEntity() }) }
    }

    override suspend fun getScanRun(scanRunId: String): ScanRun? =
        db.scanRuns().get(scanRunId)?.toModelWithLegacyScope()
    override suspend fun getScanResult(scanRunId: String): FileScanResult? {
        val run = db.scanRuns().get(scanRunId)?.toModelWithLegacyScope() ?: return null
        if (run.status !in setOf(ScanStatus.COMPLETED, ScanStatus.PARTIAL, ScanStatus.FAILED, ScanStatus.CANCELLED)) return null
        return FileScanResult(run, getFileItems(scanRunId))
    }
    override suspend fun getBaselineScan(sessionId: String): ScanRun? =
        db.scanRuns().baseline(sessionId)?.toModelWithLegacyScope()
    override suspend fun getScans(sessionId: String): List<ScanRun> =
        db.scanRuns().bySession(sessionId).map { it.toModelWithLegacyScope() }
    override fun observeScans(sessionId: String): Flow<List<ScanRun>> =
        db.scanRuns().observeBySession(sessionId).map { rows ->
            val legacySafIds = legacySafTargetIds(sessionId)
            rows.map { it.toModel(legacySafIds) }
        }
    private suspend fun loadItemsByRun(scanRunId: String): List<FileScanItem> = buildList {
        var after: String? = null
        while (true) {
            val page = db.fileItems().pageByRun(scanRunId, after, 500)
            if (page.isEmpty()) break
            addAll(page.map { it.toModel() })
            after = page.last().id
            if (page.size < 500) break
        }
    }
    override suspend fun getFileItems(scanRunId: String): List<FileScanItem> = loadItemsByRun(scanRunId)
    override suspend fun getSessionFileItems(sessionId: String): List<FileScanItem> = buildList {
        var after: String? = null
        while (true) {
            val page = db.fileItems().pageBySession(sessionId, after, 500)
            if (page.isEmpty()) break
            addAll(page.map { it.toModel() })
            after = page.last().id
            if (page.size < 500) break
        }
    }
    override suspend fun getFileItem(id: String) = db.fileItems().get(id)?.toModel()

    override suspend fun saveFindings(findings: List<FileChangeFinding>) = db.withTransaction {
        findings.forEach { finding ->
            require(db.sessions().get(finding.sessionId) != null)
            val baseline = requireNotNull(db.scanRuns().get(finding.baselineScanId)) { "Baseline scan missing" }
                .toModelWithLegacyScope()
            val comparison = requireNotNull(db.scanRuns().get(finding.comparisonScanId)) { "Comparison scan missing" }
                .toModelWithLegacyScope()
            require(baseline.sessionId == finding.sessionId && comparison.sessionId == finding.sessionId)
            val frozenTargets = requireNotNull(db.sessions().get(finding.sessionId)?.toModel())
                .configuration.scanTargets.map { it.id }.toSet()
            require(baseline.targetIds.toSet() == frozenTargets && comparison.targetIds.toSet() == frozenTargets) {
                "Findings must use the session's frozen selected targets"
            }
            require(baseline.type == ScanType.BASELINE) { "A finding must reference a BASELINE scan" }
            require(comparison.type in setOf(ScanType.PERIODIC, ScanType.RECOVERY, ScanType.FINAL)) {
                "The comparison must be a PERIODIC, RECOVERY or FINAL scan"
            }
            require(baseline.endedAtEpochMillis != null && comparison.endedAtEpochMillis != null) {
                "Findings cannot be persisted before both scans reach a terminal result"
            }
            require(baseline.targetIds.toSet() == comparison.targetIds.toSet()) { "Findings must compare the same selected targets" }
            val baselineItems = matchingIdsForRun(baseline.id, finding.baselineItemIds).toSet()
            val comparisonItems = matchingIdsForRun(comparison.id, finding.comparisonItemIds).toSet()
            require(finding.baselineItemIds.all { it in baselineItems } && finding.comparisonItemIds.all { it in comparisonItems })
            finding.supportingEvidenceIds.forEach { evidenceId ->
                require(db.evidence().get(evidenceId)?.sessionId == finding.sessionId) {
                    "Supporting evidence must exist and belong to the same repair session"
                }
            }
            if (finding.type == FileChangeType.REMOVED) {
                require(baseline.isCompleteSelectedScope && comparison.isCompleteSelectedScope) {
                    "An incomplete target enumeration cannot produce a REMOVED finding"
                }
            }
            val prior = db.findings().get(finding.id)
            if (prior != null) require(prior.toModel() == finding) { "Finding ID is immutable" }
            else {
                db.findings().insert(finding.toEntity())
                val links = finding.referencesToEntities()
                if (links.isNotEmpty()) db.findingItems().insertAll(links)
            }
        }
    }
    /**
     * SQLite expands each ID into a bind parameter. Query in bounded batches, then return each
     * matched ID once in first-seen input order. This retains SQL IN's duplicate handling while
     * avoiding the SQLite variable limit for large findings.
     */
    private suspend fun matchingIdsForRun(scanRunId: String, requestedIds: List<String>): List<String> =
        db.fileItems().matchingIdsForRunBatched(scanRunId, requestedIds)

    override fun observeFindings(sessionId: String): Flow<List<FileChangeFinding>> = db.findings().observeBySession(sessionId).map { rows -> rows.map { it.toModel() } }
    override suspend fun getFindings(sessionId: String) = db.findings().bySession(sessionId).map { it.toModel() }
    override suspend fun getFinding(id: String) = db.findings().get(id)?.toModel()
}
