package com.alpha.repairaudit.monitoring.files

import com.alpha.repairaudit.core.model.FileScanItem
import java.net.URLDecoder

/**
 * Classification for newly appearing screenshot and screen-recording files (B7.9).
 * This performs file detection within the monitored scope, not live screen recording.
 */
enum class MediaArtifactType {
    SCREENSHOT,
    SCREEN_RECORDING
}

/**
 * Detection finding for a newly appearing screenshot or screen-recording file (B7.9).
 */
data class DetectedMediaArtifactFinding(
    val targetId: String,
    val targetDisplayName: String,
    val item: FileScanItem,
    val location: String,
    val artifactType: MediaArtifactType,
    val matchedSignals: List<String>,
    val appearedSincePreviousScan: Boolean,
    val explanation: String
)

/**
 * Classification for newly appearing downloaded documents and APK installer files (B7.10).
 */
enum class DownloadArtifactType {
    APK_INSTALLER,
    DOWNLOADED_DOCUMENT
}

/**
 * Detection finding for a newly appearing downloaded document or APK file (B7.10).
 */
data class DetectedDownloadOrApkFinding(
    val targetId: String,
    val targetDisplayName: String,
    val item: FileScanItem,
    val location: String,
    val artifactType: DownloadArtifactType,
    val matchedSignals: List<String>,
    val appearedSincePreviousScan: Boolean,
    val explanation: String
)

/**
 * Classifies newly discovered [FileScanItem]s using available MIME types, filenames,
 * extensions, and path/details metadata for B7.9 and B7.10.
 */
object FileArtifactClassifier {

    private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "heic", "heif", "bmp", "gif")
    private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "mov", "3gp", "avi", "m4v")
    private val APK_EXTENSIONS = setOf("apk", "apks", "xapk", "apkm", "aab")
    private val DOCUMENT_EXTENSIONS = setOf(
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
        "txt", "csv", "rtf", "odt", "ods", "odp", "epub",
        "zip", "rar", "7z", "tar", "gz", "json", "xml", "html", "htm"
    )

    private val APK_MIME_TYPES = setOf(
        "application/vnd.android.package-archive",
        "application/x-apk",
        "application/octet-stream+apk"
    )

    private val DOCUMENT_MIME_TYPES = setOf(
        "application/pdf",
        "application/msword",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/vnd.ms-excel",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.ms-powerpoint",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "application/vnd.oasis.opendocument.text",
        "application/rtf",
        "application/zip",
        "application/x-zip-compressed",
        "application/x-rar-compressed",
        "application/x-7z-compressed",
        "application/x-tar",
        "application/gzip",
        "text/plain",
        "text/csv",
        "text/html",
        "application/json"
    )

    private val SCREENSHOT_NAME_TOKENS = listOf(
        "screenshot", "screen_shot", "screen-shot",
        "screencap", "screen_cap", "screen-cap",
        "screengrab", "screen_grab"
    )

    private val SCREENSHOT_PATH_SEGMENTS = listOf(
        "screenshots", "pictures/screenshots", "dcim/screenshots"
    )

    private val SCREEN_RECORDING_NAME_TOKENS = listOf(
        "screenrecord", "screen_record", "screen-record",
        "screenrecording", "screen_recording", "screen-recording",
        "screen_rec", "screen-rec", "screenrec"
    )

    private val SCREEN_RECORDING_PATH_SEGMENTS = listOf(
        "screenrecorder", "screenrecordings", "screen_recordings",
        "movies/screenrecordings", "dcim/screenrecordings", "screenrecords"
    )

    private val DOWNLOAD_PATH_SEGMENTS = listOf(
        "/download/", "/downloads/", "relativepath=download", "relativepath=downloads"
    )

    /**
     * Evaluates a newly appeared [addition] for B7.9 (screenshot / screen-recording file detection).
     */
    fun classifyMediaArtifact(addition: AdditionFinding): DetectedMediaArtifactFinding? {
        val item = addition.item
        val nameLower = item.displayName.orEmpty().lowercase()
        val ext = extensionOf(nameLower)
        val mimeLower = item.mimeType.orEmpty().trim().lowercase()
        val searchablePath = buildSearchablePath(item, addition.location)

        val isImage = mimeLower.startsWith("image/") || ext in IMAGE_EXTENSIONS
        val isVideo = mimeLower.startsWith("video/") || ext in VIDEO_EXTENSIONS

        if (isVideo) {
            val signals = mutableListOf<String>()
            if (mimeLower.startsWith("video/")) signals += "mime:$mimeLower"
            if (ext in VIDEO_EXTENSIONS) signals += "ext:.$ext"
            SCREEN_RECORDING_NAME_TOKENS.firstOrNull { nameLower.contains(it) }?.let {
                signals += "filename:$it"
            }
            SCREEN_RECORDING_PATH_SEGMENTS.firstOrNull { searchablePath.contains(it) }?.let {
                signals += "path:$it"
            }
            if (nameLower.startsWith("scr_") || nameLower.startsWith("rec_")) {
                signals += "filenamePrefix"
            }
            if (signals.any { it.startsWith("filename") || it.startsWith("path") }) {
                return DetectedMediaArtifactFinding(
                    targetId = addition.targetId,
                    targetDisplayName = addition.targetDisplayName,
                    item = item,
                    location = addition.location,
                    artifactType = MediaArtifactType.SCREEN_RECORDING,
                    matchedSignals = signals.distinct(),
                    appearedSincePreviousScan = addition.appearedSincePreviousScan,
                    explanation = "Newly appearing screen-recording file '${item.displayName ?: item.id}' at '${addition.location}' (file detection only, not live screen recording; signals: ${signals.distinct().joinToString(", ")})."
                )
            }
        }

        if (isImage) {
            val signals = mutableListOf<String>()
            if (mimeLower.startsWith("image/")) signals += "mime:$mimeLower"
            if (ext in IMAGE_EXTENSIONS) signals += "ext:.$ext"
            SCREENSHOT_NAME_TOKENS.firstOrNull { nameLower.contains(it) }?.let {
                signals += "filename:$it"
            }
            SCREENSHOT_PATH_SEGMENTS.firstOrNull { searchablePath.contains(it) }?.let {
                signals += "path:$it"
            }
            if (signals.any { it.startsWith("filename") || it.startsWith("path") }) {
                return DetectedMediaArtifactFinding(
                    targetId = addition.targetId,
                    targetDisplayName = addition.targetDisplayName,
                    item = item,
                    location = addition.location,
                    artifactType = MediaArtifactType.SCREENSHOT,
                    matchedSignals = signals.distinct(),
                    appearedSincePreviousScan = addition.appearedSincePreviousScan,
                    explanation = "Newly appearing screenshot file '${item.displayName ?: item.id}' at '${addition.location}' (file detection only; signals: ${signals.distinct().joinToString(", ")})."
                )
            }
        }

        return null
    }

    /**
     * Evaluates a newly appeared [addition] for B7.10 (downloaded document / APK file detection).
     */
    fun classifyDownloadOrApk(addition: AdditionFinding): DetectedDownloadOrApkFinding? {
        val item = addition.item
        val nameLower = item.displayName.orEmpty().lowercase()
        val ext = extensionOf(nameLower)
        val mimeLower = item.mimeType.orEmpty().trim().lowercase()
        val searchablePath = buildSearchablePath(item, addition.location)
        val inDownloadsScope = DOWNLOAD_PATH_SEGMENTS.any { searchablePath.contains(it) } ||
            addition.targetDisplayName.contains("download", ignoreCase = true)

        // Check APK installer first (even if inside Downloads)
        if (mimeLower in APK_MIME_TYPES || ext in APK_EXTENSIONS) {
            val signals = buildList {
                if (mimeLower in APK_MIME_TYPES) add("mime:$mimeLower")
                if (ext in APK_EXTENSIONS) add("ext:.$ext")
                if (inDownloadsScope) add("location:Downloads")
            }
            return DetectedDownloadOrApkFinding(
                targetId = addition.targetId,
                targetDisplayName = addition.targetDisplayName,
                item = item,
                location = addition.location,
                artifactType = DownloadArtifactType.APK_INSTALLER,
                matchedSignals = signals,
                appearedSincePreviousScan = addition.appearedSincePreviousScan,
                explanation = "Newly appearing Android package/APK file '${item.displayName ?: item.id}' at '${addition.location}' (signals: ${signals.joinToString(", ")})."
            )
        }

        val isDocumentType = mimeLower in DOCUMENT_MIME_TYPES ||
            mimeLower.startsWith("text/") ||
            mimeLower.startsWith("application/vnd.openxmlformats-") ||
            mimeLower.startsWith("application/vnd.oasis.opendocument.") ||
            ext in DOCUMENT_EXTENSIONS

        val isMediaType = mimeLower.startsWith("image/") ||
            mimeLower.startsWith("video/") ||
            mimeLower.startsWith("audio/")

        if (isDocumentType || (inDownloadsScope && !isMediaType)) {
            val signals = buildList {
                if (mimeLower.isNotBlank() && isDocumentType) add("mime:$mimeLower")
                if (ext in DOCUMENT_EXTENSIONS) add("ext:.$ext")
                if (inDownloadsScope) add("location:Downloads")
            }.ifEmpty { listOf("location:Downloads") }

            return DetectedDownloadOrApkFinding(
                targetId = addition.targetId,
                targetDisplayName = addition.targetDisplayName,
                item = item,
                location = addition.location,
                artifactType = DownloadArtifactType.DOWNLOADED_DOCUMENT,
                matchedSignals = signals,
                appearedSincePreviousScan = addition.appearedSincePreviousScan,
                explanation = "Newly appearing downloaded document '${item.displayName ?: item.id}' at '${addition.location}' (signals: ${signals.joinToString(", ")})."
            )
        }

        return null
    }

    private fun extensionOf(fileNameLower: String): String {
        val dot = fileNameLower.lastIndexOf('.')
        return if (dot in 1 until fileNameLower.length - 1) {
            fileNameLower.substring(dot + 1)
        } else {
            ""
        }
    }

    private fun buildSearchablePath(item: FileScanItem, location: String): String {
        val decodedUri = item.documentUri?.let {
            try {
                URLDecoder.decode(it, "UTF-8")
            } catch (_: Exception) {
                it
            }
        }.orEmpty()
        return listOfNotNull(
            location,
            decodedUri,
            item.details,
            item.displayName
        ).joinToString(" ").lowercase().replace('\\', '/')
    }
}
