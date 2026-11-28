package com.alpha.repairaudit.data.local.repository

import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.CapabilityChecker

/** Adapter point for Android permission/API probes. Until a probe is wired, results are explicitly UNAVAILABLE. */
fun interface CapabilityProbe {
    suspend fun inspect(request: CapabilityRequest, checkedAtEpochMillis: Long): CapabilityResult
}

class DefaultCapabilityChecker(
    private val clock: () -> Long,
    private val probe: CapabilityProbe = CapabilityProbe { request, now ->
        CapabilityResult(request.capability, CapabilityStatus.UNAVAILABLE, now, request.targetId,
            "No Android capability probe has been configured.")
    }
) : CapabilityChecker {
    override suspend fun check(request: CapabilityRequest): CapabilityResult = probe.inspect(request, clock()).also {
        require(it.capability == request.capability && it.targetId == request.targetId)
    }
    override suspend fun checkAll(requests: List<CapabilityRequest>) = requests.map { check(it) }
    override suspend fun captureSnapshot(sessionId: String?, requests: List<CapabilityRequest>) =
        PermissionSnapshot("permission-${sessionId ?: "unscoped"}-${clock()}", sessionId, clock(), checkAll(requests))
}
