package com.alpha.repairaudit.core.model

/** Query scope is explicit: standby history and a particular repair session cannot be mixed accidentally. */
sealed interface RecordScope {
    object Standby : RecordScope
    data class Session(val sessionId: String) : RecordScope {
        init { require(sessionId.isNotBlank()) }
    }
}

/** Actual operating mode. standbyEnabled remains a separate owner preference in DataStore. */
data class OperatingModeState(
    val mode: OperatingMode,
    val sessionId: String?,
    val updatedAtEpochMillis: Long
) {
    init {
        if (mode == OperatingMode.FULL_REPAIR_SESSION) require(!sessionId.isNullOrBlank())
        else require(sessionId == null)
        require(updatedAtEpochMillis >= 0)
    }
}

data class MonitoringHealth(
    val id: String,
    val operatingMode: OperatingMode,
    val sessionId: String?,
    val collector: CollectorType,
    val status: MonitoringStatus,
    val checkedAtEpochMillis: Long,
    val lastSuccessfulCollectionAtEpochMillis: Long?,
    val details: String? = null
) {
    init {
        require(id.isNotBlank())
        require(checkedAtEpochMillis >= 0)
        require(lastSuccessfulCollectionAtEpochMillis == null || lastSuccessfulCollectionAtEpochMillis >= 0)
        if (operatingMode == OperatingMode.INACTIVE) {
            require(sessionId == null && status in setOf(MonitoringStatus.NOT_RUNNING, MonitoringStatus.STOPPED))
        } else {
            validateRecordScope(operatingMode, sessionId != null, sessionId)
        }
    }
}

data class MonitoringGap(
    val id: String,
    val operatingMode: OperatingMode,
    val sessionId: String?,
    val collector: CollectorType,
    /** Last known successful collection or estimated gap start; null when unknown. */
    val startedAtEpochMillis: Long?,
    /** Null when gap is still open or its end is unknown. */
    val endedAtEpochMillis: Long?,
    val detectedAtEpochMillis: Long,
    val reason: GapReason,
    val source: EvidenceSource,
    val recoveryState: GapRecoveryState,
    val intervalKnowledge: GapIntervalKnowledge,
    val details: String? = null
) {
    val belongsToRepairSession: Boolean get() = sessionId != null

    init {
        require(id.isNotBlank())
        validateRecordScope(operatingMode, belongsToRepairSession, sessionId)
        require(detectedAtEpochMillis >= 0)
        require(startedAtEpochMillis == null || startedAtEpochMillis >= 0)
        require(endedAtEpochMillis == null || endedAtEpochMillis >= 0)
        if (startedAtEpochMillis != null && endedAtEpochMillis != null) {
            require(endedAtEpochMillis >= startedAtEpochMillis)
        }
        when (intervalKnowledge) {
            GapIntervalKnowledge.EXACT, GapIntervalKnowledge.ESTIMATED ->
                require(startedAtEpochMillis != null && endedAtEpochMillis != null)
            GapIntervalKnowledge.OPEN_OR_END_UNKNOWN ->
                require(startedAtEpochMillis != null && endedAtEpochMillis == null)
            GapIntervalKnowledge.UNKNOWN ->
                require(startedAtEpochMillis == null && endedAtEpochMillis == null)
        }
    }
}

data class RecoveryOutcome(
    val trigger: RecoveryTrigger,
    val modeState: OperatingModeState,
    val status: MonitoringStatus,
    val attemptedAtEpochMillis: Long,
    val gapIds: List<String>,
    val details: String? = null
) {
    init {
        require(attemptedAtEpochMillis >= 0)
        require(gapIds.all { it.isNotBlank() })
    }
}

sealed interface MonitoringCommandResult {
    data class Success(
        val modeState: OperatingModeState,
        val session: RepairSession? = null
    ) : MonitoringCommandResult

    data class Rejected(
        val reason: MonitoringRejectionReason,
        val missingCapabilities: List<CapabilityId> = emptyList(),
        val message: String? = null
    ) : MonitoringCommandResult
}
