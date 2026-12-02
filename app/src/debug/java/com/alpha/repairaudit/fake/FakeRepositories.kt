package com.alpha.repairaudit.fake

import com.alpha.repairaudit.core.analysis.ReportInputs
import com.alpha.repairaudit.core.analysis.ReportSummaryBuilder
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong

private fun recordMatches(mode: OperatingMode, sessionId: String?, scope: RecordScope): Boolean = when (scope) {
    RecordScope.Standby -> mode == OperatingMode.LIGHTWEIGHT_STANDBY && sessionId == null
    is RecordScope.Session -> mode == OperatingMode.FULL_REPAIR_SESSION && sessionId == scope.sessionId
}
private fun inRange(timestamp: Long?, range: TimeRange?) = range == null ||
    (timestamp != null && timestamp >= range.fromInclusiveEpochMillis && timestamp < range.toExclusiveEpochMillis)
private fun <T> Flow<FakeState>.select(selector: (FakeState) -> T): Flow<T> = map(selector)

class FakeAppActivityRepository(private val store: FakeStore) : AppActivityRepository {
    override suspend fun saveEvents(events: List<AppActivityEvent>) = store.transaction { old ->
        val next = old.appEvents.toMutableMap()
        events.forEach { event ->
            event.sessionId?.let { require(old.sessions.containsKey(it)) { "Unknown session scope ${event.sessionId}" } }
            val prior = next[event.id]
            require(prior == null || prior == event) { "Event ID ${event.id} already belongs to another immutable record" }
            next[event.id] = event
        }
        old.copy(appEvents = next) to Unit
    }
    override fun observeEvents(scope: RecordScope, range: TimeRange?): Flow<List<AppActivityEvent>> =
        store.state.select { it.appEvents.values.filter {
            recordMatches(it.operatingMode, it.sessionId, scope) && inRange(it.eventAtEpochMillis, range)
        }.sortedBy { it.eventAtEpochMillis } }
    override suspend fun getEvents(scope: RecordScope, range: TimeRange?) = store.snapshot().appEvents.values.filter {
        recordMatches(it.operatingMode, it.sessionId, scope) && inRange(it.eventAtEpochMillis, range)
    }.sortedBy { it.eventAtEpochMillis }
    override suspend fun getEvent(id: String) = store.snapshot().appEvents[id]
    override fun observeWatchedApps(): Flow<List<WatchedApp>> = store.state.select { it.watchedApps }
    override suspend fun getWatchedApps() = store.snapshot().watchedApps
    override suspend fun replaceWatchedApps(apps: List<WatchedApp>) {
        require(apps.map { it.packageName }.distinct().size == apps.size)
        store.update { it.copy(watchedApps = apps.toList()) }
    }
    override suspend fun deleteExpiredStandbyEvents(nowEpochMillis: Long): Int = store.transaction { old ->
        val cutoff = RetentionPolicy.standbyCutoffMillis(nowEpochMillis)
        val expiredIds = old.appEvents.values.filter { it.operatingMode == OperatingMode.LIGHTWEIGHT_STANDBY &&
            it.sessionId == null && it.eventAtEpochMillis < cutoff }.map { it.id }.toSet()
        if (expiredIds.isEmpty()) return@transaction old to 0
        val expiredRefs = expiredIds.map { RecordReference(SourceRecordType.APP_ACTIVITY, it) }.toSet()
        val dependentEvidenceIds = old.evidence.values.filter { it.sourceReference in expiredRefs ||
            it.supportingReferences.any { ref -> ref in expiredRefs } }.map { it.id }.toSet()
        old.copy(appEvents = old.appEvents - expiredIds,
            evidence = old.evidence - dependentEvidenceIds) to expiredIds.size
    }
}

class FakeOperatingModeRepository(private val store: FakeStore) : OperatingModeRepository {
    override fun observeModeState(): Flow<OperatingModeState> = store.state.select { it.modeState }
    override suspend fun getModeState() = store.snapshot().modeState
    override fun observeStandbyEnabled(): Flow<Boolean> = store.state.select { it.standbyEnabled }
    override suspend fun isStandbyEnabled() = store.snapshot().standbyEnabled
    override suspend fun setStandbyEnabled(enabled: Boolean) { store.update { it.copy(standbyEnabled = enabled) } }
    override suspend fun updateOperatingMode(expectedMode: OperatingMode, expectedSessionId: String?,
        newMode: OperatingMode, newSessionId: String?, updatedAtEpochMillis: Long): Boolean = store.transaction { old ->
        val current = old.modeState
        if (current.mode != expectedMode || current.sessionId != expectedSessionId) old to false
        else old.copy(modeState = OperatingModeState(newMode, newSessionId, updatedAtEpochMillis)) to true
    }
}

class FakeSessionRepository(private val store: FakeStore) : SessionRepository {
    override suspend fun createSession(session: RepairSession) = store.transaction { old ->
        require(session.status == SessionStatus.PREPARING) { "A new persisted repair session must start in PREPARING" }
        require(session.endedAtEpochMillis == null && session.deviceObservationId == null &&
            session.initialPermissionSnapshotId == null && session.baselineScanId == null &&
            session.finalScanId == null && session.reportId == null &&
            session.finalScanRequestedAtEpochMillis == null && session.failureReason == null) {
            "A new session cannot arrive with pre-existing lifecycle/evidence references"
        }
        require(session.id !in old.sessions) { "Session ID already exists" }
        require(old.sessions.values.none { it.status !in setOf(SessionStatus.COMPLETED, SessionStatus.FAILED) }) {
            "Only one nonterminal repair session may exist"
        }
        old.copy(sessions = old.sessions + (session.id to session)) to Unit
    }
    override suspend fun getSession(sessionId: String) = store.snapshot().sessions[sessionId]
    override fun observeSession(sessionId: String): Flow<RepairSession?> = store.state.select { it.sessions[sessionId] }
    override fun observeSessions(): Flow<List<RepairSession>> = store.state.select { it.sessions.values.sortedByDescending { s -> s.createdAtEpochMillis } }
    override suspend fun getCurrentSession() = store.snapshot().sessions.values.firstOrNull {
        it.status !in setOf(SessionStatus.COMPLETED, SessionStatus.FAILED)
    }
    override fun observeCurrentSession(): Flow<RepairSession?> = store.state.select { state -> state.sessions.values.firstOrNull {
        it.status !in setOf(SessionStatus.COMPLETED, SessionStatus.FAILED)
    } }
    override suspend fun updateSession(sessionId: String, expectedStatus: SessionStatus, updated: RepairSession): Boolean =
        store.transaction { old ->
            val current = old.sessions[sessionId]
            if (current == null || current.status != expectedStatus) return@transaction old to false
            require(updated.id == sessionId)
            require(updated.status in allowedTransitions.getValue(expectedStatus)) { "Invalid session transition $expectedStatus -> ${updated.status}" }
            require(updated.configuration == current.configuration) { "Frozen session configuration cannot change" }
            require(updated.createdAtEpochMillis == current.createdAtEpochMillis)
            require(current.startedAtEpochMillis == null || updated.startedAtEpochMillis == current.startedAtEpochMillis)
            require(current.baselineScanId == null || updated.baselineScanId == current.baselineScanId)
            if (current.partialBaselineAcceptedAtEpochMillis != null) {
                require(updated.partialBaselineAcceptedAtEpochMillis == current.partialBaselineAcceptedAtEpochMillis) {
                    "Partial baseline acceptance is immutable"
                }
            } else if (updated.partialBaselineAcceptedAtEpochMillis != null) {
                require(false) { "New partial-baseline acceptance is prohibited; retry requires a complete baseline" }
            }
            require(current.deviceObservationId == null || updated.deviceObservationId == current.deviceObservationId)
            require(current.initialPermissionSnapshotId == null || updated.initialPermissionSnapshotId == current.initialPermissionSnapshotId)
            require(current.finalScanId == null || updated.finalScanId == current.finalScanId)
            require(current.reportId == null || updated.reportId == current.reportId)
            updated.deviceObservationId?.let { require(old.devices[it]?.sessionId == sessionId) }
            updated.initialPermissionSnapshotId?.let { require(old.permissions[it]?.sessionId == sessionId) }
            updated.baselineScanId?.let { scanId ->
                val baseline = requireNotNull(old.scans[scanId]) { "Baseline scan reference does not exist" }
                require(baseline.sessionId == sessionId && baseline.type == ScanType.BASELINE)
                if (updated.status in setOf(SessionStatus.READY, SessionStatus.ACTIVE,
                        SessionStatus.AWAITING_FINAL_SCAN, SessionStatus.COMPLETED)) {
                    require(baseline.isCompleteSelectedScope) {
                    "A complete baseline is required before monitoring can activate"
                }
                }
            }
            updated.finalScanId?.let { scanId ->
                val final = requireNotNull(old.scans[scanId]) { "Final scan reference does not exist" }
                require(final.sessionId == sessionId && final.type == ScanType.FINAL)
            }
            updated.reportId?.let { reportId ->
                require(old.summaries.values.any { it.id == reportId && it.sessionId == sessionId })
            }
            old.copy(sessions = old.sessions + (sessionId to updated)) to true
        }
    override suspend fun completeSession(sessionId: String, finalScanId: String, reportId: String,
        endedAtEpochMillis: Long): RepairSession = store.transaction { old ->
        val current = requireNotNull(old.sessions[sessionId]) { "Unknown session" }
        require(current.status == SessionStatus.AWAITING_FINAL_SCAN)
        val scan = requireNotNull(old.scans[finalScanId]) { "Final scan does not exist" }
        require(scan.sessionId == sessionId && scan.type == ScanType.FINAL)
        require(scan.targetIds.toSet() == current.configuration.scanTargets.map { it.id }.toSet())
        require(scan.status in setOf(ScanStatus.COMPLETED, ScanStatus.PARTIAL))
        val report = requireNotNull(old.summaries.values.firstOrNull { it.id == reportId }) { "Report summary must be saved before completing" }
        require(report.sessionId == sessionId)
        val updated = current.copy(status = SessionStatus.COMPLETED, finalScanId = finalScanId,
            reportId = reportId, endedAtEpochMillis = endedAtEpochMillis)
        old.copy(sessions = old.sessions + (sessionId to updated)) to updated
    }
    override suspend fun saveDeviceObservation(observation: DeviceObservation) = store.transaction { old ->
        val session = requireNotNull(old.sessions[observation.sessionId]) { "Unknown session" }
        require(session.deviceObservationId == null || session.deviceObservationId == observation.id) {
            "Device observation reference is immutable"
        }
        val prior = old.devices[observation.id]
        require(prior == null || prior == observation)
        val updatedSession = session.copy(deviceObservationId = observation.id)
        old.copy(devices = old.devices + (observation.id to observation),
            sessions = old.sessions + (session.id to updatedSession)) to Unit
    }
    override suspend fun getDeviceObservation(id: String) = store.snapshot().devices[id]
    override suspend fun savePermissionSnapshot(snapshot: PermissionSnapshot) = store.transaction { old ->
        val session = snapshot.sessionId?.let { requireNotNull(old.sessions[it]) { "Unknown session" } }
        if (session != null) require(session.initialPermissionSnapshotId == null ||
            session.initialPermissionSnapshotId == snapshot.id) { "Initial permission snapshot reference is immutable" }
        val prior = old.permissions[snapshot.id]
        require(prior == null || prior == snapshot)
        val sessionsNext = if (session == null) old.sessions else old.sessions +
            (session.id to session.copy(initialPermissionSnapshotId = snapshot.id))
        old.copy(permissions = old.permissions + (snapshot.id to snapshot), sessions = sessionsNext) to Unit
    }
    override suspend fun getPermissionSnapshots(sessionId: String) = store.snapshot().permissions.values
        .filter { it.sessionId == sessionId }.sortedBy { it.capturedAtEpochMillis }

    companion object {
        private val allowedTransitions = mapOf(
            SessionStatus.PREPARING to setOf(SessionStatus.READY, SessionStatus.FAILED),
            SessionStatus.READY to setOf(SessionStatus.ACTIVE, SessionStatus.INTERRUPTED, SessionStatus.FAILED),
            SessionStatus.ACTIVE to setOf(SessionStatus.INTERRUPTED, SessionStatus.AWAITING_FINAL_SCAN, SessionStatus.FAILED),
            SessionStatus.INTERRUPTED to setOf(SessionStatus.ACTIVE, SessionStatus.AWAITING_FINAL_SCAN, SessionStatus.FAILED),
            SessionStatus.AWAITING_FINAL_SCAN to setOf(SessionStatus.COMPLETED, SessionStatus.FAILED),
            SessionStatus.COMPLETED to emptySet(), SessionStatus.FAILED to emptySet()
        )
    }
}

class FakeFileInventoryRepository(private val store: FakeStore) : FileInventoryRepository {
    override fun observeScanTargets(): Flow<List<ScanTarget>> = store.state.select { it.currentTargets }
    override suspend fun getScanTargets() = store.snapshot().currentTargets
    override suspend fun replaceScanTargets(targets: List<ScanTarget>) {
        require(targets.map { it.id }.distinct().size == targets.size)
        store.update { it.copy(currentTargets = targets.toList()) }
    }
    override suspend fun saveScanRun(run: ScanRun) = store.transaction { old ->
        val session = requireNotNull(old.sessions[run.sessionId]) { "Unknown repair session" }
        require(run.targetIds.toSet() == session.configuration.scanTargets.map { it.id }.toSet()) {
            "Scan targets must match the immutable session selection"
        }
        require(run.status in setOf(ScanStatus.PENDING, ScanStatus.RUNNING)) { "Terminal scans must use saveScanResult" }
        val prior = old.scans[run.id]
        require(prior == null || prior == run || (prior.status == ScanStatus.PENDING && run.status == ScanStatus.RUNNING &&
                prior.sessionId == run.sessionId && prior.type == run.type && prior.targetIds == run.targetIds &&
                prior.requestedAtEpochMillis == run.requestedAtEpochMillis)) { "Scan ID is an immutable idempotency key" }
        old.copy(scans = old.scans + (run.id to run)) to Unit
    }
    override suspend fun saveScanResult(result: FileScanResult) = store.transaction { old ->
        val run = result.run
        val session = requireNotNull(old.sessions[run.sessionId]) { "Unknown repair session" }
        require(run.targetIds.toSet() == session.configuration.scanTargets.map { it.id }.toSet()) {
            "Scan targets must match the immutable session selection"
        }
        require(run.status in setOf(ScanStatus.COMPLETED, ScanStatus.PARTIAL, ScanStatus.FAILED, ScanStatus.CANCELLED))
        require(result.items.map { it.id }.distinct().size == result.items.size)
        require(result.items.all { it.sessionId == run.sessionId && it.scanRunId == run.id &&
            it.targetId in run.targetIds && it.operatingMode == OperatingMode.FULL_REPAIR_SESSION })
        val prior = old.scans[run.id]
        if (prior != null) {
            require(prior.sessionId == run.sessionId && prior.type == run.type &&
                prior.targetIds == run.targetIds && prior.requestedAtEpochMillis == run.requestedAtEpochMillis)
            if (prior.status in setOf(ScanStatus.COMPLETED, ScanStatus.PARTIAL, ScanStatus.FAILED, ScanStatus.CANCELLED)) {
                val existingItems = old.fileItems.values.filter { it.scanRunId == run.id }.sortedBy { it.id }
                require(prior == run && existingItems == result.items.sortedBy { it.id }) {
                    "A terminal scan result and its inventory are immutable"
                }
                return@transaction old to Unit
            }
            require(prior.status in setOf(ScanStatus.PENDING, ScanStatus.RUNNING))
        }
        result.items.forEach { item ->
            val existingItem = old.fileItems[item.id]
            require(existingItem == null || (existingItem.scanRunId == run.id && existingItem == item)) {
                "File item IDs cannot be reassigned to a different scan or contents"
            }
        }
        old.copy(scans = old.scans + (run.id to run),
            fileItems = old.fileItems + result.items.associateBy { it.id }) to Unit
    }
    override suspend fun getScanRun(scanRunId: String) = store.snapshot().scans[scanRunId]
    override suspend fun getScanResult(scanRunId: String): FileScanResult? {
        val state = store.snapshot(); val run = state.scans[scanRunId] ?: return null
        val terminal = run.status in setOf(ScanStatus.COMPLETED, ScanStatus.PARTIAL, ScanStatus.FAILED, ScanStatus.CANCELLED)
        if (!terminal) return null
        return FileScanResult(run, state.fileItems.values.filter { it.scanRunId == scanRunId }.sortedBy { it.id })
    }
    override suspend fun getBaselineScan(sessionId: String) = store.snapshot().scans.values
        .filter { it.sessionId == sessionId && it.type == ScanType.BASELINE }
        .maxByOrNull { it.requestedAtEpochMillis }
    override suspend fun getScans(sessionId: String) = store.snapshot().scans.values
        .filter { it.sessionId == sessionId }.sortedBy { it.requestedAtEpochMillis }
    override fun observeScans(sessionId: String): Flow<List<ScanRun>> = store.state.select { state -> state.scans.values
        .filter { it.sessionId == sessionId }.sortedBy { it.requestedAtEpochMillis } }
    override suspend fun getFileItems(scanRunId: String) = store.snapshot().fileItems.values
        .filter { it.scanRunId == scanRunId }.sortedBy { it.id }
    override suspend fun getSessionFileItems(sessionId: String): List<FileScanItem> {
        val state = store.snapshot(); val runIds = state.scans.values.filter { it.sessionId == sessionId }.map { it.id }.toSet()
        return state.fileItems.values.filter { it.scanRunId in runIds }.sortedBy { it.scannedAtEpochMillis }
    }
    override suspend fun getFileItem(id: String) = store.snapshot().fileItems[id]
    override suspend fun saveFindings(findings: List<FileChangeFinding>) = store.transaction { old ->
        findings.forEach { finding ->
            require(old.sessions.containsKey(finding.sessionId))
            val base = requireNotNull(old.scans[finding.baselineScanId]) { "Baseline scan missing" }
            val comparison = requireNotNull(old.scans[finding.comparisonScanId]) { "Comparison scan missing" }
            require(base.sessionId == finding.sessionId && comparison.sessionId == finding.sessionId)
            val frozenTargets = requireNotNull(old.sessions[finding.sessionId]).configuration.scanTargets.map { it.id }.toSet()
            require(base.targetIds.toSet() == frozenTargets && comparison.targetIds.toSet() == frozenTargets)
            require(base.type == ScanType.BASELINE)
            require(comparison.type in setOf(ScanType.PERIODIC, ScanType.RECOVERY, ScanType.FINAL))
            require(base.endedAtEpochMillis != null && comparison.endedAtEpochMillis != null)
            require(base.targetIds.toSet() == comparison.targetIds.toSet())
            val baseItems = old.fileItems.values.filter { it.scanRunId == base.id }.map { it.id }.toSet()
            val compareItems = old.fileItems.values.filter { it.scanRunId == comparison.id }.map { it.id }.toSet()
            require(finding.baselineItemIds.distinct().size == finding.baselineItemIds.size &&
                finding.comparisonItemIds.distinct().size == finding.comparisonItemIds.size)
            require(finding.baselineItemIds.all { it in baseItems } && finding.comparisonItemIds.all { it in compareItems })
            finding.supportingEvidenceIds.forEach { evidenceId ->
                require(old.evidence[evidenceId]?.sessionId == finding.sessionId) {
                    "Supporting evidence must exist and belong to the same repair session"
                }
            }
            if (finding.type == FileChangeType.REMOVED) {
                require(base.isCompleteSelectedScope && comparison.isCompleteSelectedScope) {
                    "Incomplete target enumeration cannot produce a REMOVED finding"
                }
            }
            val prior = old.findings[finding.id]
            require(prior == null || prior == finding) { "Finding ID is immutable" }
        }
        old.copy(findings = old.findings + findings.associateBy { it.id }) to Unit
    }
    override fun observeFindings(sessionId: String): Flow<List<FileChangeFinding>> = store.state.select { it.findings.values
        .filter { finding -> finding.sessionId == sessionId }.sortedBy { it.comparedAtEpochMillis } }
    override suspend fun getFindings(sessionId: String) = store.snapshot().findings.values
        .filter { it.sessionId == sessionId }.sortedBy { it.comparedAtEpochMillis }
    override suspend fun getFinding(id: String) = store.snapshot().findings[id]
}

class FakeUsbObservationRepository(private val store: FakeStore) : UsbObservationRepository {
    override suspend fun saveObservations(observations: List<UsbConnectionObservation>) = store.transaction { old ->
        observations.forEach { item ->
            item.sessionId?.let { require(old.sessions.containsKey(it)) }
            val prior = old.usb[item.id]; require(prior == null || prior == item)
        }
        old.copy(usb = old.usb + observations.associateBy { it.id }) to Unit
    }
    override fun observeObservations(scope: RecordScope, range: TimeRange?): Flow<List<UsbConnectionObservation>> =
        store.state.select { it.usb.values.filter { o -> recordMatches(o.operatingMode, o.sessionId, scope) && inRange(o.eventAtEpochMillis, range) }
            .sortedBy { it.eventAtEpochMillis ?: it.collectedAtEpochMillis } }
    override suspend fun getObservations(scope: RecordScope, range: TimeRange?) = store.snapshot().usb.values
        .filter { recordMatches(it.operatingMode, it.sessionId, scope) && inRange(it.eventAtEpochMillis, range) }
        .sortedBy { it.eventAtEpochMillis ?: it.collectedAtEpochMillis }
    override suspend fun getObservation(id: String) = store.snapshot().usb[id]
    override suspend fun deleteExpiredStandbyObservations(nowEpochMillis: Long): Int = store.transaction { old ->
        val cutoff = RetentionPolicy.standbyCutoffMillis(nowEpochMillis)
        val expiredIds = old.usb.values.filter { it.operatingMode == OperatingMode.LIGHTWEIGHT_STANDBY &&
            it.sessionId == null && (it.eventAtEpochMillis ?: it.collectedAtEpochMillis) < cutoff }.map { it.id }.toSet()
        if (expiredIds.isEmpty()) return@transaction old to 0
        val expiredRefs = expiredIds.map { RecordReference(SourceRecordType.USB_OBSERVATION, it) }.toSet()
        val dependentEvidenceIds = old.evidence.values.filter { it.sourceReference in expiredRefs ||
            it.supportingReferences.any { ref -> ref in expiredRefs } }.map { it.id }.toSet()
        old.copy(usb = old.usb - expiredIds, evidence = old.evidence - dependentEvidenceIds) to expiredIds.size
    }
}

class FakeEvidenceRepository(private val store: FakeStore) : EvidenceRepository {
    override suspend fun saveEvidence(records: List<EvidenceRecord>) = store.transaction { old ->
        records.forEach { record ->
            validateReference(old, record.sourceReference, record.sessionId)
            record.supportingReferences.forEach { validateReference(old, it, record.sessionId) }
            val prior = old.evidence[record.id]; require(prior == null || prior == record)
        }
        old.copy(evidence = old.evidence + records.associateBy { it.id }) to Unit
    }
    override fun observeEvidence(scope: RecordScope, range: TimeRange?): Flow<List<EvidenceRecord>> = store.state.select { state ->
        state.evidence.values.filter { recordMatches(it.operatingMode, it.sessionId, scope) && inRange(it.eventAtEpochMillis, range) }
            .sortedBy { it.eventAtEpochMillis ?: it.collectedAtEpochMillis } }
    override suspend fun getEvidence(scope: RecordScope, range: TimeRange?) = store.snapshot().evidence.values
        .filter { recordMatches(it.operatingMode, it.sessionId, scope) && inRange(it.eventAtEpochMillis, range) }
        .sortedBy { it.eventAtEpochMillis ?: it.collectedAtEpochMillis }
    override suspend fun getEvidenceByReferences(scope: RecordScope, references: List<RecordReference>) =
        getEvidence(scope).filter { it.sourceReference in references || it.supportingReferences.any { ref -> ref in references } }
    override suspend fun getEvidenceById(id: String) = store.snapshot().evidence[id]
    override suspend fun saveMonitoringHealth(health: MonitoringHealth) {
        require(health.operatingMode != OperatingMode.INACTIVE) { "INACTIVE health is runtime-only" }
        health.sessionId?.let { require(store.snapshot().sessions.containsKey(it)) }
        store.transaction { old -> val prior = old.health[health.id]; require(prior == null || prior == health)
            old.copy(health = old.health + (health.id to health)) to Unit }
    }
    override suspend fun saveMonitoringGap(gap: MonitoringGap) {
        gap.sessionId?.let { require(store.snapshot().sessions.containsKey(it)) }
        store.transaction { old -> val prior = old.gaps[gap.id]; require(prior == null || prior == gap)
            old.copy(gaps = old.gaps + (gap.id to gap)) to Unit }
    }
    override fun observeMonitoringHealth(scope: RecordScope): Flow<List<MonitoringHealth>> = store.state.select { state ->
        state.health.values.filter { healthMatches(it.operatingMode, it.sessionId, scope) }.sortedBy { it.checkedAtEpochMillis } }
    override fun observeMonitoringGaps(scope: RecordScope): Flow<List<MonitoringGap>> = store.state.select { state ->
        state.gaps.values.filter { healthMatches(it.operatingMode, it.sessionId, scope) }.sortedBy { it.detectedAtEpochMillis } }
    override suspend fun getMonitoringHealth(scope: RecordScope) = store.snapshot().health.values
        .filter { healthMatches(it.operatingMode, it.sessionId, scope) }.sortedBy { it.checkedAtEpochMillis }
    override suspend fun getMonitoringGaps(scope: RecordScope) = store.snapshot().gaps.values
        .filter { healthMatches(it.operatingMode, it.sessionId, scope) }.sortedBy { it.detectedAtEpochMillis }
    override suspend fun deleteExpiredStandbyEvidence(nowEpochMillis: Long): Int = store.transaction { old ->
        val cutoff = RetentionPolicy.standbyCutoffMillis(nowEpochMillis)
        val expiredGaps = old.gaps.values.filter { it.operatingMode == OperatingMode.LIGHTWEIGHT_STANDBY && it.detectedAtEpochMillis < cutoff }.map { it.id }.toSet()
        val expiredHealth = old.health.values.filter { it.operatingMode == OperatingMode.LIGHTWEIGHT_STANDBY && it.checkedAtEpochMillis < cutoff }.map { it.id }.toSet()
        val expiredEvidence = old.evidence.values.filter { it.operatingMode == OperatingMode.LIGHTWEIGHT_STANDBY && (it.eventAtEpochMillis ?: it.collectedAtEpochMillis) < cutoff }.map { it.id }.toSet()
        val removedReferences = expiredGaps.map { RecordReference(SourceRecordType.MONITORING_GAP, it) }.toSet() +
            expiredHealth.map { RecordReference(SourceRecordType.MONITORING_HEALTH, it) }
        val evidenceKept = old.evidence.filterValues { e -> e.id !in expiredEvidence &&
            e.sourceReference !in removedReferences && e.supportingReferences.none { it in removedReferences } }
        val removed = (old.gaps.size - (old.gaps.size - expiredGaps.size)) +
            (old.health.size - (old.health.size - expiredHealth.size)) + (old.evidence.size - evidenceKept.size)
        old.copy(gaps = old.gaps - expiredGaps, health = old.health - expiredHealth, evidence = evidenceKept) to removed
    }

    private fun healthMatches(mode: OperatingMode, sessionId: String?, scope: RecordScope) = when (scope) {
        RecordScope.Standby -> mode == OperatingMode.LIGHTWEIGHT_STANDBY && sessionId == null
        is RecordScope.Session -> mode == OperatingMode.FULL_REPAIR_SESSION && sessionId == scope.sessionId
    }

    private fun validateReference(s: FakeState, ref: RecordReference, sessionId: String?) {
        val ownerSession = when (ref.type) {
            SourceRecordType.APP_ACTIVITY -> s.appEvents[ref.id]?.sessionId
            SourceRecordType.FILE_ITEM -> s.fileItems[ref.id]?.sessionId
            SourceRecordType.SCAN_RUN -> s.scans[ref.id]?.sessionId
            SourceRecordType.FILE_CHANGE -> s.findings[ref.id]?.sessionId
            SourceRecordType.USB_OBSERVATION -> s.usb[ref.id]?.sessionId
            SourceRecordType.MONITORING_GAP -> s.gaps[ref.id]?.sessionId
            SourceRecordType.MONITORING_HEALTH -> s.health[ref.id]?.sessionId
            SourceRecordType.PERMISSION_SNAPSHOT -> s.permissions[ref.id]?.sessionId
            SourceRecordType.DEVICE_OBSERVATION -> s.devices[ref.id]?.sessionId
            SourceRecordType.SESSION -> s.sessions[ref.id]?.id
            SourceRecordType.PACKAGE_CHANGE -> null // Package monitoring uses Room in this milestone.
            SourceRecordType.PRIVILEGED_MTP_TRANSFER -> null // no V3 privileged records in this milestone
        }
        val exists = when (ref.type) {
            SourceRecordType.APP_ACTIVITY -> ref.id in s.appEvents
            SourceRecordType.FILE_ITEM -> ref.id in s.fileItems
            SourceRecordType.SCAN_RUN -> ref.id in s.scans
            SourceRecordType.FILE_CHANGE -> ref.id in s.findings
            SourceRecordType.USB_OBSERVATION -> ref.id in s.usb
            SourceRecordType.MONITORING_GAP -> ref.id in s.gaps
            SourceRecordType.MONITORING_HEALTH -> ref.id in s.health
            SourceRecordType.PERMISSION_SNAPSHOT -> ref.id in s.permissions
            SourceRecordType.DEVICE_OBSERVATION -> ref.id in s.devices
            SourceRecordType.SESSION -> ref.id in s.sessions
            SourceRecordType.PACKAGE_CHANGE -> false
            SourceRecordType.PRIVILEGED_MTP_TRANSFER -> false
        }
        require(exists) { "Evidence source $ref does not exist" }
        if (sessionId != null) require(ownerSession == sessionId) { "Evidence source $ref belongs to another scope" }
        else require(ownerSession == null) { "Standby evidence cannot reference a session-owned record" }
    }
}

class FakeCapabilityChecker(
    private val now: () -> Long,
    private val statuses: MutableMap<Pair<CapabilityId, String?>, CapabilityStatus> = mutableMapOf()
) : CapabilityChecker {
    fun setStatus(capability: CapabilityId, status: CapabilityStatus, targetId: String? = null) {
        statuses[capability to targetId] = status
    }
    override suspend fun check(request: CapabilityRequest) = CapabilityResult(request.capability,
        statuses[request.capability to request.targetId] ?: CapabilityStatus.UNAVAILABLE, now(), request.targetId,
        "Fake capability checker; no Android permission was queried")
    override suspend fun checkAll(requests: List<CapabilityRequest>) = requests.map { check(it) }
    override suspend fun captureSnapshot(sessionId: String?, requests: List<CapabilityRequest>): PermissionSnapshot {
        val results = checkAll(requests)
        return PermissionSnapshot("permission-${sessionId ?: "standby"}-${now()}", sessionId, now(), results)
    }
}

class FakeFileScanExecutor(
    private val repository: FileInventoryRepository,
    private val now: () -> Long
) : FileScanExecutor {
    override suspend fun execute(request: FileScanRequest): FileScanResult {
        try {
            val existing = repository.getScanRun(request.scanRunId)
            if (existing != null && existing.status in setOf(ScanStatus.COMPLETED, ScanStatus.PARTIAL, ScanStatus.FAILED, ScanStatus.CANCELLED)) {
                return repository.getScanResult(request.scanRunId) ?: error("Terminal scan has no inventory")
            }
            if (existing == null) repository.saveScanRun(ScanRun(request.scanRunId, request.sessionId,
                request.type, ScanStatus.PENDING, request.requestedAtEpochMillis, null, null,
                request.targets.map { it.id }))
            val started = now()
            val running = ScanRun(request.scanRunId, request.sessionId, request.type, ScanStatus.RUNNING,
                request.requestedAtEpochMillis, started, null, request.targets.map { it.id })
            // RUNNING metadata is idempotently persisted before enumeration.
            repository.saveScanRun(running)
            val ended = maxOf(started, now())
            val outcomes = request.targets.map { TargetScanOutcome(it.id, TargetScanStatus.COMPLETE, 0, 0) }
            val run = ScanRun(request.scanRunId, request.sessionId, request.type, ScanStatus.COMPLETED,
                request.requestedAtEpochMillis, started, ended, request.targets.map { it.id }, outcomes, 0, 0)
            val result = FileScanResult(run, emptyList())
            repository.saveScanResult(result)
            return result
        } catch (cancelled: CancellationException) { throw cancelled }
    }
}

class FakeReportDataProvider(
    private val store: FakeStore,
    private val appRepo: AppActivityRepository,
    private val inventoryRepo: FileInventoryRepository,
    private val evidenceRepo: EvidenceRepository,
    private val usbRepo: UsbObservationRepository,
    private val sessionRepo: SessionRepository
) : ReportDataProvider {
    override suspend fun getReportData(sessionId: String): ReportData? {
        val session = sessionRepo.getSession(sessionId) ?: return null
        val s = store.snapshot()
        val scans = inventoryRepo.getScans(sessionId)
        val scope = RecordScope.Session(sessionId)
        return ReportData(session, session.deviceObservationId?.let { sessionRepo.getDeviceObservation(it) },
            sessionRepo.getPermissionSnapshots(sessionId), appRepo.getEvents(scope), scans,
            inventoryRepo.getSessionFileItems(sessionId), inventoryRepo.getFindings(sessionId),
            evidenceRepo.getMonitoringHealth(scope), evidenceRepo.getMonitoringGaps(scope),
            usbRepo.getObservations(scope), evidenceRepo.getEvidence(scope), s.summaries[sessionId],
            s.exports.values.filter { it.sessionId == sessionId }.sortedBy { it.exportedAtEpochMillis })
    }
    override fun observeReportData(sessionId: String): Flow<ReportData?> = store.state.select { state ->
        val session = state.sessions[sessionId]
        if (session == null) null else {
            val scans = state.scans.values.filter { it.sessionId == sessionId }.sortedBy { it.requestedAtEpochMillis }
            val scanIds = scans.map { it.id }.toSet()
            ReportData(session, session.deviceObservationId?.let { state.devices[it] },
                state.permissions.values.filter { it.sessionId == sessionId }.sortedBy { it.capturedAtEpochMillis },
                state.appEvents.values.filter { it.sessionId == sessionId }.sortedBy { it.eventAtEpochMillis },
                scans, state.fileItems.values.filter { it.scanRunId in scanIds }.sortedBy { it.scannedAtEpochMillis },
                state.findings.values.filter { it.sessionId == sessionId }.sortedBy { it.comparedAtEpochMillis },
                state.health.values.filter { it.sessionId == sessionId }.sortedBy { it.checkedAtEpochMillis },
                state.gaps.values.filter { it.sessionId == sessionId }.sortedBy { it.detectedAtEpochMillis },
                state.usb.values.filter { it.sessionId == sessionId }.sortedBy { it.collectedAtEpochMillis },
                state.evidence.values.filter { it.sessionId == sessionId }.sortedBy { it.collectedAtEpochMillis },
                state.summaries[sessionId], state.exports.values.filter { it.sessionId == sessionId }.sortedBy { it.exportedAtEpochMillis })
        }
    }
    override suspend fun getReportSummary(sessionId: String) = store.snapshot().summaries[sessionId]
    override suspend fun saveReportSummary(summary: ReportSummary) {
        require(store.snapshot().sessions.containsKey(summary.sessionId))
        store.transaction { old ->
            val prior = old.summaries[summary.sessionId]; require(prior == null || prior == summary)
            old.copy(summaries = old.summaries + (summary.sessionId to summary)) to Unit
        }
    }
    override suspend fun saveExportMetadata(metadata: ReportExportMetadata) = store.transaction { old ->
        require(old.summaries.values.any { it.id == metadata.reportId && it.sessionId == metadata.sessionId })
        val prior = old.exports[metadata.id]; require(prior == null || prior == metadata)
        old.copy(exports = old.exports + (metadata.id to metadata)) to Unit
    }
    override suspend fun getExportMetadata(sessionId: String) = store.snapshot().exports.values
        .filter { it.sessionId == sessionId }.sortedBy { it.exportedAtEpochMillis }
}

/** Mirrors report completion without scheduling; post-commit failures require monitoring recovery. */
class FakeSessionCompletion(
    private val store: FakeStore,
    private val modes: OperatingModeRepository,
    private val sessions: SessionRepository,
    private val inventory: FileInventoryRepository,
    private val evidence: EvidenceRepository,
    private val reports: ReportDataProvider,
    private val now: () -> Long
) : SessionCompletion {
    override suspend fun completeSessionWithReport(sessionId: String): MonitoringCommandResult {
        val mode = modes.getModeState()
        if (mode.mode != OperatingMode.FULL_REPAIR_SESSION || mode.sessionId != sessionId)
            return MonitoringCommandResult.Rejected(MonitoringRejectionReason.NO_ACTIVE_FULL_SESSION)
        val session = sessions.getSession(sessionId)
        if (session == null || session.status != SessionStatus.AWAITING_FINAL_SCAN)
            return MonitoringCommandResult.Rejected(MonitoringRejectionReason.INVALID_SESSION_STATE)
        val scans = inventory.getScans(sessionId)
        val finalScan = scans.filter {
            it.type == ScanType.FINAL && it.status in setOf(ScanStatus.COMPLETED, ScanStatus.PARTIAL)
        }.maxWithOrNull(compareBy<ScanRun> { it.requestedAtEpochMillis }.thenBy { it.id })
            ?: return MonitoringCommandResult.Rejected(MonitoringRejectionReason.INVALID_SESSION_STATE,
                message = "Final scan has not completed; end the session again to retry.")
        val existing = reports.getReportSummary(sessionId)
        val summary = existing ?: run {
            val scope = RecordScope.Session(sessionId)
            val inputs = ReportInputs(
                session = session,
                finalScan = finalScan,
                scans = scans,
                device = session.deviceObservationId?.let { sessions.getDeviceObservation(it) },
                permissionSnapshots = sessions.getPermissionSnapshots(sessionId),
                appActivity = FakeAppActivityRepository(store).getEvents(scope),
                usbObservations = FakeUsbObservationRepository(store).getObservations(scope),
                findings = inventory.getFindings(sessionId),
                gaps = evidence.getMonitoringGaps(scope),
                health = evidence.getMonitoringHealth(scope))
            ReportSummaryBuilder.build(inputs, now()).also { reports.saveReportSummary(it) }
        }
        val endedAt = maxOf(now(), session.finalScanRequestedAtEpochMillis ?: 0L)
        val completed = sessions.completeSession(
            sessionId, summary.finalScanId ?: finalScan.id, summary.id, endedAt)
        val restoreStandby = completed.configuration.standbyEnabledBeforeSession && modes.isStandbyEnabled()
        val next = if (restoreStandby) OperatingMode.LIGHTWEIGHT_STANDBY else OperatingMode.INACTIVE
        check(modes.updateOperatingMode(OperatingMode.FULL_REPAIR_SESSION, sessionId, next, null, endedAt)) {
            "Session completed, but operating-mode compare-and-set failed; recovery is required"
        }
        return MonitoringCommandResult.Success(modes.getModeState(), completed)
    }
}

/** Debug-only coordinator. It drives a deterministic empty-enumeration scanner, not real device collection. */
class FakeMonitoringController(
    private val store: FakeStore,
    private val modes: OperatingModeRepository,
    private val sessions: SessionRepository,
    private val inventory: FileInventoryRepository,
    private val scanExecutor: FileScanExecutor,
    private val capabilities: CapabilityChecker,
    private val evidence: EvidenceRepository,
    private val now: () -> Long
) : MonitoringController {
    private val recoveryMutex = Mutex()

    override suspend fun startLightweightStandby(): MonitoringCommandResult {
        val state = modes.getModeState()
        if (state.mode == OperatingMode.FULL_REPAIR_SESSION) return MonitoringCommandResult.Rejected(
            MonitoringRejectionReason.FULL_SESSION_ACTIVE, message = "Standby cannot start during a full session")
        modes.setStandbyEnabled(true)
        if (state.mode == OperatingMode.INACTIVE) modes.updateOperatingMode(state.mode, state.sessionId,
            OperatingMode.LIGHTWEIGHT_STANDBY, null, now())
        return MonitoringCommandResult.Success(modes.getModeState())
    }
    override suspend fun stopLightweightStandby(): MonitoringCommandResult {
        modes.setStandbyEnabled(false)
        val state = modes.getModeState()
        if (state.mode == OperatingMode.LIGHTWEIGHT_STANDBY) modes.updateOperatingMode(state.mode, null,
            OperatingMode.INACTIVE, null, now())
        return MonitoringCommandResult.Success(modes.getModeState())
    }
    override suspend fun startFullRepairSession(request: StartRepairSessionRequest): MonitoringCommandResult {
        val mode = modes.getModeState()
        if (mode.mode == OperatingMode.FULL_REPAIR_SESSION) return MonitoringCommandResult.Rejected(
            MonitoringRejectionReason.FULL_SESSION_ALREADY_ACTIVE)
        if (request.scanTargets.isEmpty() && request.watchedApps.isEmpty()) return MonitoringCommandResult.Rejected(
            MonitoringRejectionReason.INVALID_CONFIGURATION,
            message = "Select at least one app or file source before starting a repair session.")
        val requests = buildList {
            add(CapabilityRequest(CapabilityId.USAGE_ACCESS))
            request.scanTargets.forEach { target -> add(CapabilityRequest(
                if (target.type == ScanTargetType.SAF_FOLDER) CapabilityId.SAF_FOLDER_ACCESS else CapabilityId.MEDIASTORE_ACCESS,
                target.id)) }
        }
        val missing = capabilities.checkAll(requests).filter { it.status !in setOf(CapabilityStatus.GRANTED, CapabilityStatus.LIMITED) }
            .map { it.capability }.distinct()
        if (missing.isNotEmpty()) return MonitoringCommandResult.Rejected(
            MonitoringRejectionReason.MISSING_CAPABILITY, missing, "Grant or explicitly accept the listed limitations before starting.")
        val timestamp = now()
        val id = "fake-session-$timestamp"
        val beforeStandby = modes.isStandbyEnabled()
        val config = MonitoringConfiguration(request.watchedApps.toList(), request.scanTargets.toList(),
            request.periodicScanIntervalMinutes, beforeStandby)
        val session = RepairSession(id, SessionStatus.PREPARING, timestamp, null, null, config)
        sessions.createSession(session)
        inventory.saveScanRun(ScanRun("baseline-$id", id, ScanType.BASELINE, ScanStatus.PENDING,
            timestamp, null, null, request.scanTargets.map { it.id }))
        val result = scanExecutor.execute(FileScanRequest("baseline-$id", id, ScanType.BASELINE, request.scanTargets, timestamp))
        require(result.run.id == "baseline-$id" && result.run.sessionId == id &&
            result.run.type == ScanType.BASELINE && result.run.targetIds.toSet() == request.scanTargets.map { it.id }.toSet())
        if (result.run.isCompleteSelectedScope) {
            val ready = session.copy(
                status = SessionStatus.READY,
                startedAtEpochMillis = session.startedAtEpochMillis
                    ?: maxOf(now(), session.createdAtEpochMillis),
                baselineScanId = result.run.id
            )
            val activationMode = modes.getModeState()
            if (activationMode.mode == OperatingMode.FULL_REPAIR_SESSION ||
                !modes.updateOperatingMode(activationMode.mode, activationMode.sessionId,
                    OperatingMode.FULL_REPAIR_SESSION, id, now())
            ) {
                return MonitoringCommandResult.Rejected(
                    MonitoringRejectionReason.INVALID_SESSION_STATE,
                    message = "Baseline completed, but operating mode changed before activation.")
            }
            if (!sessions.updateSession(id, SessionStatus.PREPARING, ready)) {
                modes.updateOperatingMode(OperatingMode.FULL_REPAIR_SESSION, id,
                    activationMode.mode, activationMode.sessionId, now())
                return MonitoringCommandResult.Rejected(
                    MonitoringRejectionReason.INVALID_SESSION_STATE,
                    message = "Baseline completed, but the session changed before activation.")
            }
            sessions.updateSession(id, SessionStatus.READY, ready.copy(status = SessionStatus.ACTIVE))
        }
        return MonitoringCommandResult.Success(modes.getModeState(), sessions.getSession(id))
    }
    /** Mirrors the explicit owner-confirmation policy in the production controller. */
    override suspend fun continuePartialBaselineAfterOwnerConfirmation(
        sessionId: String,
        ownerConfirmed: Boolean
    ): MonitoringCommandResult {
        if (!ownerConfirmed) return MonitoringCommandResult.Rejected(
            MonitoringRejectionReason.INVALID_SESSION_STATE,
            message = "Owner confirmation is required before continuing an incomplete baseline.")
        val session = sessions.getSession(sessionId) ?: return MonitoringCommandResult.Rejected(
            MonitoringRejectionReason.NO_ACTIVE_FULL_SESSION)
        if (session.status != SessionStatus.PREPARING) return MonitoringCommandResult.Rejected(
            MonitoringRejectionReason.INVALID_SESSION_STATE)

        var mode = modes.getModeState()
        if (mode.mode == OperatingMode.FULL_REPAIR_SESSION && mode.sessionId == sessionId) {
            val restoreStandby = session.configuration.standbyEnabledBeforeSession && modes.isStandbyEnabled()
            modes.updateOperatingMode(mode.mode, mode.sessionId,
                if (restoreStandby) OperatingMode.LIGHTWEIGHT_STANDBY else OperatingMode.INACTIVE,
                null, now())
            mode = modes.getModeState()
        }
        if (mode.mode == OperatingMode.FULL_REPAIR_SESSION)
            return MonitoringCommandResult.Rejected(MonitoringRejectionReason.NO_ACTIVE_FULL_SESSION)

        val existingBaseline = inventory.getBaselineScan(sessionId)
        val completeBaselineId = if (existingBaseline?.isCompleteSelectedScope == true) existingBaseline.id else {
            val currentTime = now()
            val requestedAt = existingBaseline?.let {
                maxOf(currentTime, it.requestedAtEpochMillis + 1)
            } ?: currentTime
            val retryId = "baseline-retry-${now()}"
            inventory.saveScanRun(ScanRun(retryId, sessionId, ScanType.BASELINE, ScanStatus.PENDING,
                requestedAt, null, null, session.configuration.scanTargets.map { it.id }))
            val result = scanExecutor.execute(FileScanRequest(retryId, sessionId, ScanType.BASELINE,
                session.configuration.scanTargets, requestedAt))
            require(result.run.id == retryId && result.run.sessionId == sessionId &&
                result.run.type == ScanType.BASELINE &&
                result.run.targetIds.toSet() == session.configuration.scanTargets.map { it.id }.toSet())
            if (result.run.isCompleteSelectedScope) retryId else null
        }
        if (completeBaselineId == null) return MonitoringCommandResult.Success(modes.getModeState(), sessions.getSession(sessionId))
        val ready = session.copy(
            status = SessionStatus.READY,
            startedAtEpochMillis = session.startedAtEpochMillis
                ?: maxOf(now(), session.createdAtEpochMillis),
            baselineScanId = completeBaselineId
        )
        val activationMode = modes.getModeState()
        if (activationMode.mode == OperatingMode.FULL_REPAIR_SESSION ||
            !modes.updateOperatingMode(activationMode.mode, activationMode.sessionId,
                OperatingMode.FULL_REPAIR_SESSION, sessionId, now())
        ) return MonitoringCommandResult.Rejected(
            MonitoringRejectionReason.INVALID_SESSION_STATE,
            message = "A complete baseline is saved, but operating mode changed before activation.")
        if (!sessions.updateSession(sessionId, SessionStatus.PREPARING, ready)) {
            modes.updateOperatingMode(OperatingMode.FULL_REPAIR_SESSION, sessionId,
                activationMode.mode, activationMode.sessionId, now())
            return MonitoringCommandResult.Rejected(
                MonitoringRejectionReason.INVALID_SESSION_STATE,
                message = "Session changed during baseline reconciliation.")
        }
        val active = ready.copy(status = SessionStatus.ACTIVE)
        if (!sessions.updateSession(sessionId, SessionStatus.READY, active)) {
            return MonitoringCommandResult.Rejected(MonitoringRejectionReason.INVALID_SESSION_STATE,
                message = "Session could not transition to ACTIVE.")
        }
        return MonitoringCommandResult.Success(modes.getModeState(), sessions.getSession(sessionId))
    }

    override suspend fun acceptPartialBaselineAfterOwnerConfirmation(
        sessionId: String, ownerConfirmed: Boolean
    ): MonitoringCommandResult = MonitoringCommandResult.Rejected(
        MonitoringRejectionReason.INVALID_SESSION_STATE,
        message = "An incomplete baseline cannot activate monitoring. Owner confirmation may authorize a retry only.")

    override suspend fun resumeInterruptedSession(
        sessionId: String,
        ownerConfirmed: Boolean
    ): MonitoringCommandResult = recoveryMutex.withLock {
        if (!ownerConfirmed) return@withLock MonitoringCommandResult.Rejected(
            MonitoringRejectionReason.INVALID_SESSION_STATE,
            message = "Owner confirmation is required to resume an interrupted session.")
        val mode = modes.getModeState()
        if (mode.mode != OperatingMode.FULL_REPAIR_SESSION || mode.sessionId != sessionId)
            return@withLock MonitoringCommandResult.Rejected(MonitoringRejectionReason.NO_ACTIVE_FULL_SESSION)
        val fresh = sessions.getSession(sessionId)
        if (fresh == null || fresh.status != SessionStatus.INTERRUPTED || fresh.baselineScanId.isNullOrBlank())
            return@withLock MonitoringCommandResult.Rejected(MonitoringRejectionReason.INVALID_SESSION_STATE,
                message = "Only an INTERRUPTED session with a baseline can resume.")
        if (inventory.getScanResult(requireNotNull(fresh.baselineScanId))?.run?.isCompleteSelectedScope != true)
            return@withLock MonitoringCommandResult.Rejected(MonitoringRejectionReason.INVALID_SESSION_STATE,
                message = "A complete baseline is required before monitoring can resume.")
        if (!sessions.updateSession(sessionId, SessionStatus.INTERRUPTED, fresh.copy(status = SessionStatus.ACTIVE)))
            return@withLock MonitoringCommandResult.Rejected(MonitoringRejectionReason.INVALID_SESSION_STATE,
                message = "Session changed concurrently before collection could resume.")
        MonitoringCommandResult.Success(modes.getModeState(), sessions.getSession(sessionId))
    }

    override suspend fun endFullRepairSession(sessionId: String): MonitoringCommandResult {
        val session = sessions.getSession(sessionId) ?: return MonitoringCommandResult.Rejected(
            MonitoringRejectionReason.NO_ACTIVE_FULL_SESSION)
        if (session.status !in setOf(SessionStatus.ACTIVE, SessionStatus.INTERRUPTED))
            return MonitoringCommandResult.Rejected(MonitoringRejectionReason.INVALID_SESSION_STATE)
        val requestAt = now()
        val awaiting = session.copy(status = SessionStatus.AWAITING_FINAL_SCAN,
            finalScanRequestedAtEpochMillis = requestAt)
        if (!sessions.updateSession(sessionId, session.status, awaiting)) return MonitoringCommandResult.Rejected(
            MonitoringRejectionReason.INVALID_SESSION_STATE, message = "Session changed concurrently")
        inventory.saveScanRun(ScanRun("final-$sessionId", sessionId, ScanType.FINAL, ScanStatus.PENDING,
            requestAt, null, null, session.configuration.scanTargets.map { it.id }))
        val finalResult = scanExecutor.execute(FileScanRequest("final-$sessionId", sessionId, ScanType.FINAL,
            session.configuration.scanTargets, requestAt))
        require(finalResult.run.id == "final-$sessionId" && finalResult.run.sessionId == sessionId &&
            finalResult.run.type == ScanType.FINAL &&
            finalResult.run.targetIds.toSet() == session.configuration.scanTargets.map { it.id }.toSet())
        return MonitoringCommandResult.Success(modes.getModeState(), sessions.getSession(sessionId))
    }
    override suspend fun recover(trigger: RecoveryTrigger): RecoveryOutcome = recoveryMutex.withLock {
        val attempted = now()
        var state = modes.getModeState()
        var session = sessions.getCurrentSession()

        if (state.mode == OperatingMode.FULL_REPAIR_SESSION &&
            session?.status == SessionStatus.PREPARING && state.sessionId == session.id
        ) {
            val restoreStandby = session.configuration.standbyEnabledBeforeSession && modes.isStandbyEnabled()
            modes.updateOperatingMode(state.mode, state.sessionId,
                if (restoreStandby) OperatingMode.LIGHTWEIGHT_STANDBY else OperatingMode.INACTIVE,
                null, attempted)
            state = modes.getModeState()
        }

        // Only a session that reached monitoring may be reconciled into FULL mode.
        if (state.mode != OperatingMode.FULL_REPAIR_SESSION &&
            session != null && session.status != SessionStatus.PREPARING
        ) {
            modes.updateOperatingMode(state.mode, state.sessionId, OperatingMode.FULL_REPAIR_SESSION,
                session.id, attempted)
            state = modes.getModeState()
        }

        var gap: MonitoringGap? = null
        val status: MonitoringStatus
        if (state.mode == OperatingMode.FULL_REPAIR_SESSION) {
            val sessionId = state.sessionId
            session = sessionId?.let { sessions.getSession(it) }
            if (session == null || session.status in setOf(SessionStatus.COMPLETED, SessionStatus.FAILED)) {
                val restoreStandby = if (session != null) {
                    session.configuration.standbyEnabledBeforeSession && modes.isStandbyEnabled()
                } else modes.isStandbyEnabled()
                modes.updateOperatingMode(OperatingMode.FULL_REPAIR_SESSION, state.sessionId,
                    if (restoreStandby) OperatingMode.LIGHTWEIGHT_STANDBY else OperatingMode.INACTIVE,
                    null, attempted)
                state = modes.getModeState()
                status = if (state.mode == OperatingMode.LIGHTWEIGHT_STANDBY)
                    MonitoringStatus.RECOVERED else MonitoringStatus.NOT_RUNNING
            } else {
                var activationRecovered = false
                val reason = when (trigger) {
                    RecoveryTrigger.BOOT -> GapReason.REBOOT_DETECTED
                    RecoveryTrigger.PROCESS_RESTART -> GapReason.PROCESS_RESTART
                    RecoveryTrigger.MANUAL -> GapReason.UNKNOWN
                }
                when (session.status) {
                    SessionStatus.READY -> {
                        activationRecovered = sessions.updateSession(
                            session.id,
                            SessionStatus.READY,
                            session.copy(status = SessionStatus.ACTIVE)
                        )
                    }
                    SessionStatus.ACTIVE -> {
                        sessions.updateSession(session.id, session.status,
                            session.copy(status = SessionStatus.INTERRUPTED))
                        gap = recoveryGap(attempted, OperatingMode.FULL_REPAIR_SESSION, session.id,
                            reason, GapRecoveryState.MANUAL_RESUME_REQUIRED,
                            "Recovery found a monitoring interruption; its interval is unknown and missed activity was not reconstructed.")
                    }
                    SessionStatus.INTERRUPTED -> gap = recoveryGap(attempted,
                        OperatingMode.FULL_REPAIR_SESSION, session.id, reason,
                        GapRecoveryState.MANUAL_RESUME_REQUIRED,
                        "Recovery re-confirmed an interrupted session; the missing interval remains unknown.")
                    SessionStatus.PREPARING -> Unit
                    SessionStatus.AWAITING_FINAL_SCAN -> Unit // Owner stopped collection; wait for final scan/report processing.
                    SessionStatus.COMPLETED, SessionStatus.FAILED -> Unit
                }
                gap?.let { evidence.saveMonitoringGap(it) }
                status = if (activationRecovered) MonitoringStatus.RECOVERED
                    else MonitoringStatus.MANUAL_RESUME_REQUIRED
            }
        } else if (state.mode == OperatingMode.LIGHTWEIGHT_STANDBY) {
            val reason = when (trigger) {
                RecoveryTrigger.BOOT -> GapReason.REBOOT_DETECTED
                RecoveryTrigger.PROCESS_RESTART -> GapReason.PROCESS_RESTART
                RecoveryTrigger.MANUAL -> GapReason.UNKNOWN
            }
            gap = recoveryGap(attempted, OperatingMode.LIGHTWEIGHT_STANDBY, null,
                reason, GapRecoveryState.RECOVERED,
                "Standby recovery boundary observed; the interruption interval is unknown.")
            evidence.saveMonitoringGap(gap)
            status = MonitoringStatus.RECOVERED
        } else {
            status = MonitoringStatus.NOT_RUNNING
        }

        RecoveryOutcome(trigger, state, status, attempted, listOfNotNull(gap?.id),
            "Recovery reconciles persistent mode/session state but never fabricates missed observations.")
    }

    private suspend fun recoveryGap(
        attemptedAt: Long,
        mode: OperatingMode,
        sessionId: String?,
        reason: GapReason,
        recoveryState: GapRecoveryState,
        details: String
    ): MonitoringGap {
        val existingCount = store.snapshot().gaps.size
        return MonitoringGap("fake-recovery-gap-${sessionId ?: "standby"}-$attemptedAt-$existingCount",
            mode, sessionId, CollectorType.SESSION_CONTROLLER, null, null, attemptedAt,
            reason, EvidenceSource.MONITORING_SCHEDULER, recoveryState,
            GapIntervalKnowledge.UNKNOWN, details)
    }
    override fun observeModeState() = modes.observeModeState()
    override fun observeMonitoringHealth(scope: RecordScope) = evidence.observeMonitoringHealth(scope)
    override fun observeMonitoringGaps(scope: RecordScope) = evidence.observeMonitoringGaps(scope)
}

private fun checkpointKey(collector: CollectorType, scope: RecordScope): String =
    collector.name + ":" + when (scope) {
        RecordScope.Standby -> "STANDBY"
        is RecordScope.Session -> "SESSION:${scope.sessionId}"
    }

class FakeCollectorCheckpointRepository(private val store: FakeStore) : CollectorCheckpointRepository {
    override suspend fun get(collector: CollectorType, scope: RecordScope): CollectorCheckpoint? =
        store.snapshot().checkpoints[checkpointKey(collector, scope)]

    override fun observe(collector: CollectorType, scope: RecordScope): Flow<CollectorCheckpoint?> =
        store.state.select { it.checkpoints[checkpointKey(collector, scope)] }

    override suspend fun advance(checkpoint: CollectorCheckpoint): Boolean = store.transaction { old ->
        val scope = checkpoint.scope
        if (scope is RecordScope.Session) require(old.sessions.containsKey(scope.sessionId)) {
            "Unknown session scope ${scope.sessionId}"
        }
        val key = checkpointKey(checkpoint.collector, scope)
        val stored = old.checkpoints[key]
        if (stored != null && stored.queriedUpToEpochMillis > checkpoint.queriedUpToEpochMillis)
            old to false
        else old.copy(checkpoints = old.checkpoints + (key to checkpoint)) to true
    }
}

class FakeStandbyRunRepository(private val store: FakeStore) : StandbyRunRepository {
    override suspend fun saveRun(run: StandbyRun) = store.transaction { old ->
        val existing = old.standbyRuns[run.id]
        require(existing == null || existing == run) { "Standby run ID cannot change contents" }
        old.copy(standbyRuns = old.standbyRuns + (run.id to run)) to Unit
    }

    private fun FakeState.newestRuns(limit: Int): List<StandbyRun> =
        standbyRuns.values.sortedByDescending { it.startedAtEpochMillis }.let { runs ->
            // Match the DAO's SQLite LIMIT semantics, including an unbounded negative limit.
            if (limit < 0) runs else runs.take(limit)
        }

    override fun observeRuns(limit: Int): Flow<List<StandbyRun>> = store.state.select { it.newestRuns(limit) }
    override suspend fun getRuns(limit: Int): List<StandbyRun> = store.snapshot().newestRuns(limit)

    override suspend fun getLatestCompletedRun(): StandbyRun? = store.snapshot().standbyRuns.values
        .filter { it.outcome == StandbyRunOutcome.COMPLETED }.maxByOrNull { it.startedAtEpochMillis }

    override suspend fun deleteExpiredRuns(nowEpochMillis: Long): Int = store.transaction { old ->
        val cutoff = RetentionPolicy.standbyCutoffMillis(nowEpochMillis)
        val ids = old.standbyRuns.values.filter { it.startedAtEpochMillis < cutoff }.map { it.id }.toSet()
        old.copy(standbyRuns = old.standbyRuns - ids) to ids.size
    }
}

class FakeStandbySettingsRepository(private val store: FakeStore) : StandbySettingsRepository {
    override fun observeIntervalMinutes(): Flow<Long> = store.state.select { it.standbyIntervalMinutes }
    override suspend fun getIntervalMinutes(): Long = store.snapshot().standbyIntervalMinutes
    override suspend fun setIntervalMinutes(minutes: Long) {
        require(minutes >= StandbyDefaults.MIN_INTERVAL_MINUTES)
        store.update { it.copy(standbyIntervalMinutes = minutes) }
    }
}
