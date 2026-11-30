package com.alpha.repairaudit.core.analysis

import com.alpha.repairaudit.core.model.*
import java.security.MessageDigest

/**
 * Conservative comparison of two completed selected-scope inventories. This reports inferred
 * differences only; it never attributes an action to a person or invents an exact change time.
 */
class FileComparisonEngine(private val idPrefix: String = "file-diff") {
    fun compare(baseline: FileScanResult, comparison: FileScanResult, comparedAtEpochMillis: Long): List<FileChangeFinding> {
        require(comparedAtEpochMillis >= 0)
        require(baseline.run.sessionId == comparison.run.sessionId) { "Scans must belong to the same session" }
        require(baseline.run.type == ScanType.BASELINE) { "First scan must be BASELINE" }
        require(comparison.run.type != ScanType.BASELINE) { "Second scan must be PERIODIC, RECOVERY or FINAL" }
        require(baseline.run.targetIds.toSet() == comparison.run.targetIds.toSet()) { "Scans must cover the same selected targets" }
        val sessionId = baseline.run.sessionId
        val output = mutableListOf<FileChangeFinding>()

        baseline.run.targetIds.forEach { targetId ->
            val oldOutcome = baseline.run.targetOutcomes.single { it.targetId == targetId }
            val newOutcome = comparison.run.targetOutcomes.single { it.targetId == targetId }
            val oldItems = baseline.items.filter { it.targetId == targetId }
            val newItems = comparison.items.filter { it.targetId == targetId }
            val targetComplete = baseline.run.status in setOf(ScanStatus.COMPLETED, ScanStatus.PARTIAL) &&
                comparison.run.status in setOf(ScanStatus.COMPLETED, ScanStatus.PARTIAL) &&
                oldOutcome.status == TargetScanStatus.COMPLETE && newOutcome.status == TargetScanStatus.COMPLETE
            if (!targetComplete) {
                output += unavailable(sessionId, baseline.run.id, comparison.run.id, oldItems.map { it.id },
                    newItems.map { it.id }, comparedAtEpochMillis,
                    "Target '$targetId' was not completely enumerated in both scans; additions/removals cannot be concluded.")
                return@forEach
            }

            val unidentifiedOld = oldItems.filter { identityKey(it) == null }
            val unidentifiedNew = newItems.filter { identityKey(it) == null }
            if (unidentifiedOld.isNotEmpty() || unidentifiedNew.isNotEmpty()) {
                output += unavailable(sessionId, baseline.run.id, comparison.run.id, unidentifiedOld.map { it.id },
                    unidentifiedNew.map { it.id }, comparedAtEpochMillis,
                    "Some items have neither a stable document URI nor a provider item ID; they cannot be compared safely.")
            }
            val oldByIdentity = oldItems.mapNotNull { item -> identityKey(item)?.let { it to item } }.groupBy({ it.first }, { it.second })
            val newByIdentity = newItems.mapNotNull { item -> identityKey(item)?.let { it to item } }.groupBy({ it.first }, { it.second })
            val identityCollisions = (oldByIdentity.values + newByIdentity.values).filter { it.size > 1 }.flatten()
            if (identityCollisions.isNotEmpty()) {
                output += unavailable(sessionId, baseline.run.id, comparison.run.id,
                    identityCollisions.filter { it.scanRunId == baseline.run.id }.map { it.id },
                    identityCollisions.filter { it.scanRunId == comparison.run.id }.map { it.id },
                    comparedAtEpochMillis, "One or more items have ambiguous provider identities; these items were not compared.")
            }
            val old = oldByIdentity.filterValues { it.size == 1 }.mapValues { it.value.single() }
            val new = newByIdentity.filterValues { it.size == 1 }.mapValues { it.value.single() }
            val sharedKeys = old.keys intersect new.keys
            sharedKeys.forEach { key ->
                val before = old.getValue(key); val after = new.getValue(key)
                if (before.sha256 == null || after.sha256 == null ||
                    before.hashStatus != FileHashStatus.SUCCESS || after.hashStatus != FileHashStatus.SUCCESS ||
                    before.accessStatus != FileAccessStatus.READABLE || after.accessStatus != FileAccessStatus.READABLE) {
                    output += unavailable(sessionId, baseline.run.id, comparison.run.id,
                        listOf(before.id), listOf(after.id), comparedAtEpochMillis,
                        "Hash/access status prevents reliable content comparison; this is not classified as MODIFIED.")
                } else if (before.sha256 != after.sha256) {
                    output += finding(sessionId, FileChangeType.MODIFIED, baseline.run.id, comparison.run.id,
                        listOf(before.id), listOf(after.id), comparedAtEpochMillis,
                        "SHA-256 differs for the same provider identity; inferred content change.")
                }
            }

            val removed = (old.keys - new.keys).map { old.getValue(it) }.toMutableList()
            val added = (new.keys - old.keys).map { new.getValue(it) }.toMutableList()
            // A move is only a candidate when one removed and one added readable file have the same
            // successful content digest and compatible size/MIME metadata.
            val moved = mutableListOf<Pair<FileScanItem, FileScanItem>>()
            removed.filter { it.accessStatus == FileAccessStatus.READABLE && it.sha256 != null && it.hashStatus == FileHashStatus.SUCCESS }
                .groupBy { it.sha256 }.forEach { (digest, oldGroup) ->
                    val newGroup = added.filter { it.accessStatus == FileAccessStatus.READABLE && it.sha256 == digest &&
                        it.hashStatus == FileHashStatus.SUCCESS && it.sizeBytes == oldGroup.singleOrNull()?.sizeBytes &&
                        it.mimeType == oldGroup.singleOrNull()?.mimeType }
                    if (oldGroup.size == 1 && newGroup.size == 1) moved += oldGroup.single() to newGroup.single()
                }
            moved.forEach { (before, after) ->
                output += finding(sessionId, FileChangeType.LIKELY_MOVED_OR_RENAMED, baseline.run.id,
                    comparison.run.id, listOf(before.id), listOf(after.id), comparedAtEpochMillis,
                    "Unique matching SHA-256 and file metadata suggest a move/rename; identity is not proven.")
                removed.remove(before); added.remove(after)
            }
            removed.forEach { item ->
                if (item.accessStatus != FileAccessStatus.READABLE || item.hashStatus != FileHashStatus.SUCCESS || item.sha256 == null) {
                    output += unavailable(sessionId, baseline.run.id, comparison.run.id, listOf(item.id), emptyList(),
                        comparedAtEpochMillis, "The baseline item was inaccessible or its hash failed; absence is not treated as a confirmed removal.")
                } else if (baseline.run.isCompleteSelectedScope && comparison.run.isCompleteSelectedScope) {
                    output += finding(sessionId, FileChangeType.REMOVED, baseline.run.id, comparison.run.id,
                        listOf(item.id), emptyList(), comparedAtEpochMillis,
                        "Previously enumerated readable item is absent from a fully enumerated comparable target.")
                }
            }
            added.forEach { item ->
                output += finding(sessionId, FileChangeType.ADDED, baseline.run.id, comparison.run.id,
                    emptyList(), listOf(item.id), comparedAtEpochMillis,
                    "Item appears in the later fully enumerated target and had no matching baseline identity.")
            }

            newItems.filter { it.hashStatus == FileHashStatus.SUCCESS && it.sha256 != null }
                .groupBy { it.sha256 }.values.filter { it.size > 1 }.forEach { duplicates ->
                    output += finding(sessionId, FileChangeType.DUPLICATE, baseline.run.id, comparison.run.id,
                        emptyList(), duplicates.map { it.id }, comparedAtEpochMillis,
                        "Multiple selected-scope items have identical SHA-256 content; duplicate content is inferred.")
                }
        }
        return output.distinctBy { it.id }
    }

    private fun identityKey(item: FileScanItem): String? = when {
        !item.documentUri.isNullOrBlank() -> "uri:${item.documentUri}"
        !item.providerItemId.isNullOrBlank() -> "provider:${item.providerItemId}"
        else -> null
    }
    private fun id(type: FileChangeType, baseline: String, comparison: String, before: List<String>, after: List<String>): String {
        val material = listOf(type.name, baseline, comparison, before.sorted().joinToString(","), after.sorted().joinToString(",")).joinToString("|")
        val digest = MessageDigest.getInstance("SHA-256").digest(material.toByteArray()).take(8)
            .joinToString("") { "%02x".format(it) }
        return "$idPrefix-$digest"
    }
    private fun finding(sessionId: String, type: FileChangeType, baseline: String, comparison: String,
        before: List<String>, after: List<String>, at: Long, explanation: String) = FileChangeFinding(
        id(type, baseline, comparison, before, after), sessionId, type, baseline, comparison, before, after,
        EvidenceClassification.INFERRED, explanation, at)
    private fun unavailable(sessionId: String, baseline: String, comparison: String, before: List<String>, after: List<String>,
        at: Long, explanation: String) = FileChangeFinding(id(FileChangeType.UNAVAILABLE, baseline, comparison, before, after),
        sessionId, FileChangeType.UNAVAILABLE, baseline, comparison, before, after, EvidenceClassification.UNAVAILABLE,
        explanation, at)
}
