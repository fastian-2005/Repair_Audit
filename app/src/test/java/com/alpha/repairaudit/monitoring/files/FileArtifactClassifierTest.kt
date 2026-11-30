package com.alpha.repairaudit.monitoring.files

import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.FileScanItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FileArtifactClassifierTest {

    private fun additionOf(
        id: String,
        targetId: String = "target-1",
        targetName: String = "Documents",
        displayName: String,
        mimeType: String?,
        documentUri: String,
        details: String? = null
    ): AdditionFinding {
        val item = FileScanItem(
            id = id,
            scanRunId = "scan-1",
            sessionId = "s-1",
            targetId = targetId,
            displayName = displayName,
            documentUri = documentUri,
            mimeType = mimeType,
            sizeBytes = 1024L,
            createdAtEpochMillis = 1_000L,
            modifiedAtEpochMillis = 1_000L,
            sha256 = "a".repeat(64),
            hashStatus = FileHashStatus.SUCCESS,
            accessStatus = FileAccessStatus.READABLE,
            scannedAtEpochMillis = 2_000L,
            classification = EvidenceClassification.OBSERVED,
            details = details
        )
        return AdditionFinding(
            targetId = targetId,
            targetDisplayName = targetName,
            item = item,
            location = FileChangeDetectionEngine.formatLocation(item, targetName),
            appearedSincePreviousScan = true,
            explanation = "Added"
        )
    }

    @Test
    fun classifyMediaArtifact_detectsScreenshotsByFilenameAndPathWithoutRecordingScreen() {
        val byName = additionOf(
            id = "s1",
            targetName = "Images",
            displayName = "Screenshot_20260401_101500.png",
            mimeType = "image/png",
            documentUri = "content://media/external/images/media/101"
        )
        val byPath = additionOf(
            id = "s2",
            targetName = "Images",
            displayName = "IMG_8842.jpg",
            mimeType = "image/jpeg",
            documentUri = "content://media/external/images/media/102",
            details = "relativePath=Pictures/Screenshots/"
        )
        val normalPhoto = additionOf(
            id = "p1",
            targetName = "Images",
            displayName = "IMG_20260401_101500.jpg",
            mimeType = "image/jpeg",
            documentUri = "content://media/external/images/media/103",
            details = "relativePath=DCIM/Camera/"
        )

        val f1 = FileArtifactClassifier.classifyMediaArtifact(byName)
        val f2 = FileArtifactClassifier.classifyMediaArtifact(byPath)
        val f3 = FileArtifactClassifier.classifyMediaArtifact(normalPhoto)

        assertNotNull(f1)
        assertEquals(MediaArtifactType.SCREENSHOT, f1!!.artifactType)
        assertTrue(f1.explanation.contains("not live screen recording", ignoreCase = true) ||
            f1.explanation.contains("file detection only", ignoreCase = true))

        assertNotNull(f2)
        assertEquals(MediaArtifactType.SCREENSHOT, f2!!.artifactType)
        assertTrue(f2.matchedSignals.any { it.startsWith("path:") })

        assertNull(f3)
    }

    @Test
    fun classifyMediaArtifact_detectsScreenRecordingsByFilenamePrefixAndPath() {
        val byName = additionOf(
            id = "r1",
            targetName = "Video",
            displayName = "Screen_Recording_20260401.mp4",
            mimeType = "video/mp4",
            documentUri = "content://media/external/video/media/201"
        )
        val byPath = additionOf(
            id = "r2",
            targetName = "Video",
            displayName = "capture_01.mkv",
            mimeType = "video/x-matroska",
            documentUri = "content://media/external/video/media/202",
            details = "relativePath=Movies/Screenrecordings/"
        )
        val byPrefix = additionOf(
            id = "r3",
            targetName = "Video",
            displayName = "scr_20260401_1200.mp4",
            mimeType = "video/mp4",
            documentUri = "content://media/external/video/media/203"
        )
        val normalVideo = additionOf(
            id = "v1",
            targetName = "Video",
            displayName = "VID_20260401.mp4",
            mimeType = "video/mp4",
            documentUri = "content://media/external/video/media/204",
            details = "relativePath=DCIM/Camera/"
        )

        assertEquals(MediaArtifactType.SCREEN_RECORDING, FileArtifactClassifier.classifyMediaArtifact(byName)?.artifactType)
        assertEquals(MediaArtifactType.SCREEN_RECORDING, FileArtifactClassifier.classifyMediaArtifact(byPath)?.artifactType)
        assertEquals(MediaArtifactType.SCREEN_RECORDING, FileArtifactClassifier.classifyMediaArtifact(byPrefix)?.artifactType)
        assertNull(FileArtifactClassifier.classifyMediaArtifact(normalVideo))
    }

    @Test
    fun classifyDownloadOrApk_detectsApkInstallersAndDownloadedDocuments() {
        val apkInsideDownloads = additionOf(
            id = "a1",
            targetName = "Downloads",
            displayName = "remote-support.apk",
            mimeType = "application/vnd.android.package-archive",
            documentUri = "content://com.android.externalstorage.documents/tree/primary%3ADownload/document/primary%3ADownload%2Fremote-support.apk"
        )
        val splitApkOutsideDownloads = additionOf(
            id = "a2",
            targetName = "Temp",
            displayName = "bundle.apks",
            mimeType = "application/octet-stream",
            documentUri = "content://com.android.externalstorage.documents/tree/primary%3ATemp/document/primary%3ATemp%2Fbundle.apks"
        )
        val pdfInDownloads = additionOf(
            id = "d1",
            targetName = "Downloads",
            displayName = "receipt.pdf",
            mimeType = "application/pdf",
            documentUri = "content://com.android.externalstorage.documents/tree/primary%3ADownload/document/primary%3ADownload%2Freceipt.pdf"
        )
        val customDocInDownloads = additionOf(
            id = "d2",
            targetName = "Downloads",
            displayName = "notes.bin",
            mimeType = "application/octet-stream",
            documentUri = "content://com.android.externalstorage.documents/tree/primary%3ADownload/document/primary%3ADownload%2Fnotes.bin"
        )
        val cameraPhoto = additionOf(
            id = "img1",
            targetName = "Images",
            displayName = "IMG_999.jpg",
            mimeType = "image/jpeg",
            documentUri = "content://media/external/images/media/999",
            details = "relativePath=DCIM/Camera/"
        )

        val fApk1 = FileArtifactClassifier.classifyDownloadOrApk(apkInsideDownloads)
        assertNotNull(fApk1)
        assertEquals(DownloadArtifactType.APK_INSTALLER, fApk1!!.artifactType)
        assertTrue(fApk1.matchedSignals.contains("location:Downloads"))

        val fApk2 = FileArtifactClassifier.classifyDownloadOrApk(splitApkOutsideDownloads)
        assertNotNull(fApk2)
        assertEquals(DownloadArtifactType.APK_INSTALLER, fApk2!!.artifactType)

        val fDoc1 = FileArtifactClassifier.classifyDownloadOrApk(pdfInDownloads)
        assertNotNull(fDoc1)
        assertEquals(DownloadArtifactType.DOWNLOADED_DOCUMENT, fDoc1!!.artifactType)

        val fDoc2 = FileArtifactClassifier.classifyDownloadOrApk(customDocInDownloads)
        assertNotNull(fDoc2)
        assertEquals(DownloadArtifactType.DOWNLOADED_DOCUMENT, fDoc2!!.artifactType)

        assertNull(FileArtifactClassifier.classifyDownloadOrApk(cameraPhoto))
    }
}
