package com.alpha.repairaudit.fixtures

import com.alpha.repairaudit.core.model.*
import java.security.MessageDigest

/** Generates the two mandated sizes. No randomness or device filesystem access is involved. */
object LargeInventoryFactory {
    fun create(count: Int, scanRunId: String, sessionId: String = RepairAuditFixtures.SESSION_ID,
               targetId: String = RepairAuditFixtures.TARGET_ID): FileScanResult {
        require(count == 5_000 || count == 50_000) { "Supported fixture sizes are 5,000 and 50,000 records" }
        require(scanRunId.isNotBlank() && sessionId.isNotBlank() && targetId.isNotBlank())
        val items = ArrayList<FileScanItem>(count)
        var hashed = 0
        repeat(count) { index ->
            val relative = "folder-${index / 250}/nested-${index / 25 % 10}/document-${index.toString().padStart(5, '0')}.txt"
            // Every 113th file shares a stable digest with another item to exercise duplicate analysis.
            val contentKey = if (index % 226 < 2) "duplicate-${index / 226}" else "fixture-content-$index"
            val unavailable = index % 997 == 0
            val digest = if (unavailable) null else MessageDigest.getInstance("SHA-256")
                .digest(contentKey.toByteArray()).joinToString("") { "%02x".format(it) }
            if (digest != null) hashed++
            val hashStatus = if (unavailable) FileHashStatus.CLOUD_ITEM_OFFLINE else FileHashStatus.SUCCESS
            val access = if (unavailable) FileAccessStatus.CLOUD_ITEM_OFFLINE else FileAccessStatus.READABLE
            items += FileScanItem(
                id = "large-${count}-$index", scanRunId = scanRunId, sessionId = sessionId, targetId = targetId,
                displayName = relative, documentUri = "content://fixture/$relative", mimeType = "text/plain",
                sizeBytes = 1_024L + index, createdAtEpochMillis = RepairAuditFixtures.REFERENCE_TIME - index,
                modifiedAtEpochMillis = RepairAuditFixtures.REFERENCE_TIME - index / 2L,
                sha256 = digest, hashStatus = hashStatus, accessStatus = access,
                scannedAtEpochMillis = RepairAuditFixtures.REFERENCE_TIME,
                operatingMode = OperatingMode.FULL_REPAIR_SESSION, belongsToRepairSession = true,
                classification = if (unavailable) EvidenceClassification.UNAVAILABLE else EvidenceClassification.OBSERVED,
                details = if (unavailable) "Synthetic cloud item offline" else null, providerItemId = "provider-$index"
            )
        }
        val target = TargetScanOutcome(targetId, TargetScanStatus.COMPLETE, count, hashed)
        val run = ScanRun(scanRunId, sessionId, ScanType.FINAL, ScanStatus.COMPLETED,
            RepairAuditFixtures.REFERENCE_TIME - 1, RepairAuditFixtures.REFERENCE_TIME - 1,
            RepairAuditFixtures.REFERENCE_TIME, listOf(targetId), listOf(target), count, hashed)
        return FileScanResult(run, items)
    }
}
