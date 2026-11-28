package com.alpha.repairaudit.monitoring.files.mediastore

import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.ScanTargetType

/**
 * MediaStore collection categories supported by the audit scanner.
 */
enum class MediaCategory {
    IMAGES,
    VIDEO,
    AUDIO,
    FILES_DOWNLOADS;

    fun toScanTargetType(): ScanTargetType = when (this) {
        IMAGES -> ScanTargetType.MEDIASTORE_IMAGES
        VIDEO -> ScanTargetType.MEDIASTORE_VIDEO
        AUDIO -> ScanTargetType.MEDIASTORE_AUDIO
        FILES_DOWNLOADS -> ScanTargetType.MEDIASTORE_FILES
    }

    companion object {
        fun fromScanTargetType(type: ScanTargetType): MediaCategory? = when (type) {
            ScanTargetType.MEDIASTORE_IMAGES -> IMAGES
            ScanTargetType.MEDIASTORE_VIDEO -> VIDEO
            ScanTargetType.MEDIASTORE_AUDIO -> AUDIO
            ScanTargetType.MEDIASTORE_FILES -> FILES_DOWNLOADS
            else -> null
        }
    }
}

/**
 * Level of permission granted to access a specific MediaStore category.
 */
enum class PermissionAccessLevel {
    /**
     * Full access granted for all items in the media collection (e.g. READ_MEDIA_IMAGES or READ_EXTERNAL_STORAGE).
     */
    FULL,

    /**
     * Partial access granted for user-selected visual media items only (Android 14+ READ_MEDIA_VISUAL_USER_SELECTED).
     */
    PARTIAL,

    /**
     * Media permission was explicitly denied or not requested.
     */
    DENIED,

    /**
     * Category access is not supported by the current Android SDK or device configuration.
     */
    UNSUPPORTED
}

/**
 * Detailed accessibility status for a MediaStore category.
 */
data class MediaCategoryAccess(
    val category: MediaCategory,
    val accessLevel: PermissionAccessLevel,
    val requiredPermissions: List<String>,
    val grantedPermissions: List<String>,
    val accessibleItemsCount: Int = 0,
    val details: String? = null
)

/**
 * Individual media file metadata extracted from Android MediaStore.
 */
data class MediaStoreItem(
    val documentUri: String,
    val mediaId: String,
    val displayName: String?,
    val mimeType: String?,
    val sizeBytes: Long?,
    val dateModifiedEpochMillis: Long?,
    val category: MediaCategory,
    val relativePath: String? = null,
    /** Nullable as required by project design decisions (SAF lacks universal trash flag; conditional on API 30+). */
    val isTrashed: Boolean? = null,
    val isPending: Boolean? = null,
    val accessStatus: FileAccessStatus = FileAccessStatus.READABLE,
    val sha256: String? = null,
    val hashStatus: FileHashStatus = FileHashStatus.NOT_ATTEMPTED,
    val failureDetails: String? = null
)

/**
 * Terminal outcome of scanning a MediaStore category collection.
 */
data class MediaStoreScanResult(
    val category: MediaCategory,
    val accessLevel: PermissionAccessLevel,
    val totalItemsCount: Int,
    val hashedItemsCount: Int,
    val failedItemsCount: Int,
    val items: List<MediaStoreItem>,
    val errors: List<String> = emptyList(),
    val isComplete: Boolean = true
)
