package com.alpha.repairaudit.monitoring.usage

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.alpha.repairaudit.core.model.AppActivityEvent
import com.alpha.repairaudit.core.model.AppActivityType
import com.alpha.repairaudit.core.model.CapabilityStatus
import com.alpha.repairaudit.core.model.CollectorType
import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.EvidenceSource
import com.alpha.repairaudit.core.model.GapIntervalKnowledge
import com.alpha.repairaudit.core.model.GapReason
import com.alpha.repairaudit.core.model.GapRecoveryState
import com.alpha.repairaudit.core.model.MonitoringGap
import com.alpha.repairaudit.core.model.MonitoringHealth
import com.alpha.repairaudit.core.model.MonitoringStatus
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.RecordScope
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.model.UsbConnectionObservation
import com.alpha.repairaudit.core.model.UsbConnectionState
import com.alpha.repairaudit.core.model.UsbModeSource
import com.alpha.repairaudit.core.repository.AppActivityRepository
import com.alpha.repairaudit.core.repository.EvidenceRepository
import com.alpha.repairaudit.core.repository.OperatingModeRepository
import com.alpha.repairaudit.core.repository.SessionRepository
import com.alpha.repairaudit.core.repository.UsbObservationRepository
import com.alpha.repairaudit.ui.permissions.UsageAccessManager
import com.alpha.repairaudit.ui.permissions.UsageAccessStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Raw platform usage event extracted from [UsageStatsManager.queryEvents] or test doubles.
 */
data class RawUsageEvent(
    val packageName: String,
    val className: String?,
    val eventType: Int,
    val timeStamp: Long
)

/**
 * Public USB power / attach state observed from sticky `ACTION_BATTERY_CHANGED` broadcasts.
 * Never claims file-transfer visibility.
 */
data class UsbSignalSample(
    val connectionState: UsbConnectionState,
    val usbPowerPresent: Boolean?,
    val connectionCapability: CapabilityStatus,
    val details: String
)

/**
 * Result of executing [UsageStatsCollector.collectNow].
 */
sealed interface UsageCollectionOutcome {
    data class Collected(
        val operatingMode: OperatingMode,
        val sessionId: String?,
        val eventsSaved: Int,
        val usbObservationsSaved: Int,
        val delayedWorkGapRecorded: Boolean,
        val retentionDeletedCount: Int,
        val collectedAtEpochMillis: Long
    ) : UsageCollectionOutcome

    data class PermissionDenied(
        val status: UsageAccessStatus,
        val operatingMode: OperatingMode,
        val sessionId: String?
    ) : UsageCollectionOutcome

    data class Skipped(val reason: String) : UsageCollectionOutcome
}

private val Context.usageCollectorStateDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "repair_audit_usage_collector_state"
)

/**
 * Real collector backed by Android [UsageStatsManager.queryEvents], public USB power signals,
 * 3-day standby retention cleanup, and honest [MonitoringHealth] / [MonitoringGap] reporting.
 */
class UsageStatsCollector(
    private val operatingModeRepository: OperatingModeRepository,
    private val sessionRepository: SessionRepository,
    private val appActivityRepository: AppActivityRepository,
    private val evidenceRepository: EvidenceRepository,
    private val usbObservationRepository: UsbObservationRepository?,
    private val usageAccessManager: UsageAccessManager,
    private val stateDataStore: DataStore<Preferences>,
    private val queryUsageEvents: (beginTimeMillis: Long, endTimeMillis: Long) -> List<RawUsageEvent>,
    private val sampleUsbSignal: () -> UsbSignalSample,
    private val resolveAppLabel: (packageName: String) -> String? = { null },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
    private val initialLookbackMillis: Long = DEFAULT_INITIAL_LOOKBACK_MS,
    private val standbyDelayThresholdMillis: Long = DEFAULT_STANDBY_DELAY_THRESHOLD_MS
) {
    private val collectMutex = Mutex()

    suspend fun collectNow(): UsageCollectionOutcome = collectMutex.withLock {
        val now = clock()
        val modeState = operatingModeRepository.getModeState()
        return@withLock when (modeState.mode) {
            OperatingMode.INACTIVE -> UsageCollectionOutcome.Skipped(
                "Monitoring is INACTIVE; nothing to collect."
            )
            OperatingMode.LIGHTWEIGHT_STANDBY -> collectForScope(
                mode = OperatingMode.LIGHTWEIGHT_STANDBY,
                sessionId = null,
                sessionStartedAt = null,
                watchedPackages = appActivityRepository.getWatchedApps()
                    .associate { it.packageName to it.appLabelSnapshot },
                now = now
            )
            OperatingMode.FULL_REPAIR_SESSION -> {
                val sid = modeState.sessionId ?: return@withLock UsageCollectionOutcome.Skipped(
                    "Full mode missing sessionId."
                )
                val session = sessionRepository.getSession(sid)
                    ?: return@withLock UsageCollectionOutcome.Skipped(
                        "Session '$sid' no longer exists."
                    )
                if (session.status !in setOf(SessionStatus.ACTIVE, SessionStatus.INTERRUPTED)) {
                    return@withLock UsageCollectionOutcome.Skipped(
                        "Session '$sid' is ${session.status.name}; usage collection skipped."
                    )
                }
                collectForScope(
                    mode = OperatingMode.FULL_REPAIR_SESSION,
                    sessionId = sid,
                    sessionStartedAt = session.startedAtEpochMillis ?: session.createdAtEpochMillis,
                    watchedPackages = session.configuration.watchedApps
                        .associate { it.packageName to it.appLabelSnapshot },
                    now = now
                )
            }
        }
    }

    private suspend fun collectForScope(
        mode: OperatingMode,
        sessionId: String?,
        sessionStartedAt: Long?,
        watchedPackages: Map<String, String?>,
        now: Long
    ): UsageCollectionOutcome {
        val scope: RecordScope = if (sessionId != null) {
            RecordScope.Session(sessionId)
        } else {
            RecordScope.Standby
        }
        val scopeKey = sessionId ?: "standby"
        val prefs = stateDataStore.data.first()
        val watermarkKey = longPreferencesKey("watermark_$scopeKey")
        val lastSuccessKey = longPreferencesKey("last_success_$scopeKey")
        val lastRunKey = longPreferencesKey("last_run_$scopeKey")
        val lastUsbStateKey = stringPreferencesKey("last_usb_state_$scopeKey")

        val lastWatermark = prefs[watermarkKey]
        val lastSuccess = prefs[lastSuccessKey]
        val lastRun = prefs[lastRunKey]
        val lastUsbStateName = prefs[lastUsbStateKey]

        // 1. Detect WorkManager / system scheduling delay in standby before querying
        var delayGapRecorded = false
        if (mode == OperatingMode.LIGHTWEIGHT_STANDBY &&
            lastRun != null &&
            now > lastRun &&
            (now - lastRun) > standbyDelayThresholdMillis
        ) {
            val gapId = "gap-standby-delay-$lastRun-$now"
            val existingGaps = evidenceRepository.getMonitoringGaps(scope)
            if (existingGaps.none { it.id == gapId }) {
                evidenceRepository.saveMonitoringGap(
                    MonitoringGap(
                        id = gapId,
                        operatingMode = mode,
                        sessionId = null,
                        collector = CollectorType.USAGE,
                        startedAtEpochMillis = lastRun,
                        endedAtEpochMillis = now,
                        detectedAtEpochMillis = now,
                        reason = GapReason.SYSTEM_DELAYED_WORK,
                        source = EvidenceSource.MONITORING_SCHEDULER,
                        recoveryState = GapRecoveryState.RECOVERED,
                        intervalKnowledge = GapIntervalKnowledge.ESTIMATED,
                        details = "Standby periodic execution resumed after ${(now - lastRun) / 60_000L}m gap."
                    )
                )
                delayGapRecorded = true
            }
        }

        // 2. Always check Usage Access before querying UsageStatsManager
        val accessCheck = usageAccessManager.checkStatus()
        if (accessCheck.status != UsageAccessStatus.GRANTED) {
            evidenceRepository.saveMonitoringHealth(
                MonitoringHealth(
                    id = "health-usage-$scopeKey-$now-${idGenerator()}",
                    operatingMode = mode,
                    sessionId = sessionId,
                    collector = CollectorType.USAGE,
                    status = MonitoringStatus.PAUSED_BY_SYSTEM,
                    checkedAtEpochMillis = now,
                    lastSuccessfulCollectionAtEpochMillis = lastSuccess,
                    details = "Usage Access is ${accessCheck.status.name}: ${accessCheck.statusMessage}"
                )
            )
            val existingGaps = evidenceRepository.getMonitoringGaps(scope)
            val alreadyRecordedSinceLastSuccess = existingGaps.any {
                it.collector == CollectorType.USAGE &&
                    it.reason == GapReason.PERMISSION_REVOKED &&
                    (lastSuccess == null || it.detectedAtEpochMillis >= lastSuccess)
            }
            if (!alreadyRecordedSinceLastSuccess) {
                evidenceRepository.saveMonitoringGap(
                    MonitoringGap(
                        id = "gap-usage-perm-$scopeKey-$now-${idGenerator()}",
                        operatingMode = mode,
                        sessionId = sessionId,
                        collector = CollectorType.USAGE,
                        startedAtEpochMillis = lastSuccess,
                        endedAtEpochMillis = null,
                        detectedAtEpochMillis = now,
                        reason = GapReason.PERMISSION_REVOKED,
                        source = EvidenceSource.USAGE_STATS_EVENTS,
                        recoveryState = GapRecoveryState.MANUAL_RESUME_REQUIRED,
                        intervalKnowledge = if (lastSuccess != null) {
                            GapIntervalKnowledge.OPEN_OR_END_UNKNOWN
                        } else {
                            GapIntervalKnowledge.UNKNOWN
                        },
                        details = "Usage Access unavailable (${accessCheck.status.name}); app activity collection paused."
                    )
                )
            }
            // Still record USB signal + last run timestamp even when Usage Access is missing
            sampleAndPersistUsb(mode, sessionId, scopeKey, lastUsbStateName, now)
            stateDataStore.edit { editPrefs ->
                editPrefs[lastRunKey] = now
            }
            if (mode == OperatingMode.LIGHTWEIGHT_STANDBY) {
                runStandbyRetentionCleanup(now)
            }
            return UsageCollectionOutcome.PermissionDenied(
                status = accessCheck.status,
                operatingMode = mode,
                sessionId = sessionId
            )
        }

        // 3. Query UsageEvents in incremental window
        val beginTime = when {
            lastWatermark != null -> (lastWatermark + 1L).coerceAtMost(now)
            sessionStartedAt != null -> maxOf(sessionStartedAt, now - MAX_SESSION_CATCHUP_MS)
            else -> (now - initialLookbackMillis).coerceAtLeast(0L)
        }

        val rawEvents = try {
            withContext(ioDispatcher) {
                if (beginTime <= now) queryUsageEvents(beginTime, now) else emptyList()
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            evidenceRepository.saveMonitoringHealth(
                MonitoringHealth(
                    id = "health-usage-err-$scopeKey-$now-${idGenerator()}",
                    operatingMode = mode,
                    sessionId = sessionId,
                    collector = CollectorType.USAGE,
                    status = MonitoringStatus.INTERRUPTED,
                    checkedAtEpochMillis = now,
                    lastSuccessfulCollectionAtEpochMillis = lastSuccess,
                    details = "UsageStats query failed: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            )
            stateDataStore.edit { it[lastRunKey] = now }
            throw ex
        }

        val mappedEvents = mapRawEvents(
            rawEvents = rawEvents,
            mode = mode,
            sessionId = sessionId,
            scopeKey = scopeKey,
            watchedPackages = watchedPackages,
            collectedAt = now
        )
        if (mappedEvents.isNotEmpty()) {
            appActivityRepository.saveEvents(mappedEvents)
        }

        // 4. Sample public USB power signal
        val usbSaved = sampleAndPersistUsb(mode, sessionId, scopeKey, lastUsbStateName, now)

        // 5. Record healthy USAGE collector snapshot
        val newWatermark = maxOf(
            lastWatermark ?: beginTime,
            rawEvents.maxOfOrNull { it.timeStamp } ?: now
        ).coerceAtMost(now)

        evidenceRepository.saveMonitoringHealth(
            MonitoringHealth(
                id = "health-usage-$scopeKey-$now-${idGenerator()}",
                operatingMode = mode,
                sessionId = sessionId,
                collector = CollectorType.USAGE,
                status = MonitoringStatus.RUNNING,
                checkedAtEpochMillis = now,
                lastSuccessfulCollectionAtEpochMillis = now,
                details = "Collected ${mappedEvents.size} usage event(s) from Android UsageEvents."
            )
        )

        stateDataStore.edit { editPrefs ->
            editPrefs[watermarkKey] = newWatermark
            editPrefs[lastSuccessKey] = now
            editPrefs[lastRunKey] = now
        }

        val deletedCount = if (mode == OperatingMode.LIGHTWEIGHT_STANDBY) {
            runStandbyRetentionCleanup(now)
        } else {
            0
        }

        return UsageCollectionOutcome.Collected(
            operatingMode = mode,
            sessionId = sessionId,
            eventsSaved = mappedEvents.size,
            usbObservationsSaved = usbSaved,
            delayedWorkGapRecorded = delayGapRecorded,
            retentionDeletedCount = deletedCount,
            collectedAtEpochMillis = now
        )
    }

    private suspend fun sampleAndPersistUsb(
        mode: OperatingMode,
        sessionId: String?,
        scopeKey: String,
        lastUsbStateName: String?,
        now: Long
    ): Int {
        val sample = try {
            sampleUsbSignal()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            return 0
        }

        val repo = usbObservationRepository
        var savedCount = 0
        val currentStateTag = "${sample.connectionState.name}:${sample.usbPowerPresent}"
        val shouldPersistObservation = repo != null &&
            sample.connectionCapability in setOf(CapabilityStatus.GRANTED, CapabilityStatus.LIMITED) &&
            (sample.connectionState != UsbConnectionState.UNKNOWN || sample.usbPowerPresent != null) &&
            (lastUsbStateName == null || lastUsbStateName != currentStateTag)

        if (shouldPersistObservation) {
            val obs = UsbConnectionObservation(
                id = "usb-$scopeKey-$now-${idGenerator()}",
                sessionId = sessionId,
                operatingMode = mode,
                belongsToRepairSession = sessionId != null,
                connectionState = sample.connectionState,
                usbPowerPresent = sample.usbPowerPresent,
                configured = null,
                mtpEnabled = null,
                ptpEnabled = null,
                modeSource = UsbModeSource.PUBLIC_SIGNAL,
                source = EvidenceSource.USB_STATE_BROADCAST,
                eventAtEpochMillis = now,
                collectedAtEpochMillis = now,
                connectionCapability = sample.connectionCapability,
                modeCapability = CapabilityStatus.UNAVAILABLE,
                classification = EvidenceClassification.OBSERVED,
                details = sample.details
            )
            repo.saveObservations(listOf(obs))
            savedCount = 1
            stateDataStore.edit {
                it[stringPreferencesKey("last_usb_state_$scopeKey")] = currentStateTag
            }
        }

        val usbHealthStatus = if (sample.connectionCapability in setOf(CapabilityStatus.GRANTED, CapabilityStatus.LIMITED)) {
            MonitoringStatus.RUNNING
        } else {
            MonitoringStatus.PAUSED_BY_SYSTEM
        }
        evidenceRepository.saveMonitoringHealth(
            MonitoringHealth(
                id = "health-usb-$scopeKey-$now-${idGenerator()}",
                operatingMode = mode,
                sessionId = sessionId,
                collector = CollectorType.USB,
                status = usbHealthStatus,
                checkedAtEpochMillis = now,
                lastSuccessfulCollectionAtEpochMillis = if (usbHealthStatus == MonitoringStatus.RUNNING) now else null,
                details = sample.details
            )
        )
        return savedCount
    }

    private suspend fun runStandbyRetentionCleanup(now: Long): Int {
        val deletedEvents = appActivityRepository.deleteExpiredStandbyEvents(now)
        val deletedUsb = usbObservationRepository?.deleteExpiredStandbyObservations(now) ?: 0
        val deletedEvidence = evidenceRepository.deleteExpiredStandbyEvidence(now)
        return deletedEvents + deletedUsb + deletedEvidence
    }

    private fun mapRawEvents(
        rawEvents: List<RawUsageEvent>,
        mode: OperatingMode,
        sessionId: String?,
        scopeKey: String,
        watchedPackages: Map<String, String?>,
        collectedAt: Long
    ): List<AppActivityEvent> {
        val seenIds = mutableSetOf<String>()
        return rawEvents.mapIndexedNotNull { index, raw ->
            val mappedType = mapEventType(raw.eventType) ?: return@mapIndexedNotNull null
            val pkg = raw.packageName.ifBlank { return@mapIndexedNotNull null }
            val ts = raw.timeStamp.coerceAtLeast(0L)
            val baseId = "usage-$scopeKey-$pkg-${raw.eventType}-$ts"
            val id = if (seenIds.add(baseId)) baseId else "$baseId#$index"
            val label = watchedPackages[pkg] ?: resolveAppLabel(pkg)
            val isWatched = if (watchedPackages.isEmpty()) true else pkg in watchedPackages

            AppActivityEvent(
                id = id,
                packageName = pkg,
                appLabelSnapshot = label,
                eventType = mappedType,
                platformEventType = raw.eventType,
                eventAtEpochMillis = ts,
                collectedAtEpochMillis = collectedAt,
                source = EvidenceSource.USAGE_STATS_EVENTS,
                operatingMode = mode,
                sessionId = sessionId,
                belongsToRepairSession = sessionId != null,
                classification = EvidenceClassification.OBSERVED,
                wasWatched = isWatched
            )
        }
    }

    companion object {
        const val DEFAULT_INITIAL_LOOKBACK_MS = 15L * 60_000L
        const val DEFAULT_STANDBY_DELAY_THRESHOLD_MS = 35L * 60_000L
        private const val MAX_SESSION_CATCHUP_MS = 24L * 60L * 60_000L

        private const val EVENT_ACTIVITY_RESUMED = 1
        private const val EVENT_ACTIVITY_PAUSED = 2
        private const val EVENT_SCREEN_INTERACTIVE = 15
        private const val EVENT_SCREEN_NON_INTERACTIVE = 16
        private const val EVENT_KEYGUARD_SHOWN = 17
        private const val EVENT_KEYGUARD_HIDDEN = 18
        private const val EVENT_ACTIVITY_STOPPED = 23
        private const val EVENT_DEVICE_SHUTDOWN = 26
        private const val EVENT_DEVICE_STARTUP = 27

        fun mapEventType(platformEventType: Int): AppActivityType? = when (platformEventType) {
            EVENT_ACTIVITY_RESUMED -> AppActivityType.RESUMED
            EVENT_ACTIVITY_PAUSED -> AppActivityType.PAUSED
            EVENT_ACTIVITY_STOPPED -> AppActivityType.STOPPED
            EVENT_SCREEN_INTERACTIVE,
            EVENT_SCREEN_NON_INTERACTIVE,
            EVENT_KEYGUARD_SHOWN,
            EVENT_KEYGUARD_HIDDEN,
            EVENT_DEVICE_SHUTDOWN,
            EVENT_DEVICE_STARTUP -> AppActivityType.OTHER
            else -> null
        }

        fun create(
            context: Context,
            operatingModeRepository: OperatingModeRepository,
            sessionRepository: SessionRepository,
            appActivityRepository: AppActivityRepository,
            evidenceRepository: EvidenceRepository,
            usbObservationRepository: UsbObservationRepository?
        ): UsageStatsCollector {
            val appContext = context.applicationContext
            val usageManager = appContext.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            val pm = appContext.packageManager
            return UsageStatsCollector(
                operatingModeRepository = operatingModeRepository,
                sessionRepository = sessionRepository,
                appActivityRepository = appActivityRepository,
                evidenceRepository = evidenceRepository,
                usbObservationRepository = usbObservationRepository,
                usageAccessManager = UsageAccessManager.create(appContext),
                stateDataStore = appContext.usageCollectorStateDataStore,
                queryUsageEvents = { begin, end ->
                    val events = usageManager?.queryEvents(begin, end) ?: return@UsageStatsCollector emptyList()
                    val result = mutableListOf<RawUsageEvent>()
                    val eventOut = UsageEvents.Event()
                    while (events.hasNextEvent()) {
                        if (events.getNextEvent(eventOut)) {
                            val pkg = eventOut.packageName ?: continue
                            result += RawUsageEvent(
                                packageName = pkg,
                                className = eventOut.className,
                                eventType = eventOut.eventType,
                                timeStamp = eventOut.timeStamp
                            )
                        }
                    }
                    result
                },
                sampleUsbSignal = {
                    val batteryIntent = appContext.registerReceiver(
                        null,
                        IntentFilter(Intent.ACTION_BATTERY_CHANGED)
                    )
                    if (batteryIntent == null) {
                        UsbSignalSample(
                            connectionState = UsbConnectionState.UNKNOWN,
                            usbPowerPresent = null,
                            connectionCapability = CapabilityStatus.UNAVAILABLE,
                            details = "Sticky battery/USB broadcast unavailable."
                        )
                    } else {
                        val plugged = batteryIntent.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)
                        val usbPower = (plugged and BatteryManager.BATTERY_PLUGGED_USB) != 0
                        UsbSignalSample(
                            connectionState = if (usbPower) {
                                UsbConnectionState.CONNECTION_SIGNAL
                            } else {
                                UsbConnectionState.DISCONNECTION_SIGNAL
                            },
                            usbPowerPresent = usbPower,
                            connectionCapability = CapabilityStatus.LIMITED,
                            details = if (usbPower) {
                                "USB power signal present (charger vs host transfer cannot be separated by ordinary APK)."
                            } else {
                                "No USB power signal detected on public battery broadcast."
                            }
                        )
                    }
                },
                resolveAppLabel = { pkg ->
                    try {
                        @Suppress("DEPRECATION")
                        val info = pm.getApplicationInfo(pkg, 0)
                        pm.getApplicationLabel(info).toString()
                    } catch (_: Exception) {
                        null
                    }
                }
            )
        }
    }
}
