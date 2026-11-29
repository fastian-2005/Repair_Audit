package com.alpha.repairaudit.monitoring.files

import android.Manifest
import android.net.TestUri
import android.os.Build
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.FileScanRequest
import com.alpha.repairaudit.core.model.ReportCoverage
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.fake.FakeFileInventoryRepository
import com.alpha.repairaudit.fake.FakeStore
import com.alpha.repairaudit.monitoring.files.mediastore.MediaCategory
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreAccessManager
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreItem
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreQueryResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicInteger

class FileInventoryEngineTest {

    private fun buildEngine(
        safFiles: List<EnumeratedFile>,
        mediaImages: List<MediaStoreItem>,
        streamBytes: Map<String, ByteArray>,
        hashOpenCounter: AtomicInteger = AtomicInteger(0)
    ): FileInventoryEngine {
        val inventory = FakeFileInventoryRepository(FakeStore())
        val hasher = FileAccessAndHasher(
            openInputStream = { uri ->
                hashOpenCounter.incrementAndGet()
                streamBytes[uri.toString()]?.let { ByteArrayInputStream(it) }
            },
            parseUri = { TestUri(it) },
            ioDispatcher = Dispatchers.Unconfined
        )
        val enumerator = DefaultSafFolderEnumerator(
            queryChildren = { _, parentDocId ->
                if (safFiles.any { it.documentId == parentDocId }) emptyList() else safFiles
            },
            ioDispatcher = Dispatchers.Unconfined
        )
        val safManager = SafFolderManager(
            repository = inventory,
            takePersistablePermission = {},
            checkFolderAccess = { FolderAccessStatus.Accessible },
            resolveDisplayName = { "Documents" },
            enumerator = enumerator,
            fileHasher = hasher,
            parseUri = { TestUri(it) },
            ioDispatcher = Dispatchers.Unconfined
        )
        val mediaManager = MediaStoreAccessManager(
            checkPermission = { it == Manifest.permission.READ_MEDIA_IMAGES },
            queryCategory = { cat, _ ->
                if (cat == MediaCategory.IMAGES) {
                    MediaStoreQueryResult(items = mediaImages)
                } else {
                    MediaStoreQueryResult(items = emptyList())
                }
            },
            fileHasher = hasher,
            parseUri = { TestUri(it) },
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined
        )
        return FileInventoryEngine(
            safFolderManager = safManager,
            mediaStoreAccessManager = mediaManager,
            clock = { 1_735_700_000_000L }
        )
    }

    @Test
    fun collectInventory_reusesUnchangedPriorHashesAndRehashesChangedItemsOnPeriodicScan() = runBlocking {
        val safTree = "content://com.android.externalstorage.documents/tree/primary%3ADocuments"
        val doc1Uri = "$safTree/document/doc1"
        val doc2Uri = "$safTree/document/doc2"
        val imgUri = "content://media/external/images/media/10"

        val safTarget = ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "Documents", safTree)
        val mediaTarget = ScanTarget("media-img", ScanTargetType.MEDIASTORE_IMAGES, "Images")

        val initialBytes = mutableMapOf(
            doc1Uri to "unchanged-doc".toByteArray(),
            doc2Uri to "v1-doc".toByteArray(),
            imgUri to "img-bytes".toByteArray()
        )
        val safList = mutableListOf(
            EnumeratedFile(doc1Uri, "doc1", "unchanged.txt", "text/plain", 13L, 1_000L, false, "unchanged.txt"),
            EnumeratedFile(doc2Uri, "doc2", "changing.txt", "text/plain", 6L, 1_000L, false, "changing.txt")
        )
        val mediaList = mutableListOf(
            MediaStoreItem(
                documentUri = imgUri,
                mediaId = "10",
                displayName = "photo.jpg",
                mimeType = "image/jpeg",
                sizeBytes = 9L,
                dateModifiedEpochMillis = 2_000L,
                isTrashed = false,
                category = MediaCategory.IMAGES
            )
        )

        val streamOpens = AtomicInteger(0)
        val engine = buildEngine(
            safFiles = safList,
            mediaImages = mediaList,
            streamBytes = initialBytes,
            hashOpenCounter = streamOpens
        )

        val baselineRequest = FileScanRequest(
            scanRunId = "baseline-s1",
            sessionId = "s1",
            type = ScanType.BASELINE,
            targets = listOf(safTarget, mediaTarget),
            requestedAtEpochMillis = 1_735_689_600_000L
        )
        val baselineOutput = engine.collectInventory(baselineRequest)
        assertEquals(ScanStatus.COMPLETED, baselineOutput.scanResult.run.status)
        assertEquals(ReportCoverage.COMPLETE_SELECTED_SCOPE, baselineOutput.reportCoverage)
        assertEquals(3, baselineOutput.scanResult.items.size)
        assertEquals(3, streamOpens.get())
        assertFalse(baselineOutput.incrementalStats.incrementalModeActive)

        // Mutate only doc2 for periodic scan; doc1 and img remain unchanged
        streamOpens.set(0)
        initialBytes[doc2Uri] = "v2-modified-doc".toByteArray()
        safList[1] = EnumeratedFile(doc2Uri, "doc2", "changing.txt", "text/plain", 15L, 2_500L, false, "changing.txt")

        val periodicRequest = FileScanRequest(
            scanRunId = "periodic-s1-1",
            sessionId = "s1",
            type = ScanType.PERIODIC,
            targets = listOf(safTarget, mediaTarget),
            requestedAtEpochMillis = 1_735_690_000_000L
        )
        val tracker = ScanProgressTracker()
        val periodicOutput = engine.collectInventory(
            request = periodicRequest,
            priorItems = baselineOutput.scanResult.items,
            progressTracker = tracker
        )

        assertTrue(periodicOutput.incrementalStats.incrementalModeActive)
        assertEquals(3, periodicOutput.incrementalStats.totalEvaluated)
        assertEquals(2, periodicOutput.incrementalStats.reusedHashCount)
        assertEquals(1, periodicOutput.incrementalStats.rehashedMetadataOrTimestampChangedCount)
        // Only doc2 should have opened an InputStream for hashing
        assertEquals(1, streamOpens.get())
        assertEquals(3, periodicOutput.scanResult.run.hashedCount)
        assertEquals(ScanProgressPhase.COMPLETED, tracker.getProgress("s1")?.phase)

        val baselineDoc1Hash = baselineOutput.scanResult.items.first { it.documentUri == doc1Uri }.sha256
        val periodicDoc1Hash = periodicOutput.scanResult.items.first { it.documentUri == doc1Uri }.sha256
        assertEquals(baselineDoc1Hash, periodicDoc1Hash)
    }

    @Test
    fun collectInventory_forceFullScanBypassesIncrementalReuse() = runBlocking {
        val safTree = "content://com.android.externalstorage.documents/tree/primary%3ADocuments"
        val doc1Uri = "$safTree/document/doc1"
        val safTarget = ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "Documents", safTree)
        val safList = listOf(
            EnumeratedFile(doc1Uri, "doc1", "unchanged.txt", "text/plain", 13L, 1_000L, false, "unchanged.txt")
        )
        val streamOpens = AtomicInteger(0)
        val engine = buildEngine(
            safFiles = safList,
            mediaImages = emptyList(),
            streamBytes = mapOf(doc1Uri to "unchanged-doc".toByteArray()),
            hashOpenCounter = streamOpens
        )

        val baselineOutput = engine.collectInventory(
            FileScanRequest("base", "s1", ScanType.BASELINE, listOf(safTarget), 1_000L)
        )
        streamOpens.set(0)

        val forcedPeriodic = engine.collectInventory(
            request = FileScanRequest("per-1", "s1", ScanType.PERIODIC, listOf(safTarget), 2_000L),
            priorItems = baselineOutput.scanResult.items,
            forceFullScan = true
        )

        assertFalse(forcedPeriodic.incrementalStats.incrementalModeActive)
        assertEquals(0, forcedPeriodic.incrementalStats.reusedHashCount)
        assertEquals(1, forcedPeriodic.incrementalStats.fullScanHashedCount)
        assertEquals(1, streamOpens.get())
    }

    @Test
    fun summarizeResult_accuratelyCountsHashesAndFailures() = runBlocking {
        val safTree = "content://com.android.externalstorage.documents/tree/primary%3ADocuments"
        val doc1Uri = "$safTree/document/doc1"
        val docMissingUri = "$safTree/document/docMissing"
        val safTarget = ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "Documents", safTree)
        val safList = listOf(
            EnumeratedFile(doc1Uri, "doc1", "ok.txt", "text/plain", 2L, 1_000L, false, "ok.txt"),
            EnumeratedFile(docMissingUri, "docMissing", "missing.txt", "text/plain", 5L, 1_000L, false, "missing.txt")
        )
        val engine = buildEngine(
            safFiles = safList,
            mediaImages = emptyList(),
            streamBytes = mapOf(doc1Uri to "ok".toByteArray())
        )

        val result = engine.collectInventory(
            FileScanRequest("base", "s1", ScanType.BASELINE, listOf(safTarget), 1_000L)
        )
        val summary = engine.summarizeResult(result.scanResult)

        assertEquals(2, summary.totalEnumerated)
        assertEquals(1, summary.totalHashed)
        assertEquals(1, summary.hashFailedCount)
        assertEquals(1, summary.unavailableCount)
        assertEquals(ScanStatus.COMPLETED, summary.overallStatus)
        assertEquals(ReportCoverage.PARTIAL, result.reportCoverage)
        assertEquals(1, summary.hashStatusCounts[FileHashStatus.SUCCESS])
    }
}
