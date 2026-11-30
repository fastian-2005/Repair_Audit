package com.alpha.repairaudit.monitoring.files.mediastore

import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.FileScanItem
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.TargetAccessCoverage

/**
 * MediaStore collection categories supported by the V1 audit scanner.
 *
 * Note: Non-media files and Downloads are excluded from MediaStore V1 because
 * `MediaStore.Files` does not reliably represent general non-media files or Downloads
 * under Scoped Storage (Android 10+) and duplicates media collections. Use the SAF Folder Picker
 * for non-media folders such as Downloads or Documents.
 */
enum class MediaCategory {
    IMAGES,
    VIDEO,
    AUDIO;

    fun toScanTargetType(): ScanTargetType = when (this) {
        IMAGES -> ScanTargetType.MEDIASTORE_IMAGES
        VIDEO -> ScanTargetType.MEDIASTORE_VIDEO
        AUDIO -> ScanTargetType.MEDIASTORE_AUDIO
    }

    companion object {
        /**
         * Maps a shared [ScanTargetType] to its V1 [MediaCategory], or `null` if not handled by
         * MediaStore V1 (including [ScanTargetType.MEDIASTORE_FILES], which requires SAF in V1).
         */
        fun fromScanTargetType(type: ScanTargetType): MediaCategory? = when (type) {
            ScanTargetType.MEDIASTORE_IMAGES -> IMAGES
            ScanTargetType.MEDIASTORE_VIDEO -> VIDEO
            ScanTargetType.MEDIASTORE_AUDIO -> AUDIO
            ScanTargetType.MEDIASTORE_FILES -> null
            else -> null
        }

        /**
         * Derives a [MediaCategory] from a MIME type string, or returns `null` when unknown or non-media.
         */
        fun fromMimeType(mimeType: String?): MediaCategory? {
            val normalized = mimeType?.trim()?.lowercase() ?: return null
            return when {
                normalized.startsWith("image/") -> IMAGES
                normalized.startsWith("video/") -> VIDEO
                normalized.startsWith("audio/") -> AUDIO
                else -> null
            }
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
     * Partial access granted for user-selected visual media items only (Android 14+ READ_MEDIA_VISUAL_USER_SELECTED)
     * or scoped System Photo Picker selection.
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
 * Lifetime classification for a URI returned by the System Photo Picker.
 */
enum class UriAccessLifetime {
    /** Persistable URI read permission succeeded and access remains valid. */
    PERSISTABLE,

    /** Grant is temporary (session/process scoped); persistable permission was not granted. */
    TEMPORARY,

    /** URI permission grant has genuinely expired or been revoked (`SecurityException` / `PERMISSION_DENIED`). */
    EXPIRED,

    /**
     * Access could not be verified because the provider is unavailable, a cloud item is offline,
     * or a temporary I/O failure occurred (distinct from an expired/revoked permission grant).
     */
    UNAVAILABLE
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
 * Result of querying a MediaStore collection, distinguishing truncation and query failures
 * from genuinely empty collections.
 */
data class MediaStoreQueryResult(
    val items: List<MediaStoreItem>,
    val isTruncated: Boolean = false,
    val error: String? = null
)

/**
 * Individual media file metadata extracted from Android MediaStore or System Photo Picker.
 */
data class MediaStoreItem(
    val documentUri: String,
    val mediaId: String?,
    val displayName: String?,
    val mimeType: String?,
    val sizeBytes: Long?,
    val dateModifiedEpochMillis: Long?,
    val category: MediaCategory?,
    val relativePath: String? = null,
    /** Nullable as required by project design decisions (SAF lacks universal trash flag; conditional on API 30+). */
    val isTrashed: Boolean? = null,
    val isPending: Boolean? = null,
    val accessStatus: FileAccessStatus = FileAccessStatus.READABLE,
    val sha256: String? = null,
    val hashStatus: FileHashStatus = FileHashStatus.NOT_ATTEMPTED,
    val failureDetails: String? = null,
    /** Populated for System Photo Picker selections to distinguish persistable vs temporary vs expired grants. */
    val accessLifetime: UriAccessLifetime? = null,
    /** MediaStore DATE_ADDED converted to epoch milliseconds when provided by the media provider. */
    val dateAddedEpochMillis: Long? = null
) {
    /**
     * Converts this [MediaStoreItem] into the shared [FileScanItem] contract for inventory persistence.
     *
     * Contract gap note: [FileScanItem] in `core/model` does not currently include an `isTrashed: Boolean?`
     * field, so [isTrashed] cannot be stored on [FileScanItem] without a coordinated shared-model update
     * from Person A.
     */
    fun toFileScanItem(
        id: String,
        scanRunId: String,
        sessionId: String,
        targetId: String,
        scannedAtEpochMillis: Long
    ): FileScanItem {
        val resolvedHash = if (hashStatus == FileHashStatus.SUCCESS) sha256 else null
        val classification = when {
            hashStatus == FileHashStatus.SUCCESS -> EvidenceClassification.OBSERVED
            accessStatus == FileAccessStatus.READABLE -> EvidenceClassification.OBSERVED
            else -> EvidenceClassification.UNAVAILABLE
        }
        val combinedDetails = listOfNotNull(
            failureDetails?.takeIf { it.isNotBlank() },
            isTrashed?.let { "isTrashed=$it" }
        ).joinToString("; ").ifBlank { null }
        val location = when {
            !relativePath.isNullOrBlank() && !displayName.isNullOrBlank() ->
                "${relativePath.trimEnd('/')}/$displayName"
            !relativePath.isNullOrBlank() -> relativePath
            else -> documentUri.takeIf { it.isNotBlank() }
        }

        return FileScanItem(
            id = id,
            scanRunId = scanRunId,
            sessionId = sessionId,
            targetId = targetId,
            displayName = displayName,
            documentUri = documentUri.takeIf { it.isNotBlank() },
            mimeType = mimeType,
            sizeBytes = sizeBytes?.takeIf { it >= 0L },
            createdAtEpochMillis = dateAddedEpochMillis?.takeIf { it >= 0L },
            modifiedAtEpochMillis = dateModifiedEpochMillis?.takeIf { it >= 0L },
            sha256 = resolvedHash,
            hashStatus = hashStatus,
            accessStatus = accessStatus,
            scannedAtEpochMillis = scannedAtEpochMillis,
            classification = classification,
            details = combinedDetails,
            providerItemId = mediaId?.takeIf { it.isNotBlank() },
            relativePath = relativePath?.takeIf { it.isNotBlank() },
            location = location
        )
    }
}

/**
 * Terminal outcome of scanning a MediaStore category collection or Photo Picker selection.
 */
data class MediaStoreScanResult(
    val category: MediaCategory?,
    val accessLevel: PermissionAccessLevel,
    val totalItemsCount: Int,
    val hashedItemsCount: Int,
    val failedItemsCount: Int,
    val items: List<MediaStoreItem>,
    val errors: List<String> = emptyList(),
    val isTruncated: Boolean = false,
    val isPhotoPickerSelection: Boolean = false,
    val isComplete: Boolean = true,
    val isEnumerationComplete: Boolean = isComplete,
    val accessCoverage: TargetAccessCoverage =
        if (accessLevel == PermissionAccessLevel.PARTIAL) TargetAccessCoverage.PARTIAL
        else if (accessLevel == PermissionAccessLevel.FULL) TargetAccessCoverage.COMPLETE
        else TargetAccessCoverage.UNAVAILABLE,
    val consistencyWarnings: List<String> = emptyList()
)
