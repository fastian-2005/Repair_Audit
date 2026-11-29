package com.alpha.repairaudit.platform.device

import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.CapabilityChecker
import com.alpha.repairaudit.core.repository.SessionRepository

data class SessionBaselineResult(
    val observation: DeviceObservation,
    val snapshot: PermissionSnapshot,
    val observationReused: Boolean,
    val snapshotReused: Boolean
)

class SessionBaselineCapturer(
    private val sessions: SessionRepository,
    private val capabilities: CapabilityChecker,
    private val deviceInfo: DeviceInfoSource,
    private val clock: () -> Long
) {
    suspend fun capture(sessionId: String): SessionBaselineResult {
        val session = requireNotNull(sessions.getSession(sessionId)) { "Unknown session $sessionId" }
        check(!session.status.isFinished()) { "Cannot capture a baseline for a finished session" }
        val observationReused = session.deviceObservationId != null
        val observation = if (session.deviceObservationId != null)
            requireNotNull(sessions.getDeviceObservation(session.deviceObservationId))
        else {
            val info = deviceInfo.read()
            val record = DeviceObservation(
                id = "device-$sessionId", sessionId = sessionId,
                manufacturer = info.manufacturer, model = info.model,
                androidVersion = info.androidRelease, apiLevel = info.sdkInt,
                appVersion = info.appVersionName, observedAtEpochMillis = clock())
            sessions.saveDeviceObservation(record)
            record
        }

        val snapshotReused = session.initialPermissionSnapshotId != null
        val snapshot = if (session.initialPermissionSnapshotId != null)
            requireNotNull(sessions.getPermissionSnapshots(sessionId)
                .firstOrNull { it.id == session.initialPermissionSnapshotId })
        else {
            val requests = listOf(
                CapabilityId.USAGE_ACCESS, CapabilityId.POST_NOTIFICATIONS,
                CapabilityId.FOREGROUND_SERVICE_START, CapabilityId.BATTERY_OPTIMIZATION_EXEMPTION,
                CapabilityId.BACKGROUND_EXECUTION, CapabilityId.USB_CONNECTION_OBSERVATION,
                CapabilityId.EXPERIMENTAL_USB_MODE, CapabilityId.PACKAGE_LABEL_LOOKUP
            ).map { CapabilityRequest(it) } + session.configuration.scanTargets.map { target ->
                CapabilityRequest(
                    if (target.type == ScanTargetType.SAF_FOLDER) CapabilityId.SAF_FOLDER_ACCESS
                    else CapabilityId.MEDIASTORE_ACCESS, target.id)
            }
            val record = capabilities.captureSnapshot(sessionId, requests)
            sessions.savePermissionSnapshot(record)
            record
        }
        return SessionBaselineResult(observation, snapshot, observationReused, snapshotReused)
    }

    private fun SessionStatus.isFinished() =
        this == SessionStatus.COMPLETED || this == SessionStatus.FAILED
}
