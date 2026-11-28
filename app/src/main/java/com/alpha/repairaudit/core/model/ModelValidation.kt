package com.alpha.repairaudit.core.model

object Sha256Hex {
    const val LENGTH = 64
    private val PATTERN = Regex("^[0-9a-f]{64}$")
    fun isValid(value: String): Boolean = PATTERN.matches(value)
}

internal fun validateRecordScope(
    mode: OperatingMode,
    belongsToRepairSession: Boolean,
    sessionId: String?
) {
    when (mode) {
        OperatingMode.INACTIVE -> throw IllegalArgumentException("INACTIVE cannot produce a persisted monitoring record")
        OperatingMode.LIGHTWEIGHT_STANDBY -> {
            require(!belongsToRepairSession) { "Standby record cannot belong to a repair session" }
            require(sessionId == null) { "Standby record must not have a session ID" }
        }
        OperatingMode.FULL_REPAIR_SESSION -> {
            require(belongsToRepairSession) { "Full-session record must belong to a repair session" }
            require(!sessionId.isNullOrBlank()) { "Full-session record requires a session ID" }
        }
    }
}
