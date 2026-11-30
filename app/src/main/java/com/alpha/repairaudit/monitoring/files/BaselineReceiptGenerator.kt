package com.alpha.repairaudit.monitoring.files

import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.EvidenceRecord
import com.alpha.repairaudit.core.model.EvidenceSource
import com.alpha.repairaudit.core.model.EvidenceType
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.FileScanItem
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.RecordReference
import com.alpha.repairaudit.core.model.RecordScope
import com.alpha.repairaudit.core.model.ReportCoverage
import com.alpha.repairaudit.core.model.ScanRun
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.SourceRecordType
import com.alpha.repairaudit.core.model.TargetScanStatus
import com.alpha.repairaudit.core.model.TargetAccessCoverage
import com.alpha.repairaudit.core.repository.EvidenceRepository
import com.alpha.repairaudit.core.repository.FileInventoryRepository
import com.alpha.repairaudit.core.repository.SessionRepository
import java.security.MessageDigest

/**
 * Per-target breakdown in the file/media portion of a baseline receipt (B6.8).
 */
data class BaselineReceiptTargetSummary(
    val targetId: String,
    val targetType: ScanTargetType,
    val displayName: String,
    val uri: String?,
    val scanStatus: TargetScanStatus,
    val enumeratedCount: Int,
    val hashedCount: Int,
    val failedOrUnavailableCount: Int,
    val details: String?
)

/**
 * Per-file entry included in the baseline receipt's inventory (B6.8).
 */
data class BaselineReceiptInventoryEntry(
    val itemId: String,
    val targetId: String,
    val displayName: String?,
    val documentUri: String?,
    val mimeType: String?,
    val sizeBytes: Long?,
    val createdAtEpochMillis: Long?,
    val modifiedAtEpochMillis: Long?,
    val sha256: String?,
    val hashStatus: FileHashStatus,
    val accessStatus: FileAccessStatus,
    val classification: EvidenceClassification,
    val providerItemId: String?,
    val details: String?,
    val relativePath: String? = null,
    val location: String? = null
)

/**
 * File and media portion of a session's baseline receipt (B6.8), ready for display,
 * JSON export, and coordination with Member A's [EvidenceRepository] and report pipeline.
 */
data class BaselineFileMediaReceipt(
    val receiptId: String,
    val sessionId: String,
    val scanRunId: String,
    val scanRequestedAtEpochMillis: Long,
    val scanStartedAtEpochMillis: Long?,
    val scanEndedAtEpochMillis: Long?,
    val generatedAtEpochMillis: Long,
    val selectedMonitoringScope: List<ScanTarget>,
    val targetSummaries: List<BaselineReceiptTargetSummary>,
    val totalDiscoveredCount: Int,
    val totalHashedCount: Int,
    val failedOrUnavailableCount: Int,
    val hashStatusBreakdown: Map<FileHashStatus, Int>,
    val fileInventory: List<BaselineReceiptInventoryEntry>,
    val scanCoverage: ReportCoverage,
    val coverageLimitations: List<String>,
    val partialBaselineConfirmedByOwner: Boolean,
    val receiptDigestSha256: String,
    val evidenceRecordId: String? = null
) {
    /**
     * Serializes the baseline receipt into canonical JSON for inspection, export, or
     * Member A's cryptographic sealing pipeline.
     */
    fun toCanonicalJson(): String = buildString {
        append("{\n")
        appendField("receiptId", receiptId)
        appendField("sessionId", sessionId)
        appendField("scanRunId", scanRunId)
        appendRawField("scanRequestedAtEpochMillis", scanRequestedAtEpochMillis.toString())
        appendRawField("scanStartedAtEpochMillis", scanStartedAtEpochMillis?.toString() ?: "null")
        appendRawField("scanEndedAtEpochMillis", scanEndedAtEpochMillis?.toString() ?: "null")
        appendRawField("generatedAtEpochMillis", generatedAtEpochMillis.toString())
        appendField("scanCoverage", scanCoverage.name)
        appendRawField("partialBaselineConfirmedByOwner", partialBaselineConfirmedByOwner.toString())
        appendRawField("totalDiscoveredCount", totalDiscoveredCount.toString())
        appendRawField("totalHashedCount", totalHashedCount.toString())
        appendRawField("failedOrUnavailableCount", failedOrUnavailableCount.toString())
        appendField("receiptDigestSha256", receiptDigestSha256)
        appendNullableField("evidenceRecordId", evidenceRecordId)

        append("  \"selectedMonitoringScope\": [")
        if (selectedMonitoringScope.isNotEmpty()) append('\n')
        selectedMonitoringScope.forEachIndexed { idx, target ->
            append("    {")
            append("\"id\": ").append(jsonString(target.id)).append(", ")
            append("\"type\": ").append(jsonString(target.type.name)).append(", ")
            append("\"displayName\": ").append(jsonString(target.displayName)).append(", ")
            append("\"uri\": ").append(jsonNullableString(target.uri))
            append("}")
            if (idx < selectedMonitoringScope.lastIndex) append(',')
            append('\n')
        }
        append(if (selectedMonitoringScope.isNotEmpty()) "  ],\n" else "],\n")

        append("  \"targetSummaries\": [")
        if (targetSummaries.isNotEmpty()) append('\n')
        targetSummaries.forEachIndexed { idx, summary ->
            append("    {")
            append("\"targetId\": ").append(jsonString(summary.targetId)).append(", ")
            append("\"targetType\": ").append(jsonString(summary.targetType.name)).append(", ")
            append("\"displayName\": ").append(jsonString(summary.displayName)).append(", ")
            append("\"uri\": ").append(jsonNullableString(summary.uri)).append(", ")
            append("\"scanStatus\": ").append(jsonString(summary.scanStatus.name)).append(", ")
            append("\"enumeratedCount\": ").append(summary.enumeratedCount).append(", ")
            append("\"hashedCount\": ").append(summary.hashedCount).append(", ")
            append("\"failedOrUnavailableCount\": ").append(summary.failedOrUnavailableCount).append(", ")
            append("\"details\": ").append(jsonNullableString(summary.details))
            append("}")
            if (idx < targetSummaries.lastIndex) append(',')
            append('\n')
        }
        append(if (targetSummaries.isNotEmpty()) "  ],\n" else "],\n")

        val nonZeroBreakdown = FileHashStatus.entries.mapNotNull { status ->
            val count = hashStatusBreakdown[status] ?: 0
            if (count > 0) status to count else null
        }
        append("  \"hashStatusBreakdown\": {")
        nonZeroBreakdown.forEachIndexed { idx, (status, count) ->
            append(jsonString(status.name)).append(": ").append(count)
            if (idx < nonZeroBreakdown.lastIndex) append(", ")
        }
        append("},\n")

        append("  \"coverageLimitations\": [")
        coverageLimitations.forEachIndexed { idx, limitation ->
            append(jsonString(limitation))
            if (idx < coverageLimitations.lastIndex) append(", ")
        }
        append("],\n")

        append("  \"fileInventory\": [")
        if (fileInventory.isNotEmpty()) append('\n')
        fileInventory.forEachIndexed { idx, entry ->
            append("    {")
            append("\"itemId\": ").append(jsonString(entry.itemId)).append(", ")
            append("\"targetId\": ").append(jsonString(entry.targetId)).append(", ")
            append("\"displayName\": ").append(jsonNullableString(entry.displayName)).append(", ")
            append("\"documentUri\": ").append(jsonNullableString(entry.documentUri)).append(", ")
            append("\"mimeType\": ").append(jsonNullableString(entry.mimeType)).append(", ")
            append("\"sizeBytes\": ").append(entry.sizeBytes?.toString() ?: "null").append(", ")
            append("\"createdAtEpochMillis\": ").append(entry.createdAtEpochMillis?.toString() ?: "null").append(", ")
            append("\"modifiedAtEpochMillis\": ").append(entry.modifiedAtEpochMillis?.toString() ?: "null").append(", ")
            append("\"sha256\": ").append(jsonNullableString(entry.sha256)).append(", ")
            append("\"hashStatus\": ").append(jsonString(entry.hashStatus.name)).append(", ")
            append("\"accessStatus\": ").append(jsonString(entry.accessStatus.name)).append(", ")
            append("\"classification\": ").append(jsonString(entry.classification.name)).append(", ")
            append("\"providerItemId\": ").append(jsonNullableString(entry.providerItemId)).append(", ")
            append("\"relativePath\": ").append(jsonNullableString(entry.relativePath)).append(", ")
            append("\"location\": ").append(jsonNullableString(entry.location)).append(", ")
            append("\"details\": ").append(jsonNullableString(entry.details))
            append("}")
            if (idx < fileInventory.lastIndex) append(',')
            append('\n')
        }
        append(if (fileInventory.isNotEmpty()) "  ]\n" else "]\n")
        append("}")
    }

    private fun StringBuilder.appendField(key: String, value: String) {
        append("  ").append(jsonString(key)).append(": ").append(jsonString(value)).append(",\n")
    }

    private fun StringBuilder.appendNullableField(key: String, value: String?) {
        append("  ").append(jsonString(key)).append(": ").append(jsonNullableString(value)).append(",\n")
    }

    private fun StringBuilder.appendRawField(key: String, rawValue: String) {
        append("  ").append(jsonString(key)).append(": ").append(rawValue).append(",\n")
    }

    private fun jsonNullableString(value: String?): String =
        if (value == null) "null" else jsonString(value)

    private fun jsonString(value: String): String = buildString {
        append('"')
        value.forEach { ch ->
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) {
                    append("\\u%04x".format(ch.code))
                } else {
                    append(ch)
                }
            }
        }
        append('"')
    }
}

/**
 * Generates the file/media portion of a session's baseline receipt (B6.8) from Member A's
 * [SessionRepository], [FileInventoryRepository], and [EvidenceRepository].
 */
class BaselineReceiptGenerator(
    private val sessionRepository: SessionRepository,
    private val inventoryRepository: FileInventoryRepository,
    private val evidenceRepository: EvidenceRepository,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {

    /**
     * Generates (and optionally persists as an immutable [EvidenceRecord] in [EvidenceRepository])
     * the file/media baseline receipt for [sessionId].
     *
     * Returns `null` if the session or a terminal baseline scan does not yet exist.
     */
    suspend fun generate(
        sessionId: String,
        persistEvidence: Boolean = true
    ): BaselineFileMediaReceipt? {
        val session = sessionRepository.getSession(sessionId) ?: return null
        val baselineRun = resolveLatestTerminalBaseline(sessionId) ?: return null
        val items = inventoryRepository.getFileItems(baselineRun.id)
        val existingEvidence = evidenceRepository.getEvidence(RecordScope.Session(sessionId))
        val partialConfirmed = existingEvidence.any {
            it.details[KEY_PARTIAL_CONFIRMED] == "true" &&
                it.sourceReference == RecordReference(SourceRecordType.SCAN_RUN, baselineRun.id)
        }

        val generatedAt = clock()
        var receipt = buildReceipt(
            sessionTargets = session.configuration.scanTargets,
            baselineRun = baselineRun,
            items = items,
            generatedAtEpochMillis = generatedAt,
            partialBaselineConfirmedByOwner = partialConfirmed,
            evidenceRecordId = null
        )

        if (persistEvidence) {
            val evidenceId = receiptEvidenceId(baselineRun.id)
            val prior = evidenceRepository.getEvidenceById(evidenceId)
            if (prior == null) {
                val record = createEvidenceRecord(
                    recordId = evidenceId,
                    receipt = receipt,
                    items = items,
                    isPartialConfirmation = false
                )
                evidenceRepository.saveEvidence(listOf(record))
            }
            receipt = receipt.copy(evidenceRecordId = evidenceId)
        }

        return receipt
    }

    /**
     * Records the owner's authorization to retry an incomplete baseline in Member A's
     * [EvidenceRepository], guaranteeing that the partial run remains marked [ReportCoverage.PARTIAL].
     */
    suspend fun recordPartialBaselineConfirmation(
        sessionId: String,
        baselineScanRunId: String,
        limitations: List<String>
    ): EvidenceRecord? {
        val scanRun = inventoryRepository.getScanRun(baselineScanRunId) ?: return null
        if (scanRun.sessionId != sessionId) return null

        val items = inventoryRepository.getFileItems(baselineScanRunId)
        val session = sessionRepository.getSession(sessionId) ?: return null
        val confirmationId = partialConfirmationEvidenceId(baselineScanRunId)
        val existing = evidenceRepository.getEvidenceById(confirmationId)
        if (existing != null) return existing

        val receipt = buildReceipt(
            sessionTargets = session.configuration.scanTargets,
            baselineRun = scanRun,
            items = items,
            generatedAtEpochMillis = clock(),
            partialBaselineConfirmedByOwner = true,
            evidenceRecordId = confirmationId
        ).let { built ->
            if (limitations.isNotEmpty()) {
                built.copy(
                    coverageLimitations = (built.coverageLimitations + limitations).distinct()
                )
            } else {
                built
            }
        }

        val record = createEvidenceRecord(
            recordId = confirmationId,
            receipt = receipt,
            items = items,
            isPartialConfirmation = true
        )
        evidenceRepository.saveEvidence(listOf(record))
        return record
    }

    private suspend fun resolveLatestTerminalBaseline(sessionId: String): ScanRun? {
        val session = sessionRepository.getSession(sessionId)
        val baselineId = session?.baselineScanId
        if (!baselineId.isNullOrBlank()) {
            val explicit = inventoryRepository.getScanRun(baselineId)
            if (explicit != null && explicit.endedAtEpochMillis != null) {
                return explicit
            }
        }
        return inventoryRepository.getScans(sessionId)
            .filter { it.type == ScanType.BASELINE && it.endedAtEpochMillis != null }
            .maxByOrNull { it.requestedAtEpochMillis }
    }

    private fun createEvidenceRecord(
        recordId: String,
        receipt: BaselineFileMediaReceipt,
        items: List<FileScanItem>,
        isPartialConfirmation: Boolean
    ): EvidenceRecord {
        val classification = when (receipt.scanCoverage) {
            ReportCoverage.COMPLETE_SELECTED_SCOPE -> EvidenceClassification.OBSERVED
            ReportCoverage.PARTIAL ->
                if (receipt.totalHashedCount > 0) EvidenceClassification.OBSERVED else EvidenceClassification.UNAVAILABLE
            ReportCoverage.UNAVAILABLE -> EvidenceClassification.UNAVAILABLE
        }
        val details = buildMap {
            put("receiptId", receipt.receiptId)
            put("receiptSha256", receipt.receiptDigestSha256)
            put(KEY_REPORT_COVERAGE, receipt.scanCoverage.name)
            put("totalDiscovered", receipt.totalDiscoveredCount.toString())
            put("totalHashed", receipt.totalHashedCount.toString())
            put("failedOrUnavailable", receipt.failedOrUnavailableCount.toString())
            put("targetCount", receipt.selectedMonitoringScope.size.toString())
            if (isPartialConfirmation || receipt.partialBaselineConfirmedByOwner) {
                put(KEY_PARTIAL_CONFIRMED, "true")
            }
            if (receipt.coverageLimitations.isNotEmpty()) {
                put("limitations", receipt.coverageLimitations.take(5).joinToString(" | "))
            }
        }
        return EvidenceRecord(
            id = recordId,
            sessionId = receipt.sessionId,
            eventAtEpochMillis = receipt.scanEndedAtEpochMillis ?: receipt.scanRequestedAtEpochMillis,
            collectedAtEpochMillis = receipt.generatedAtEpochMillis,
            source = EvidenceSource.FILE_SCANNER,
            type = EvidenceType.FILE_SCAN,
            operatingMode = OperatingMode.FULL_REPAIR_SESSION,
            belongsToRepairSession = true,
            classification = classification,
            sourceReference = RecordReference(SourceRecordType.SCAN_RUN, receipt.scanRunId),
            supportingReferences = items.take(50).map { RecordReference(SourceRecordType.FILE_ITEM, it.id) },
            details = details
        )
    }

    companion object {
        const val KEY_PARTIAL_CONFIRMED = "partialBaselineConfirmedByOwner"
        const val KEY_REPORT_COVERAGE = "reportCoverage"

        fun receiptEvidenceId(scanRunId: String): String =
            "evidence-baseline-receipt-$scanRunId"

        fun partialConfirmationEvidenceId(scanRunId: String): String =
            "evidence-partial-confirm-$scanRunId"

        /**
         * Pure builder constructing a [BaselineFileMediaReceipt] from already-fetched
         * session scope, [ScanRun], and [FileScanItem] inventory.
         */
        fun buildReceipt(
            sessionTargets: List<ScanTarget>,
            baselineRun: ScanRun,
            items: List<FileScanItem>,
            generatedAtEpochMillis: Long,
            partialBaselineConfirmedByOwner: Boolean = false,
            evidenceRecordId: String? = null
        ): BaselineFileMediaReceipt {
            val itemsByTarget = items.groupBy { it.targetId }
            val outcomeByTarget = baselineRun.targetOutcomes.associateBy { it.targetId }

            val targetSummaries = sessionTargets.map { target ->
                val outcome = outcomeByTarget[target.id]
                val targetItems = itemsByTarget[target.id].orEmpty()
                val enumerated = outcome?.enumeratedCount ?: targetItems.size
                val hashed = outcome?.hashedCount ?: targetItems.count { it.hashStatus == FileHashStatus.SUCCESS }
                val failed = targetItems.count { it.hashStatus != FileHashStatus.SUCCESS }
                BaselineReceiptTargetSummary(
                    targetId = target.id,
                    targetType = target.type,
                    displayName = target.displayName,
                    uri = target.uri,
                    scanStatus = outcome?.status ?: TargetScanStatus.UNAVAILABLE,
                    enumeratedCount = enumerated,
                    hashedCount = hashed,
                    failedOrUnavailableCount = failed,
                    details = outcome?.details
                )
            }

            val orderedItems = items.sortedBy { it.id }
            val targetTypes = sessionTargets.associate { it.id to it.type }
            val uniqueItems = orderedItems.distinctBy { item ->
                physicalIdentityKey(item, targetTypes) ?: "item:${item.id}"
            }
            val inventoryEntries = orderedItems.map { item ->
                BaselineReceiptInventoryEntry(
                    itemId = item.id,
                    targetId = item.targetId,
                    displayName = item.displayName,
                    documentUri = item.documentUri,
                    mimeType = item.mimeType,
                    sizeBytes = item.sizeBytes,
                    createdAtEpochMillis = item.createdAtEpochMillis,
                    modifiedAtEpochMillis = item.modifiedAtEpochMillis,
                    sha256 = item.sha256,
                    hashStatus = item.hashStatus,
                    accessStatus = item.accessStatus,
                    classification = item.classification,
                    providerItemId = item.providerItemId,
                    details = item.details,
                    relativePath = item.relativePath,
                    location = item.location
                )
            }

            val failedItemsCount = uniqueItems.count { it.hashStatus != FileHashStatus.SUCCESS }
            val hashBreakdown = uniqueItems.groupingBy { it.hashStatus }.eachCount()

            val coverage = resolveCoverage(
                baselineRun = baselineRun,
                items = orderedItems,
                partialBaselineConfirmedByOwner = partialBaselineConfirmedByOwner
            )

            val limitations = buildList {
                if (baselineRun.status != ScanStatus.COMPLETED && !baselineRun.details.isNullOrBlank()) {
                    add(baselineRun.details)
                }
                targetSummaries.filter {
                    it.scanStatus != TargetScanStatus.COMPLETE || !it.details.isNullOrBlank()
                }.forEach { ts ->
                    add("${ts.displayName} (${ts.scanStatus.name}): ${ts.details ?: "Target enumeration incomplete"}")
                }
                baselineRun.targetOutcomes.filter { it.accessCoverage == TargetAccessCoverage.UNKNOWN }.forEach { outcome ->
                    val targetName = sessionTargets.firstOrNull { it.id == outcome.targetId }?.displayName ?: outcome.targetId
                    add("$targetName: historical access coverage is UNKNOWN; enumeration completion does not prove full selected-scope access.")
                }
                if (failedItemsCount > 0) {
                    add("$failedItemsCount discovered file(s) could not be SHA-256 hashed (e.g., offline cloud item, permission denied, or read error).")
                }
                if (uniqueItems.size < orderedItems.size) {
                    add("${orderedItems.size - uniqueItems.size} repeated provider representation(s) were deduplicated in aggregate counts; per-target inventory records are retained.")
                }
                if (partialBaselineConfirmedByOwner && coverage == ReportCoverage.PARTIAL) {
                    add("Owner acknowledged the incomplete baseline and authorized a retry; monitoring did not activate and this run remains PARTIAL.")
                }
            }.distinct()

            val digest = computeCanonicalDigest(
                sessionId = baselineRun.sessionId,
                scanRun = baselineRun,
                scope = sessionTargets,
                coverage = coverage,
                inventory = inventoryEntries
            )

            return BaselineFileMediaReceipt(
                receiptId = "receipt-baseline-${baselineRun.sessionId}-${baselineRun.id}",
                sessionId = baselineRun.sessionId,
                scanRunId = baselineRun.id,
                scanRequestedAtEpochMillis = baselineRun.requestedAtEpochMillis,
                scanStartedAtEpochMillis = baselineRun.startedAtEpochMillis,
                scanEndedAtEpochMillis = baselineRun.endedAtEpochMillis,
                generatedAtEpochMillis = generatedAtEpochMillis,
                selectedMonitoringScope = sessionTargets,
                targetSummaries = targetSummaries,
                totalDiscoveredCount = uniqueItems.size,
                totalHashedCount = uniqueItems.count { it.hashStatus == FileHashStatus.SUCCESS },
                failedOrUnavailableCount = failedItemsCount,
                hashStatusBreakdown = hashBreakdown,
                fileInventory = inventoryEntries,
                scanCoverage = coverage,
                coverageLimitations = limitations,
                partialBaselineConfirmedByOwner = partialBaselineConfirmedByOwner,
                receiptDigestSha256 = digest,
                evidenceRecordId = evidenceRecordId
            )
        }

        fun resolveCoverage(
            baselineRun: ScanRun,
            items: List<FileScanItem>,
            partialBaselineConfirmedByOwner: Boolean = false
        ): ReportCoverage {
            val allUnavailableOrFailed = baselineRun.targetOutcomes.isNotEmpty() &&
                baselineRun.targetOutcomes.all {
                    it.status == TargetScanStatus.UNAVAILABLE || it.status == TargetScanStatus.FAILED
                }
            if ((baselineRun.status == ScanStatus.FAILED || allUnavailableOrFailed) && items.isEmpty()) {
                return ReportCoverage.UNAVAILABLE
            }
            val anyTargetIncomplete = baselineRun.targetOutcomes.any { it.status != TargetScanStatus.COMPLETE }
            val anyTargetAccessPartial = baselineRun.targetOutcomes.any {
                it.accessCoverage == TargetAccessCoverage.PARTIAL ||
                    it.accessCoverage == TargetAccessCoverage.UNAVAILABLE ||
                    it.accessCoverage == TargetAccessCoverage.UNKNOWN
            }
            val anyHashFailure = items.any { it.hashStatus != FileHashStatus.SUCCESS }
            return if (
                baselineRun.status == ScanStatus.COMPLETED &&
                !anyTargetIncomplete &&
                !anyTargetAccessPartial &&
                !anyHashFailure &&
                !partialBaselineConfirmedByOwner
            ) {
                ReportCoverage.COMPLETE_SELECTED_SCOPE
            } else {
                ReportCoverage.PARTIAL
            }
        }

        private fun computeCanonicalDigest(
            sessionId: String,
            scanRun: ScanRun,
            scope: List<ScanTarget>,
            coverage: ReportCoverage,
            inventory: List<BaselineReceiptInventoryEntry>
        ): String {
            val canonical = buildString {
                append("session=").append(sessionId).append('\n')
                append("scanRun=").append(scanRun.id).append('\n')
                append("requested=").append(scanRun.requestedAtEpochMillis).append('\n')
                append("started=").append(scanRun.startedAtEpochMillis).append('\n')
                append("ended=").append(scanRun.endedAtEpochMillis).append('\n')
                append("coverage=").append(coverage.name).append('\n')
                scope.sortedBy { it.id }.forEach { t ->
                    append("target=").append(t.id).append('|').append(t.type.name)
                        .append('|').append(t.displayName).append('|').append(t.uri ?: "").append('\n')
                }
                inventory.forEach { entry ->
                    append("item=").append(entry.itemId)
                        .append('|').append(entry.targetId)
                        .append('|').append(entry.documentUri ?: "")
                        .append('|').append(entry.sizeBytes ?: "")
                        .append('|').append(entry.hashStatus.name)
                        .append('|').append(entry.sha256 ?: "")
                        .append('\n')
                }
            }
            val bytes = MessageDigest.getInstance("SHA-256")
                .digest(canonical.toByteArray(Charsets.UTF_8))
            return bytes.joinToString("") { "%02x".format(it) }
        }

        private fun physicalIdentityKey(
            item: FileScanItem,
            targetTypes: Map<String, ScanTargetType>
        ): String? {
            val authority = item.documentUri
                ?.substringAfter("://")
                ?.substringBefore('/')
                ?.lowercase()
            if (!item.providerItemId.isNullOrBlank()) {
                val namespace = when (targetTypes[item.targetId]) {
                    ScanTargetType.MEDIASTORE_IMAGES,
                    ScanTargetType.MEDIASTORE_VIDEO,
                    ScanTargetType.MEDIASTORE_AUDIO -> "mediastore:${item.targetId}"
                    else -> "provider:${authority ?: "unknown"}"
                }
                return "$namespace:${item.providerItemId}"
            }
            return item.documentUri?.takeIf { it.isNotBlank() }?.let { "uri:$it" }
        }
    }
}
