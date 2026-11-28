package com.alpha.repairaudit.core.model

/** Basic device/app baseline captured for a full repair session. */
data class DeviceObservation(
    val id: String,
    val sessionId: String,
    val manufacturer: String?,
    val model: String?,
    val androidVersion: String?,
    val apiLevel: Int?,
    val appVersion: String?,
    val observedAtEpochMillis: Long
) {
    init {
        require(id.isNotBlank() && sessionId.isNotBlank())
        require(apiLevel == null || apiLevel > 0)
        require(observedAtEpochMillis >= 0)
    }
}
