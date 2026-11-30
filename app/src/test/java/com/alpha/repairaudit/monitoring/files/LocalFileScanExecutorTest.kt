package com.alpha.repairaudit.monitoring.files

import android.Manifest
import android.net.TestUri
import android.os.Build
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.FileScanRequest
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.model.TargetScanStatus
import com.alpha.repairaudit.fake.FakeFileInventoryRepository
import com.alpha.repairaudit.fake.FakeSessionRepository
import com.alpha.repairaudit.fake.FakeStore
import com.alpha.repairaudit.fixtures.RepairAuditFixtures
import com.alpha.repairaudit.monitoring.files.mediastore.MediaCategory
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreAccessManager
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreItem
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreQueryResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.FileNotFoundException

class LocalFileScanExecutorTest {

    // ── Helper builders ──────────────────────────────────────────────────────

    private fun buildSafManager(
        inventory: FakeFileInventoryRepository,
        folderAccess: FolderAccessStatus = FolderAccessStatus.Accessible,
        filesMap: Map<String, ByteArray> = emptyMap(),
        enumeratedFiles: List<EnumeratedFile> = emptyList()
    ): SafFolderManager {
        val hasher = FileAccessAndHasher(
            openInputStream = { uri -> filesMap[uri.toString()]?.let { ByteArrayInputStream(it) } },
            parseUri = { TestUri(it) },
            ioDispatcher = Dispatchers.Unconfined
        )
        val enumerator = DefaultSafFolderEnumerator(
            queryChildren = { _, parentDocId ->
                // Return files only from root (not recursing into them)
                if (enumeratedFiles.any { it.documentId == parentDocId }) emptyList()
                else enumeratedFiles
            },
            ioDispatcher = Dispatchers.Unconfined
        )
        return SafFolderManager(
            repository = inventory,
            takePersistablePermission = {},
            checkFolderAccess = { folderAccess },
            resolveDisplayName = { "Documents" },
            enumerator = enumerator,
            fileHasher = hasher,
            parseUri = { TestUri(it) },
            ioDispatcher = Dispatchers.Unconfined
        )
    }

    private fun buildMediaManager(
        permissions: Set<String> = setOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_AUDIO
        ),
        itemsPerCategory: Map<MediaCategory, List<MediaStoreItem>> = emptyMap(),
        openInputStream: (android.net.Uri) -> java.io.InputStream? = { null }
    ): MediaStoreAccessManager {
        val hasher = FileAccessAndHasher(
            openInputStream = openInputStream,
            parseUri = { TestUri(it) },
            ioDispatcher = Dispatchers.Unconfined
        )
        return MediaStoreAccessManager(
            checkPermission = { it in permissions },
            queryCategory = { cat, _ ->
                MediaStoreQueryResult(items = itemsPerCategory[cat] ?: emptyList())
            },
            fileHasher = hasher,
            parseUri = { TestUri(it) },
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined,
            mediaStoreConsistencyToken = { "test-version:1-generation:1" }
        )
    }

    private fun makeRequest(
        store: FakeStore,
        sessions: FakeSessionRepository,
        status: SessionStatus = SessionStatus.PREPARING,
        sessionId: String = "s-test",
        targets: List<ScanTarget>
    ): Pair<FileScanRequest, FakeFileInventoryRepository> {
        val inventory = FakeFileInventoryRepository(store)
        val session = RepairAuditFixtures.session(status, sessionId).copy(
            configuration = RepairAuditFixtures.session(status, sessionId).configuration.copy(
                scanTargets = targets
            )
        )
        runBlocking { sessions.createSession(session) }
        return FileScanRequest(
            scanRunId = "baseline-$sessionId",
            sessionId = sessionId,
            type = ScanType.BASELINE,
            targets = targets,
            requestedAtEpochMillis = 1_735_689_650_000L
        ) to inventory
    }

    // ── Original tests (kept) ────────────────────────────────────────────────

    @Test
    fun execute_completeSafAndMediaStoreTargets_persistsCompletedRunAndHashes() = runBlocking {
        val store = FakeStore()
        val sessions = FakeSessionRepository(store)
        val inventory = FakeFileInventoryRepository(store)
        val session = RepairAuditFixtures.session(SessionStatus.PREPARING, "s-exec-1")
        sessions.createSession(session)

        val safUri = "content://com.android.externalstorage.documents/tree/primary%3ADocuments"
        val docUri = "$safUri/document/doc1"
        val mediaUri = "content://media/external/images/media/42"

        val safTarget = ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "Documents", safUri)
        val mediaTarget = ScanTarget("media-img", ScanTargetType.MEDIASTORE_IMAGES, "Images")
        val contentBytes = mapOf(
            docUri to "hello-saf".toByteArray(),
            mediaUri to "hello-media".toByteArray()
        )

        val hasher = FileAccessAndHasher(
            openInputStream = { uri -> contentBytes[uri.toString()]?.let { ByteArrayInputStream(it) } },
            parseUri = { TestUri(it) },
            ioDispatcher = Dispatchers.Unconfined
        )
        val enumerator = DefaultSafFolderEnumerator(
            queryChildren = { _, parentDocId ->
                if (parentDocId != "doc1") {
                    listOf(
                        EnumeratedFile(
                            documentUri = docUri,
                            documentId = "doc1",
                            displayName = "doc1.txt",
                            mimeType = "text/plain",
                            sizeBytes = 9L,
                            lastModifiedEpochMillis = 1_000L,
                            isDirectory = false,
                            relativePath = "doc1.txt"
                        )
                    )
                } else emptyList()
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
                    MediaStoreQueryResult(
                        items = listOf(
                            MediaStoreItem(
                                documentUri = mediaUri,
                                mediaId = "42",
                                displayName = "photo.jpg",
                                mimeType = "image/jpeg",
                                sizeBytes = 11L,
                                dateModifiedEpochMillis = 2_000L,
                                category = MediaCategory.IMAGES
                            )
                        )
                    )
                } else MediaStoreQueryResult(emptyList())
            },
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
            clock = { 1_735_689_700_000L }
        )

        val reqTargets = session.configuration.scanTargets
        val result = executor.execute(
            FileScanRequest(
                scanRunId = "baseline-s-exec-1",
                sessionId = session.id,
                type = ScanType.BASELINE,
                targets = reqTargets,
                requestedAtEpochMillis = 1_735_689_650_000L
            )
        )

        assertEquals(ScanStatus.COMPLETED, result.run.status)
        assertEquals(1, result.run.itemCount)
        assertEquals(1, result.run.hashedCount)
        assertEquals(TargetScanStatus.COMPLETE, result.run.targetOutcomes.single().status)
        assertEquals(FileHashStatus.SUCCESS, result.items.single().hashStatus)
        assertNotNull(inventory.getScanResult("baseline-s-exec-1"))

        val store2 = FakeStore()
        val sessions2 = FakeSessionRepository(store2)
        val inventory2 = FakeFileInventoryRepository(store2)
        val session2 = session.copy(
            id = "s-exec-2",
            configuration = session.configuration.copy(scanTargets = listOf(safTarget, mediaTarget))
        )
        sessions2.createSession(session2)
        val executor2 = LocalFileScanExecutor(safManager, mediaManager, inventory2, clock = { 1_735_689_700_000L })
        val result2 = executor2.execute(
            FileScanRequest("baseline-s-exec-2", "s-exec-2", ScanType.BASELINE, listOf(safTarget, mediaTarget), 1_735_689_650_000L)
        )
        assertEquals(ScanStatus.COMPLETED, result2.run.status)
        assertEquals(2, result2.run.itemCount)
        assertEquals(2, result2.run.hashedCount)
    }

    @Test
    fun execute_revokedSafTarget_recordsUnavailableOutcome() = runBlocking {
        val store = FakeStore()
        val sessions = FakeSessionRepository(store)
        val inventory = FakeFileInventoryRepository(store)
        val session = RepairAuditFixtures.session(SessionStatus.PREPARING, "s-exec-fail")
        sessions.createSession(session)

        val safManager = SafFolderManager(
            repository = inventory,
            takePersistablePermission = {},
            checkFolderAccess = { FolderAccessStatus.PermissionRevoked("Permission revoked") },
            resolveDisplayName = { "Documents" },
            parseUri = { TestUri(it) },
            ioDispatcher = Dispatchers.Unconfined
        )
        val mediaManager = MediaStoreAccessManager(
            checkPermission = { false },
            queryCategory = { _, _ -> MediaStoreQueryResult(emptyList()) },
            fileHasher = FileAccessAndHasher(openInputStream = { null }),
            parseUri = { TestUri(it) },
            ioDispatcher = Dispatchers.Unconfined
        )

        val executor = LocalFileScanExecutor(
            safFolderManager = safManager,
            mediaStoreAccessManager = mediaManager,
            inventoryRepository = inventory,
            clock = { 1_735_689_700_000L }
        )
        val result = executor.execute(
            FileScanRequest(
                scanRunId = "baseline-s-exec-fail",
                sessionId = session.id,
                type = ScanType.BASELINE,
                targets = session.configuration.scanTargets,
                requestedAtEpochMillis = 1_735_689_650_000L
            )
        )

        assertEquals(ScanStatus.FAILED, result.run.status)
        assertEquals(TargetScanStatus.UNAVAILABLE, result.run.targetOutcomes.single().status)
    }

    // ── B6.4: Hash failures do NOT downgrade an enumeration-complete MediaStore target ─

    @Test
    fun execute_mediaStoreEnumerationCompleteButHashFails_targetStillComplete() = runBlocking {
        val store = FakeStore()
        val sessions = FakeSessionRepository(store)
        val mediaUri = "content://media/external/images/media/55"
        val mediaTarget = ScanTarget("target-images", ScanTargetType.MEDIASTORE_IMAGES, "Images")
        val session = RepairAuditFixtures.session(SessionStatus.PREPARING, "s-hashfail").copy(
            configuration = RepairAuditFixtures.session(SessionStatus.PREPARING, "s-hashfail")
                .configuration.copy(scanTargets = listOf(mediaTarget))
        )
        sessions.createSession(session)
        val inventory = FakeFileInventoryRepository(store)

        val hasher = FileAccessAndHasher(
            openInputStream = { throw SecurityException("Cloud item requires login") },
            parseUri = { TestUri(it) },
            ioDispatcher = Dispatchers.Unconfined
        )
        val mediaManager = MediaStoreAccessManager(
            checkPermission = { it == Manifest.permission.READ_MEDIA_IMAGES },
            queryCategory = { _, _ ->
                MediaStoreQueryResult(items = listOf(
                    MediaStoreItem(
                        documentUri = mediaUri,
                        mediaId = "55",
                        displayName = "cloud.jpg",
                        mimeType = "image/jpeg",
                        sizeBytes = 500L,
                        dateModifiedEpochMillis = 1_000L,
                        category = MediaCategory.IMAGES
                    )
                ))
            },
            fileHasher = hasher,
            parseUri = { TestUri(it) },
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined,
            mediaStoreConsistencyToken = { "test-version:1-generation:1" }
        )
        val safManager = buildSafManager(inventory)

        val executor = LocalFileScanExecutor(
            safFolderManager = safManager,
            mediaStoreAccessManager = mediaManager,
            inventoryRepository = inventory,
            clock = { 1_735_689_700_000L }
        )
        val result = executor.execute(
            FileScanRequest(
                scanRunId = "baseline-s-hashfail",
                sessionId = session.id,
                type = ScanType.BASELINE,
                targets = listOf(mediaTarget),
                requestedAtEpochMillis = 1_735_689_650_000L
            )
        )

        // Enumeration finished (1 item found), so outcome should be COMPLETE even though hashing failed
        assertEquals(TargetScanStatus.COMPLETE, result.run.targetOutcomes.single().status)
        assertEquals(ScanStatus.COMPLETED, result.run.status)
        assertEquals(1, result.run.itemCount)
        assertEquals(0, result.run.hashedCount)

        // Individual item records failure details
        val item = result.items.single()
        assertEquals(FileHashStatus.PERMISSION_DENIED, item.hashStatus)
        assertNull(item.sha256)
    }

    @Test
    fun execute_mediaStoreCloudOffline_recordedSeparatelyEnumerationStillComplete() = runBlocking {
        val store = FakeStore()
        val sessions = FakeSessionRepository(store)
        val uriOnline = "content://media/external/images/media/10"
        val uriOffline = "content://media/external/images/media/11"
        val mediaTarget = ScanTarget("target-images", ScanTargetType.MEDIASTORE_IMAGES, "Images")
        val session = RepairAuditFixtures.session(SessionStatus.PREPARING, "s-cloud").copy(
            configuration = RepairAuditFixtures.session(SessionStatus.PREPARING, "s-cloud")
                .configuration.copy(scanTargets = listOf(mediaTarget))
        )
        sessions.createSession(session)
        val inventory = FakeFileInventoryRepository(store)

        val contentBytes = mapOf(uriOnline to "online content".toByteArray())
        val hasher = FileAccessAndHasher(
            openInputStream = { uri ->
                contentBytes[uri.toString()]?.let { ByteArrayInputStream(it) }
                    ?: throw FileNotFoundException("Not available offline in cloud")
            },
            parseUri = { TestUri(it) },
            ioDispatcher = Dispatchers.Unconfined
        )
        val items = listOf(
            MediaStoreItem(
                documentUri = uriOnline,
                mediaId = "10",
                displayName = "online.jpg",
                mimeType = "image/jpeg",
                sizeBytes = 14L,
                dateModifiedEpochMillis = 1_000L,
                category = MediaCategory.IMAGES
            ),
            MediaStoreItem(
                documentUri = uriOffline,
                mediaId = "11",
                displayName = "offline.jpg",
                mimeType = "image/jpeg",
                sizeBytes = 300L,
                dateModifiedEpochMillis = 2_000L,
                category = MediaCategory.IMAGES
            )
        )
        val mediaManager = MediaStoreAccessManager(
            checkPermission = { it == Manifest.permission.READ_MEDIA_IMAGES },
            queryCategory = { _, _ -> MediaStoreQueryResult(items = items) },
            fileHasher = hasher,
            parseUri = { TestUri(it) },
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined,
            mediaStoreConsistencyToken = { "test-version:1-generation:1" }
        )
        val safManager = buildSafManager(inventory)

        val executor = LocalFileScanExecutor(
            safFolderManager = safManager,
            mediaStoreAccessManager = mediaManager,
            inventoryRepository = inventory,
            clock = { 1_735_689_700_000L }
        )
        val result = executor.execute(
            FileScanRequest(
                scanRunId = "baseline-s-cloud",
                sessionId = session.id,
                type = ScanType.BASELINE,
                targets = listOf(mediaTarget),
                requestedAtEpochMillis = 1_735_689_650_000L
            )
        )

        // Enumeration complete: 2 items found
        assertEquals(TargetScanStatus.COMPLETE, result.run.targetOutcomes.single().status)
        assertEquals(ScanStatus.COMPLETED, result.run.status)
        assertEquals(2, result.run.itemCount)
        assertEquals(1, result.run.hashedCount)

        val onlineItem = result.items.first { it.documentUri == uriOnline }
        val offlineItem = result.items.first { it.documentUri == uriOffline }
        assertEquals(FileHashStatus.SUCCESS, onlineItem.hashStatus)
        assertNotNull(onlineItem.sha256)
        assertEquals(FileHashStatus.CLOUD_ITEM_OFFLINE, offlineItem.hashStatus)
        assertNull(offlineItem.sha256)
    }

    // ── B6.2: Initial scan with mixed accessible + inaccessible SAF files ────

    @Test
    fun execute_safMixedAccessible_permissionDeniedRecordedSeparately() = runBlocking {
        val store = FakeStore()
        val sessions = FakeSessionRepository(store)
        val safUri = "content://com.android.externalstorage.documents/tree/primary%3ADocuments"
        val okUri = "$safUri/document/ok.txt"
        val deniedUri = "$safUri/document/denied.txt"
        val safTarget = ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "Documents", safUri)
        val session = RepairAuditFixtures.session(SessionStatus.PREPARING, "s-saf-mixed").copy(
            configuration = RepairAuditFixtures.session(SessionStatus.PREPARING, "s-saf-mixed")
                .configuration.copy(scanTargets = listOf(safTarget))
        )
        sessions.createSession(session)
        val inventory = FakeFileInventoryRepository(store)

        val okContent = mapOf(okUri to "accessible content".toByteArray())
        val hasher = FileAccessAndHasher(
            openInputStream = { uri ->
                if (uri.toString() == deniedUri) throw SecurityException("Access denied")
                okContent[uri.toString()]?.let { ByteArrayInputStream(it) }
            },
            parseUri = { TestUri(it) },
            ioDispatcher = Dispatchers.Unconfined
        )
        val enumeratedFiles = listOf(
            EnumeratedFile(
                documentUri = okUri,
                documentId = "ok.txt",
                displayName = "ok.txt",
                mimeType = "text/plain",
                sizeBytes = 18L,
                lastModifiedEpochMillis = 1_000L,
                isDirectory = false,
                relativePath = "ok.txt"
            ),
            EnumeratedFile(
                documentUri = deniedUri,
                documentId = "denied.txt",
                displayName = "denied.txt",
                mimeType = "text/plain",
                sizeBytes = 100L,
                lastModifiedEpochMillis = 2_000L,
                isDirectory = false,
                relativePath = "denied.txt"
            )
        )
        val enumerator = DefaultSafFolderEnumerator(
            queryChildren = { _, parentDocId ->
                if (enumeratedFiles.any { it.documentId == parentDocId }) emptyList()
                else enumeratedFiles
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

        val executor = LocalFileScanExecutor(
            safFolderManager = safManager,
            mediaStoreAccessManager = buildMediaManager(),
            inventoryRepository = inventory,
            clock = { 1_735_689_700_000L }
        )
        val result = executor.execute(
            FileScanRequest(
                scanRunId = "baseline-s-saf-mixed",
                sessionId = session.id,
                type = ScanType.BASELINE,
                targets = listOf(safTarget),
                requestedAtEpochMillis = 1_735_689_650_000L
            )
        )

        assertEquals(2, result.run.itemCount)
        assertEquals(1, result.run.hashedCount)

        val okItem = result.items.first { it.documentUri == okUri }
        val deniedItem = result.items.first { it.documentUri == deniedUri }

        assertEquals(FileHashStatus.SUCCESS, okItem.hashStatus)
        assertNotNull(okItem.sha256)

        assertEquals(FileHashStatus.PERMISSION_DENIED, deniedItem.hashStatus)
        assertNull(deniedItem.sha256)
        assertEquals(FileAccessStatus.PERMISSION_DENIED, deniedItem.accessStatus)
    }

    // ── B6.2: BaselineScanSummary ────────────────────────────────────────────

    @Test
    fun summarizeResult_mixedHashOutcomes_correctCounts() = runBlocking {
        val store = FakeStore()
        val sessions = FakeSessionRepository(store)
        val uriA = "content://media/external/images/media/1"
        val uriB = "content://media/external/images/media/2"
        val uriC = "content://media/external/images/media/3"
        val mediaTarget = ScanTarget("target-images", ScanTargetType.MEDIASTORE_IMAGES, "Images")
        val session = RepairAuditFixtures.session(SessionStatus.PREPARING, "s-summary").copy(
            configuration = RepairAuditFixtures.session(SessionStatus.PREPARING, "s-summary")
                .configuration.copy(scanTargets = listOf(mediaTarget))
        )
        sessions.createSession(session)
        val inventory = FakeFileInventoryRepository(store)

        val contentBytes = mapOf(uriA to "aaa".toByteArray())
        val hasher = FileAccessAndHasher(
            openInputStream = { uri ->
                contentBytes[uri.toString()]?.let { ByteArrayInputStream(it) }
                    ?: if (uri.toString() == uriB) throw SecurityException("Denied")
                    else throw FileNotFoundException("Not available offline in cloud")
            },
            parseUri = { TestUri(it) },
            ioDispatcher = Dispatchers.Unconfined
        )
        val mediaItems = listOf(
            MediaStoreItem(documentUri = uriA, mediaId = "1", displayName = "a.jpg",
                mimeType = "image/jpeg", sizeBytes = 3L, dateModifiedEpochMillis = 1_000L, category = MediaCategory.IMAGES),
            MediaStoreItem(documentUri = uriB, mediaId = "2", displayName = "b.jpg",
                mimeType = "image/jpeg", sizeBytes = 100L, dateModifiedEpochMillis = 2_000L, category = MediaCategory.IMAGES),
            MediaStoreItem(documentUri = uriC, mediaId = "3", displayName = "c.jpg",
                mimeType = "image/jpeg", sizeBytes = 200L, dateModifiedEpochMillis = 3_000L, category = MediaCategory.IMAGES)
        )
        val mediaManager = MediaStoreAccessManager(
            checkPermission = { it == Manifest.permission.READ_MEDIA_IMAGES },
            queryCategory = { _, _ -> MediaStoreQueryResult(items = mediaItems) },
            fileHasher = hasher,
            parseUri = { TestUri(it) },
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined,
            mediaStoreConsistencyToken = { "test-version:1-generation:1" }
        )

        val executor = LocalFileScanExecutor(
            safFolderManager = buildSafManager(inventory),
            mediaStoreAccessManager = mediaManager,
            inventoryRepository = inventory,
            clock = { 1_735_689_700_000L }
        )
        val result = executor.execute(
            FileScanRequest(
                scanRunId = "baseline-s-summary",
                sessionId = session.id,
                type = ScanType.BASELINE,
                targets = listOf(mediaTarget),
                requestedAtEpochMillis = 1_735_689_650_000L
            )
        )

        val summary = executor.summarizeResult(result)
        assertEquals(3, summary.totalEnumerated)
        assertEquals(1, summary.totalHashed)
        assertEquals(2, summary.hashFailedCount)
        assertEquals(ScanStatus.COMPLETED, summary.overallStatus)
        assertTrue(summary.hashStatusCounts.containsKey(FileHashStatus.SUCCESS))
        assertEquals(1, summary.hashStatusCounts[FileHashStatus.SUCCESS])
    }

    // ── B6.4: MediaStore PROVIDER_UNAVAILABLE still records per-item details ─

    @Test
    fun execute_mediaStoreProviderUnavailable_itemRecordedWithNullHash() = runBlocking {
        val store = FakeStore()
        val sessions = FakeSessionRepository(store)
        val unavailableUri = "BAD_URI_CANNOT_PARSE"
        val mediaTarget = ScanTarget("target-images", ScanTargetType.MEDIASTORE_IMAGES, "Images")
        val session = RepairAuditFixtures.session(SessionStatus.PREPARING, "s-unavailable").copy(
            configuration = RepairAuditFixtures.session(SessionStatus.PREPARING, "s-unavailable")
                .configuration.copy(scanTargets = listOf(mediaTarget))
        )
        sessions.createSession(session)
        val inventory = FakeFileInventoryRepository(store)

        val mediaManager = MediaStoreAccessManager(
            checkPermission = { it == Manifest.permission.READ_MEDIA_IMAGES },
            queryCategory = { _, _ ->
                MediaStoreQueryResult(items = listOf(
                    MediaStoreItem(
                        documentUri = unavailableUri,
                        mediaId = null,
                        displayName = "broken.jpg",
                        mimeType = "image/jpeg",
                        sizeBytes = null,
                        dateModifiedEpochMillis = null,
                        category = MediaCategory.IMAGES
                    )
                ))
            },
            // parseUri returns null for unparseable URIs
            fileHasher = FileAccessAndHasher(openInputStream = { null }, parseUri = { null }, ioDispatcher = Dispatchers.Unconfined),
            parseUri = { null },   // simulate unparseable URI
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined,
            mediaStoreConsistencyToken = { "test-version:1-generation:1" }
        )

        val executor = LocalFileScanExecutor(
            safFolderManager = buildSafManager(inventory),
            mediaStoreAccessManager = mediaManager,
            inventoryRepository = inventory,
            clock = { 1_735_689_700_000L }
        )
        val result = executor.execute(
            FileScanRequest(
                scanRunId = "baseline-s-unavailable",
                sessionId = session.id,
                type = ScanType.BASELINE,
                targets = listOf(mediaTarget),
                requestedAtEpochMillis = 1_735_689_650_000L
            )
        )

        // Enumeration succeeded (item was enumerated), so target is COMPLETE
        assertEquals(TargetScanStatus.COMPLETE, result.run.targetOutcomes.single().status)
        assertEquals(1, result.run.itemCount)
        assertEquals(0, result.run.hashedCount)
        val item = result.items.single()
        assertEquals(FileHashStatus.PROVIDER_UNAVAILABLE, item.hashStatus)
        assertNull(item.sha256)
    }

    // ── B6.6 / B6.7: Repository Integration & Live Progress Tracker ──────────

    @Test
    fun execute_emitsLiveProgressToTrackerAndPersistsViaInventoryRepository() = runBlocking {
        val store = FakeStore()
        val sessions = FakeSessionRepository(store)
        val safUri = "content://com.android.externalstorage.documents/tree/primary%3ADocuments"
        val docUri = "$safUri/document/readme.txt"
        val safTarget = ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "Documents", safUri)
        val (request, inventory) = makeRequest(
            store = store,
            sessions = sessions,
            sessionId = "s-progress",
            targets = listOf(safTarget)
        )
        // Simulate MonitoringController saving PENDING scan run beforehand
        inventory.saveScanRun(
            com.alpha.repairaudit.core.model.ScanRun(
                id = request.scanRunId,
                sessionId = request.sessionId,
                type = ScanType.BASELINE,
                status = ScanStatus.PENDING,
                requestedAtEpochMillis = request.requestedAtEpochMillis,
                startedAtEpochMillis = null,
                endedAtEpochMillis = null,
                targetIds = listOf(safTarget.id)
            )
        )

        val tracker = ScanProgressTracker()
        val safManager = buildSafManager(
            inventory = inventory,
            filesMap = mapOf(docUri to "progress-test".toByteArray()),
            enumeratedFiles = listOf(
                EnumeratedFile(
                    documentUri = docUri,
                    documentId = "readme.txt",
                    displayName = "readme.txt",
                    mimeType = "text/plain",
                    sizeBytes = 13L,
                    lastModifiedEpochMillis = 1_735_689_600_000L,
                    isDirectory = false,
                    relativePath = "readme.txt"
                )
            )
        )
        val executor = LocalFileScanExecutor(
            safFolderManager = safManager,
            mediaStoreAccessManager = buildMediaManager(),
            inventoryRepository = inventory,
            clock = { 1_735_689_700_000L },
            progressTracker = tracker
        )

        val result = executor.execute(request)

        assertEquals(ScanStatus.COMPLETED, result.run.status)
        val persistedBaseline = inventory.getBaselineScan(request.sessionId)
        assertNotNull(persistedBaseline)
        assertEquals(request.scanRunId, persistedBaseline?.id)
        assertEquals(1, inventory.getFileItems(request.scanRunId).size)

        val liveProgress = tracker.getProgress(request.sessionId)
        assertNotNull(liveProgress)
        assertEquals(ScanProgressPhase.COMPLETED, liveProgress?.phase)
        assertEquals(1, liveProgress?.discoveredFilesCount)
        assertEquals(1, liveProgress?.scannedFilesCount)
        assertEquals(1, liveProgress?.hashedFilesCount)
        assertEquals(0, liveProgress?.failedFilesCount)
        assertEquals(com.alpha.repairaudit.core.model.ReportCoverage.COMPLETE_SELECTED_SCOPE, liveProgress?.reportCoverage)
    }
}
