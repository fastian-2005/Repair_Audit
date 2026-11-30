package com.alpha.repairaudit.monitoring.background

import com.alpha.repairaudit.monitoring.files.FileChangeDetectionEngine
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.*
import com.alpha.repairaudit.monitoring.usage.UsageCollectionResult
import com.alpha.repairaudit.monitoring.usage.UsageCollector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.withLock

sealed interface SessionRunOutcome {
    data class Collected(val newEvents: Int) : SessionRunOutcome
    data class Skipped(val reason: String) : SessionRunOutcome
    object PermissionMissing : SessionRunOutcome
    data class ScanDone(val scanRunId: String, val findings: Int) : SessionRunOutcome
    data class Failed(val message: String) : SessionRunOutcome
}

class SessionRunner(
    private val modes: OperatingModeRepository,
    private val sessions: SessionRepository,
    private val inventory: FileInventoryRepository,
    private val scanner: FileScanExecutor,
    private val usage: UsageCollector,
    private val evidence: EvidenceRepository,
    private val comparison: FileChangeDetectionEngine,
    private val gate: SessionScanGate,
    private val clock: () -> Long,
    private val newId: () -> String,
    private val collectUsb: suspend (RecordScope) -> Unit = { }
) {
    suspend fun collectOnce(): SessionRunOutcome {
        val state = modes.getModeState()
        if (state.mode != OperatingMode.FULL_REPAIR_SESSION) {
            return SessionRunOutcome.Skipped("not in full session")
        }
        val session = state.sessionId?.let { sessions.getSession(it) }
            ?: return SessionRunOutcome.Skipped("session not active")
        if (session.status != SessionStatus.ACTIVE) {
            return SessionRunOutcome.Skipped("session not active")
        }
        if (!hasCompleteBaseline(session)) return SessionRunOutcome.Skipped("complete baseline required")
        try {
            collectUsb(RecordScope.Session(session.id))
            return when (val result = usage.collect(RecordScope.Session(session.id))) {
                is UsageCollectionResult.Collected -> SessionRunOutcome.Collected(result.newEvents)
                UsageCollectionResult.PermissionMissing -> SessionRunOutcome.PermissionMissing
                is UsageCollectionResult.NoWindow -> SessionRunOutcome.Skipped(result.reason)
                is UsageCollectionResult.SessionNotCollecting ->
                    SessionRunOutcome.Skipped("session not collecting")
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            val message = "${failure::class.java.simpleName}: ${failure.message ?: "no message"}"
            evidence.saveMonitoringHealth(MonitoringHealth(
                newId(), OperatingMode.FULL_REPAIR_SESSION, session.id, CollectorType.USAGE,
                MonitoringStatus.INTERRUPTED, clock(), null,
                "Collection failed: $message"))
            return SessionRunOutcome.Failed(message)
        }
    }

    suspend fun periodicScanOnce(): SessionRunOutcome {
        val state = modes.getModeState()
        if (state.mode != OperatingMode.FULL_REPAIR_SESSION) {
            return SessionRunOutcome.Skipped("not in full session")
        }
        val session = state.sessionId?.let { sessions.getSession(it) }
            ?: return SessionRunOutcome.Skipped("session not active")
        if (session.status != SessionStatus.ACTIVE) {
            return SessionRunOutcome.Skipped("session not active")
        }
        val baselineId = session.baselineScanId
        if (baselineId.isNullOrBlank()) return SessionRunOutcome.Skipped("baseline scan not available")
        if (!hasCompleteBaseline(session)) return SessionRunOutcome.Skipped("complete baseline required")
        if (!gate.mutex.tryLock()) return SessionRunOutcome.Skipped("scan already running")
        try {
            val now = clock()
            val id = "periodic-${session.id}-${now}"
            val targetIds = session.configuration.scanTargets.map { it.id }
            inventory.saveScanRun(ScanRun(
                id, session.id, ScanType.PERIODIC, ScanStatus.PENDING,
                now, null, null, targetIds))
            try {
                val result = scanner.execute(FileScanRequest(
                    id, session.id, ScanType.PERIODIC,
                    session.configuration.scanTargets, now))
                validate(result, id, session.id, ScanType.PERIODIC, session.configuration.scanTargets)
                val persisted = inventory.getScanResult(id)
                    ?: throw IllegalStateException("Scanner did not persist $id")
                validate(persisted, id, session.id, ScanType.PERIODIC, session.configuration.scanTargets)
                if (persisted.run.status in setOf(ScanStatus.COMPLETED, ScanStatus.PARTIAL)) {
                    val findings = compareAndSave(session, persisted)
                    evidence.saveMonitoringHealth(MonitoringHealth(
                        newId(), OperatingMode.FULL_REPAIR_SESSION, session.id, CollectorType.FILE_SCAN,
                        MonitoringStatus.RUNNING, clock(), clock(),
                        "Periodic scan $id finished with status ${persisted.run.status}"))
                    return SessionRunOutcome.ScanDone(id, findings)
                }
                evidence.saveMonitoringHealth(MonitoringHealth(
                    newId(), OperatingMode.FULL_REPAIR_SESSION, session.id, CollectorType.FILE_SCAN,
                    MonitoringStatus.INTERRUPTED, clock(), null,
                    "Periodic scan $id finished with status ${persisted.run.status}"))
                return SessionRunOutcome.ScanDone(id, 0)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val message = "${failure::class.java.simpleName}: ${failure.message ?: "no message"}"
                try {
                    evidence.saveMonitoringHealth(MonitoringHealth(
                        newId(), OperatingMode.FULL_REPAIR_SESSION, session.id, CollectorType.FILE_SCAN,
                        MonitoringStatus.INTERRUPTED, clock(), null,
                        "Periodic scan failed: $message"))
                } catch (healthFailure: Exception) {
                    if (healthFailure is CancellationException) throw healthFailure
                    failure.addSuppressed(healthFailure)
                }
                return SessionRunOutcome.Failed(message)
            }
        } finally {
            gate.mutex.unlock()
        }
    }

    suspend fun finalOnce(sessionId: String): FileScanResult = gate.mutex.withLock {
        val session = requireNotNull(sessions.getSession(sessionId)) { "Unknown repair session $sessionId" }
        try {
            when (usage.collect(RecordScope.Session(sessionId))) {
                is UsageCollectionResult.Collected,
                UsageCollectionResult.PermissionMissing,
                is UsageCollectionResult.NoWindow,
                is UsageCollectionResult.SessionNotCollecting -> Unit
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            val message = "${failure::class.java.simpleName}: ${failure.message ?: "no message"}"
            try {
                evidence.saveMonitoringHealth(MonitoringHealth(
                    newId(), OperatingMode.FULL_REPAIR_SESSION, sessionId, CollectorType.USAGE,
                    MonitoringStatus.INTERRUPTED, clock(), null,
                    "Catch-up collection failed: $message"))
            } catch (healthFailure: Exception) {
                if (healthFailure is CancellationException) throw healthFailure
            }
        }

        collectUsb(RecordScope.Session(sessionId))
        val finalRuns = inventory.getScans(sessionId).filter { it.type == ScanType.FINAL }
        val latestRequested = compareBy<ScanRun> { it.requestedAtEpochMillis }.thenBy { it.id }

        val reusable = finalRuns
            .filter { it.status in setOf(ScanStatus.COMPLETED, ScanStatus.PARTIAL) }
            .maxWithOrNull(latestRequested)
        val retriable = finalRuns
            .filter { it.status in setOf(ScanStatus.PENDING, ScanStatus.RUNNING) }
            .maxWithOrNull(latestRequested)

        val (runId, reusePersisted, requestedAt) = if (reusable != null) {
            Triple(reusable.id, true, reusable.requestedAtEpochMillis)
        } else if (retriable != null) {
            Triple(retriable.id, false, retriable.requestedAtEpochMillis)
        } else if (finalRuns.isNotEmpty()) {
            val id = "final-retry-${newId()}"
            Triple(id, false, clock())
        } else {
            val id = "final-$sessionId"
            Triple(id, false, session.finalScanRequestedAtEpochMillis ?: clock())
        }

        val result = if (reusePersisted) {
            requireNotNull(inventory.getScanResult(runId)) { "Terminal scan $runId has no result" }
        } else {
            val existingRun = finalRuns.firstOrNull { it.id == runId }
            if (existingRun?.status == ScanStatus.PENDING) {
                inventory.saveScanRun(existingRun)
            } else if (existingRun?.status != ScanStatus.RUNNING) {
                inventory.saveScanRun(ScanRun(
                    runId, sessionId, ScanType.FINAL, ScanStatus.PENDING,
                    requestedAt, null, null, session.configuration.scanTargets.map { it.id }))
            }
            val scanned = scanner.execute(FileScanRequest(
                runId, sessionId, ScanType.FINAL,
                session.configuration.scanTargets, requestedAt))
            validate(scanned, runId, sessionId, ScanType.FINAL, session.configuration.scanTargets)
            inventory.getScanResult(runId)
                ?: throw IllegalStateException("Scanner did not persist $runId")
        }
        validate(result, runId, sessionId, ScanType.FINAL, session.configuration.scanTargets)
        compareAndSave(session, result)
        result
    }

    private suspend fun hasCompleteBaseline(session: RepairSession): Boolean =
        session.baselineScanId?.let { inventory.getScanRun(it)?.isCompleteSelectedScope } == true

    private fun validate(
        result: FileScanResult,
        scanRunId: String,
        sessionId: String,
        type: ScanType,
        targets: List<ScanTarget>
    ) {
        require(result.run.id == scanRunId && result.run.sessionId == sessionId &&
            result.run.type == type &&
            result.run.targetIds.toSet() == targets.map { it.id }.toSet()) {
            "Scanner returned a result outside the requested $type/session scope"
        }
    }

    internal suspend fun compareAndSave(session: RepairSession, result: FileScanResult): Int {
        val baselineId = session.baselineScanId ?: return 0
        val baseline = inventory.getScanResult(baselineId) ?: return 0
        val comparedAt = result.run.endedAtEpochMillis ?: return 0
        if (baseline.run.endedAtEpochMillis == null) return 0
        if (baseline.run.status !in setOf(ScanStatus.COMPLETED, ScanStatus.PARTIAL) ||
            result.run.status !in setOf(ScanStatus.COMPLETED, ScanStatus.PARTIAL)) return 0
        val compared = comparison.analyze(
            session.configuration.scanTargets, baseline, result, comparedAtEpochMillis = comparedAt).repositoryFindings
        val baselineItems = baseline.items.associateBy { it.id }
        val comparisonItems = result.items.associateBy { it.id }
        val completeBaselineTargets = baseline.run.targetOutcomes
            .filter { it.status == TargetScanStatus.COMPLETE && it.accessCoverage == TargetAccessCoverage.COMPLETE }.map { it.targetId }.toSet()
        val completeComparisonTargets = result.run.targetOutcomes
            .filter { it.status == TargetScanStatus.COMPLETE && it.accessCoverage == TargetAccessCoverage.COMPLETE }.map { it.targetId }.toSet()
        val comparableTargets = completeBaselineTargets intersect completeComparisonTargets
        fun referencesOnly(finding: FileChangeFinding, targets: Set<String>): Boolean =
            finding.baselineItemIds.all { id -> baselineItems[id]?.let { it.targetId in targets } == true } &&
                finding.comparisonItemIds.all { id -> comparisonItems[id]?.let { it.targetId in targets } == true }
        val findings = compared.filter { finding ->
            when (finding.type) {
                FileChangeType.UNAVAILABLE -> true
                FileChangeType.DUPLICATE -> referencesOnly(finding, completeComparisonTargets)
                FileChangeType.REMOVED -> baseline.run.isCompleteSelectedScope &&
                    result.run.isCompleteSelectedScope && referencesOnly(finding, comparableTargets)
                FileChangeType.ADDED, FileChangeType.MODIFIED, FileChangeType.LIKELY_MOVED_OR_RENAMED ->
                    referencesOnly(finding, comparableTargets)
            }
        }
        if (findings.isNotEmpty()) inventory.saveFindings(findings)
        return findings.size
    }
}
