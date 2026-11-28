package com.alpha.repairaudit.core.repository

import com.alpha.repairaudit.core.model.*

/** Missing/denied capabilities are returned as explicit statuses, not expected exceptions. */
interface CapabilityChecker {
    suspend fun check(request: CapabilityRequest): CapabilityResult
    suspend fun checkAll(requests: List<CapabilityRequest>): List<CapabilityResult>
    suspend fun captureSnapshot(sessionId: String?, requests: List<CapabilityRequest>): PermissionSnapshot
}
