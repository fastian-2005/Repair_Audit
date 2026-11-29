package com.alpha.repairaudit.monitoring.usage

import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.*

class UsageCollector(
    private val source: UsageEventSource,
    private val accessProbe: UsageAccessProbe,
    private val appActivity: AppActivityRepository,
    private val checkpoints: CollectorCheckpointRepository,
    private val sessions: SessionRepository,
    private val evidence: EvidenceRepository,
    private val clock: () -> Long,
    private val newId: () -> String
) {
    suspend fun collect(scope: RecordScope): UsageCollectionResult {
        val now = clock()
        val session = when (scope) {
            RecordScope.Standby -> null
            is RecordScope.Session -> requireNotNull(sessions.getSession(scope.sessionId)) {
                "Unknown session ${scope.sessionId}"
            }
        }
        if (session != null && session.status !in setOf(
                SessionStatus.READY, SessionStatus.ACTIVE, SessionStatus.INTERRUPTED,
                SessionStatus.AWAITING_FINAL_SCAN)) {
            return UsageCollectionResult.SessionNotCollecting(session.status)
        }
        val mode = if (session == null) OperatingMode.LIGHTWEIGHT_STANDBY else OperatingMode.FULL_REPAIR_SESSION
        val sessionId = session?.id
        val watched = (session?.configuration?.watchedApps ?: appActivity.getWatchedApps()).associateBy { it.packageName }
        val scopeStart = session?.let { it.startedAtEpochMillis ?: it.createdAtEpochMillis }
        val checkpoint = checkpoints.get(CollectorType.USAGE, scope)

        if (!accessProbe.isGranted()) {
            evidence.saveMonitoringHealth(MonitoringHealth(
                newId(), mode, sessionId, CollectorType.USAGE, MonitoringStatus.INTERRUPTED,
                now, checkpoint?.updatedAtEpochMillis, "Usage Access is not granted"))
            return UsageCollectionResult.PermissionMissing
        }

        if (scope == RecordScope.Standby && checkpoint == null) {
            checkpoints.advance(CollectorCheckpoint(CollectorType.USAGE, scope, now, now))
            evidence.saveMonitoringHealth(MonitoringHealth(
                newId(), mode, null, CollectorType.USAGE, MonitoringStatus.RUNNING,
                now, null, "First standby run; no history before enabling is collected"))
            return UsageCollectionResult.NoWindow("first standby run")
        }
        val from = if (checkpoint == null) requireNotNull(scopeStart)
            else maxOf(checkpoint.queriedUpToEpochMillis - OVERLAP_MILLIS, scopeStart ?: 0L)
        val to = now
        if (from >= to) return UsageCollectionResult.NoWindow("empty window")

        val mapped = source.queryEvents(from, to).mapNotNull { raw ->
            val type = UsageEventMapper.map(raw.platformType) ?: return@mapNotNull null
            val systemEvent = UsageEventMapper.isSystemEvent(raw.platformType)
            if (!systemEvent && raw.packageName !in watched) return@mapNotNull null
            AppActivityEvent(
                id = usageEventId(scope, raw.packageName, raw.className, raw.timestampEpochMillis, raw.platformType),
                packageName = raw.packageName,
                appLabelSnapshot = if (systemEvent) null else watched[raw.packageName]?.appLabelSnapshot,
                eventType = type,
                platformEventType = raw.platformType,
                eventAtEpochMillis = raw.timestampEpochMillis,
                collectedAtEpochMillis = now,
                source = EvidenceSource.USAGE_STATS_EVENTS,
                operatingMode = mode,
                sessionId = sessionId,
                belongsToRepairSession = session != null,
                classification = EvidenceClassification.OBSERVED,
                wasWatched = !systemEvent
            )
        }.distinctBy { it.id }
        val existing = appActivity.getEvents(scope, TimeRange(from, to)).map { it.id }.toSet()
        val newEvents = mapped.filterNot { it.id in existing }
        newEvents.chunked(SAVE_BATCH).forEach { appActivity.saveEvents(it) }

        checkpoints.advance(CollectorCheckpoint(CollectorType.USAGE, scope, to, now))
        evidence.saveMonitoringHealth(MonitoringHealth(
            newId(), mode, sessionId, CollectorType.USAGE, MonitoringStatus.RUNNING,
            now, now, "Collected ${newEvents.size} new events"))
        return UsageCollectionResult.Collected(newEvents.size, from, to)
    }

    companion object {
        const val OVERLAP_MILLIS = 120_000L
        const val SAVE_BATCH = 500
    }
}
