package com.alpha.repairaudit.platform.capability

import com.alpha.repairaudit.core.model.ScanTargetType

enum class MediaAccess { FULL, PARTIAL, DENIED, NOT_DECLARED }

interface PlatformStateReader {
    val sdkInt: Int
    fun usageAccessGranted(): Boolean
    fun notificationsEnabled(): Boolean
    fun batteryOptimizationIgnored(): Boolean
    /** Null when the platform does not expose it (before Android 9). */
    fun backgroundRestricted(): Boolean?
    fun hasPersistedReadGrant(uri: String): Boolean
    fun mediaAccess(type: ScanTargetType): MediaAccess
}
