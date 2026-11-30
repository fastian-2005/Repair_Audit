package com.alpha.repairaudit.monitoring.files

import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.repository.FileInventoryRepository
import com.alpha.repairaudit.monitoring.files.mediastore.MediaCategory
import java.net.URI
import java.net.URLDecoder
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Snapshot of the owner's persisted monitoring scope combining SAF folders and supported
 * MediaStore categories for reuse across session setup and file scans (B6.1).
 */
data class ScanConfigurationSnapshot(
    val safTargets: List<ScanTarget>,
    val mediaTargets: List<ScanTarget>,
    val selectedMediaCategories: Set<MediaCategory>,
    val overlapWarnings: List<String> = emptyList()
) {
    val allTargets: List<ScanTarget>
        get() = safTargets + mediaTargets

    val isEmpty: Boolean
        get() = safTargets.isEmpty() && mediaTargets.isEmpty()
}

/**
 * Maintains the owner's selected monitoring scope in [FileInventoryRepository] so selected
 * SAF folders and supported MediaStore categories persist and can be reused during repair sessions (B6.1).
 */
class ScanConfigurationManager(
    private val repository: FileInventoryRepository
) {

    fun observeConfiguration(): Flow<ScanConfigurationSnapshot> =
        repository.observeScanTargets().map(::toSnapshot)

    suspend fun getConfiguration(): ScanConfigurationSnapshot =
        toSnapshot(repository.getScanTargets())

    /**
     * Enables or disables a supported [MediaCategory] while preserving all selected SAF folders.
     */
    suspend fun setMediaCategoryEnabled(
        category: MediaCategory,
        enabled: Boolean
    ): ScanConfigurationSnapshot {
        val current = getConfiguration()
        val updatedCategories = if (enabled) {
            current.selectedMediaCategories + category
        } else {
            current.selectedMediaCategories - category
        }
        return saveScope(
            safTargets = current.safTargets,
            mediaCategories = updatedCategories
        )
    }

    /**
     * Replaces the selected supported MediaStore categories while preserving selected SAF folders.
     */
    suspend fun replaceMediaCategories(
        categories: Set<MediaCategory>
    ): ScanConfigurationSnapshot {
        val current = getConfiguration()
        return saveScope(
            safTargets = current.safTargets,
            mediaCategories = categories
        )
    }

    /**
     * Updates the selected SAF folder targets while preserving selected MediaStore categories.
     */
    suspend fun replaceSafTargets(safTargets: List<ScanTarget>): ScanConfigurationSnapshot {
        val current = getConfiguration()
        return saveScope(
            safTargets = safTargets,
            mediaCategories = current.selectedMediaCategories
        )
    }

    /**
     * Validates and persists the combined SAF + MediaStore scope into [FileInventoryRepository].
     * Unsupported types such as [ScanTargetType.MEDIASTORE_FILES] are rejected.
     */
    suspend fun saveScope(
        safTargets: List<ScanTarget>,
        mediaCategories: Set<MediaCategory>
    ): ScanConfigurationSnapshot {
        require(safTargets.all { it.type == ScanTargetType.SAF_FOLDER }) {
            "SAF target list can only contain ScanTargetType.SAF_FOLDER entries."
        }
        val normalizedSaf = safTargets.distinctBy { it.id }
        val normalizedMedia = MediaCategory.entries
            .filter { it in mediaCategories }
            .map(::canonicalMediaTarget)

        repository.replaceScanTargets(normalizedSaf + normalizedMedia)
        return ScanConfigurationSnapshot(
            safTargets = normalizedSaf,
            mediaTargets = normalizedMedia,
            selectedMediaCategories = mediaCategories.toSet(),
            overlapWarnings = computeOverlapWarnings(normalizedSaf, normalizedMedia)
        )
    }

    /**
     * Returns the persisted monitoring scope targets ready to be reused in a repair session.
     */
    suspend fun getReusableSessionTargets(): List<ScanTarget> =
        getConfiguration().allTargets

    private fun toSnapshot(storedTargets: List<ScanTarget>): ScanConfigurationSnapshot {
        val saf = storedTargets.filter { it.type == ScanTargetType.SAF_FOLDER }
        val media = storedTargets.filter {
            MediaCategory.fromScanTargetType(it.type) != null
        }
        val categories = media
            .mapNotNull { MediaCategory.fromScanTargetType(it.type) }
            .toSet()
        return ScanConfigurationSnapshot(
            safTargets = saf,
            mediaTargets = media,
            selectedMediaCategories = categories,
            overlapWarnings = computeOverlapWarnings(saf, media)
        )
    }

    companion object {
        internal fun computeOverlapWarnings(
            safTargets: List<ScanTarget>,
            mediaTargets: List<ScanTarget>
        ): List<String> {
            val warnings = mutableListOf<String>()
            for (i in safTargets.indices) {
                for (j in i + 1 until safTargets.size) {
                    if (isSafAncestorOrDescendant(safTargets[i].uri, safTargets[j].uri)) {
                        warnings += "Overlapping SAF targets: ${safTargets[i].displayName} and ${safTargets[j].displayName}."
                    } else if (!hasVerifiableExternalStorageHierarchy(safTargets[i].uri) ||
                        !hasVerifiableExternalStorageHierarchy(safTargets[j].uri)
                    ) {
                        warnings += "The DocumentsProvider hierarchy for ${safTargets[i].displayName} and ${safTargets[j].displayName} could not be verified; comparisons will withhold uncertain findings."
                    }
                }
            }
            if (safTargets.isNotEmpty() && mediaTargets.isNotEmpty()) {
                warnings += "SAF and MediaStore overlap is not guaranteed to have a reliable cross-provider physical-file identity."
            }
            return warnings
        }

        internal fun isSafAncestorOrDescendant(uriA: String?, uriB: String?): Boolean {
            if (uriA.isNullOrBlank() || uriB.isNullOrBlank()) return false
            return try {
                val parsedA = URI(uriA.trim())
                val parsedB = URI(uriB.trim())
                val authA = parsedA.authority?.lowercase().orEmpty()
                val authB = parsedB.authority?.lowercase().orEmpty()
                if (authA != "com.android.externalstorage.documents" ||
                    authB != "com.android.externalstorage.documents"
                ) return false

                val treeIdA = extractSafTreeId(parsedA.rawPath)
                val treeIdB = extractSafTreeId(parsedB.rawPath)
                treeIdA != null && treeIdB != null &&
                    (isTreeIdAncestorOrEqual(treeIdA, treeIdB) ||
                        isTreeIdAncestorOrEqual(treeIdB, treeIdA))
            } catch (_: Exception) {
                false
            }
        }

        private fun hasVerifiableExternalStorageHierarchy(uri: String?): Boolean {
            if (uri.isNullOrBlank()) return false
            return try {
                val parsed = URI(uri.trim())
                parsed.authority.equals("com.android.externalstorage.documents", ignoreCase = true) &&
                    extractSafTreeId(parsed.rawPath) != null
            } catch (_: Exception) {
                false
            }
        }

        private fun extractSafTreeId(rawPath: String?): String? {
            if (rawPath.isNullOrBlank()) return null
            val marker = "/tree/"
            val idx = rawPath.indexOf(marker)
            if (idx < 0) return null
            val afterTree = rawPath.substring(idx + marker.length)
            val encodedSegment = afterTree.substringBefore('/')
            if (encodedSegment.isBlank()) return null
            return URLDecoder.decode(encodedSegment, "UTF-8").trim()
        }

        private fun isTreeIdAncestorOrEqual(ancestor: String, candidate: String): Boolean {
            val normAncestor = ancestor.trimEnd('/')
            val normCandidate = candidate.trimEnd('/')
            if (normAncestor == normCandidate) return true
            if (normAncestor.endsWith(':')) {
                return normCandidate.startsWith(normAncestor)
            }
            return normCandidate.startsWith("$normAncestor/")
        }

        fun canonicalMediaTarget(category: MediaCategory): ScanTarget = when (category) {
            MediaCategory.IMAGES -> ScanTarget(
                id = "target-images",
                type = ScanTargetType.MEDIASTORE_IMAGES,
                displayName = "Images"
            )
            MediaCategory.VIDEO -> ScanTarget(
                id = "target-video",
                type = ScanTargetType.MEDIASTORE_VIDEO,
                displayName = "Videos"
            )
            MediaCategory.AUDIO -> ScanTarget(
                id = "target-audio",
                type = ScanTargetType.MEDIASTORE_AUDIO,
                displayName = "Audio"
            )
        }
    }
}
