package com.alpha.repairaudit.monitoring.files

import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.FileScanItem
import com.alpha.repairaudit.core.model.ScanType

/**
 * Policy controlling when [IncrementalScanner] reuses previously verified hashes vs re-hashing
 * files on disk (B7.2).
 *
 * Security default:
 * - [ScanType.BASELINE] always performs a full cryptographic hash of every accessible file.
 * - [ScanType.FINAL] performs a full verification hash by default (`includeFinalScan = false`)
 *   so return-from-repair audits never rely solely on timestamps/sizes that might not have changed.
 * - [ScanType.PERIODIC] and [ScanType.RECOVERY] run incrementally by default.
 */
data class IncrementalScanPolicy(
    val incrementalScanTypes: Set<ScanType> = setOf(ScanType.PERIODIC, ScanType.RECOVERY),
    val requireSizeAndModifiedTimestampMatch: Boolean = true,
    val requireDisplayNameAndMimeMatch: Boolean = true,
    val requireTrashedFlagMatch: Boolean = true
) {
    fun allowsIncrementalFor(scanType: ScanType): Boolean = scanType in incrementalScanTypes
}

/**
 * Reason explaining why [IncrementalScanner] either reused a prior hash or scheduled re-hashing.
 */
enum class IncrementalReason {
    FULL_SCAN_REQUIRED,
    NEW_FILE,
    PRIOR_HASH_UNSUCCESSFUL,
    CURRENT_ITEM_INACCESSIBLE,
    SIZE_MISSING_OR_CHANGED,
    MODIFIED_TIMESTAMP_MISSING_OR_CHANGED,
    METADATA_CHANGED,
    METADATA_AND_SIZE_UNCHANGED
}

/**
 * Lightweight descriptor of a previously verified SHA-256 hash that can be reused when
 * incremental comparison proves metadata and size are unchanged.
 */
data class ReusedHashInfo(
    val sha256: String,
    val priorScanRunId: String,
    val priorItemId: String,
    val reason: IncrementalReason = IncrementalReason.METADATA_AND_SIZE_UNCHANGED
)

/**
 * Normalized metadata snapshot of a currently discovered file evaluated by [IncrementalScanner].
 */
data class IncrementalCandidate(
    val targetId: String,
    val documentUri: String?,
    val providerItemId: String?,
    val displayName: String?,
    val mimeType: String?,
    val sizeBytes: Long?,
    val modifiedAtEpochMillis: Long?,
    val isTrashedHint: Boolean? = null,
    val isDirectory: Boolean = false,
    val accessStatus: FileAccessStatus = FileAccessStatus.READABLE
)

/**
 * Decision produced by [IncrementalScanner] for a single discovered file.
 */
sealed interface IncrementalDecision {
    val reason: IncrementalReason

    data class ReusePriorHash(
        val priorItem: FileScanItem,
        val reusedHashInfo: ReusedHashInfo,
        override val reason: IncrementalReason = IncrementalReason.METADATA_AND_SIZE_UNCHANGED
    ) : IncrementalDecision

    data class RequiresExamination(
        override val reason: IncrementalReason,
        val priorItem: FileScanItem? = null
    ) : IncrementalDecision
}

/**
 * Aggregated counters summarizing incremental scan savings and re-examination work (B7.2).
 */
data class IncrementalScanStats(
    val incrementalModeActive: Boolean,
    val totalEvaluated: Int,
    val reusedHashCount: Int,
    val rehashedNewFileCount: Int,
    val rehashedMetadataOrTimestampChangedCount: Int,
    val retriedPriorFailureCount: Int,
    val fullScanHashedCount: Int
) {
    val totalSkippedHashingCount: Int get() = reusedHashCount
}

/**
 * In-memory lookup index mapping `(targetId, stableIdentity)` to the most recent prior [FileScanItem]
 * recorded in the session.
 */
class IncrementalLookupIndex private constructor(
    private val byTargetAndUri: Map<Pair<String, String>, FileScanItem>,
    private val byTargetAndProviderId: Map<Pair<String, String>, FileScanItem>
) {
    fun findPrior(targetId: String, documentUri: String?, providerItemId: String?): FileScanItem? {
        if (!documentUri.isNullOrBlank()) {
            byTargetAndUri[targetId to documentUri]?.let { return it }
        }
        if (!providerItemId.isNullOrBlank()) {
            byTargetAndProviderId[targetId to providerItemId]?.let { return it }
        }
        return null
    }

    val size: Int get() = maxOf(byTargetAndUri.size, byTargetAndProviderId.size)

    companion object {
        val EMPTY = IncrementalLookupIndex(emptyMap(), emptyMap())

        /**
         * Builds an index from prior [FileScanItem]s, preferring the newest observation
         * (by `scannedAtEpochMillis`) and preferring successful hashes when timestamps tie.
         */
        fun fromPriorItems(priorItems: List<FileScanItem>): IncrementalLookupIndex {
            if (priorItems.isEmpty()) return EMPTY
            val ordered = priorItems.sortedWith(
                compareBy<FileScanItem> { it.scannedAtEpochMillis }
                    .thenBy { if (it.hashStatus == FileHashStatus.SUCCESS) 1 else 0 }
            )
            val uriMap = LinkedHashMap<Pair<String, String>, FileScanItem>(ordered.size)
            val providerMap = LinkedHashMap<Pair<String, String>, FileScanItem>(ordered.size)
            for (item in ordered) {
                if (!item.documentUri.isNullOrBlank()) {
                    uriMap[item.targetId to item.documentUri] = item
                }
                if (!item.providerItemId.isNullOrBlank()) {
                    providerMap[item.targetId to item.providerItemId] = item
                }
            }
            return IncrementalLookupIndex(uriMap, providerMap)
        }
    }
}

/**
 * Compares newly discovered file metadata against previously recorded session observations
 * to determine which files need hashing/re-examination and which can safely reuse prior SHA-256
 * digests (B7.2).
 */
class IncrementalScanner(
    private val policy: IncrementalScanPolicy = IncrementalScanPolicy()
) {

    fun evaluate(
        candidate: IncrementalCandidate,
        index: IncrementalLookupIndex,
        scanType: ScanType
    ): IncrementalDecision {
        if (candidate.isDirectory || candidate.accessStatus != FileAccessStatus.READABLE) {
            return IncrementalDecision.RequiresExamination(
                reason = IncrementalReason.CURRENT_ITEM_INACCESSIBLE,
                priorItem = index.findPrior(candidate.targetId, candidate.documentUri, candidate.providerItemId)
            )
        }

        val prior = index.findPrior(candidate.targetId, candidate.documentUri, candidate.providerItemId)

        if (!policy.allowsIncrementalFor(scanType)) {
            return IncrementalDecision.RequiresExamination(
                reason = IncrementalReason.FULL_SCAN_REQUIRED,
                priorItem = prior
            )
        }

        if (prior == null) {
            return IncrementalDecision.RequiresExamination(
                reason = IncrementalReason.NEW_FILE,
                priorItem = null
            )
        }

        if (prior.hashStatus != FileHashStatus.SUCCESS ||
            prior.accessStatus != FileAccessStatus.READABLE ||
            prior.sha256.isNullOrBlank()
        ) {
            return IncrementalDecision.RequiresExamination(
                reason = IncrementalReason.PRIOR_HASH_UNSUCCESSFUL,
                priorItem = prior
            )
        }

        if (policy.requireSizeAndModifiedTimestampMatch) {
            val currentSize = candidate.sizeBytes
            val priorSize = prior.sizeBytes
            if (currentSize == null || priorSize == null || currentSize != priorSize) {
                return IncrementalDecision.RequiresExamination(
                    reason = IncrementalReason.SIZE_MISSING_OR_CHANGED,
                    priorItem = prior
                )
            }

            val currentModified = candidate.modifiedAtEpochMillis
            val priorModified = prior.modifiedAtEpochMillis
            if (currentModified == null || priorModified == null || currentModified != priorModified) {
                return IncrementalDecision.RequiresExamination(
                    reason = IncrementalReason.MODIFIED_TIMESTAMP_MISSING_OR_CHANGED,
                    priorItem = prior
                )
            }
        }

        if (policy.requireDisplayNameAndMimeMatch) {
            if (candidate.displayName != prior.displayName || candidate.mimeType != prior.mimeType) {
                return IncrementalDecision.RequiresExamination(
                    reason = IncrementalReason.METADATA_CHANGED,
                    priorItem = prior
                )
            }
        }

        if (policy.requireTrashedFlagMatch) {
            val priorTrashed = extractIsTrashedHint(prior.details)
            if (candidate.isTrashedHint != priorTrashed) {
                return IncrementalDecision.RequiresExamination(
                    reason = IncrementalReason.METADATA_CHANGED,
                    priorItem = prior
                )
            }
        }

        val reused = ReusedHashInfo(
            sha256 = prior.sha256,
            priorScanRunId = prior.scanRunId,
            priorItemId = prior.id,
            reason = IncrementalReason.METADATA_AND_SIZE_UNCHANGED
        )
        return IncrementalDecision.ReusePriorHash(
            priorItem = prior,
            reusedHashInfo = reused,
            reason = IncrementalReason.METADATA_AND_SIZE_UNCHANGED
        )
    }

    companion object {
        private val TRASHED_REGEX = Regex("""isTrashed=(true|false)""")

        fun extractIsTrashedHint(details: String?): Boolean? {
            if (details.isNullOrBlank()) return null
            val match = TRASHED_REGEX.find(details) ?: return null
            return match.groupValues[1].toBooleanStrictOrNull()
        }
    }
}
