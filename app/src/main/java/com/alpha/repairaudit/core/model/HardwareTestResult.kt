package com.alpha.repairaudit.core.model

/** V2 reserved result model; no hardware test collector is included in this milestone. */
data class HardwareTestResult(
    val id: String,
    val sessionId: String,
    val phase: HardwareTestPhase,
    val testName: String,
    val status: HardwareTestStatus,
    val testedAtEpochMillis: Long?,
    val details: String? = null
) {
    init {
        require(id.isNotBlank() && sessionId.isNotBlank() && testName.isNotBlank())
        require(testedAtEpochMillis == null || testedAtEpochMillis >= 0)
        if (status in setOf(HardwareTestStatus.PASSED, HardwareTestStatus.FAILED)) {
            require(testedAtEpochMillis != null)
        }
    }
}
