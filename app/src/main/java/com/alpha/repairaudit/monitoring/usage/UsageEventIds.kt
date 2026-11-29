package com.alpha.repairaudit.monitoring.usage

import com.alpha.repairaudit.core.model.RecordScope
import java.security.MessageDigest

fun usageEventId(
    scope: RecordScope,
    packageName: String,
    className: String?,
    timestampEpochMillis: Long,
    platformType: Int
): String {
    val scopeKey = when (scope) {
        RecordScope.Standby -> "STANDBY"
        is RecordScope.Session -> "SESSION:${scope.sessionId}"
    }
    val material = "$scopeKey|$packageName|${className ?: ""}|$timestampEpochMillis|$platformType"
    val digest = MessageDigest.getInstance("SHA-256").digest(material.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
    return "ue-" + digest.take(32)
}
