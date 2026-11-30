package com.alpha.repairaudit.monitoring.files

import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.FileScanItem
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.Sha256Hex
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreItem

/**
 * Coordinates B6.5 Baseline Data Mapping between Member B's collected metadata/hash outputs
 * and Member A's shared [FileScanItem] contract.
 *
 * Shared-model coordination note (Member A):
 * [FileScanItem] in `core/model` currently does not declare:
 * - `isTrashed: Boolean?` (nullable MediaStore API 30+ trash state)
 * - `providerAuthority: String?`
 * - `location: String?`
 *
 * Because `core/model` is owned by Member A, this mapper populates every required and nullable
 * field on [FileScanItem] and preserves non-null `isTrashed` hints safely inside `details`
 * (and documents unmapped fields in [MappingResult.unmappedNotes]) until Member A adds the
 * coordinated `isTrashed: Boolean?` field on [FileScanItem].
 */
object FileScanItemMapper {

    /**
     * Maps a [CollectedFileMetadata] + [FileHashResult] into a validated [FileScanItem].
     */
    fun map(
        id: String,
        scanRunId: String,
        sessionId: String,
        targetId: String,
        metadata: CollectedFileMetadata,
        hashResult: FileHashResult,
        scannedAtEpochMillis: Long,
        isTrashedHint: Boolean? = null
    ): MappingResult {
        val validSuccess = hashResult.hashStatus == FileHashStatus.SUCCESS &&
            hashResult.sha256 != null &&
            Sha256Hex.isValid(hashResult.sha256)

        val resolvedHashStatus = when {
            validSuccess -> FileHashStatus.SUCCESS
            hashResult.hashStatus == FileHashStatus.SUCCESS -> FileHashStatus.READ_ERROR
            else -> hashResult.hashStatus
        }

        val resolvedAccessStatus = when {
            validSuccess -> FileAccessStatus.READABLE
            hashResult.accessStatus == FileAccessStatus.READABLE &&
                hashResult.hashStatus == FileHashStatus.SUCCESS -> FileAccessStatus.READ_ERROR
            else -> hashResult.accessStatus
        }

        val resolvedClassification = when {
            validSuccess -> EvidenceClassification.OBSERVED
            metadata.accessStatus == FileAccessStatus.READABLE &&
                resolvedHashStatus == FileHashStatus.NOT_ATTEMPTED -> EvidenceClassification.OBSERVED
            else -> EvidenceClassification.UNAVAILABLE
        }

        val failureNote = if (!validSuccess) {
            hashResult.details ?: metadata.failureDetails
        } else {
            null
        }
        val trashedNote = isTrashedHint?.let { "isTrashed=$it" }

        val combinedDetails = listOfNotNull(failureNote, trashedNote)
            .joinToString("; ")
            .ifBlank { null }

        val item = FileScanItem(
            id = id,
            scanRunId = scanRunId,
            sessionId = sessionId,
            targetId = targetId,
            displayName = metadata.displayName,
            documentUri = metadata.documentUri.takeIf { it.isNotBlank() },
            mimeType = metadata.mimeType,
            sizeBytes = metadata.sizeBytes?.takeIf { it >= 0L },
            createdAtEpochMillis = metadata.createdAtEpochMillis?.takeIf { it >= 0L },
            modifiedAtEpochMillis = metadata.modifiedAtEpochMillis?.takeIf { it >= 0L },
            sha256 = if (validSuccess) hashResult.sha256 else null,
            hashStatus = resolvedHashStatus,
            accessStatus = resolvedAccessStatus,
            scannedAtEpochMillis = scannedAtEpochMillis,
            operatingMode = OperatingMode.FULL_REPAIR_SESSION,
            belongsToRepairSession = true,
            classification = resolvedClassification,
            details = combinedDetails,
            providerItemId = metadata.providerItemId?.takeIf { it.isNotBlank() },
            relativePath = metadata.relativePath,
            location = metadata.location?.takeIf { it.isNotBlank() }
        )

        val unmappedNotes = buildList {
            if (isTrashedHint != null) {
                add("isTrashed=$isTrashedHint preserved in details pending Member A FileScanItem schema update")
            }
            if (!metadata.providerAuthority.isNullOrBlank()) {
                add("providerAuthority='${metadata.providerAuthority}' has no dedicated FileScanItem field")
            }
            if (!metadata.location.isNullOrBlank() && metadata.location != metadata.documentUri) {
                add("location='${metadata.location}' has no dedicated FileScanItem field")
            }
        }

        return MappingResult(item = item, unmappedNotes = unmappedNotes)
    }

    /**
     * Convenience mapper for an inspected SAF file ([InspectedFile]) + [FileMetadataCollector].
     */
    fun mapSafInspectedFile(
        id: String,
        scanRunId: String,
        sessionId: String,
        targetId: String,
        inspected: InspectedFile,
        scannedAtEpochMillis: Long
    ): MappingResult {
        val meta = inspected.metadata
        val collected = CollectedFileMetadata(
            documentUri = meta.documentUri,
            providerItemId = meta.documentId.ifBlank { null },
            displayName = meta.displayName,
            providerAuthority = meta.providerAuthority,
            location = meta.documentUri,
            mimeType = meta.mimeType,
            sizeBytes = meta.sizeBytes,
            createdAtEpochMillis = meta.createdAtEpochMillis,
            modifiedAtEpochMillis = meta.modifiedAtEpochMillis,
            isDirectory = meta.isDirectory,
            accessStatus = meta.accessStatus,
            failureDetails = meta.failureDetails
        )
        return map(
            id = id,
            scanRunId = scanRunId,
            sessionId = sessionId,
            targetId = targetId,
            metadata = collected,
            hashResult = inspected.hashResult,
            scannedAtEpochMillis = scannedAtEpochMillis,
            isTrashedHint = null
        )
    }

    /**
     * Convenience mapper for a [MediaStoreItem] preserving nullable [MediaStoreItem.isTrashed].
     */
    fun mapMediaStoreItem(
        id: String,
        scanRunId: String,
        sessionId: String,
        targetId: String,
        item: MediaStoreItem,
        scannedAtEpochMillis: Long,
        metadataCollector: FileMetadataCollector = FileMetadataCollector()
    ): MappingResult {
        val collected = metadataCollector.collectFromMediaStoreItem(item)
        val hashResult = FileHashResult(
            documentUri = item.documentUri,
            sha256 = item.sha256,
            hashStatus = item.hashStatus,
            accessStatus = item.accessStatus,
            bytesRead = item.sizeBytes ?: 0L,
            details = item.failureDetails
        )
        return map(
            id = id,
            scanRunId = scanRunId,
            sessionId = sessionId,
            targetId = targetId,
            metadata = collected,
            hashResult = hashResult,
            scannedAtEpochMillis = scannedAtEpochMillis,
            isTrashedHint = item.isTrashed
        )
    }

    data class MappingResult(
        val item: FileScanItem,
        val unmappedNotes: List<String>
    )
}
