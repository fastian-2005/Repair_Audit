package com.alpha.repairaudit.core.model

data class CapabilityRequest(val capability: CapabilityId, val targetId: String? = null) {
    init { require(targetId == null || targetId.isNotBlank()) }
}

data class CapabilityResult(
    val capability: CapabilityId,
    val status: CapabilityStatus,
    val checkedAtEpochMillis: Long,
    val targetId: String? = null,
    val details: String? = null,
    val source: EvidenceSource = EvidenceSource.CAPABILITY_CHECK
) {
    init { require(checkedAtEpochMillis >= 0); require(targetId == null || targetId.isNotBlank()) }
}

data class PermissionSnapshot(
    val id: String,
    val sessionId: String?,
    val capturedAtEpochMillis: Long,
    val results: List<CapabilityResult>
) {
    init {
        require(id.isNotBlank() && (sessionId == null || sessionId.isNotBlank()))
        require(capturedAtEpochMillis >= 0)
        require(results.map { it.capability to it.targetId }.distinct().size == results.size)
    }

    fun resultOf(capability: CapabilityId, targetId: String? = null): CapabilityResult? =
        results.firstOrNull { it.capability == capability && it.targetId == targetId }
}
