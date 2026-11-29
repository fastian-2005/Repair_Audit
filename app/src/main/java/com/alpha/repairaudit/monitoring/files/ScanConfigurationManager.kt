package com.alpha.repairaudit.monitoring.files

import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.repository.FileInventoryRepository
import com.alpha.repairaudit.monitoring.files.mediastore.MediaCategory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Snapshot of the owner's persisted monitoring scope combining SAF folders and supported
 * MediaStore categories for reuse across session setup and file scans (B6.1).
 */
data class ScanConfigurationSnapshot(
    val safTargets: List<ScanTarget>,
    val mediaTargets: List<ScanTarget>,
    val selectedMediaCategories: Set<MediaCategory>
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
            selectedMediaCategories = mediaCategories.toSet()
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
            selectedMediaCategories = categories
        )
    }

    companion object {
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
