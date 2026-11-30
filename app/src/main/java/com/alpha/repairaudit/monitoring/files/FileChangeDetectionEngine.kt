package com.alpha.repairaudit.monitoring.files

import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileChangeFinding
import com.alpha.repairaudit.core.model.FileChangeType
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.FileScanItem
import com.alpha.repairaudit.core.model.FileScanResult
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.TargetScanStatus
import com.alpha.repairaudit.core.model.TargetScanOutcome
import com.alpha.repairaudit.core.model.TargetAccessCoverage
import java.net.URLDecoder
import java.security.MessageDigest

/**
 * B7.4 – Detected file appearing in the monitored scope after baseline (and/or previous scan).
 */
data class AdditionFinding(
    val targetId: String,
    val targetDisplayName: String,
    val item: FileScanItem,
    val location: String,
    val appearedSincePreviousScan: Boolean,
    val explanation: String
)

/**
 * B7.5 – Distinguishes genuine likely removals from missing coverage caused by revoked folder
 * permissions, unavailable providers, or incomplete enumeration.
 */
enum class RemovalClassification {
    LIKELY_REMOVED,
    ACCESS_OR_PROVIDER_UNAVAILABLE
}

data class RemovalOrAccessLossFinding(
    val targetId: String,
    val targetDisplayName: String,
    val priorItem: FileScanItem,
    val priorLocation: String,
    val classification: RemovalClassification,
    val explanation: String
)

data class AccessLostTargetNotice(
    val targetId: String,
    val targetDisplayName: String,
    val targetStatus: TargetScanStatus,
    val previouslyKnownCount: Int,
    val reason: String
)

/**
 * B7.6 – Metadata and content fields tracked for file modification detection.
 */
enum class ChangedMetadataField {
    CONTENT_SHA256,
    SIZE_BYTES,
    MODIFIED_TIMESTAMP,
    CREATED_TIMESTAMP,
    DISPLAY_NAME,
    MIME_TYPE,
    TRASHED_STATE,
    ACCESS_STATUS
}

enum class ModificationKind {
    CONTENT_CHANGED,
    METADATA_ONLY_CHANGED,
    ACCESS_OR_HASH_DEGRADED
}

data class ModificationFinding(
    val targetId: String,
    val targetDisplayName: String,
    val beforeItem: FileScanItem,
    val afterItem: FileScanItem,
    val location: String,
    val kind: ModificationKind,
    val changedFields: Set<ChangedMetadataField>,
    val contentVerified: Boolean,
    val changedSincePreviousScan: Boolean,
    val explanation: String
)

/**
 * B7.7 – Location change observed for an item with stable provider identity and matching content.
 */
enum class MoveOrRenameKind {
    LIKELY_RENAMED,
    LIKELY_MOVED,
    LIKELY_MOVED_AND_RENAMED
}

data class LikelyMoveOrRenameFinding(
    val beforeItem: FileScanItem,
    val afterItem: FileScanItem,
    val beforeTargetName: String,
    val afterTargetName: String,
    val beforeLocation: String,
    val afterLocation: String,
    val kind: MoveOrRenameKind,
    val sha256: String,
    val isCrossTarget: Boolean,
    val explanation: String
)

/**
 * B7.8 – Duplicate files sharing the same SHA-256 digest within the monitored scope,
 * including their respective names and locations.
 */
data class DuplicateFileEntry(
    val itemId: String,
    val targetId: String,
    val targetDisplayName: String,
    val displayName: String,
    val location: String,
    val documentUri: String?,
    val mimeType: String?,
    val sizeBytes: Long?,
    val modifiedAtEpochMillis: Long? = null,
    val scannedAtEpochMillis: Long? = null
)

data class DuplicateFileGroup(
    val sha256: String,
    val sizeBytes: Long?,
    val mimeType: String?,
    val entries: List<DuplicateFileEntry>
)

/**
 * B7.11 – Preserved status for an individual file that became unreadable, inaccessible, or
 * unavailable due to revoked permissions, offline cloud storage, provider failure, or moved folders,
 * rather than treating it as deleted.
 */
data class UnavailableItemNotice(
    val targetId: String,
    val targetDisplayName: String,
    val item: FileScanItem,
    val location: String,
    val accessStatus: FileAccessStatus,
    val hashStatus: FileHashStatus,
    val wasReadableInBaseline: Boolean,
    val explanation: String
)

/**
 * B7.15 – Explicit evidence-classification summary distinguishing directly observed inventory items
 * from inferred scan-comparison changes and unavailable items/gaps.
 */
data class ChangeClassificationSummary(
    val observedInventoryItemCount: Int = 0,
    val inferredChangeFindingCount: Int = 0,
    val unavailableFindingCount: Int = 0
)

/**
 * Unified comparison & duplicate detection report across baseline, previous scan (if any),
 * and current scan (B7.4 – B7.15).
 */
data class FileAuditAnalysisResult(
    val sessionId: String,
    val baselineScanId: String,
    val previousScanId: String?,
    val comparisonScanId: String,
    val comparisonScanType: ScanType,
    val comparedAtEpochMillis: Long,
    val additions: List<AdditionFinding>,
    val removals: List<RemovalOrAccessLossFinding>,
    val accessLostNotices: List<AccessLostTargetNotice>,
    val modifications: List<ModificationFinding>,
    val likelyMovesOrRenames: List<LikelyMoveOrRenameFinding>,
    val duplicateGroups: List<DuplicateFileGroup>,
    val unavailableNotes: List<String>,
    val repositoryFindings: List<FileChangeFinding>,
    val screenshotOrRecordingFindings: List<DetectedMediaArtifactFinding> = emptyList(),
    val downloadOrApkFindings: List<DetectedDownloadOrApkFinding> = emptyList(),
    val unavailableItems: List<UnavailableItemNotice> = emptyList(),
    val classificationSummary: ChangeClassificationSummary = ChangeClassificationSummary()
) {
    val likelyRemovedCount: Int
        get() = removals.count { it.classification == RemovalClassification.LIKELY_REMOVED }

    val accessLostCount: Int
        get() = removals.count { it.classification == RemovalClassification.ACCESS_OR_PROVIDER_UNAVAILABLE }

    val totalIssueCount: Int
        get() = additions.size + likelyRemovedCount + modifications.size + likelyMovesOrRenames.size
}

/**
 * Analyzes [FileScanResult] snapshots across a repair session to detect:
 * - Additions (B7.4) vs baseline and previous scan
 * - Removals vs access/provider unavailability (B7.5, B7.11)
 * - Content & metadata modifications (B7.6)
 * - In-place location changes with stable provider identity (B7.7)
 * - Duplicate files sharing identical SHA-256 digests with names and locations (B7.8)
 * - Newly appearing screenshots & screen recordings (B7.9)
 * - Newly appearing downloaded documents & APK files (B7.10)
 * - Explicit evidence classification (OBSERVED / INFERRED / UNAVAILABLE) (B7.15)
 *
 * Also produces validated [FileChangeFinding] records compatible with Member A's
 * [com.alpha.repairaudit.core.repository.FileInventoryRepository.saveFindings].
 */
class FileChangeDetectionEngine(
    private val idPrefix: String = "file-diff"
) {

    /**
     * Runs full comparison & duplicate analysis between [baseline], optional [previous], and [current].
     * When [current] is itself the [ScanType.BASELINE] scan, returns duplicate groups for the baseline
     * without inventing diff findings against itself.
     */
    fun analyze(
        sessionTargets: List<ScanTarget>,
        baseline: FileScanResult,
        current: FileScanResult,
        previous: FileScanResult? = null,
        comparedAtEpochMillis: Long = current.run.endedAtEpochMillis ?: current.run.requestedAtEpochMillis
    ): FileAuditAnalysisResult {
        require(baseline.run.sessionId == current.run.sessionId) { "Scans must belong to the same session" }
        require(baseline.run.type == ScanType.BASELINE) { "Baseline scan must have type BASELINE" }

        val targetNames = sessionTargets.associate { it.id to it.displayName }
        val hasMixedProviderScope = sessionTargets.any { it.type == ScanTargetType.SAF_FOLDER } &&
            sessionTargets.any { it.type != ScanTargetType.SAF_FOLDER }
        val unverifiedSafOverlap = hasUnverifiedSafOverlap(sessionTargets)
        val verifiedSafOverlap = hasVerifiedSafOverlap(sessionTargets)
        val duplicateGroups = detectDuplicates(current.items, targetNames).filter { group ->
            val targetIds = group.entries.map { it.targetId }.distinct()
            targetIds.size <= 1 ||
                (!hasMixedProviderScope && !unverifiedSafOverlap && !verifiedSafOverlap)
        }
        val observedCurrentCount = current.items.count { it.classification == EvidenceClassification.OBSERVED }
        val currentUnavailableItems = collectCurrentUnavailableItems(
            currentItems = current.items,
            baselineItems = baseline.items,
            targetNames = targetNames
        )

        if (current.run.id == baseline.run.id || current.run.type == ScanType.BASELINE) {
            return FileAuditAnalysisResult(
                sessionId = baseline.run.sessionId,
                baselineScanId = baseline.run.id,
                previousScanId = null,
                comparisonScanId = current.run.id,
                comparisonScanType = current.run.type,
                comparedAtEpochMillis = comparedAtEpochMillis,
                additions = emptyList(),
                removals = emptyList(),
                accessLostNotices = emptyList(),
                modifications = emptyList(),
                likelyMovesOrRenames = emptyList(),
                duplicateGroups = duplicateGroups,
                unavailableNotes = emptyList(),
                repositoryFindings = emptyList(),
                screenshotOrRecordingFindings = emptyList(),
                downloadOrApkFindings = emptyList(),
                unavailableItems = currentUnavailableItems,
                classificationSummary = ChangeClassificationSummary(
                    observedInventoryItemCount = observedCurrentCount,
                    inferredChangeFindingCount = 0,
                    unavailableFindingCount = currentUnavailableItems.size
                )
            )
        }

        val effectivePrevious = previous?.takeIf { it.run.id != baseline.run.id && it.run.id != current.run.id }
        val additions = mutableListOf<AdditionFinding>()
        val removals = mutableListOf<RemovalOrAccessLossFinding>()
        val accessLostNotices = mutableListOf<AccessLostTargetNotice>()
        val modifications = mutableListOf<ModificationFinding>()
        val unavailableNotes = mutableListOf<String>()
        val repoFindings = mutableListOf<FileChangeFinding>()
        val likelyMovesOrRenamesInPlace = mutableListOf<LikelyMoveOrRenameFinding>()
        when {
            hasMixedProviderScope -> unavailableNotes +=
                "SAF and MediaStore targets may overlap; cross-provider physical identity is not available, so unmatched additions/removals are withheld."
            unverifiedSafOverlap -> unavailableNotes +=
                "Multiple SAF targets use provider hierarchies that cannot be verified; unmatched additions/removals and cross-target duplicates are withheld."
            verifiedSafOverlap -> unavailableNotes +=
                "Selected SAF targets overlap; child-target duplicate representations are not counted as separate files."
        }

        val candidateRemoved = mutableListOf<FileScanItem>()
        val candidateAdded = mutableListOf<FileScanItem>()
        val itemsUnavailableAgainstPartialBaseline = mutableListOf<FileScanItem>()

        val allTargetIds = (baseline.run.targetIds + current.run.targetIds).distinct()
        val baselineOutcomes = baseline.run.targetOutcomes.associateBy { it.targetId }
        val currentOutcomes = current.run.targetOutcomes.associateBy { it.targetId }

        val prevByTargetAndKey = effectivePrevious?.items
            ?.groupBy { it.targetId }
            ?.mapValues { (_, list) ->
                list.mapNotNull { item -> identityKey(item)?.let { it to item } }.toMap()
            }
            .orEmpty()

        for (targetId in allTargetIds) {
            val targetName = targetNames[targetId] ?: targetId
            val redundantChild = sessionTargets.any { ancestor ->
                ancestor.id != targetId &&
                    ancestor.type == ScanTargetType.SAF_FOLDER &&
                    sessionTargets.firstOrNull { it.id == targetId }?.type == ScanTargetType.SAF_FOLDER &&
                    isSafDescendantTarget(
                        sessionTargets.firstOrNull { it.id == targetId }?.uri,
                        ancestor.uri
                    ) &&
                    oldCompleteForTarget(baselineOutcomes[ancestor.id]) &&
                    newCompleteForTarget(currentOutcomes[ancestor.id])
            }
            if (redundantChild) continue
            val oldOutcome = baselineOutcomes[targetId]
            val newOutcome = currentOutcomes[targetId]
            val oldItems = baseline.items.filter { it.targetId == targetId }
            val newItems = current.items.filter { it.targetId == targetId }

            val oldComplete = oldCompleteForTarget(oldOutcome)
            val newComplete = newCompleteForTarget(newOutcome)

            if (!newComplete) {
                val lossReason = newOutcome?.details
                    ?: "Target '$targetName' did not finish complete enumeration (${newOutcome?.status?.name ?: "UNAVAILABLE"})."
                accessLostNotices += AccessLostTargetNotice(
                    targetId = targetId,
                    targetDisplayName = targetName,
                    targetStatus = newOutcome?.status ?: TargetScanStatus.UNAVAILABLE,
                    previouslyKnownCount = oldItems.size,
                    reason = lossReason
                )
                oldItems.forEach { priorItem ->
                    removals += RemovalOrAccessLossFinding(
                        targetId = targetId,
                        targetDisplayName = targetName,
                        priorItem = priorItem,
                        priorLocation = formatLocation(priorItem, targetName),
                        classification = RemovalClassification.ACCESS_OR_PROVIDER_UNAVAILABLE,
                        explanation = "Folder access or provider availability was lost ($lossReason); absence cannot be treated as a removal."
                    )
                }
                unavailableNotes += "$targetName: $lossReason"
                run {
                    repoFindings += unavailableFinding(
                        sessionId = baseline.run.sessionId,
                        baselineScanId = baseline.run.id,
                        comparisonScanId = current.run.id,
                        beforeIds = oldItems.map { it.id },
                        afterIds = newItems.map { it.id },
                        comparedAtEpochMillis = comparedAtEpochMillis,
                        explanation = "Target '$targetName' lost access or failed complete enumeration ($lossReason); missing files are UNAVAILABLE, not REMOVED.",
                        coverageTargetId = targetId
                    )
                }
                continue
            }

            if (!oldComplete) {
                val reason = oldOutcome?.details ?: "Baseline enumeration for '$targetName' was incomplete (${oldOutcome?.status?.name ?: "UNAVAILABLE"})."
                unavailableNotes += "$targetName: $reason"
                oldItems.forEach { priorItem ->
                    removals += RemovalOrAccessLossFinding(
                        targetId = targetId,
                        targetDisplayName = targetName,
                        priorItem = priorItem,
                        priorLocation = formatLocation(priorItem, targetName),
                        classification = RemovalClassification.ACCESS_OR_PROVIDER_UNAVAILABLE,
                        explanation = "Baseline for '$targetName' was incomplete ($reason); missing items are marked unavailable rather than removed."
                    )
                }
                run {
                    repoFindings += unavailableFinding(
                        sessionId = baseline.run.sessionId,
                        baselineScanId = baseline.run.id,
                        comparisonScanId = current.run.id,
                        beforeIds = oldItems.map { it.id },
                        afterIds = newItems.map { it.id },
                        comparedAtEpochMillis = comparedAtEpochMillis,
                        explanation = reason,
                        coverageTargetId = targetId
                    )
                }
            }

            val oldByIdentity = oldItems.mapNotNull { item -> identityKey(item)?.let { it to item } }
                .groupBy({ it.first }, { it.second })
            val newByIdentity = newItems.mapNotNull { item -> identityKey(item)?.let { it to item } }
                .groupBy({ it.first }, { it.second })

            val unidentifiedOld = oldItems.filter { identityKey(it) == null }
            val unidentifiedNew = newItems.filter { identityKey(it) == null }
            if (unidentifiedOld.isNotEmpty() || unidentifiedNew.isNotEmpty()) {
                val msg = "Some items in '$targetName' lack a stable URI or provider ID and could not be matched across scans."
                unavailableNotes += msg
                repoFindings += unavailableFinding(
                    sessionId = baseline.run.sessionId,
                    baselineScanId = baseline.run.id,
                    comparisonScanId = current.run.id,
                    beforeIds = unidentifiedOld.map { it.id },
                    afterIds = unidentifiedNew.map { it.id },
                    comparedAtEpochMillis = comparedAtEpochMillis,
                    explanation = msg
                )
            }

            val oldUnique = oldByIdentity.filterValues { it.size == 1 }.mapValues { it.value.single() }
            val newUnique = newByIdentity.filterValues { it.size == 1 }.mapValues { it.value.single() }
            val prevMapForTarget = prevByTargetAndKey[targetId].orEmpty()

            // B7.6: Matched files across baseline & current -> check content & metadata modifications
            val sharedKeys = oldUnique.keys intersect newUnique.keys
            for (key in sharedKeys) {
                val before = oldUnique.getValue(key)
                val after = newUnique.getValue(key)
                val prevItem = prevMapForTarget[key]
                val bothValid = before.sha256 != null && after.sha256 != null &&
                    before.hashStatus == FileHashStatus.SUCCESS && after.hashStatus == FileHashStatus.SUCCESS
                val sameContent = bothValid && before.sha256 == after.sha256
                val beforeNormPath = normalizeRelativePath(before.relativePath, before.location)
                val afterNormPath = normalizeRelativePath(after.relativePath, after.location)
                val locationChanged = sameContent && (
                    (beforeNormPath != null && afterNormPath != null && beforeNormPath != afterNormPath) ||
                        before.displayName != after.displayName
                    )
                if (!locationChanged) detectModification(
                    targetId = targetId,
                    targetName = targetName,
                    before = before,
                    after = after,
                    previousItem = prevItem
                )?.let { mod ->
                    modifications += mod
                    if (mod.kind == ModificationKind.ACCESS_OR_HASH_DEGRADED) {
                        repoFindings += unavailableFinding(
                            sessionId = baseline.run.sessionId,
                            baselineScanId = baseline.run.id,
                            comparisonScanId = current.run.id,
                            beforeIds = listOf(before.id),
                            afterIds = listOf(after.id),
                            comparedAtEpochMillis = comparedAtEpochMillis,
                            explanation = mod.explanation
                        )
                    } else {
                        repoFindings += inferredFinding(
                            sessionId = baseline.run.sessionId,
                            type = FileChangeType.MODIFIED,
                            baselineScanId = baseline.run.id,
                            comparisonScanId = current.run.id,
                            beforeIds = listOf(before.id),
                            afterIds = listOf(after.id),
                            comparedAtEpochMillis = comparedAtEpochMillis,
                            explanation = mod.explanation
                        )
                    }
                }
                // B7.7 Check 2: Detect in-place path/location moves for items with matching identity
                // AND matching content (same SHA-256). Content changes are already classified as MODIFIED above.
                if (locationChanged) {
                    if (beforeNormPath != null && afterNormPath != null) {
                        val beforeLoc = formatLocation(before, targetName)
                        val afterLoc = formatLocation(after, targetName)
                        val sameName = before.displayName == after.displayName
                        val kind = if (sameName) MoveOrRenameKind.LIKELY_MOVED
                            else MoveOrRenameKind.LIKELY_MOVED_AND_RENAMED
                        val moveExplanation = "Same identity and SHA-256 ${before.sha256!!.take(12)}... but " +
                            "location changed from '$beforeLoc' to '$afterLoc' (inferred in-place move; identity is proven by provider ID)."
                        likelyMovesOrRenamesInPlace += LikelyMoveOrRenameFinding(
                            beforeItem = before,
                            afterItem = after,
                            beforeTargetName = targetName,
                            afterTargetName = targetName,
                            beforeLocation = beforeLoc,
                            afterLocation = afterLoc,
                            kind = kind,
                            sha256 = before.sha256!!,
                            isCrossTarget = false,
                            explanation = moveExplanation
                        )
                        repoFindings += inferredFinding(
                            sessionId = baseline.run.sessionId,
                            type = FileChangeType.LIKELY_MOVED_OR_RENAMED,
                            baselineScanId = baseline.run.id,
                            comparisonScanId = current.run.id,
                            beforeIds = listOf(before.id),
                            afterIds = listOf(after.id),
                            comparedAtEpochMillis = comparedAtEpochMillis,
                            explanation = moveExplanation
                        )
                    }
                }
            }

            // Collect unmatched items for B7.7 cross-target/same-target move/rename detection,
            // B7.4 additions, and B7.5 removals.
            if (oldComplete && newComplete) {
                (oldUnique.keys - newUnique.keys).forEach { key ->
                    candidateRemoved += oldUnique.getValue(key)
                }
                (newUnique.keys - oldUnique.keys).forEach { key ->
                    candidateAdded += newUnique.getValue(key)
                }
            } else if (newComplete && !oldComplete) {
                val reason = oldOutcome?.details
                    ?: "Baseline access coverage for '$targetName' was incomplete or unknown."
                (newUnique.keys - oldUnique.keys).forEach { key ->
                    val item = newUnique.getValue(key)
                    itemsUnavailableAgainstPartialBaseline += item
                    val explanation = "Item '${item.displayName ?: item.id}' cannot be classified as ADDED because baseline coverage for '$targetName' was incomplete ($reason)."
                    unavailableNotes += explanation
                    repoFindings += unavailableFinding(
                        sessionId = baseline.run.sessionId,
                        baselineScanId = baseline.run.id,
                        comparisonScanId = current.run.id,
                        beforeIds = emptyList(),
                        afterIds = listOf(item.id),
                        comparedAtEpochMillis = comparedAtEpochMillis,
                        explanation = explanation
                    )
                }
            }
        }

        val crossTargetOldIdentity = candidateRemoved.filter { removed ->
            val key = identityKey(removed)
            key != null && current.items.any { it.targetId != removed.targetId && identityKey(it) == key }
        }
        val crossTargetNewIdentity = candidateAdded.filter { added ->
            val key = identityKey(added)
            key != null && baseline.items.any { it.targetId != added.targetId && identityKey(it) == key }
        }
        candidateRemoved.removeAll(crossTargetOldIdentity.toSet())
        candidateAdded.removeAll(crossTargetNewIdentity.toSet())

        val oldByHash = candidateRemoved.filter { it.sha256 != null && it.hashStatus == FileHashStatus.SUCCESS }
            .groupBy { it.sha256 }
        val newByHash = candidateAdded.filter { it.sha256 != null && it.hashStatus == FileHashStatus.SUCCESS }
            .groupBy { it.sha256 }
        val ambiguousHashes = oldByHash.keys intersect newByHash.keys
        val hashAmbiguousOld = candidateRemoved.filter { it.sha256 in ambiguousHashes }
        val hashAmbiguousNew = candidateAdded.filter { it.sha256 in ambiguousHashes }
        candidateRemoved.removeAll(hashAmbiguousOld.toSet())
        candidateAdded.removeAll(hashAmbiguousNew.toSet())
        if (hashAmbiguousOld.isNotEmpty() || hashAmbiguousNew.isNotEmpty()) {
            val explanation = "Matching SHA-256 across different provider identities cannot prove that the entries are the same physical file; addition/removal and move classification are withheld."
            repoFindings += unavailableFinding(
                sessionId = baseline.run.sessionId,
                baselineScanId = baseline.run.id,
                comparisonScanId = current.run.id,
                beforeIds = hashAmbiguousOld.map { it.id },
                afterIds = hashAmbiguousNew.map { it.id },
                comparedAtEpochMillis = comparedAtEpochMillis,
                explanation = explanation
            )
            unavailableNotes += explanation
        }

        // B7.5: Remaining removed items after move/rename matching
        val bothRunsCompleteSelectedScope = baseline.run.isCompleteSelectedScope && current.run.isCompleteSelectedScope
        candidateRemoved.forEach { item ->
            val targetName = targetNames[item.targetId] ?: item.targetId
            val loc = formatLocation(item, targetName)
            if (hasMixedProviderScope || unverifiedSafOverlap) {
                val explanation = if (hasMixedProviderScope) {
                    "Selected SAF and MediaStore scopes may contain the same physical item, but Android provider identity could not be established; removal is UNAVAILABLE."
                } else {
                    "Selected SAF targets may overlap and the DocumentsProvider relationship could not be verified; removal is UNAVAILABLE."
                }
                removals += RemovalOrAccessLossFinding(
                    item.targetId, targetName, item, loc,
                    RemovalClassification.ACCESS_OR_PROVIDER_UNAVAILABLE, explanation
                )
                repoFindings += unavailableFinding(
                    baseline.run.sessionId, baseline.run.id, current.run.id,
                    listOf(item.id), emptyList(), comparedAtEpochMillis, explanation
                )
            } else if (item.accessStatus != FileAccessStatus.READABLE ||
                item.hashStatus != FileHashStatus.SUCCESS ||
                item.sha256 == null
            ) {
                val explanation = "Baseline item '${item.displayName ?: item.id}' was unreadable or unhashed (${item.hashStatus.name}); absence is treated as unavailable rather than a confirmed removal."
                removals += RemovalOrAccessLossFinding(
                    targetId = item.targetId,
                    targetDisplayName = targetName,
                    priorItem = item,
                    priorLocation = loc,
                    classification = RemovalClassification.ACCESS_OR_PROVIDER_UNAVAILABLE,
                    explanation = explanation
                )
                repoFindings += unavailableFinding(
                    sessionId = baseline.run.sessionId,
                    baselineScanId = baseline.run.id,
                    comparisonScanId = current.run.id,
                    beforeIds = listOf(item.id),
                    afterIds = emptyList(),
                    comparedAtEpochMillis = comparedAtEpochMillis,
                    explanation = explanation
                )
            } else {
                val explanation = "Previously accessible file '${item.displayName ?: item.id}' at '$loc' is no longer present in a completely enumerated target; likely removed."
                removals += RemovalOrAccessLossFinding(
                    targetId = item.targetId,
                    targetDisplayName = targetName,
                    priorItem = item,
                    priorLocation = loc,
                    classification = RemovalClassification.LIKELY_REMOVED,
                    explanation = explanation
                )
                // RoomFileInventoryRepository permits FileChangeType.REMOVED only when both ScanRuns satisfy isCompleteSelectedScope.
                repoFindings += if (bothRunsCompleteSelectedScope) {
                    inferredFinding(
                        sessionId = baseline.run.sessionId,
                        type = FileChangeType.REMOVED,
                        baselineScanId = baseline.run.id,
                        comparisonScanId = current.run.id,
                        beforeIds = listOf(item.id),
                        afterIds = emptyList(),
                        comparedAtEpochMillis = comparedAtEpochMillis,
                        explanation = explanation
                    )
                } else {
                    unavailableFinding(
                        sessionId = baseline.run.sessionId,
                        baselineScanId = baseline.run.id,
                        comparisonScanId = current.run.id,
                        beforeIds = listOf(item.id),
                        afterIds = emptyList(),
                        comparedAtEpochMillis = comparedAtEpochMillis,
                        explanation = "$explanation (Stored as UNAVAILABLE in shared repository because another target in the scan was incomplete.)"
                    )
                }
            }
        }

        // B7.4 + B7.9 + B7.10: Remaining added items after move/rename matching
        val screenshotOrRecordingFindings = mutableListOf<DetectedMediaArtifactFinding>()
        val downloadOrApkFindings = mutableListOf<DetectedDownloadOrApkFinding>()

        candidateAdded.forEach { item ->
            val targetName = targetNames[item.targetId] ?: item.targetId
            val loc = formatLocation(item, targetName)
            if (hasMixedProviderScope || unverifiedSafOverlap) {
                val explanation = if (hasMixedProviderScope) {
                    "Selected SAF and MediaStore scopes may contain the same physical item, but Android provider identity could not be established; addition is UNAVAILABLE."
                } else {
                    "Selected SAF targets may overlap and the DocumentsProvider relationship could not be verified; addition is UNAVAILABLE."
                }
                repoFindings += unavailableFinding(
                    baseline.run.sessionId, baseline.run.id, current.run.id,
                    emptyList(), listOf(item.id), comparedAtEpochMillis, explanation
                )
                unavailableNotes += explanation
                return@forEach
            }
            val key = identityKey(item)
            val prevMap = prevByTargetAndKey[item.targetId].orEmpty()
            val appearedSincePrev = effectivePrevious == null || (key != null && key !in prevMap)
            val timingNote = if (effectivePrevious != null && appearedSincePrev) {
                "Appeared since previous scan (${effectivePrevious.run.id}) and absent from baseline."
            } else if (effectivePrevious != null) {
                "Present since an earlier periodic scan and absent from baseline."
            } else {
                "Appeared within monitored scope after the baseline scan."
            }
            val baseExplanation = "New file '${item.displayName ?: item.id}' discovered at '$loc'. $timingNote"
            val addition = AdditionFinding(
                targetId = item.targetId,
                targetDisplayName = targetName,
                item = item,
                location = loc,
                appearedSincePreviousScan = appearedSincePrev,
                explanation = baseExplanation
            )
            additions += addition

            val mediaTag = FileArtifactClassifier.classifyMediaArtifact(addition)?.let { detected ->
                screenshotOrRecordingFindings += detected
                if (detected.artifactType == MediaArtifactType.SCREENSHOT) "[Screenshot]" else "[Screen Recording]"
            }
            val downloadTag = FileArtifactClassifier.classifyDownloadOrApk(addition)?.let { detected ->
                downloadOrApkFindings += detected
                if (detected.artifactType == DownloadArtifactType.APK_INSTALLER) "[APK Installer]" else "[Downloaded Document]"
            }
            val artifactTags = listOfNotNull(mediaTag, downloadTag).joinToString(" ")
            val enrichedExplanation = if (artifactTags.isNotBlank()) {
                "$artifactTags $baseExplanation"
            } else {
                baseExplanation
            }

            repoFindings += inferredFinding(
                sessionId = baseline.run.sessionId,
                type = FileChangeType.ADDED,
                baselineScanId = baseline.run.id,
                comparisonScanId = current.run.id,
                beforeIds = emptyList(),
                afterIds = listOf(item.id),
                comparedAtEpochMillis = comparedAtEpochMillis,
                explanation = enrichedExplanation
            )
        }

        // B7.11: Preserve item-level unavailable/unreadable states in current scan without treating them as deleted
        val identityUncertainItems = buildList {
            addAll(hashAmbiguousOld)
            addAll(hashAmbiguousNew)
            addAll(itemsUnavailableAgainstPartialBaseline)
            if (hasMixedProviderScope || unverifiedSafOverlap) addAll(candidateAdded)
        }
        val unavailableItemNotices = buildList {
            addAll(currentUnavailableItems)
            removals
                .filter { it.classification == RemovalClassification.ACCESS_OR_PROVIDER_UNAVAILABLE }
                .forEach { loss ->
                    add(
                        UnavailableItemNotice(
                            targetId = loss.targetId,
                            targetDisplayName = loss.targetDisplayName,
                            item = loss.priorItem,
                            location = loss.priorLocation,
                            accessStatus = loss.priorItem.accessStatus,
                            hashStatus = loss.priorItem.hashStatus,
                            wasReadableInBaseline = loss.priorItem.accessStatus == FileAccessStatus.READABLE,
                            explanation = loss.explanation
                        )
                    )
                }
            identityUncertainItems.forEach { item ->
                val targetName = targetNames[item.targetId] ?: item.targetId
                add(
                    UnavailableItemNotice(
                        targetId = item.targetId,
                        targetDisplayName = targetName,
                        item = item,
                        location = formatLocation(item, targetName),
                        accessStatus = item.accessStatus,
                        hashStatus = item.hashStatus,
                        wasReadableInBaseline = item.scanRunId == baseline.run.id &&
                            item.accessStatus == FileAccessStatus.READABLE,
                        explanation = "Provider identity is uncertain for this item; it is not classified as an addition, removal, or move."
                    )
                )
            }
        }.distinctBy { "${it.targetId}:${it.item.id}" }

        // Cross-provider identical content is uncertain identity, not a duplicate finding.
        current.items
            .filter { it.hashStatus == FileHashStatus.SUCCESS && it.sha256 != null }
            .groupBy { it.sha256!! }
            .values
            .filter { group ->
                val media = group.count {
                    it.targetId.startsWith("target-images") ||
                        it.targetId.startsWith("target-video") ||
                        it.targetId.startsWith("target-audio") ||
                        (targetNames[it.targetId]?.contains("image", ignoreCase = true) == true) ||
                        (targetNames[it.targetId]?.contains("video", ignoreCase = true) == true) ||
                        (targetNames[it.targetId]?.contains("audio", ignoreCase = true) == true)
                }
                val saf = group.size - media
                media > 0 && saf > 0
            }
            .forEach { group ->
                repoFindings += unavailableFinding(
                    sessionId = baseline.run.sessionId,
                    baselineScanId = baseline.run.id,
                    comparisonScanId = current.run.id,
                    beforeIds = emptyList(),
                    afterIds = group.map { it.id },
                    comparedAtEpochMillis = comparedAtEpochMillis,
                    explanation = "Identical SHA-256 appears across SAF and MediaStore targets; cross-provider physical identity is unavailable, so this is not a confirmed duplicate or merge."
                )
            }

        // B7.8: Map scope-wide duplicate groups into FileChangeType.DUPLICATE findings
        duplicateGroups.forEach { group ->
            val summaryNames = group.entries.joinToString(", ") { "${it.displayName} (${it.location})" }
            repoFindings += inferredFinding(
                sessionId = baseline.run.sessionId,
                type = FileChangeType.DUPLICATE,
                baselineScanId = baseline.run.id,
                comparisonScanId = current.run.id,
                beforeIds = emptyList(),
                afterIds = group.entries.map { it.itemId },
                comparedAtEpochMillis = comparedAtEpochMillis,
                explanation = "${group.entries.size} files share SHA-256 ${group.sha256.take(12)}...: $summaryNames"
            )
        }

        val distinctFindings = repoFindings.distinctBy { it.id }
        val classificationSummary = ChangeClassificationSummary(
            observedInventoryItemCount = observedCurrentCount,
            inferredChangeFindingCount = distinctFindings.count { it.classification == EvidenceClassification.INFERRED },
            unavailableFindingCount = distinctFindings.count { it.classification == EvidenceClassification.UNAVAILABLE }
        )

        return FileAuditAnalysisResult(
            sessionId = baseline.run.sessionId,
            baselineScanId = baseline.run.id,
            previousScanId = effectivePrevious?.run?.id,
            comparisonScanId = current.run.id,
            comparisonScanType = current.run.type,
            comparedAtEpochMillis = comparedAtEpochMillis,
            additions = additions,
            removals = removals,
            accessLostNotices = accessLostNotices,
            modifications = modifications,
            likelyMovesOrRenames = likelyMovesOrRenamesInPlace,
            duplicateGroups = duplicateGroups,
            unavailableNotes = unavailableNotes.distinct(),
            repositoryFindings = distinctFindings,
            screenshotOrRecordingFindings = screenshotOrRecordingFindings,
            downloadOrApkFindings = downloadOrApkFindings,
            unavailableItems = unavailableItemNotices,
            classificationSummary = classificationSummary
        )
    }

    private fun collectCurrentUnavailableItems(
        currentItems: List<FileScanItem>,
        baselineItems: List<FileScanItem>,
        targetNames: Map<String, String>
    ): List<UnavailableItemNotice> {
        val baselineByKey = baselineItems.mapNotNull { item ->
            identityKey(item)?.let { key -> (item.targetId to key) to item }
        }.toMap()
        return currentItems
            .filter { it.accessStatus != FileAccessStatus.READABLE || it.hashStatus != FileHashStatus.SUCCESS }
            .map { item ->
                val targetName = targetNames[item.targetId] ?: item.targetId
                val loc = formatLocation(item, targetName)
                val prior = identityKey(item)?.let { key -> baselineByKey[item.targetId to key] }
                val priorReadable = prior?.accessStatus == FileAccessStatus.READABLE
                val reason = item.details ?: "${item.accessStatus.name} / ${item.hashStatus.name}"
                UnavailableItemNotice(
                    targetId = item.targetId,
                    targetDisplayName = targetName,
                    item = item,
                    location = loc,
                    accessStatus = item.accessStatus,
                    hashStatus = item.hashStatus,
                    wasReadableInBaseline = priorReadable,
                    explanation = "Item '${item.displayName ?: item.id}' at '$loc' is ${item.accessStatus.name} (${item.hashStatus.name}): $reason. Preserved as unavailable rather than deleted."
                )
            }
    }

    /**
     * B7.8 – Identifies all files sharing the same verified SHA-256 hash across the entire
     * monitored scope (both within a single folder/category and across different targets).
     */
    fun detectDuplicates(
        items: List<FileScanItem>,
        targetNames: Map<String, String> = emptyMap()
    ): List<DuplicateFileGroup> {
        return items
            .asSequence()
            .filter { it.hashStatus == FileHashStatus.SUCCESS && it.sha256 != null }
            .distinctBy { representationIdentityKey(it) ?: "uri:${it.documentUri ?: it.id}" }
            .groupBy { it.sha256!! }
            .values
            .filter { it.size >= 2 }
            .filterNot { group ->
                val mediaEntries = group.count {
                    it.targetId.startsWith("target-images") ||
                        it.targetId.startsWith("target-video") ||
                        it.targetId.startsWith("target-audio") ||
                        (targetNames[it.targetId]?.contains("image", ignoreCase = true) == true) ||
                        (targetNames[it.targetId]?.contains("video", ignoreCase = true) == true) ||
                        (targetNames[it.targetId]?.contains("audio", ignoreCase = true) == true)
                }
                val safEntries = group.size - mediaEntries
                mediaEntries > 0 && safEntries > 0
            }
            .map { group ->
                val sortedEntries = group.sortedWith(
                    compareBy<FileScanItem> { it.targetId }
                        .thenBy { it.displayName ?: "" }
                        .thenBy { it.documentUri ?: it.id }
                ).map { item ->
                    val targetName = targetNames[item.targetId] ?: item.targetId
                    DuplicateFileEntry(
                        itemId = item.id,
                        targetId = item.targetId,
                        targetDisplayName = targetName,
                        displayName = item.displayName ?: item.providerItemId ?: item.id,
                        location = formatLocation(item, targetName),
                        documentUri = item.documentUri,
                        mimeType = item.mimeType,
                        sizeBytes = item.sizeBytes,
                        modifiedAtEpochMillis = item.modifiedAtEpochMillis,
                        scannedAtEpochMillis = item.scannedAtEpochMillis
                    )
                }
                val first = group.first()
                DuplicateFileGroup(
                    sha256 = first.sha256!!,
                    sizeBytes = first.sizeBytes,
                    mimeType = first.mimeType,
                    entries = sortedEntries
                )
            }
            .sortedWith(
                compareByDescending<DuplicateFileGroup> { it.entries.size }
                    .thenByDescending { it.sizeBytes ?: 0L }
                    .thenBy { it.sha256 }
            )
    }

    private fun detectModification(
        targetId: String,
        targetName: String,
        before: FileScanItem,
        after: FileScanItem,
        previousItem: FileScanItem?
    ): ModificationFinding? {
        val changedFields = linkedSetOf<ChangedMetadataField>()
        val bothHashesValid = before.sha256 != null &&
            after.sha256 != null &&
            before.hashStatus == FileHashStatus.SUCCESS &&
            after.hashStatus == FileHashStatus.SUCCESS &&
            before.accessStatus == FileAccessStatus.READABLE &&
            after.accessStatus == FileAccessStatus.READABLE

        if (bothHashesValid && before.sha256 != after.sha256) {
            changedFields += ChangedMetadataField.CONTENT_SHA256
        }
        if (before.sizeBytes != after.sizeBytes) {
            changedFields += ChangedMetadataField.SIZE_BYTES
        }
        if (before.modifiedAtEpochMillis != after.modifiedAtEpochMillis) {
            changedFields += ChangedMetadataField.MODIFIED_TIMESTAMP
        }
        if (before.createdAtEpochMillis != after.createdAtEpochMillis) {
            changedFields += ChangedMetadataField.CREATED_TIMESTAMP
        }
        if (before.displayName != after.displayName) {
            changedFields += ChangedMetadataField.DISPLAY_NAME
        }
        if (before.mimeType != after.mimeType) {
            changedFields += ChangedMetadataField.MIME_TYPE
        }
        if (IncrementalScanner.extractIsTrashedHint(before.details) !=
            IncrementalScanner.extractIsTrashedHint(after.details)
        ) {
            changedFields += ChangedMetadataField.TRASHED_STATE
        }
        if (before.accessStatus != after.accessStatus) {
            changedFields += ChangedMetadataField.ACCESS_STATUS
        }

        val degradedWithoutMetadata = !bothHashesValid && changedFields.isEmpty()
        if (!bothHashesValid && (before.hashStatus != after.hashStatus || before.accessStatus != after.accessStatus)) {
            changedFields += ChangedMetadataField.ACCESS_STATUS
        }

        if (changedFields.isEmpty() && !degradedWithoutMetadata) {
            return null
        }

        val kind = when {
            ChangedMetadataField.CONTENT_SHA256 in changedFields -> ModificationKind.CONTENT_CHANGED
            changedFields == setOf(ChangedMetadataField.ACCESS_STATUS) || !bothHashesValid &&
                changedFields.all { it == ChangedMetadataField.ACCESS_STATUS } -> ModificationKind.ACCESS_OR_HASH_DEGRADED
            else -> ModificationKind.METADATA_ONLY_CHANGED
        }

        val changedSincePrev = if (previousItem != null) {
            previousItem.sha256 != after.sha256 ||
                previousItem.sizeBytes != after.sizeBytes ||
                previousItem.modifiedAtEpochMillis != after.modifiedAtEpochMillis ||
                previousItem.displayName != after.displayName ||
                previousItem.mimeType != after.mimeType ||
                previousItem.accessStatus != after.accessStatus ||
                IncrementalScanner.extractIsTrashedHint(previousItem.details) !=
                IncrementalScanner.extractIsTrashedHint(after.details)
        } else {
            true
        }

        val location = formatLocation(after, targetName)
        val fieldSummary = changedFields.joinToString(", ") { it.name.lowercase() }
        val explanation = when (kind) {
            ModificationKind.CONTENT_CHANGED ->
                "File '${after.displayName ?: after.id}' at '$location' changed content SHA-256 (changed fields: $fieldSummary)."
            ModificationKind.METADATA_ONLY_CHANGED ->
                if (bothHashesValid) {
                    "File '${after.displayName ?: after.id}' at '$location' kept the same SHA-256 content but metadata changed ($fieldSummary)."
                } else {
                    "File '${after.displayName ?: after.id}' at '$location' metadata changed ($fieldSummary); content hash could not be verified."
                }
            ModificationKind.ACCESS_OR_HASH_DEGRADED ->
                "File '${after.displayName ?: after.id}' at '$location' access/hash status changed (${before.hashStatus.name} -> ${after.hashStatus.name}); content comparison is unavailable."
        }

        return ModificationFinding(
            targetId = targetId,
            targetDisplayName = targetName,
            beforeItem = before,
            afterItem = after,
            location = location,
            kind = kind,
            changedFields = changedFields,
            contentVerified = bothHashesValid,
            changedSincePreviousScan = changedSincePrev,
            explanation = explanation
        )
    }

    private fun identityKey(item: FileScanItem): String? = when {
        !item.providerItemId.isNullOrBlank() -> "provider:${providerAuthority(item)}:${item.providerItemId}"
        !item.documentUri.isNullOrBlank() -> "uri:${item.documentUri}"
        else -> null
    }

    private fun oldCompleteForTarget(outcome: TargetScanOutcome?): Boolean =
        outcome?.status == TargetScanStatus.COMPLETE &&
            outcome.accessCoverage == TargetAccessCoverage.COMPLETE

    private fun newCompleteForTarget(outcome: TargetScanOutcome?): Boolean =
        outcome?.status == TargetScanStatus.COMPLETE &&
            outcome.accessCoverage == TargetAccessCoverage.COMPLETE

    private fun isSafDescendantTarget(childUri: String?, ancestorUri: String?): Boolean {
        if (childUri.isNullOrBlank() || ancestorUri.isNullOrBlank()) return false
        val child = externalStorageTreeDocumentId(childUri) ?: return false
        val ancestor = externalStorageTreeDocumentId(ancestorUri) ?: return false
        return isExternalStorageDescendant(ancestor, child)
    }

    private fun hasUnverifiedSafOverlap(targets: List<ScanTarget>): Boolean {
        val safTargets = targets.filter { it.type == ScanTargetType.SAF_FOLDER }
        for (i in safTargets.indices) {
            for (j in i + 1 until safTargets.size) {
                val first = externalStorageTreeDocumentId(safTargets[i].uri)
                val second = externalStorageTreeDocumentId(safTargets[j].uri)
                if (first == null || second == null) return true
            }
        }
        return false
    }

    private fun hasVerifiedSafOverlap(targets: List<ScanTarget>): Boolean {
        val safTargets = targets.filter { it.type == ScanTargetType.SAF_FOLDER }
        return safTargets.indices.any { i ->
            (i + 1 until safTargets.size).any { j ->
                val first = externalStorageTreeDocumentId(safTargets[i].uri)
                val second = externalStorageTreeDocumentId(safTargets[j].uri)
                first != null && second != null &&
                    (isExternalStorageDescendant(first, second) ||
                        isExternalStorageDescendant(second, first))
            }
        }
    }

    private fun externalStorageTreeDocumentId(uri: String?): String? {
        if (uri.isNullOrBlank()) return null
        return try {
            val parsed = java.net.URI(uri)
            if (!parsed.authority.equals("com.android.externalstorage.documents", ignoreCase = true)) return null
            val marker = "/tree/"
            val rawPath = parsed.rawPath ?: return null
            val start = rawPath.indexOf(marker)
            if (start < 0) return null
            val id = rawPath.substring(start + marker.length).substringBefore('/')
            URLDecoder.decode(id, "UTF-8").takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    private fun isExternalStorageDescendant(ancestorId: String, candidateId: String): Boolean {
        val ancestor = ancestorId.trimEnd('/')
        val candidate = candidateId.trimEnd('/')
        if (ancestor == candidate) return true
        return ancestor.contains(':') &&
            candidate.startsWith("$ancestor/")
    }

    private fun normalizeRelativePath(relativePath: String?, location: String?): String? {
        val base = relativePath?.trim()?.trimEnd('/')
        if (!base.isNullOrBlank()) return base.replace('\\', '/').lowercase()
        val loc = location?.trim()?.trimEnd('/') ?: return null
        val slash = loc.lastIndexOf('/')
        if (slash < 0) return null
        return loc.substring(0, slash).replace('\\', '/').lowercase()
    }

    private fun providerAuthority(item: FileScanItem): String =
        item.documentUri
            ?.substringAfter("://")
            ?.substringBefore('/')
            ?.lowercase()
            ?: "unknown"

    private fun representationIdentityKey(item: FileScanItem): String? {
        val authority = item.documentUri
            ?.substringAfter("://")
            ?.substringBefore('/')
            ?.lowercase()
        return if (!item.providerItemId.isNullOrBlank()) {
            "provider:${authority ?: "unknown"}:${item.providerItemId}"
        } else if (!item.documentUri.isNullOrBlank()) {
            "uri:${item.documentUri}"
        } else {
            null
        }
    }

    private fun inferredFinding(
        sessionId: String,
        type: FileChangeType,
        baselineScanId: String,
        comparisonScanId: String,
        beforeIds: List<String>,
        afterIds: List<String>,
        comparedAtEpochMillis: Long,
        explanation: String
    ): FileChangeFinding = FileChangeFinding(
        id = deterministicId(type, baselineScanId, comparisonScanId, beforeIds, afterIds),
        sessionId = sessionId,
        type = type,
        baselineScanId = baselineScanId,
        comparisonScanId = comparisonScanId,
        baselineItemIds = beforeIds,
        comparisonItemIds = afterIds,
        classification = EvidenceClassification.INFERRED,
        explanation = explanation,
        comparedAtEpochMillis = comparedAtEpochMillis
    )

    private fun unavailableFinding(
        sessionId: String,
        baselineScanId: String,
        comparisonScanId: String,
        beforeIds: List<String>,
        afterIds: List<String>,
        comparedAtEpochMillis: Long,
        explanation: String,
        coverageTargetId: String? = null
    ): FileChangeFinding = FileChangeFinding(
        id = deterministicId(FileChangeType.UNAVAILABLE, baselineScanId, comparisonScanId, beforeIds, afterIds) +
            if (beforeIds.isEmpty() && afterIds.isEmpty() && coverageTargetId != null) {
                "-" + MessageDigest.getInstance("SHA-256").digest(coverageTargetId.toByteArray(Charsets.UTF_8))
                    .take(8).joinToString("") { "%02x".format(it) }
            } else "",
        sessionId = sessionId,
        type = FileChangeType.UNAVAILABLE,
        baselineScanId = baselineScanId,
        comparisonScanId = comparisonScanId,
        baselineItemIds = beforeIds,
        comparisonItemIds = afterIds,
        classification = EvidenceClassification.UNAVAILABLE,
        explanation = explanation,
        comparedAtEpochMillis = comparedAtEpochMillis
    )

    private fun deterministicId(
        type: FileChangeType,
        baselineScanId: String,
        comparisonScanId: String,
        beforeIds: List<String>,
        afterIds: List<String>
    ): String {
        val material = listOf(
            type.name,
            baselineScanId,
            comparisonScanId,
            beforeIds.sorted().joinToString(","),
            afterIds.sorted().joinToString(",")
        ).joinToString("|")
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(material.toByteArray(Charsets.UTF_8))
            .take(8)
            .joinToString("") { "%02x".format(it) }
        return "$idPrefix-$digest"
    }

    companion object {
        /**
         * Derives a concise, human-readable location string within the monitored scope
         * for SAF tree document URIs and MediaStore URIs.
         */
        fun formatLocation(item: FileScanItem, targetDisplayName: String): String {
            if (!item.location.isNullOrBlank()) {
                return item.location!!
            }
            val uri = item.documentUri
            if (!uri.isNullOrBlank()) {
                val decoded = try {
                    URLDecoder.decode(uri, "UTF-8")
                } catch (_: Exception) {
                    uri
                }
                val docMarker = "/document/"
                val docIdx = decoded.indexOf(docMarker)
                if (docIdx >= 0) {
                    val docPart = decoded.substring(docIdx + docMarker.length)
                    val relative = docPart.substringAfter(':', docPart).trimStart('/')
                    if (relative.isNotBlank()) {
                        return "$targetDisplayName/$relative"
                    }
                }
                return "$targetDisplayName (${item.displayName ?: decoded})"
            }
            return "$targetDisplayName/${item.displayName ?: item.providerItemId ?: item.id}"
        }
    }
}