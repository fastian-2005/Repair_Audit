package com.alpha.repairaudit.monitoring.files.ui

import android.net.TestUri
import android.os.Build
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.monitoring.files.FileAccessAndHasher
import com.alpha.repairaudit.monitoring.files.edgecase.EdgeCaseTestRunner
import com.alpha.repairaudit.monitoring.files.mediastore.MediaCategory
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreAccessManager
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreItem
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreQueryResult
import com.alpha.repairaudit.monitoring.files.mediastore.PermissionAccessLevel
import com.alpha.repairaudit.monitoring.files.mediastore.UriAccessLifetime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class MediaStorePickerViewModelTest {

    private lateinit var mediaStoreManager: MediaStoreAccessManager
    private lateinit var edgeCaseRunner: EdgeCaseTestRunner
    private lateinit var viewModel: MediaStorePickerViewModel

    @Before
    fun setUp() {
        val dummyBytes = "dummy bytes".toByteArray()
        val dummyItems = listOf(
            MediaStoreItem(
                documentUri = "content://media/external/images/media/1",
                mediaId = "1",
                displayName = "photo.jpg",
                mimeType = "image/jpeg",
                sizeBytes = dummyBytes.size.toLong(),
                dateModifiedEpochMillis = 1700000000000L,
                category = MediaCategory.IMAGES
            )
        )

        val hasher = FileAccessAndHasher(
            openInputStream = { ByteArrayInputStream(dummyBytes) },
            ioDispatcher = Dispatchers.Unconfined
        )
        mediaStoreManager = MediaStoreAccessManager(
            checkPermission = { true },
            queryCategory = { _, _ -> MediaStoreQueryResult(dummyItems) },
            fileHasher = hasher,
            parseUri = { TestUri(it) },
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined
        )

        edgeCaseRunner = EdgeCaseTestRunner(
            parseUri = { TestUri(it) },
            ioDispatcher = Dispatchers.Unconfined
        )
        viewModel = MediaStorePickerViewModel(
            mediaStoreManager = mediaStoreManager,
            edgeCaseRunner = edgeCaseRunner,
            coroutineScope = CoroutineScope(Dispatchers.Unconfined),
            fileHasher = hasher,
            inspectPickedUri = { PickedUriMetadata() },
            ioDispatcher = Dispatchers.Unconfined
        )
    }

    @Test
    fun init_populatesThreeV1CategoryAccessEntries() {
        val state = viewModel.uiState.value
        assertEquals(3, state.categoryAccessMap.size)
        assertTrue(state.categoryAccessMap.containsKey(MediaCategory.IMAGES))
        assertTrue(state.categoryAccessMap.containsKey(MediaCategory.VIDEO))
        assertTrue(state.categoryAccessMap.containsKey(MediaCategory.AUDIO))
        assertEquals(PermissionAccessLevel.FULL, state.categoryAccessMap[MediaCategory.IMAGES]?.accessLevel)
    }

    @Test
    fun scanCategory_scansItemsWithStreamingHashAndUpdatesState() = runBlocking {
        viewModel.scanCategory(MediaCategory.IMAGES)

        val state = viewModel.uiState.value
        assertEquals(MediaCategory.IMAGES, state.selectedCategory)
        val scanResult = state.scanResult
        assertNotNull(scanResult)
        assertFalse(scanResult!!.isPhotoPickerSelection)
        assertEquals(1, scanResult.totalItemsCount)
        assertEquals(1, scanResult.hashedItemsCount)
        assertTrue(state.message?.contains("Scanned IMAGES") == true)
    }

    @Test
    fun processPickedUris_derivesCategoryFromMimeTypeAndPreservesNullForUnavailableMetadata() = runBlocking {
        val imgUri = TestUri("content://media/picker/0/com.android.providers.media.photopicker/media/101")
        val vidUri = TestUri("content://media/picker/0/com.android.providers.media.photopicker/media/102")
        val unknownUri = TestUri("content://media/picker/0/com.android.providers.media.photopicker/media/103")

        val metadataMap = mapOf(
            imgUri.toString() to PickedUriMetadata(
                displayName = "holiday.jpg",
                mimeType = "image/jpeg",
                sizeBytes = 11L,
                dateModifiedEpochMillis = 1700000005000L,
                mediaId = "101"
            ),
            vidUri.toString() to PickedUriMetadata(
                displayName = "clip.mp4",
                mimeType = "video/mp4",
                sizeBytes = 11L,
                dateModifiedEpochMillis = 1700000006000L,
                mediaId = "102"
            ),
            unknownUri.toString() to PickedUriMetadata(
                displayName = null,
                mimeType = null,
                sizeBytes = null,
                dateModifiedEpochMillis = null,
                mediaId = null
            )
        )

        val bytes = "dummy bytes".toByteArray()
        val hasher = FileAccessAndHasher(
            openInputStream = { ByteArrayInputStream(bytes) },
            ioDispatcher = Dispatchers.Unconfined
        )

        val vm = MediaStorePickerViewModel(
            mediaStoreManager = mediaStoreManager,
            edgeCaseRunner = edgeCaseRunner,
            coroutineScope = CoroutineScope(Dispatchers.Unconfined),
            fileHasher = hasher,
            inspectPickedUri = { uri -> metadataMap[uri.toString()] ?: PickedUriMetadata() },
            ioDispatcher = Dispatchers.Unconfined
        )

        vm.processPickedUris(listOf(imgUri, vidUri, unknownUri))

        val pickedResult = vm.uiState.value.pickedUrisScanResult
        assertNotNull(pickedResult)
        assertTrue(pickedResult!!.isPhotoPickerSelection)
        assertEquals(PermissionAccessLevel.PARTIAL, pickedResult.accessLevel)
        assertNull("Mixed/unknown picked batch should not hardcode IMAGES", pickedResult.category)
        assertEquals(3, pickedResult.totalItemsCount)
        assertEquals(3, pickedResult.hashedItemsCount)

        val itemImg = pickedResult.items[0]
        assertEquals(MediaCategory.IMAGES, itemImg.category)
        assertEquals("holiday.jpg", itemImg.displayName)
        assertEquals(1700000005000L, itemImg.dateModifiedEpochMillis)
        assertEquals(FileHashStatus.SUCCESS, itemImg.hashStatus)

        val itemVid = pickedResult.items[1]
        assertEquals(MediaCategory.VIDEO, itemVid.category)
        assertEquals("clip.mp4", itemVid.displayName)

        val itemUnknown = pickedResult.items[2]
        assertNull("Unknown MIME must yield null category, not IMAGES", itemUnknown.category)
        assertNull("Unavailable display name must stay null", itemUnknown.displayName)
        assertNull("Unavailable size must stay null", itemUnknown.sizeBytes)
        assertNull("Unavailable timestamp must NOT be fabricated", itemUnknown.dateModifiedEpochMillis)
        assertNull("Unavailable mediaId must stay null", itemUnknown.mediaId)
    }

    @Test
    fun processPickedUris_executesMetadataInspectionOffCallerThreadOnIoDispatcher() = runBlocking {
        val callerThreadName = Thread.currentThread().name
        var workerThreadName: String? = null
        val latch = CountDownLatch(1)

        val bytes = "dummy".toByteArray()
        val hasher = FileAccessAndHasher(
            openInputStream = { ByteArrayInputStream(bytes) },
            ioDispatcher = Dispatchers.IO
        )
        val vm = MediaStorePickerViewModel(
            mediaStoreManager = mediaStoreManager,
            edgeCaseRunner = edgeCaseRunner,
            coroutineScope = CoroutineScope(Dispatchers.Unconfined),
            fileHasher = hasher,
            inspectPickedUri = {
                workerThreadName = Thread.currentThread().name
                PickedUriMetadata(displayName = "pic.png", mimeType = "image/png", sizeBytes = 5L)
            },
            ioDispatcher = Dispatchers.IO
        )

        val uri = TestUri("content://media/picker/0/1")
        vm.processPickedUris(listOf(uri))

        val deadline = System.currentTimeMillis() + 5000L
        while (vm.uiState.value.isScanning && System.currentTimeMillis() < deadline) {
            latch.await(20, TimeUnit.MILLISECONDS)
        }

        assertNotNull(workerThreadName)
        assertNotEquals("Photo Picker metadata query must run off caller thread", callerThreadName, workerThreadName)
        assertEquals(MediaCategory.IMAGES, vm.uiState.value.pickedUrisScanResult?.category)
    }

    @Test
    fun runEdgeCaseDiagnostics_executesSimulatedSelfTestAndUpdatesReport() = runBlocking {
        viewModel.runEdgeCaseDiagnostics()

        val state = viewModel.uiState.value
        assertNotNull(state.edgeCaseReport)
        assertEquals(7, state.edgeCaseReport?.totalCases)
        assertEquals(7, state.edgeCaseReport?.passedCount)
        assertTrue(state.edgeCaseReport?.isResilientNoCrashes == true)
        assertTrue(state.message?.contains("Simulated Self-Test Passed") == true)
    }

    @Test
    fun scanCategory_cancellationException_doesNotReportAsErrorBanner() {
        val cancellingManager = MediaStoreAccessManager(
            checkPermission = { true },
            queryCategory = { _, _ -> throw CancellationException("Cancelled") },
            fileHasher = FileAccessAndHasher(openInputStream = { null }),
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined
        )
        val vm = MediaStorePickerViewModel(
            mediaStoreManager = cancellingManager,
            edgeCaseRunner = edgeCaseRunner,
            coroutineScope = CoroutineScope(Dispatchers.Unconfined),
            ioDispatcher = Dispatchers.Unconfined
        )

        vm.scanCategory(MediaCategory.IMAGES)

        assertFalse("Cancellation must not populate failure error flag", vm.uiState.value.isError)
    }

    @Test
    fun clearMessage_resetsUiStateMessage() {
        viewModel.scanCategory(MediaCategory.IMAGES)
        assertNotNull(viewModel.uiState.value.message)

        viewModel.clearMessage()
        assertNull(viewModel.uiState.value.message)
    }

    @Test
    fun resolveUriAccessLifetime_persistedPermissionPresentAndValid_returnsPersistable() = runBlocking {
        val vm = MediaStorePickerViewModel(
            mediaStoreManager = mediaStoreManager,
            edgeCaseRunner = edgeCaseRunner,
            coroutineScope = CoroutineScope(Dispatchers.Unconfined),
            ioDispatcher = Dispatchers.Unconfined,
            hasPersistedPermission = { true },
            probeUriAccess = { FileAccessStatus.READABLE }
        )

        val lifetime = vm.resolveUriAccessLifetime(TestUri("content://media/picker/0/1"))
        assertEquals(UriAccessLifetime.PERSISTABLE, lifetime)
    }

    @Test
    fun resolveUriAccessLifetime_persistedPermissionPresentWithNoProbe_returnsPersistable() = runBlocking {
        val vm = MediaStorePickerViewModel(
            mediaStoreManager = mediaStoreManager,
            edgeCaseRunner = edgeCaseRunner,
            coroutineScope = CoroutineScope(Dispatchers.Unconfined),
            ioDispatcher = Dispatchers.Unconfined,
            hasPersistedPermission = { true }
        )

        val lifetime = vm.resolveUriAccessLifetime(TestUri("content://media/picker/0/1b"))
        assertEquals(UriAccessLifetime.PERSISTABLE, lifetime)
    }

    @Test
    fun resolveUriAccessLifetime_persistedPermissionExistsButProviderUnavailable_returnsUnavailableNotPersistableOrExpired() = runBlocking {
        val vm = MediaStorePickerViewModel(
            mediaStoreManager = mediaStoreManager,
            edgeCaseRunner = edgeCaseRunner,
            coroutineScope = CoroutineScope(Dispatchers.Unconfined),
            ioDispatcher = Dispatchers.Unconfined,
            hasPersistedPermission = { true },
            probeUriAccess = { FileAccessStatus.PROVIDER_UNAVAILABLE }
        )

        val assessment = vm.assessUriAccess(TestUri("content://media/picker/0/1c"))
        assertEquals(UriAccessLifetime.UNAVAILABLE, assessment.lifetime)
        assertEquals(FileAccessStatus.PROVIDER_UNAVAILABLE, assessment.accessStatus)
    }

    @Test
    fun resolveUriAccessLifetime_persistedPermissionExistsButRevoked_returnsExpired() = runBlocking {
        val vm = MediaStorePickerViewModel(
            mediaStoreManager = mediaStoreManager,
            edgeCaseRunner = edgeCaseRunner,
            coroutineScope = CoroutineScope(Dispatchers.Unconfined),
            ioDispatcher = Dispatchers.Unconfined,
            hasPersistedPermission = { true },
            probeUriAccess = { FileAccessStatus.PERMISSION_DENIED }
        )

        val assessment = vm.assessUriAccess(TestUri("content://media/picker/0/1d"))
        assertEquals(UriAccessLifetime.EXPIRED, assessment.lifetime)
        assertEquals(FileAccessStatus.PERMISSION_DENIED, assessment.accessStatus)
    }

    @Test
    fun resolveUriAccessLifetime_notPersistedButOpenSucceeds_returnsTemporary() = runBlocking {
        val vm = MediaStorePickerViewModel(
            mediaStoreManager = mediaStoreManager,
            edgeCaseRunner = edgeCaseRunner,
            coroutineScope = CoroutineScope(Dispatchers.Unconfined),
            ioDispatcher = Dispatchers.Unconfined,
            hasPersistedPermission = { false },
            isUriReadable = { true }
        )

        val lifetime = vm.resolveUriAccessLifetime(TestUri("content://media/picker/0/2"))
        assertEquals(
            "Readable URI absent from persistedUriPermissions must be TEMPORARY, not EXPIRED",
            UriAccessLifetime.TEMPORARY,
            lifetime
        )
    }

    @Test
    fun resolveUriAccessLifetime_notPersistedAndOpenFails_returnsExpired() = runBlocking {
        val vm = MediaStorePickerViewModel(
            mediaStoreManager = mediaStoreManager,
            edgeCaseRunner = edgeCaseRunner,
            coroutineScope = CoroutineScope(Dispatchers.Unconfined),
            ioDispatcher = Dispatchers.Unconfined,
            hasPersistedPermission = { false },
            isUriReadable = { false }
        )

        val lifetime = vm.resolveUriAccessLifetime(TestUri("content://media/picker/0/3"))
        assertEquals(UriAccessLifetime.EXPIRED, lifetime)
    }

    @Test
    fun resolveUriAccessLifetime_notPersistedAndOpenThrowsSecurityException_returnsExpired() = runBlocking {
        val vm = MediaStorePickerViewModel(
            mediaStoreManager = mediaStoreManager,
            edgeCaseRunner = edgeCaseRunner,
            coroutineScope = CoroutineScope(Dispatchers.Unconfined),
            ioDispatcher = Dispatchers.Unconfined,
            hasPersistedPermission = { false },
            isUriReadable = { throw SecurityException("Grant expired") }
        )

        val lifetime = vm.resolveUriAccessLifetime(TestUri("content://media/picker/0/4"))
        assertEquals(UriAccessLifetime.EXPIRED, lifetime)
    }

    @Test
    fun resolveUriAccessLifetime_runsOnIoDispatcherOffCallerThread() = runBlocking {
        val callerThread = Thread.currentThread().name
        var checkThread: String? = null

        val vm = MediaStorePickerViewModel(
            mediaStoreManager = mediaStoreManager,
            edgeCaseRunner = edgeCaseRunner,
            coroutineScope = CoroutineScope(Dispatchers.Unconfined),
            ioDispatcher = Dispatchers.IO,
            hasPersistedPermission = {
                checkThread = Thread.currentThread().name
                false
            },
            isUriReadable = { true }
        )

        val lifetime = vm.resolveUriAccessLifetime(TestUri("content://media/picker/0/5"))
        assertEquals(UriAccessLifetime.TEMPORARY, lifetime)
        assertNotNull(checkThread)
        assertNotEquals("URI lifetime check must run on Dispatchers.IO", callerThread, checkThread)
    }

    @Test
    fun resolveUriAccessLifetime_preservesCancellationException() = runBlocking {
        val vm = MediaStorePickerViewModel(
            mediaStoreManager = mediaStoreManager,
            edgeCaseRunner = edgeCaseRunner,
            coroutineScope = CoroutineScope(Dispatchers.Unconfined),
            ioDispatcher = Dispatchers.Unconfined,
            hasPersistedPermission = { false },
            isUriReadable = { throw CancellationException("Job cancelled") }
        )

        var caughtCancellation = false
        try {
            vm.resolveUriAccessLifetime(TestUri("content://media/picker/0/6"))
        } catch (_: CancellationException) {
            caughtCancellation = true
        }
        assertTrue("CancellationException must be rethrown, not mapped to EXPIRED", caughtCancellation)
    }

    @Test
    fun assessUriAccess_providerUnavailable_preservesProviderUnavailableAndNotExpired() = runBlocking {
        val vm = MediaStorePickerViewModel(
            mediaStoreManager = mediaStoreManager,
            edgeCaseRunner = edgeCaseRunner,
            coroutineScope = CoroutineScope(Dispatchers.Unconfined),
            ioDispatcher = Dispatchers.Unconfined,
            hasPersistedPermission = { false },
            isUriReadable = { throw FileNotFoundException("Provider temporarily unreachable") }
        )

        val assessment = vm.assessUriAccess(TestUri("content://media/picker/0/provider_down"))
        assertEquals(UriAccessLifetime.UNAVAILABLE, assessment.lifetime)
        assertEquals(FileAccessStatus.PROVIDER_UNAVAILABLE, assessment.accessStatus)
    }

    @Test
    fun assessUriAccess_cloudOffline_preservesCloudItemOfflineAndNotExpired() = runBlocking {
        val vm = MediaStorePickerViewModel(
            mediaStoreManager = mediaStoreManager,
            edgeCaseRunner = edgeCaseRunner,
            coroutineScope = CoroutineScope(Dispatchers.Unconfined),
            ioDispatcher = Dispatchers.Unconfined,
            hasPersistedPermission = { false },
            isUriReadable = { throw FileNotFoundException("Cloud photo is offline") }
        )

        val assessment = vm.assessUriAccess(TestUri("content://media/picker/0/cloud_offline"))
        assertEquals(UriAccessLifetime.UNAVAILABLE, assessment.lifetime)
        assertEquals(FileAccessStatus.CLOUD_ITEM_OFFLINE, assessment.accessStatus)
    }

    @Test
    fun assessUriAccess_transientIoFailure_preservesReadErrorAndNotExpired() = runBlocking {
        val vm = MediaStorePickerViewModel(
            mediaStoreManager = mediaStoreManager,
            edgeCaseRunner = edgeCaseRunner,
            coroutineScope = CoroutineScope(Dispatchers.Unconfined),
            ioDispatcher = Dispatchers.Unconfined,
            hasPersistedPermission = { false },
            isUriReadable = { throw IOException("Transient I/O failure") }
        )

        val assessment = vm.assessUriAccess(TestUri("content://media/picker/0/io_error"))
        assertEquals(UriAccessLifetime.UNAVAILABLE, assessment.lifetime)
        assertEquals(FileAccessStatus.READ_ERROR, assessment.accessStatus)
    }

    @Test
    fun assessUriAccess_unknownStatus_preservesUnknownAndUnavailableLifetime() = runBlocking {
        val vm = MediaStorePickerViewModel(
            mediaStoreManager = mediaStoreManager,
            edgeCaseRunner = edgeCaseRunner,
            coroutineScope = CoroutineScope(Dispatchers.Unconfined),
            ioDispatcher = Dispatchers.Unconfined,
            hasPersistedPermission = { false },
            probeUriAccess = { FileAccessStatus.UNKNOWN }
        )

        val assessment = vm.assessUriAccess(TestUri("content://media/picker/0/unknown"))
        assertEquals(UriAccessLifetime.UNAVAILABLE, assessment.lifetime)
        assertEquals(FileAccessStatus.UNKNOWN, assessment.accessStatus)
    }

    @Test
    fun processPickedUris_classifiesPersistedTemporaryExpiredAndUnavailableDistinctly() = runBlocking {
        val persistedUri = TestUri("content://media/picker/0/persisted")
        val temporaryUri = TestUri("content://media/picker/0/temporary")
        val expiredUri = TestUri("content://media/picker/0/expired")
        val unavailableUri = TestUri("content://media/picker/0/unavailable")
        val cloudOfflineUri = TestUri("content://media/picker/0/cloud")
        val ioFailureUri = TestUri("content://media/picker/0/iofail")

        val bytes = "media-bytes".toByteArray()
        val hasher = FileAccessAndHasher(
            openInputStream = { uri ->
                when (uri.toString()) {
                    persistedUri.toString(), temporaryUri.toString() -> ByteArrayInputStream(bytes)
                    expiredUri.toString() -> throw SecurityException("Scoped grant revoked")
                    cloudOfflineUri.toString() -> throw FileNotFoundException("Cloud media offline")
                    ioFailureUri.toString() -> throw IOException("Temporary read error")
                    else -> null
                }
            },
            ioDispatcher = Dispatchers.Unconfined
        )

        val vm = MediaStorePickerViewModel(
            mediaStoreManager = mediaStoreManager,
            edgeCaseRunner = edgeCaseRunner,
            coroutineScope = CoroutineScope(Dispatchers.Unconfined),
            fileHasher = hasher,
            inspectPickedUri = { uri ->
                PickedUriMetadata(
                    displayName = uri.lastPathSegment,
                    mimeType = "image/jpeg",
                    sizeBytes = bytes.size.toLong()
                )
            },
            ioDispatcher = Dispatchers.Unconfined,
            hasPersistedPermission = { uri -> uri.toString() == persistedUri.toString() },
            tryTakePersistablePermission = { false }
        )

        vm.processPickedUris(
            listOf(persistedUri, temporaryUri, expiredUri, unavailableUri, cloudOfflineUri, ioFailureUri)
        )

        val result = vm.uiState.value.pickedUrisScanResult!!
        assertEquals(6, result.totalItemsCount)
        assertEquals(2, result.hashedItemsCount)
        assertEquals(4, result.failedItemsCount)

        assertEquals(UriAccessLifetime.PERSISTABLE, result.items[0].accessLifetime)
        assertEquals(FileAccessStatus.READABLE, result.items[0].accessStatus)

        assertEquals(UriAccessLifetime.TEMPORARY, result.items[1].accessLifetime)
        assertEquals(FileAccessStatus.READABLE, result.items[1].accessStatus)

        assertEquals(UriAccessLifetime.EXPIRED, result.items[2].accessLifetime)
        assertEquals(FileAccessStatus.PERMISSION_DENIED, result.items[2].accessStatus)

        assertEquals(UriAccessLifetime.UNAVAILABLE, result.items[3].accessLifetime)
        assertEquals(FileAccessStatus.PROVIDER_UNAVAILABLE, result.items[3].accessStatus)

        assertEquals(UriAccessLifetime.UNAVAILABLE, result.items[4].accessLifetime)
        assertEquals(FileAccessStatus.CLOUD_ITEM_OFFLINE, result.items[4].accessStatus)

        assertEquals(UriAccessLifetime.UNAVAILABLE, result.items[5].accessLifetime)
        assertEquals(FileAccessStatus.READ_ERROR, result.items[5].accessStatus)
    }

    @Test
    fun refreshPickedUrisAccess_distinguishesPersistedTemporaryExpiredAndUnavailable() = runBlocking {
        val uriA = TestUri("content://media/picker/0/a")
        val uriB = TestUri("content://media/picker/0/b")
        val uriC = TestUri("content://media/picker/0/c")
        val uriD = TestUri("content://media/picker/0/d")

        var persistedSet = setOf(uriA.toString())
        var statusMap = mapOf(
            uriA.toString() to FileAccessStatus.READABLE,
            uriB.toString() to FileAccessStatus.READABLE,
            uriC.toString() to FileAccessStatus.READABLE,
            uriD.toString() to FileAccessStatus.READABLE
        )

        val bytes = "abc".toByteArray()
        val hasher = FileAccessAndHasher(
            openInputStream = { ByteArrayInputStream(bytes) },
            ioDispatcher = Dispatchers.Unconfined
        )

        val vm = MediaStorePickerViewModel(
            mediaStoreManager = mediaStoreManager,
            edgeCaseRunner = edgeCaseRunner,
            coroutineScope = CoroutineScope(Dispatchers.Unconfined),
            fileHasher = hasher,
            inspectPickedUri = { uri ->
                PickedUriMetadata(
                    displayName = uri.lastPathSegment,
                    mimeType = "image/jpeg",
                    sizeBytes = bytes.size.toLong()
                )
            },
            ioDispatcher = Dispatchers.Unconfined,
            hasPersistedPermission = { uri -> uri.toString() in persistedSet },
            tryTakePersistablePermission = { uri -> uri.toString() in persistedSet },
            probeUriAccess = { uri -> statusMap[uri.toString()] ?: FileAccessStatus.PROVIDER_UNAVAILABLE }
        )

        vm.processPickedUris(listOf(uriA, uriB, uriC, uriD))
        val initial = vm.uiState.value.pickedUrisScanResult!!
        assertEquals(UriAccessLifetime.PERSISTABLE, initial.items[0].accessLifetime)
        assertEquals(UriAccessLifetime.TEMPORARY, initial.items[1].accessLifetime)
        assertEquals(UriAccessLifetime.TEMPORARY, initial.items[2].accessLifetime)
        assertEquals(UriAccessLifetime.TEMPORARY, initial.items[3].accessLifetime)

        // Simulate:
        // - uriA loses persisted permission, but stream is still openable -> TEMPORARY
        // - uriB gains persisted permission and stays readable -> PERSISTABLE
        // - uriC permission genuinely revoked -> EXPIRED (PERMISSION_DENIED)
        // - uriD provider unavailable / offline -> UNAVAILABLE (PROVIDER_UNAVAILABLE, NOT EXPIRED)
        persistedSet = setOf(uriB.toString())
        statusMap = mapOf(
            uriA.toString() to FileAccessStatus.READABLE,
            uriB.toString() to FileAccessStatus.READABLE,
            uriC.toString() to FileAccessStatus.PERMISSION_DENIED,
            uriD.toString() to FileAccessStatus.PROVIDER_UNAVAILABLE
        )

        vm.refreshPickedUrisAccess()

        val refreshed = vm.uiState.value.pickedUrisScanResult!!
        assertEquals(UriAccessLifetime.TEMPORARY, refreshed.items[0].accessLifetime)
        assertEquals(FileAccessStatus.READABLE, refreshed.items[0].accessStatus)

        assertEquals(UriAccessLifetime.PERSISTABLE, refreshed.items[1].accessLifetime)
        assertEquals(FileAccessStatus.READABLE, refreshed.items[1].accessStatus)

        assertEquals(UriAccessLifetime.EXPIRED, refreshed.items[2].accessLifetime)
        assertEquals(FileAccessStatus.PERMISSION_DENIED, refreshed.items[2].accessStatus)

        assertEquals(UriAccessLifetime.UNAVAILABLE, refreshed.items[3].accessLifetime)
        assertEquals(FileAccessStatus.PROVIDER_UNAVAILABLE, refreshed.items[3].accessStatus)
        assertFalse(refreshed.isComplete)
    }
}
