package com.alpha.repairaudit.monitoring.files.mediastore

import android.Manifest
import android.net.TestUri
import android.os.Build
import android.provider.MediaStore
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.TargetAccessCoverage
import com.alpha.repairaudit.fake.FakeCursor
import com.alpha.repairaudit.monitoring.files.FileAccessAndHasher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream

class MediaStoreAccessManagerTest {

    @Test
    fun partialAccessNonTruncatedQuery_remainsPartialCoverageAndEnumerationComplete() = runBlocking {
        val items = listOf(
            MediaStoreItem(
                documentUri = "content://media/external/images/media/1",
                mediaId = "1",
                displayName = "selected.jpg",
                mimeType = "image/jpeg",
                sizeBytes = 10L,
                dateModifiedEpochMillis = 1700000000000L,
                category = MediaCategory.IMAGES
            )
        )
        val manager = MediaStoreAccessManager(
            checkPermission = { it == Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED },
            queryCategory = { _, _ -> MediaStoreQueryResult(items) },
            fileHasher = FileAccessAndHasher(openInputStream = { ByteArrayInputStream(ByteArray(10)) }),
            parseUri = { TestUri(it) },
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined,
            mediaStoreConsistencyToken = { "version-1:generation-1" }
        )

        val result = manager.scanCategoryWithHashes(MediaCategory.IMAGES, limit = 100, pageSize = 250)
        assertTrue(result.isEnumerationComplete)
        assertFalse(result.isTruncated)
        assertEquals(TargetAccessCoverage.PARTIAL, result.accessCoverage)
        assertEquals(PermissionAccessLevel.PARTIAL, result.accessLevel)
    }

    @Test
    fun paginatedQueryProcesses25000ItemsAndStopsAtEmptyPage() = runBlocking {
        val allItems = (1..25_000).map { i ->
            MediaStoreItem(
                documentUri = "content://media/external/images/media/$i",
                mediaId = i.toString(),
                displayName = "photo_$i.jpg",
                mimeType = "image/jpeg",
                sizeBytes = 10L,
                dateModifiedEpochMillis = 1700000000000L,
                category = MediaCategory.IMAGES
            )
        }
        val manager = MediaStoreAccessManager(
            checkPermission = { it == Manifest.permission.READ_MEDIA_IMAGES },
            queryCategory = { _, _ -> MediaStoreQueryResult(emptyList()) },
            queryCategoryPage = { _, limit, offset ->
                val page = allItems.drop(offset).take(limit)
                MediaStoreQueryResult(
                    items = page,
                    isTruncated = false
                )
            },
            fileHasher = FileAccessAndHasher(openInputStream = { ByteArrayInputStream(ByteArray(10)) }),
            parseUri = { TestUri(it) },
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined,
            mediaStoreConsistencyToken = { "version-1:generation-1" }
        )

        val result = manager.scanCategoryWithHashes(
            MediaCategory.IMAGES,
            limit = Int.MAX_VALUE,
            pageSize = 250
        )
        assertEquals(25_000, result.totalItemsCount)
        assertTrue(result.isEnumerationComplete)
        assertTrue(result.isComplete)
        assertFalse(result.isTruncated)
    }

    @Test
    fun keysetPaginationProcessesExactPageMultiplesWithoutRepeatingFirstPage() = runBlocking {
        val allItems = (1..25_000).map { i ->
            MediaStoreItem(
                documentUri = "content://media/external/images/media/$i",
                mediaId = i.toString(),
                displayName = "photo_$i.jpg",
                mimeType = "image/jpeg",
                sizeBytes = 10L,
                dateModifiedEpochMillis = 1700000000000L,
                category = MediaCategory.IMAGES
            )
        }
        val manager = MediaStoreAccessManager(
            checkPermission = { it == Manifest.permission.READ_MEDIA_IMAGES },
            queryCategory = { _, _ -> MediaStoreQueryResult(emptyList()) },
            fileHasher = FileAccessAndHasher(openInputStream = { ByteArrayInputStream(ByteArray(10)) }),
            parseUri = { TestUri(it) },
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined,
            queryCategoryUpperBound = { _ -> MediaStoreQueryResult(listOf(allItems.last())) },
            queryCategoryAfterId = { _, limit, afterId, upperBound ->
                val after = afterId?.toLongOrNull() ?: 0L
                val upper = upperBound.toLong()
                MediaStoreQueryResult(allItems.filter {
                    val id = it.mediaId!!.toLong()
                    id > after && id <= upper
                }.take(limit))
            },
            mediaStoreConsistencyToken = { "version-1:generation-1" }
        )

        val result = manager.scanCategoryWithHashes(MediaCategory.IMAGES, limit = Int.MAX_VALUE, pageSize = 250)

        assertEquals(25_000, result.totalItemsCount)
        assertTrue(result.isEnumerationComplete)
        assertTrue(result.isComplete)
        assertEquals("25000", result.items.last().mediaId)
    }

    @Test
    fun generationChangesDuringKeysetPaginationPreventCompleteEnumeration() = runBlocking {
        suspend fun scanWithMutation(insertDuringScan: Boolean): MediaStoreScanResult {
            val initialIds = if (insertDuringScan) listOf(1, 2, 4, 5) else (1..5).toList()
            val items = initialIds.map { i ->
                MediaStoreItem(
                    documentUri = "content://media/external/images/media/$i",
                    mediaId = i.toString(),
                    displayName = "photo_$i.jpg",
                    mimeType = "image/jpeg",
                    sizeBytes = 10L,
                    dateModifiedEpochMillis = 1700000000000L,
                    category = MediaCategory.IMAGES
                )
            }.toMutableList()
            var token = "version-1:generation-1"
            var mutated = false
            val manager = MediaStoreAccessManager(
                checkPermission = { it == Manifest.permission.READ_MEDIA_IMAGES },
                queryCategory = { _, _ -> MediaStoreQueryResult(emptyList()) },
                fileHasher = FileAccessAndHasher(openInputStream = { ByteArrayInputStream(ByteArray(10)) }),
                parseUri = { TestUri(it) },
                sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
                ioDispatcher = Dispatchers.Unconfined,
                queryCategoryUpperBound = { _ -> MediaStoreQueryResult(listOf(items.last())) },
                queryCategoryAfterId = { _, limit, afterId, upperBound ->
                    val after = afterId?.toLongOrNull() ?: 0L
                    val upper = upperBound.toLong()
                    val page = items.filter {
                        val id = it.mediaId!!.toLong()
                        id > after && id <= upper
                    }.take(limit)
                    if (!mutated && afterId == null) {
                        if (insertDuringScan) {
                            items.add(
                                MediaStoreItem(
                                    documentUri = "content://media/external/images/media/3",
                                    mediaId = "3",
                                    displayName = "photo_3.jpg",
                                    mimeType = "image/jpeg",
                                    sizeBytes = 10L,
                                    dateModifiedEpochMillis = 1700000000000L,
                                    category = MediaCategory.IMAGES
                                )
                            )
                        } else {
                            items.removeAll { it.mediaId == "3" }
                        }
                        token = "version-1:generation-2"
                        mutated = true
                    }
                    MediaStoreQueryResult(page)
                },
                mediaStoreConsistencyToken = { token },
                // Single pass: a snapshot that moved during the pass is never complete.
                maxConsistencyAttempts = 1
            )
            return manager.scanCategoryWithHashes(MediaCategory.IMAGES, limit = 100, pageSize = 2)
        }

        val insertionResult = scanWithMutation(insertDuringScan = true)
        val deletionResult = scanWithMutation(insertDuringScan = false)

        assertFalse(insertionResult.isEnumerationComplete)
        assertFalse(insertionResult.isComplete)
        assertTrue(insertionResult.errors.any { it.contains("generation changed") })
        assertFalse(deletionResult.isEnumerationComplete)
        assertFalse(deletionResult.isComplete)
        assertTrue(deletionResult.errors.any { it.contains("generation changed") })
    }

    private fun recheckItem(id: Int, modified: Long = 1700000000000L) = MediaStoreItem(
        documentUri = "content://media/external/images/media/$id",
        mediaId = id.toString(),
        displayName = "photo_$id.jpg",
        mimeType = "image/jpeg",
        sizeBytes = 10L,
        dateModifiedEpochMillis = modified,
        category = MediaCategory.IMAGES
    )

    private fun recheckManager(
        items: () -> List<MediaStoreItem>,
        token: () -> String,
        opened: MutableList<String>,
        onPageQueried: () -> Unit = {}
    ) = MediaStoreAccessManager(
        checkPermission = { it == Manifest.permission.READ_MEDIA_IMAGES },
        queryCategory = { _, _ -> MediaStoreQueryResult(emptyList()) },
        fileHasher = FileAccessAndHasher(openInputStream = { uri ->
            opened += uri.toString()
            ByteArrayInputStream(ByteArray(10))
        }),
        parseUri = { TestUri(it) },
        sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
        ioDispatcher = Dispatchers.Unconfined,
        queryCategoryUpperBound = { _ -> MediaStoreQueryResult(listOf(items().last())) },
        queryCategoryAfterId = { _, limit, afterId, upperBound ->
            onPageQueried()
            val after = afterId?.toLongOrNull() ?: 0L
            MediaStoreQueryResult(items().filter {
                val id = it.mediaId!!.toLong()
                id > after && id <= upperBound.toLong()
            }.take(limit))
        },
        mediaStoreConsistencyToken = token
    )

    @Test
    fun generationChangeOnce_recheckCompletes_reusingHashesForUnchangedItems() = runBlocking {
        val items = (1..4).map { recheckItem(it) }.toMutableList()
        var generation = 1
        var pageQueries = 0
        val opened = mutableListOf<String>()
        var rescans = 0
        val manager = recheckManager(
            items = { items },
            token = { "v1:$generation" },
            opened = opened,
            onPageQueried = {
                pageQueries++
                if (pageQueries == 2) {
                    // Another app edits item 2 after the first pass hashed it (first pass only).
                    items[1] = recheckItem(2, modified = 1700000099000L)
                    generation++
                }
            }
        )

        val result = manager.scanCategoryWithHashes(
            MediaCategory.IMAGES, limit = Int.MAX_VALUE, pageSize = 2,
            onRescanStarted = { rescans++ }
        )

        assertTrue(result.isEnumerationComplete)
        assertTrue(result.isComplete)
        assertEquals(1, rescans)
        assertEquals(4, result.items.size)
        assertTrue(result.items.all { it.hashStatus == FileHashStatus.SUCCESS })
        // First pass opens 4 files; the second pass re-opens only the changed item 2.
        assertEquals(5, opened.size)
        assertEquals(2, opened.count { it.endsWith("/media/2") })
    }

    @Test
    fun generationKeepsChanging_staysPartialAfterBoundedAttempts() = runBlocking {
        val items = (1..3).map { recheckItem(it) }
        var generation = 0
        val opened = mutableListOf<String>()
        var rescans = 0
        val manager = recheckManager(
            items = { items },
            token = { "v1:${generation++}" },
            opened = opened
        )

        val result = manager.scanCategoryWithHashes(
            MediaCategory.IMAGES, limit = Int.MAX_VALUE, pageSize = 2,
            onRescanStarted = { rescans++ }
        )

        assertFalse(result.isEnumerationComplete)
        assertFalse(result.isComplete)
        assertEquals(2, rescans)
        assertTrue(result.errors.any { it.contains("generation changed") })
        assertTrue(result.errors.any { it.contains("3 enumeration passes") })
        // Unchanged items are hashed once and reused on later passes.
        assertEquals(3, opened.size)
    }

    @Test
    fun missingGenerationSupportMakesInventoryPartial() = runBlocking {
        val item = MediaStoreItem(
            documentUri = "content://media/external/images/media/1",
            mediaId = "1",
            displayName = "photo.jpg",
            mimeType = "image/jpeg",
            sizeBytes = 10L,
            dateModifiedEpochMillis = 1700000000000L,
            category = MediaCategory.IMAGES
        )
        val manager = MediaStoreAccessManager(
            checkPermission = { it == Manifest.permission.READ_EXTERNAL_STORAGE },
            queryCategory = { _, _ -> MediaStoreQueryResult(listOf(item)) },
            fileHasher = FileAccessAndHasher(openInputStream = { ByteArrayInputStream(ByteArray(10)) }),
            parseUri = { TestUri(it) },
            sdkVersionProvider = { Build.VERSION_CODES.P },
            ioDispatcher = Dispatchers.Unconfined,
            mediaStoreConsistencyToken = { null }
        )

        val result = manager.scanCategoryWithHashes(MediaCategory.IMAGES, limit = 100)

        assertFalse(result.isEnumerationComplete)
        assertFalse(result.isComplete)
        assertTrue(result.errors.any { it.contains("consistency could not be verified") })
    }

    @Test
    fun providerIgnoringKeysetSelectionIsDetectedAsIncomplete() = runBlocking {
        val items = (1..4).map { id ->
            MediaStoreItem(
                documentUri = "content://media/external/images/media/$id",
                mediaId = id.toString(),
                displayName = "photo_$id.jpg",
                mimeType = "image/jpeg",
                sizeBytes = 10L,
                dateModifiedEpochMillis = 1700000000000L,
                category = MediaCategory.IMAGES
            )
        }
        val manager = MediaStoreAccessManager(
            checkPermission = { it == Manifest.permission.READ_MEDIA_IMAGES },
            queryCategory = { _, _ -> MediaStoreQueryResult(emptyList()) },
            fileHasher = FileAccessAndHasher(openInputStream = { ByteArrayInputStream(ByteArray(10)) }),
            parseUri = { TestUri(it) },
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined,
            queryCategoryUpperBound = { _ -> MediaStoreQueryResult(listOf(items.last())) },
            queryCategoryAfterId = { _, _, _, _ -> MediaStoreQueryResult(items.take(2)) },
            mediaStoreConsistencyToken = { "version-1:generation-1" }
        )

        val result = manager.scanCategoryWithHashes(MediaCategory.IMAGES, limit = 10, pageSize = 2)

        assertFalse(result.isEnumerationComplete)
        assertFalse(result.isComplete)
        assertTrue(result.errors.any { it.contains("duplicate records") })
    }

    @Test
    fun duplicateRecordsAcrossPagesMarkIncomplete() = runBlocking {
        val duplicate = MediaStoreItem(
            documentUri = "content://media/external/images/media/1",
            mediaId = "1",
            displayName = "photo.jpg",
            mimeType = "image/jpeg",
            sizeBytes = 10L,
            dateModifiedEpochMillis = 1700000000000L,
            category = MediaCategory.IMAGES
        )
        val manager = MediaStoreAccessManager(
            checkPermission = { true },
            queryCategory = { _, _ -> MediaStoreQueryResult(listOf(duplicate)) },
            queryCategoryPage = { _, _, offset ->
                MediaStoreQueryResult(listOf(duplicate))
            },
            fileHasher = FileAccessAndHasher(openInputStream = { ByteArrayInputStream(ByteArray(10)) }),
            parseUri = { TestUri(it) },
            ioDispatcher = Dispatchers.Unconfined,
            mediaStoreConsistencyToken = { "version-1:generation-1" }
        )
        val result = manager.scanCategoryWithHashes(MediaCategory.IMAGES, limit = Int.MAX_VALUE, pageSize = 1)
        assertFalse(result.isEnumerationComplete)
        assertFalse(result.isComplete)
        assertTrue(result.errors.any { it.contains("duplicate records") })
    }

    @Test
    fun paginatedQueryLaterPageCancellationAndFailureAreIncomplete() = runBlocking {
        val firstPage = (1..250).map { i ->
            MediaStoreItem(
                documentUri = "content://media/external/images/media/$i",
                mediaId = i.toString(),
                displayName = "photo_$i.jpg",
                mimeType = "image/jpeg",
                sizeBytes = 10L,
                dateModifiedEpochMillis = 1700000000000L,
                category = MediaCategory.IMAGES
            )
        }

        val cancelling = MediaStoreAccessManager(
            checkPermission = { true },
            queryCategory = { _, _ -> MediaStoreQueryResult(firstPage) },
            queryCategoryPage = { _, _, offset ->
                if (offset == 0) MediaStoreQueryResult(firstPage)
                else throw CancellationException("cancelled on later page")
            },
            fileHasher = FileAccessAndHasher(openInputStream = { ByteArrayInputStream(ByteArray(10)) }),
            parseUri = { TestUri(it) },
            ioDispatcher = Dispatchers.Unconfined,
            mediaStoreConsistencyToken = { "version-1:generation-1" }
        )
        try {
            cancelling.scanCategoryWithHashes(MediaCategory.IMAGES, limit = Int.MAX_VALUE, pageSize = 250)
            fail("Expected cancellation")
        } catch (_: CancellationException) {
            // Cancellation must propagate.
        }

        val failing = MediaStoreAccessManager(
            checkPermission = { true },
            queryCategory = { _, _ -> MediaStoreQueryResult(firstPage) },
            queryCategoryPage = { _, _, offset ->
                if (offset == 0) MediaStoreQueryResult(firstPage)
                else MediaStoreQueryResult(emptyList(), error = "later page query failed")
            },
            fileHasher = FileAccessAndHasher(openInputStream = { ByteArrayInputStream(ByteArray(10)) }),
            parseUri = { TestUri(it) },
            ioDispatcher = Dispatchers.Unconfined
        )
        val failedResult = failing.scanCategoryWithHashes(MediaCategory.IMAGES, limit = Int.MAX_VALUE, pageSize = 250)
        assertFalse(failedResult.isEnumerationComplete)
        assertFalse(failedResult.isComplete)
        assertTrue(failedResult.errors.any { it.contains("later page") })
    }

    @Test
    fun exactPageBoundaryAndFinalPartialPageCompleteWithoutSkip() = runBlocking {
        val exact = (1..500).map { i ->
            MediaStoreItem(
                documentUri = "content://media/external/images/media/$i",
                mediaId = i.toString(),
                displayName = "photo_$i.jpg",
                mimeType = "image/jpeg",
                sizeBytes = 10L,
                dateModifiedEpochMillis = 1700000000000L,
                category = MediaCategory.IMAGES
            )
        }
        val exactManager = MediaStoreAccessManager(
            checkPermission = { true },
            queryCategory = { _, _ -> MediaStoreQueryResult(emptyList()) },
            queryCategoryPage = { _, limit, offset ->
                val page = exact.drop(offset).take(limit)
                MediaStoreQueryResult(page)
            },
            fileHasher = FileAccessAndHasher(openInputStream = { ByteArrayInputStream(ByteArray(10)) }),
            parseUri = { TestUri(it) },
            ioDispatcher = Dispatchers.Unconfined,
            mediaStoreConsistencyToken = { "version-1:generation-1" }
        )
        val exactResult = exactManager.scanCategoryWithHashes(MediaCategory.IMAGES, limit = Int.MAX_VALUE, pageSize = 250)
        assertEquals(500, exactResult.totalItemsCount)
        assertTrue(exactResult.isEnumerationComplete)

        val partial = (1..510).map { i ->
            MediaStoreItem(
                documentUri = "content://media/external/images/media/$i",
                mediaId = i.toString(),
                displayName = "photo_$i.jpg",
                mimeType = "image/jpeg",
                sizeBytes = 10L,
                dateModifiedEpochMillis = 1700000000000L,
                category = MediaCategory.IMAGES
            )
        }
        val partialManager = MediaStoreAccessManager(
            checkPermission = { true },
            queryCategory = { _, _ -> MediaStoreQueryResult(emptyList()) },
            queryCategoryPage = { _, limit, offset ->
                val page = partial.drop(offset).take(limit)
                MediaStoreQueryResult(page)
            },
            fileHasher = FileAccessAndHasher(openInputStream = { ByteArrayInputStream(ByteArray(10)) }),
            parseUri = { TestUri(it) },
            ioDispatcher = Dispatchers.Unconfined,
            mediaStoreConsistencyToken = { "version-1:generation-1" }
        )
        val partialResult = partialManager.scanCategoryWithHashes(MediaCategory.IMAGES, limit = Int.MAX_VALUE, pageSize = 250)
        assertEquals(510, partialResult.totalItemsCount)
        assertTrue(partialResult.isEnumerationComplete)
    }

    @Test
    fun mediaCategory_fromScanTargetType_excludesFilesDownloadsInV1() {
        assertEquals(MediaCategory.IMAGES, MediaCategory.fromScanTargetType(ScanTargetType.MEDIASTORE_IMAGES))
        assertEquals(MediaCategory.VIDEO, MediaCategory.fromScanTargetType(ScanTargetType.MEDIASTORE_VIDEO))
        assertEquals(MediaCategory.AUDIO, MediaCategory.fromScanTargetType(ScanTargetType.MEDIASTORE_AUDIO))
        assertNull(MediaCategory.fromScanTargetType(ScanTargetType.MEDIASTORE_FILES))
        assertNull(MediaCategory.fromScanTargetType(ScanTargetType.SAF_FOLDER))
        assertEquals(3, MediaCategory.entries.size)
    }

    @Test
    fun mediaCategory_fromMimeType_derivesCategoryOrNull() {
        assertEquals(MediaCategory.IMAGES, MediaCategory.fromMimeType("image/jpeg"))
        assertEquals(MediaCategory.VIDEO, MediaCategory.fromMimeType("VIDEO/MP4"))
        assertEquals(MediaCategory.AUDIO, MediaCategory.fromMimeType("audio/mpeg"))
        assertNull(MediaCategory.fromMimeType("application/pdf"))
        assertNull(MediaCategory.fromMimeType(null))
    }

    @Test
    fun checkCategoryAccess_returnsFullOnApi34_whenReadMediaImagesIsGranted() {
        val grantedPerms = setOf(Manifest.permission.READ_MEDIA_IMAGES)
        val manager = MediaStoreAccessManager(
            checkPermission = { it in grantedPerms },
            queryCategory = { _, _ -> MediaStoreQueryResult(emptyList()) },
            fileHasher = FileAccessAndHasher(openInputStream = { null }),
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined
        )

        val access = manager.checkCategoryAccess(MediaCategory.IMAGES)
        assertEquals(PermissionAccessLevel.FULL, access.accessLevel)
        assertEquals(MediaCategory.IMAGES, access.category)
    }

    @Test
    fun checkCategoryAccess_returnsPartialOnApi34_whenOnlyReadMediaVisualUserSelectedIsGranted() {
        val grantedPerms = setOf(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        val manager = MediaStoreAccessManager(
            checkPermission = { it in grantedPerms },
            queryCategory = { _, _ -> MediaStoreQueryResult(emptyList()) },
            fileHasher = FileAccessAndHasher(openInputStream = { null }),
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined
        )

        val accessImages = manager.checkCategoryAccess(MediaCategory.IMAGES)
        val accessVideo = manager.checkCategoryAccess(MediaCategory.VIDEO)
        val accessAudio = manager.checkCategoryAccess(MediaCategory.AUDIO)

        assertEquals(PermissionAccessLevel.PARTIAL, accessImages.accessLevel)
        assertEquals(PermissionAccessLevel.PARTIAL, accessVideo.accessLevel)
        assertEquals(PermissionAccessLevel.DENIED, accessAudio.accessLevel)
    }

    @Test
    fun checkCategoryAccess_returnsDeniedOnApi34_whenNoPermissionsGranted() {
        val manager = MediaStoreAccessManager(
            checkPermission = { false },
            queryCategory = { _, _ -> MediaStoreQueryResult(emptyList()) },
            fileHasher = FileAccessAndHasher(openInputStream = { null }),
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined
        )

        val access = manager.checkCategoryAccess(MediaCategory.IMAGES)
        assertEquals(PermissionAccessLevel.DENIED, access.accessLevel)
    }

    @Test
    fun checkCategoryAccess_returnsFullOnApi26_whenReadExternalStorageIsGranted() {
        val grantedPerms = setOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        val manager = MediaStoreAccessManager(
            checkPermission = { it in grantedPerms },
            queryCategory = { _, _ -> MediaStoreQueryResult(emptyList()) },
            fileHasher = FileAccessAndHasher(openInputStream = { null }),
            sdkVersionProvider = { Build.VERSION_CODES.O },
            ioDispatcher = Dispatchers.Unconfined
        )

        val access = manager.checkCategoryAccess(MediaCategory.IMAGES)
        assertEquals(PermissionAccessLevel.FULL, access.accessLevel)
    }

    @Test
    fun readCursorToQueryResult_nullCursor_returnsError() {
        val res = MediaStoreAccessManager.readCursorToQueryResult(
            cursor = null,
            contentUri = TestUri("content://media/external/images/media"),
            category = MediaCategory.IMAGES,
            limit = 100
        )

        assertTrue(res.items.isEmpty())
        assertFalse(res.isTruncated)
        assertNotNull(res.error)
        assertTrue(res.error!!.contains("null cursor"))
    }

    @Test
    fun readCursorToQueryResult_exactly100Items_notTruncated() {
        val columns = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.IS_TRASHED
        )
        val rows = (1..100).map { i ->
            arrayOf<Any?>(i.toString(), "img_$i.jpg", "image/jpeg", 1024L, 1700000L, if (i == 1) 1 else 0)
        }
        val cursor = FakeCursor(columns, rows)

        val res = MediaStoreAccessManager.readCursorToQueryResult(
            cursor = cursor,
            contentUri = TestUri("content://media/external/images/media"),
            category = MediaCategory.IMAGES,
            limit = 100,
            sdkVersion = Build.VERSION_CODES.R
        )

        assertNull(res.error)
        assertFalse("Exactly 100 items with no additional rows must not be marked truncated", res.isTruncated)
        assertEquals(100, res.items.size)
        assertEquals(true, res.items[0].isTrashed)
        assertEquals(false, res.items[1].isTrashed)
    }

    @Test
    fun readCursorToQueryResult_moreThan100Items_marksTruncatedAndReturns100Items() {
        val columns = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED
        )
        val rows = (1..101).map { i ->
            arrayOf<Any?>(i.toString(), "img_$i.jpg", "image/jpeg", 1024L, 1700000L)
        }
        val cursor = FakeCursor(columns, rows)

        val res = MediaStoreAccessManager.readCursorToQueryResult(
            cursor = cursor,
            contentUri = TestUri("content://media/external/images/media"),
            category = MediaCategory.IMAGES,
            limit = 100,
            sdkVersion = Build.VERSION_CODES.R
        )

        assertNull(res.error)
        assertTrue("101 items with limit 100 MUST set isTruncated = true", res.isTruncated)
        assertEquals(100, res.items.size)
        assertNull(res.items.first().isTrashed)
    }

    @Test
    fun queryItems_returnsItemsFromProviderQuery_whenPermissionGranted() = runBlocking {
        val dummyItems = listOf(
            MediaStoreItem(
                documentUri = "content://media/external/images/media/10",
                mediaId = "10",
                displayName = "sample.png",
                mimeType = "image/png",
                sizeBytes = 1024L,
                dateModifiedEpochMillis = 1700000000000L,
                category = MediaCategory.IMAGES,
                isTrashed = false,
                isPending = false
            )
        )

        val manager = MediaStoreAccessManager(
            checkPermission = { true },
            queryCategory = { _, _ -> MediaStoreQueryResult(dummyItems) },
            fileHasher = FileAccessAndHasher(openInputStream = { null }),
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined
        )

        val result = manager.queryItems(MediaCategory.IMAGES, limit = 10)
        assertNull(result.error)
        assertFalse(result.isTruncated)
        assertEquals(1, result.items.size)
        assertEquals("sample.png", result.items.first().displayName)
        assertEquals(false, result.items.first().isTrashed)
    }

    @Test
    fun scanCategoryWithHashes_queryFailure_reportsIncompleteWithErrorNeverEmptyComplete() = runBlocking {
        val manager = MediaStoreAccessManager(
            checkPermission = { true },
            queryCategory = { _, _ -> throw SecurityException("MediaStore binder permission failure") },
            fileHasher = FileAccessAndHasher(openInputStream = { null }),
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined
        )

        val scanResult = manager.scanCategoryWithHashes(MediaCategory.IMAGES)
        assertFalse("Failed MediaStore query MUST NOT report isComplete = true", scanResult.isComplete)
        assertEquals(0, scanResult.totalItemsCount)
        assertTrue(scanResult.errors.any { it.contains("SecurityException") })
    }

    @Test
    fun scanCategoryWithHashes_nullCursor_reportsIncompleteWithError() = runBlocking {
        val manager = MediaStoreAccessManager(
            checkPermission = { true },
            queryCategory = { category, limit ->
                MediaStoreAccessManager.readCursorToQueryResult(
                    cursor = null,
                    contentUri = TestUri("content://media/external/images/media"),
                    category = category,
                    limit = limit
                )
            },
            fileHasher = FileAccessAndHasher(openInputStream = { null }),
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined
        )

        val scanResult = manager.scanCategoryWithHashes(MediaCategory.IMAGES)
        assertFalse(scanResult.isComplete)
        assertEquals(0, scanResult.totalItemsCount)
        assertTrue(scanResult.errors.any { it.contains("null cursor") })
    }

    @Test
    fun scanCategoryWithHashes_truncatedResult_marksIncompleteAndTruncated() = runBlocking {
        val contentBytes = "data".toByteArray()
        val items = (1..100).map { i ->
            MediaStoreItem(
                documentUri = "content://media/external/images/media/$i",
                mediaId = "$i",
                displayName = "photo_$i.jpg",
                mimeType = "image/jpeg",
                sizeBytes = contentBytes.size.toLong(),
                dateModifiedEpochMillis = 1700000000000L,
                category = MediaCategory.IMAGES
            )
        }

        val manager = MediaStoreAccessManager(
            checkPermission = { true },
            queryCategory = { _, _ -> MediaStoreQueryResult(items = items, isTruncated = true) },
            fileHasher = FileAccessAndHasher(openInputStream = { ByteArrayInputStream(contentBytes) }, ioDispatcher = Dispatchers.Unconfined),
            parseUri = { TestUri(it) },
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined,
            mediaStoreConsistencyToken = { "version-1:generation-1" }
        )

        val scanResult = manager.scanCategoryWithHashes(MediaCategory.IMAGES, limit = 100)
        assertTrue(scanResult.isTruncated)
        assertFalse("Truncated MediaStore scan MUST NOT report isComplete = true", scanResult.isComplete)
        assertEquals(100, scanResult.totalItemsCount)
        assertEquals(100, scanResult.hashedItemsCount)
        assertTrue(scanResult.errors.any { it.contains("truncated") })
    }

    @Test
    fun scanCategoryWithHashes_exactLimitWithoutTruncation_reportsComplete() = runBlocking {
        val contentBytes = "data".toByteArray()
        val items = (1..100).map { i ->
            MediaStoreItem(
                documentUri = "content://media/external/images/media/$i",
                mediaId = "$i",
                displayName = "photo_$i.jpg",
                mimeType = "image/jpeg",
                sizeBytes = contentBytes.size.toLong(),
                dateModifiedEpochMillis = 1700000000000L,
                category = MediaCategory.IMAGES
            )
        }

        val manager = MediaStoreAccessManager(
            checkPermission = { true },
            queryCategory = { _, _ -> MediaStoreQueryResult(items = items, isTruncated = false) },
            fileHasher = FileAccessAndHasher(openInputStream = { ByteArrayInputStream(contentBytes) }, ioDispatcher = Dispatchers.Unconfined),
            parseUri = { TestUri(it) },
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined,
            mediaStoreConsistencyToken = { "version-1:generation-1" }
        )

        val scanResult = manager.scanCategoryWithHashes(MediaCategory.IMAGES, limit = 100)
        assertFalse(scanResult.isTruncated)
        assertTrue("Exact 100 items with isTruncated = false must report isComplete = true", scanResult.isComplete)
        assertEquals(100, scanResult.totalItemsCount)
        assertTrue(scanResult.errors.isEmpty())
    }

    @Test
    fun scanCategoryWithHashes_executesOffCallerThreadOnIoDispatcher() = runBlocking {
        val callerThreadName = Thread.currentThread().name
        var workerThreadName: String? = null

        val manager = MediaStoreAccessManager(
            checkPermission = { true },
            queryCategory = { _, _ ->
                workerThreadName = Thread.currentThread().name
                MediaStoreQueryResult(emptyList())
            },
            fileHasher = FileAccessAndHasher(openInputStream = { null }),
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.IO,
            mediaStoreConsistencyToken = { "version-1:generation-1" }
        )

        val scanResult = manager.scanCategoryWithHashes(MediaCategory.IMAGES)
        assertTrue(scanResult.isComplete)
        assertNotNull(workerThreadName)
        assertNotEquals("MediaStore scan must run off caller thread on Dispatchers.IO", callerThreadName, workerThreadName)
    }

    @Test
    fun queryItems_cancellationException_propagates() = runBlocking {
        val manager = MediaStoreAccessManager(
            checkPermission = { true },
            queryCategory = { _, _ -> throw CancellationException("Cancelled") },
            fileHasher = FileAccessAndHasher(openInputStream = { null }),
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined
        )

        try {
            manager.queryItems(MediaCategory.IMAGES)
            fail("Expected CancellationException to propagate")
        } catch (ce: CancellationException) {
            assertEquals("Cancelled", ce.localizedMessage)
        }
    }

    @Test
    fun scanCategoryWithHashes_streaminglyHashesItemsAndReportsSuccess() = runBlocking {
        val contentBytes = "Hello MediaStore Stream Hash".toByteArray()
        val dummyItems = listOf(
            MediaStoreItem(
                documentUri = "content://media/external/images/media/42",
                mediaId = "42",
                displayName = "photo.jpg",
                mimeType = "image/jpeg",
                sizeBytes = contentBytes.size.toLong(),
                dateModifiedEpochMillis = 1700000000000L,
                category = MediaCategory.IMAGES,
                isTrashed = null
            )
        )

        val hasher = FileAccessAndHasher(
            openInputStream = { ByteArrayInputStream(contentBytes) },
            ioDispatcher = Dispatchers.Unconfined
        )
        val manager = MediaStoreAccessManager(
            checkPermission = { true },
            queryCategory = { _, _ -> MediaStoreQueryResult(dummyItems) },
            fileHasher = hasher,
            parseUri = { TestUri(it) },
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined
        )

        val scanResult = manager.scanCategoryWithHashes(MediaCategory.IMAGES)
        assertEquals(1, scanResult.totalItemsCount)
        assertEquals(1, scanResult.hashedItemsCount)
        assertEquals(0, scanResult.failedItemsCount)

        val item = scanResult.items.first()
        assertEquals(FileHashStatus.SUCCESS, item.hashStatus)
        assertEquals(FileAccessStatus.READABLE, item.accessStatus)
        assertNotNull(item.sha256)
        assertEquals(64, item.sha256?.length)
    }

    @Test
    fun scanCategoryWithHashes_handlesUnreadableFileItemsCleanly() = runBlocking {
        val dummyItems = listOf(
            MediaStoreItem(
                documentUri = "content://media/external/images/media/99",
                mediaId = "99",
                displayName = "corrupt.jpg",
                mimeType = "image/jpeg",
                sizeBytes = 2048L,
                dateModifiedEpochMillis = 1700000000000L,
                category = MediaCategory.IMAGES
            )
        )

        val hasher = FileAccessAndHasher(
            openInputStream = { null },
            ioDispatcher = Dispatchers.Unconfined
        )
        val manager = MediaStoreAccessManager(
            checkPermission = { true },
            queryCategory = { _, _ -> MediaStoreQueryResult(dummyItems) },
            fileHasher = hasher,
            parseUri = { TestUri(it) },
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined
        )

        val scanResult = manager.scanCategoryWithHashes(MediaCategory.IMAGES)
        assertEquals(1, scanResult.totalItemsCount)
        assertEquals(0, scanResult.hashedItemsCount)
        assertEquals(1, scanResult.failedItemsCount)

        val item = scanResult.items.first()
        assertEquals(FileHashStatus.PROVIDER_UNAVAILABLE, item.hashStatus)
        assertNull(item.sha256)
    }
}
