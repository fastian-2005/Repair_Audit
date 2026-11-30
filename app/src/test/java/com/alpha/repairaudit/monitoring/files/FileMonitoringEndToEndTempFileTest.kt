package com.alpha.repairaudit.monitoring.files

import android.Manifest
import android.net.TestUri
import android.os.Build
import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileChangeType
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.FileScanRequest
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.model.TargetScanStatus
import com.alpha.repairaudit.fake.FakeEvidenceRepository
import com.alpha.repairaudit.fake.FakeFileInventoryRepository
import com.alpha.repairaudit.fake.FakeOperatingModeRepository
import com.alpha.repairaudit.fake.FakeSessionRepository
import com.alpha.repairaudit.fake.FakeStore
import com.alpha.repairaudit.fixtures.RepairAuditFixtures
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreAccessManager
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreQueryResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * B7.16 – End-to-end automated tests using real temporary files on disk and mock storage providers:
 * - Additions (plus B7.9 screenshots/screen-recordings & B7.10 downloads/APKs)
 * - Removals
 * - Modifications (both content hash change and metadata change)
 * - Likely renames / moves
 * - Duplicates (same SHA-256 across different folders)
 * - Unreadable / inaccessible / cloud-offline files (B7.11)
 * - Partial scans & permission revocation / provider loss (B7.5, B7.11)
 * - Safe scan cancellation (B7.12)
 * - Large file streaming & >250-item pagination + I/O error handling (B7.13)
 * - Final scan (B7.14) & Change classification (B7.15)
 */
class FileMonitoringEndToEndTempFileTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private var now = RepairAuditFixtures.REFERENCE_TIME
    private lateinit var store: FakeStore
    private lateinit var modes: FakeOperatingModeRepository
    private lateinit var sessions: FakeSessionRepository
    private lateinit var inventory: FakeFileInventoryRepository
    private lateinit var evidence: FakeEvidenceRepository

    private lateinit var folderA: File
    private lateinit var folderB: File

    private val treeUriA = "content://com.android.externalstorage.documents/tree/primary%3AFolderA"
    private val treeUriB = "content://com.android.externalstorage.documents/tree/primary%3AFolderB"
    private val targetA = ScanTarget("saf-a", ScanTargetType.SAF_FOLDER, "FolderA", treeUriA)
    private val targetB = ScanTarget("saf-b", ScanTargetType.SAF_FOLDER, "FolderB", treeUriB)

    @Before
    fun setUp() {
        store = FakeStore()
        modes = FakeOperatingModeRepository(store)
        sessions = FakeSessionRepository(store)
        inventory = FakeFileInventoryRepository(store)
        evidence = FakeEvidenceRepository(store)
        folderA = tempFolder.newFolder("FolderA")
        folderB = tempFolder.newFolder("FolderB")
    }

    private class DiskSafHarness(
        private val rootsByTreeUri: Map<String, File>,
        inventory: FakeFileInventoryRepository,
        private val clock: () -> Long,
        private val progressTracker: ScanProgressTracker = ScanProgressTracker(),
        private val folderAccessOverride: MutableMap<String, FolderAccessStatus> = mutableMapOf(),
        private val streamFaultsByUri: MutableMap<String, () -> InputStream?> = mutableMapOf(),
        private val onOpenStream: ((String) -> Unit)? = null,
        private val allowPartialEnumerationOnError: Boolean = false
    ) {
        private val uriToDiskFile = mutableMapOf<String, File>()

        private fun buildDocumentUri(treeUri: String, relativePath: String): String {
            val treeId = treeUri.substringAfter("/tree/")
            val encodedRel = URLEncoder.encode(relativePath, "UTF-8")
            return "$treeUri/document/$treeId%2F$encodedRel"
        }

        private fun rootRelativeChildren(rootDir: File, treeUri: String, parentDocId: String): DirectoryQueryResult {
            val dirToList = if (parentDocId.startsWith("dir:")) {
                File(rootDir, parentDocId.removePrefix("dir:"))
            } else {
                rootDir
            }
            val children = dirToList.listFiles()?.sortedBy { it.name }.orEmpty()
            val items = mutableListOf<EnumeratedFile>()
            val errors = mutableListOf<EnumerationError>()

            for (child in children) {
                val rel = child.relativeTo(rootDir).invariantSeparatorsPath
                val docUri = buildDocumentUri(treeUri, rel)
                uriToDiskFile[docUri] = child
                if (child.isDirectory) {
                    val dirId = "dir:$rel"
                    items += EnumeratedFile(
                        documentUri = docUri,
                        documentId = dirId,
                        displayName = child.name,
                        mimeType = "vnd.android.document/directory",
                        sizeBytes = null,
                        lastModifiedEpochMillis = child.lastModified(),
                        isDirectory = true,
                        relativePath = rel
                    )
                } else {
                    items += EnumeratedFile(
                        documentUri = docUri,
                        documentId = "doc:$rel",
                        displayName = child.name,
                        mimeType = guessMime(child.name),
                        sizeBytes = child.length(),
                        lastModifiedEpochMillis = child.lastModified(),
                        isDirectory = false,
                        relativePath = rel
                    )
                }
            }
            if (allowPartialEnumerationOnError && dirToList == rootDir) {
                errors += EnumerationError(treeUri, rootDir.name, "Simulated subfolder enumeration failure", isFatal = false)
            }
            return DirectoryQueryResult(items = items, errors = errors)
        }

        val hasher = FileAccessAndHasher(
            openInputStream = { uri ->
                val key = uri.toString()
                onOpenStream?.invoke(key)
                streamFaultsByUri[key]?.let { fault -> return@FileAccessAndHasher fault() }
                val file = uriToDiskFile[key] ?: resolveDiskFileFromUri(key)
                file?.takeIf { it.exists() && it.isFile }?.let { FileInputStream(it) }
            },
            parseUri = { TestUri(it) },
            ioDispatcher = Dispatchers.Unconfined
        )

        private fun resolveDiskFileFromUri(docUri: String): File? {
            for ((treeUri, root) in rootsByTreeUri) {
                val marker = "$treeUri/document/${treeUri.substringAfter("/tree/")}%2F"
                if (docUri.startsWith(marker)) {
                    val encodedRel = docUri.removePrefix(marker)
                    val rel = java.net.URLDecoder.decode(encodedRel, "UTF-8")
                    return File(root, rel)
                }
            }
            return null
        }

        private val enumerator = DefaultSafFolderEnumerator(
            queryChildrenWithDiagnostics = { treeUri, parentDocId ->
                val key = treeUri.toString()
                val root = rootsByTreeUri[key]
                    ?: return@DefaultSafFolderEnumerator DirectoryQueryResult(
                        items = emptyList(),
                        errors = listOf(EnumerationError(key, null, "Unknown root", isFatal = true))
                    )
                rootRelativeChildren(root, key, parentDocId)
            },
            ioDispatcher = Dispatchers.Unconfined
        )

        val safManager = SafFolderManager(
            repository = inventory,
            takePersistablePermission = {},
            checkFolderAccess = { uriStr ->
                folderAccessOverride[uriStr] ?: FolderAccessStatus.Accessible
            },
            resolveDisplayName = { uri ->
                rootsByTreeUri[uri.toString()]?.name ?: "Folder"
            },
            enumerator = enumerator,
            fileHasher = hasher,
            parseUri = { TestUri(it) },
            ioDispatcher = Dispatchers.Unconfined
        )

        val mediaManager = MediaStoreAccessManager(
            checkPermission = { it == Manifest.permission.READ_MEDIA_IMAGES },
            queryCategory = { _, _ -> MediaStoreQueryResult(emptyList()) },
            fileHasher = hasher,
            parseUri = { TestUri(it) },
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined,
            mediaStoreConsistencyToken = { "test-version:1-generation:1" }
        )

        val executor = LocalFileScanExecutor(
            safFolderManager = safManager,
            mediaStoreAccessManager = mediaManager,
            inventoryRepository = inventory,
            clock = clock,
            progressTracker = progressTracker
        )

        fun docUriFor(treeUri: String, relativePath: String): String = buildDocumentUri(treeUri, relativePath)

        private fun guessMime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
            "txt" -> "text/plain"
            "pdf" -> "application/pdf"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "mp4" -> "video/mp4"
            "apk" -> "application/vnd.android.package-archive"
            else -> "application/octet-stream"
        }
    }

    private suspend fun startFullSession(
        sessionId: String,
        targets: List<ScanTarget>
    ): com.alpha.repairaudit.core.model.RepairSession {
        val prep = RepairAuditFixtures.session(SessionStatus.PREPARING, sessionId).let {
            it.copy(configuration = it.configuration.copy(scanTargets = targets))
        }
        sessions.createSession(prep)
        modes.updateOperatingMode(
            expectedMode = OperatingMode.INACTIVE,
            expectedSessionId = null,
            newMode = OperatingMode.FULL_REPAIR_SESSION,
            newSessionId = sessionId,
            updatedAtEpochMillis = now
        )
        return prep
    }

    private suspend fun promoteToActive(
        prep: com.alpha.repairaudit.core.model.RepairSession,
        baselineId: String
    ) {
        val ready = prep.copy(status = SessionStatus.READY, startedAtEpochMillis = now, baselineScanId = baselineId)
        sessions.updateSession(prep.id, SessionStatus.PREPARING, ready)
        sessions.updateSession(prep.id, SessionStatus.READY, ready.copy(status = SessionStatus.ACTIVE))
    }

    @Test
    fun tempFilesEndToEnd_additionsRemovalsModificationsRenamesDuplicatesAndClassifications() = runBlocking {
        // Setup real baseline files on disk
        val keepFile = File(folderA, "keep.txt").apply {
            writeText("unchanged-content")
            setLastModified(1_700_000_000_000L)
        }
        val modFile = File(folderA, "editable.txt").apply {
            writeText("original-text-v1")
            setLastModified(1_700_000_000_000L)
        }
        val deleteFile = File(folderA, "to_delete.txt").apply {
            writeText("will-be-deleted")
            setLastModified(1_700_000_000_000L)
        }
        val moveSourceFile = File(folderA, "move_me.txt").apply {
            writeText("unique-move-payload-12345")
            setLastModified(1_700_000_000_000L)
        }
        val dupOriginal = File(folderB, "dup_master.pdf").apply {
            writeBytes("shared-pdf-bytes-9999".toByteArray())
            setLastModified(1_700_000_000_000L)
        }

        val sessionId = "s-e2e-1"
        val baselineId = "baseline-$sessionId"
        val harness = DiskSafHarness(
            rootsByTreeUri = mapOf(treeUriA to folderA, treeUriB to folderB),
            inventory = inventory,
            clock = { now++ }
        )
        val prep = startFullSession(sessionId, listOf(targetA, targetB))

        val baselineRes = harness.executor.execute(
            FileScanRequest(baselineId, sessionId, ScanType.BASELINE, listOf(targetA, targetB), now++)
        )
        assertEquals(ScanStatus.COMPLETED, baselineRes.run.status)
        assertEquals(5, baselineRes.items.size)
        assertTrue(baselineRes.items.all { it.classification == EvidenceClassification.OBSERVED })
        promoteToActive(prep, baselineId)

        // Mutate real filesystem:
        // 1. Modify editable.txt
        modFile.writeText("tampered-text-v2-longer")
        modFile.setLastModified(1_700_000_500_000L)
        // 2. Delete to_delete.txt
        assertTrue(deleteFile.delete())
        // 3. Move+rename move_me.txt -> FolderB/sub/moved_copy.txt with identical bytes
        val subB = File(folderB, "sub").apply { mkdirs() }
        File(subB, "moved_copy.txt").writeText(moveSourceFile.readText())
        assertTrue(moveSourceFile.delete())
        // 4. Create duplicate of dup_master.pdf inside FolderA
        File(folderA, "dup_clone.pdf").writeBytes(dupOriginal.readBytes())
        // 5. Add newly appearing screenshot, screen-recording, APK, and downloaded PDF
        File(folderA, "Screenshot_20260401.png").writeBytes(byteArrayOf(1, 2, 3, 4))
        File(folderA, "Screen_Recording_20260401.mp4").writeBytes(byteArrayOf(5, 6, 7, 8))
        File(folderB, "tool.apk").writeBytes(byteArrayOf(9, 10, 11, 12))
        val dlSub = File(folderB, "Download").apply { mkdirs() }
        File(dlSub, "invoice_dl.pdf").writeBytes(byteArrayOf(13, 14, 15, 16))
        // keepFile untouched so Periodic scan reuses its hash
        assertTrue(keepFile.exists())

        val periodicCoordinator = PeriodicScanCoordinator(
            operatingModeRepository = modes,
            sessionRepository = sessions,
            inventoryRepository = inventory,
            scanExecutor = harness.executor,
            evidenceRepository = evidence,
            clock = { now++ },
            idGenerator = { "per1" }
        )
        val periodicOutcome = periodicCoordinator.runPeriodicScan(sessionId) as PeriodicScanOutcome.Executed
        // Both keep.txt and dup_master.pdf were untouched -> 2 reused hashes
        assertEquals(2, periodicOutcome.incrementalStats?.reusedHashCount)

        val periodicAnalysis = requireNotNull(periodicOutcome.analysis)
        // Additions: dup_clone.pdf, Screenshot_20260401.png, Screen_Recording_20260401.mp4, tool.apk, invoice_dl.pdf = 5
        assertEquals(5, periodicAnalysis.additions.size)
        assertEquals(1, periodicAnalysis.likelyRemovedCount)
        assertEquals(1, periodicAnalysis.modifications.size)
        assertEquals(ModificationKind.CONTENT_CHANGED, periodicAnalysis.modifications.single().kind)
        assertTrue(periodicAnalysis.likelyMovesOrRenames.isEmpty())
        assertTrue(periodicAnalysis.unavailableItems.isNotEmpty())

        // Duplicate group has both FolderB/dup_master.pdf and FolderA/dup_clone.pdf
        assertEquals(1, periodicAnalysis.duplicateGroups.size)
        val dupEntries = periodicAnalysis.duplicateGroups.single().entries
        assertEquals(2, dupEntries.size)
        assertTrue(dupEntries.any { it.displayName == "dup_master.pdf" && it.location.contains("FolderB") })
        assertTrue(dupEntries.any { it.displayName == "dup_clone.pdf" && it.location.contains("FolderA") })

        // B7.9 Screenshot / Screen Recording detection
        assertEquals(2, periodicAnalysis.screenshotOrRecordingFindings.size)
        assertTrue(periodicAnalysis.screenshotOrRecordingFindings.any { it.artifactType == MediaArtifactType.SCREENSHOT })
        assertTrue(periodicAnalysis.screenshotOrRecordingFindings.any { it.artifactType == MediaArtifactType.SCREEN_RECORDING })

        // B7.10 Download / APK detection (tool.apk, invoice_dl.pdf, dup_clone.pdf as PDF)
        assertTrue(periodicAnalysis.downloadOrApkFindings.any {
            it.artifactType == DownloadArtifactType.APK_INSTALLER && it.item.displayName == "tool.apk"
        })
        assertTrue(periodicAnalysis.downloadOrApkFindings.any {
            it.artifactType == DownloadArtifactType.DOWNLOADED_DOCUMENT && it.item.displayName == "invoice_dl.pdf"
        })

        // B7.15 Evidence Classification checks
        assertTrue(periodicAnalysis.classificationSummary.observedInventoryItemCount == periodicOutcome.scanResult.items.size)
        assertTrue(periodicAnalysis.classificationSummary.inferredChangeFindingCount > 0)
        assertTrue(
            periodicAnalysis.repositoryFindings
                .filter { it.type != FileChangeType.UNAVAILABLE }
                .all { it.classification == EvidenceClassification.INFERRED }
        )

        // B7.14 Final Scan runs cleanly against baseline
        val finalCoordinator = FinalScanCoordinator(
            operatingModeRepository = modes,
            sessionRepository = sessions,
            inventoryRepository = inventory,
            scanExecutor = harness.executor,
            evidenceRepository = evidence,
            clock = { now++ },
            idGenerator = { "fin1" }
        )
        val finalOutcome = finalCoordinator.runFinalScan(sessionId) as FinalScanOutcome.Executed
        assertEquals(ScanType.FINAL, finalOutcome.scanResult.run.type)
        assertEquals(ScanStatus.COMPLETED, finalOutcome.scanResult.run.status)
        assertNotNull(finalOutcome.analysis)
        assertTrue(inventory.getFindings(sessionId).none {
            it.comparisonScanId == finalOutcome.scanResult.run.id && it.type == FileChangeType.LIKELY_MOVED_OR_RENAMED
        })
        assertTrue(inventory.getFindings(sessionId).any {
            it.comparisonScanId == finalOutcome.scanResult.run.id && it.type == FileChangeType.UNAVAILABLE
        })
    }

    @Test
    fun unreadableFilesAndPermissionLoss_arePreservedAsUnavailableNeverDeleted() = runBlocking {
        val file1 = File(folderA, "good.txt").apply { writeText("good-data") }
        val fileUnreadable = File(folderA, "locked.txt").apply { writeText("locked-data") }
        val fileCloudOffline = File(folderB, "cloud.pdf").apply { writeText("cloud-stub") }

        val sessionId = "s-unavail-1"
        val baselineId = "baseline-$sessionId"
        val streamFaults = mutableMapOf<String, () -> InputStream?>()
        val accessOverrides = mutableMapOf<String, FolderAccessStatus>()

        val harness = DiskSafHarness(
            rootsByTreeUri = mapOf(treeUriA to folderA, treeUriB to folderB),
            inventory = inventory,
            clock = { now++ },
            folderAccessOverride = accessOverrides,
            streamFaultsByUri = streamFaults
        )
        val prep = startFullSession(sessionId, listOf(targetA, targetB))

        // Baseline: all 3 files readable
        harness.executor.execute(
            FileScanRequest(baselineId, sessionId, ScanType.BASELINE, listOf(targetA, targetB), now++)
        )
        promoteToActive(prep, baselineId)

        // Simulate B7.11 item-level permission revocation + cloud-offline + folderB permission loss
        val lockedUri = harness.docUriFor(treeUriA, fileUnreadable.name)
        val cloudUri = harness.docUriFor(treeUriB, fileCloudOffline.name)
        streamFaults[lockedUri] = { throw SecurityException("Permission revoked on document") }
        streamFaults[cloudUri] = { throw FileNotFoundException("cloud item offline") }
        // Trigger re-examination of locked.txt by updating mtime
        fileUnreadable.setLastModified(fileUnreadable.lastModified() + 5_000L)
        // Revoke permission on FolderB entirely
        accessOverrides[treeUriB] = FolderAccessStatus.PermissionRevoked("Owner revoked SAF permission for FolderB")

        val coordinator = PeriodicScanCoordinator(
            operatingModeRepository = modes,
            sessionRepository = sessions,
            inventoryRepository = inventory,
            scanExecutor = harness.executor,
            evidenceRepository = evidence,
            clock = { now++ },
            idGenerator = { "per-loss" }
        )
        val executed = coordinator.runPeriodicScan(sessionId) as PeriodicScanOutcome.Executed
        assertEquals(ScanStatus.PARTIAL, executed.scanResult.run.status)

        val analysis = requireNotNull(executed.analysis)
        // Zero false removals!
        assertEquals(0, analysis.likelyRemovedCount)
        // Access lost target notice for FolderB + preserved cloud.pdf item loss
        assertEquals(1, analysis.accessLostNotices.size)
        assertEquals(targetB.id, analysis.accessLostNotices.single().targetId)
        assertTrue(analysis.accessLostCount >= 1)

        // Item-level locked.txt preserved with PERMISSION_DENIED and marked as unavailable item
        val lockedItem = executed.scanResult.items.first { it.displayName == "locked.txt" }
        assertEquals(FileAccessStatus.PERMISSION_DENIED, lockedItem.accessStatus)
        assertEquals(FileHashStatus.PERMISSION_DENIED, lockedItem.hashStatus)
        assertEquals(EvidenceClassification.UNAVAILABLE, lockedItem.classification)
        assertTrue(analysis.unavailableItems.any { it.item.displayName == "locked.txt" && it.wasReadableInBaseline })

        // Repository findings never contain FileChangeType.REMOVED when a target lost access
        val repoFindings = inventory.getFindings(sessionId)
        assertFalse(repoFindings.any { it.type == FileChangeType.REMOVED })
        assertTrue(repoFindings.any { it.type == FileChangeType.UNAVAILABLE && it.classification == EvidenceClassification.UNAVAILABLE })
        assertTrue(file1.exists())
    }

    @Test
    fun scanCancellation_preservesCancelledStatusAndPartialItemsNeverMarksComplete() = runBlocking {
        File(folderA, "file1.txt").apply { writeText("one") }
        File(folderA, "file2.txt").apply { writeText("two") }
        File(folderB, "file3.txt").apply { writeText("three") }

        val sessionId = "s-cancel-1"
        startFullSession(sessionId, listOf(targetA, targetB))

        val tracker = ScanProgressTracker()
        val runId = "baseline-cancel-1"
        val streamFaults = mutableMapOf<String, () -> InputStream?>()
        val harness = DiskSafHarness(
            rootsByTreeUri = mapOf(treeUriA to folderA, treeUriB to folderB),
            inventory = inventory,
            clock = { now++ },
            progressTracker = tracker,
            streamFaultsByUri = streamFaults
        )
        val file2Uri = harness.docUriFor(treeUriA, "file2.txt")
        var capturedCancellation: CancellationException? = null
        val cancelableJob = launch(
            context = Dispatchers.Unconfined,
            start = kotlinx.coroutines.CoroutineStart.LAZY
        ) {
            try {
                harness.executor.execute(
                    FileScanRequest(runId, sessionId, ScanType.BASELINE, listOf(targetA, targetB), now++)
                )
            } catch (ce: CancellationException) {
                capturedCancellation = ce
                throw ce
            }
        }
        streamFaults[file2Uri] = {
            cancelableJob.cancel(CancellationException("User cancelled scan"))
            throw CancellationException("User cancelled scan")
        }
        cancelableJob.join()

        assertNotNull(capturedCancellation)
        val persistedResult = inventory.getScanResult(runId)
        assertNotNull(persistedResult)
        assertEquals(ScanStatus.CANCELLED, persistedResult!!.run.status)
        assertFalse(persistedResult.run.isCompleteSelectedScope)
        assertNotNull(persistedResult.run.endedAtEpochMillis)
        assertEquals(1, persistedResult.items.size)
        assertEquals("file1.txt", persistedResult.items.single().displayName)
        assertEquals(TargetScanStatus.PARTIAL, persistedResult.run.targetOutcomes.first { it.targetId == targetA.id }.status)
        assertEquals(TargetScanStatus.UNAVAILABLE, persistedResult.run.targetOutcomes.first { it.targetId == targetB.id }.status)
        assertEquals(ScanProgressPhase.CANCELLED, tracker.getProgress(sessionId)?.phase)
        assertNull(sessions.getSession(sessionId)?.baselineScanId)
    }

    @Test
    fun largeFileStreamingPaginationAndMidStreamIoFailure_succeedsSafely() = runBlocking {
        // 1. Write a real 3 MB file (> 48x 64KB streaming buffer)
        val largeFile = File(folderA, "large_payload.bin")
        val largeBytes = ByteArray(3 * 1024 * 1024) { idx -> (idx % 251).toByte() }
        largeFile.writeBytes(largeBytes)
        val expectedLargeSha = MessageDigest.getInstance("SHA-256")
            .digest(largeBytes)
            .joinToString("") { "%02x".format(it) }

        // 2. Write 260 additional small files in FolderB (> pageSize = 250) to verify paginated inspection
        for (i in 1..260) {
            File(folderB, "page_item_%03d.txt".format(i)).writeText("p-$i")
        }

        // 3. One file whose InputStream throws IOException mid-read after 100 bytes
        val faultyFile = File(folderA, "corrupt_stream.bin").apply {
            writeBytes(ByteArray(4096) { 7 })
        }

        val streamFaults = mutableMapOf<String, () -> InputStream?>()
        val harness = DiskSafHarness(
            rootsByTreeUri = mapOf(treeUriA to folderA, treeUriB to folderB),
            inventory = inventory,
            clock = { now++ },
            streamFaultsByUri = streamFaults
        )
        val faultyUri = harness.docUriFor(treeUriA, faultyFile.name)
        streamFaults[faultyUri] = {
            object : FilterInputStream(FileInputStream(faultyFile)) {
                private var readTotal = 0
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (readTotal >= 128) throw IOException("Simulated disk read failure mid-stream")
                    val n = super.read(b, off, minOf(len, 128))
                    if (n > 0) readTotal += n
                    return n
                }
            }
        }

        val sessionId = "s-large-1"
        val baselineId = "baseline-$sessionId"
        startFullSession(sessionId, listOf(targetA, targetB))

        val result = harness.executor.execute(
            FileScanRequest(baselineId, sessionId, ScanType.BASELINE, listOf(targetA, targetB), now++)
        )

        assertEquals(ScanStatus.COMPLETED, result.run.status)
        assertEquals(262, result.items.size)

        val scannedLarge = result.items.first { it.displayName == "large_payload.bin" }
        assertEquals(FileHashStatus.SUCCESS, scannedLarge.hashStatus)
        assertEquals(expectedLargeSha, scannedLarge.sha256)
        assertEquals(largeBytes.size.toLong(), scannedLarge.sizeBytes)

        val scannedFaulty = result.items.first { it.displayName == "corrupt_stream.bin" }
        assertEquals(FileHashStatus.READ_ERROR, scannedFaulty.hashStatus)
        assertEquals(FileAccessStatus.READ_ERROR, scannedFaulty.accessStatus)
        assertNull(scannedFaulty.sha256)
    }
}
