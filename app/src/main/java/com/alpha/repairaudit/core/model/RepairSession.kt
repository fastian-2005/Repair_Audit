package com.alpha.repairaudit.core.model

data class MonitoringConfiguration(
    val watchedApps: List<WatchedApp>,
    val scanTargets: List<ScanTarget>,
    /** Null means no periodic scan interval has been configured. */
    val periodicScanIntervalMinutes: Long?,
    /** Preference value captured when this session starts; current preference is checked again at end. */
    val standbyEnabledBeforeSession: Boolean
) {
    init {
        require(watchedApps.map { it.packageName }.distinct().size == watchedApps.size)
        require(scanTargets.map { it.id }.distinct().size == scanTargets.size)
        require(periodicScanIntervalMinutes == null || periodicScanIntervalMinutes > 0)
    }
}

data class RepairSession(
    val id: String,
    val status: SessionStatus,
    val createdAtEpochMillis: Long,
    /** Monitoring start after a complete baseline; null while the session is PREPARING. */
    val startedAtEpochMillis: Long?,
    /** Set only when terminal processing finishes. */
    val endedAtEpochMillis: Long?,
    val configuration: MonitoringConfiguration,
    val deviceObservationId: String? = null,
    val initialPermissionSnapshotId: String? = null,
    val baselineScanId: String? = null,
    val finalScanId: String? = null,
    val reportId: String? = null,
    val failureReason: String? = null,
    /** Owner request to stop ongoing collection; not proof of physical return. */
    val finalScanRequestedAtEpochMillis: Long? = null,
    /** Set only when the owner explicitly accepted a PARTIAL baseline; null otherwise. Immutable once set. */
    val partialBaselineAcceptedAtEpochMillis: Long? = null
) {
    init {
        require(id.isNotBlank())
        require(createdAtEpochMillis >= 0)
        require(partialBaselineAcceptedAtEpochMillis == null || partialBaselineAcceptedAtEpochMillis >= createdAtEpochMillis)
        if (partialBaselineAcceptedAtEpochMillis != null) require(!baselineScanId.isNullOrBlank())
        require(startedAtEpochMillis == null || startedAtEpochMillis >= createdAtEpochMillis)
        require(endedAtEpochMillis == null || endedAtEpochMillis >= (startedAtEpochMillis ?: createdAtEpochMillis))
        if (status in setOf(SessionStatus.READY, SessionStatus.ACTIVE, SessionStatus.INTERRUPTED,
                SessionStatus.AWAITING_FINAL_SCAN, SessionStatus.COMPLETED)) {
            require(startedAtEpochMillis != null)
        }
        if (status in setOf(SessionStatus.READY, SessionStatus.ACTIVE,
                SessionStatus.AWAITING_FINAL_SCAN, SessionStatus.COMPLETED)) {
            require(!baselineScanId.isNullOrBlank())
        }
        if (status in setOf(SessionStatus.AWAITING_FINAL_SCAN, SessionStatus.COMPLETED)) {
            require(finalScanRequestedAtEpochMillis != null)
        }
        require(finalScanRequestedAtEpochMillis == null ||
            (startedAtEpochMillis != null && finalScanRequestedAtEpochMillis >= startedAtEpochMillis))
        require(endedAtEpochMillis == null || finalScanRequestedAtEpochMillis == null ||
            endedAtEpochMillis >= finalScanRequestedAtEpochMillis)
        if (status == SessionStatus.COMPLETED) {
            require(endedAtEpochMillis != null && !baselineScanId.isNullOrBlank() &&
                !finalScanId.isNullOrBlank() && !reportId.isNullOrBlank())
        }
        if (status == SessionStatus.FAILED) require(!failureReason.isNullOrBlank())
        if (status != SessionStatus.FAILED) require(failureReason == null)
        if (status !in setOf(SessionStatus.COMPLETED, SessionStatus.FAILED)) require(endedAtEpochMillis == null)
    }
}

data class StartRepairSessionRequest(
    val watchedApps: List<WatchedApp>,
    val scanTargets: List<ScanTarget>,
    val periodicScanIntervalMinutes: Long? = null
) {
    init {
        require(watchedApps.map { it.packageName }.distinct().size == watchedApps.size)
        require(scanTargets.map { it.id }.distinct().size == scanTargets.size)
        require(periodicScanIntervalMinutes == null || periodicScanIntervalMinutes > 0)
    }
}
