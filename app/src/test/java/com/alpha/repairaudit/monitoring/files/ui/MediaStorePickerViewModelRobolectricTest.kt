package com.alpha.repairaudit.monitoring.files.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.monitoring.files.FileAccessAndHasher
import com.alpha.repairaudit.monitoring.files.edgecase.EdgeCaseTestRunner
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreAccessManager
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreQueryResult
import com.alpha.repairaudit.monitoring.files.mediastore.UriAccessLifetime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream

/**
 * Robolectric tests exercising real Android [Context], [android.content.ContentResolver.persistedUriPermissions],
 * and [android.content.ContentResolver.openInputStream] for Photo Picker URI access-lifetime handling.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class MediaStorePickerViewModelRobolectricTest {

    private lateinit var context: Context
    private lateinit var viewModel: MediaStorePickerViewModel

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        val hasher = FileAccessAndHasher.create(context)
        val manager = MediaStoreAccessManager(
            checkPermission = { true },
            queryCategory = { _, _ -> MediaStoreQueryResult(emptyList()) },
            fileHasher = hasher,
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined
        )
        viewModel = MediaStorePickerViewModel(
            mediaStoreManager = manager,
            edgeCaseRunner = EdgeCaseTestRunner(ioDispatcher = Dispatchers.Unconfined),
            coroutineScope = CoroutineScope(Dispatchers.Unconfined),
            fileHasher = hasher,
            ioDispatcher = Dispatchers.Unconfined
        )
    }

    private class CloseTrackingInputStream(bytes: ByteArray) : ByteArrayInputStream(bytes) {
        var closed: Boolean = false
            private set

        override fun close() {
            closed = true
            super.close()
        }
    }

    @Test
    fun contentResolver_persistedUriWithValidAccess_classifiedAsPersistable() = runBlocking {
        val uri = Uri.parse("content://media/picker/0/com.android.providers.media.photopicker/media/501")
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val shadowResolver = Shadows.shadowOf(context.contentResolver)
        val trackedStream = CloseTrackingInputStream("persisted-image".toByteArray())
        shadowResolver.registerInputStream(uri, trackedStream)

        val assessment = viewModel.assessUriAccess(uri, context)
        assertEquals(UriAccessLifetime.PERSISTABLE, assessment.lifetime)
        assertEquals(FileAccessStatus.READABLE, assessment.accessStatus)
        assertTrue("Probe InputStream must be closed safely", trackedStream.closed)
    }

    @Test
    fun contentResolver_persistedUriWithUnavailableProvider_classifiedAsUnavailableNotExpired() = runBlocking {
        val uri = Uri.parse("content://media/picker/0/com.android.providers.media.photopicker/media/501_unavail")
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)

        val assessment = viewModel.assessUriAccess(uri, context)
        assertEquals(UriAccessLifetime.UNAVAILABLE, assessment.lifetime)
        assertEquals(FileAccessStatus.PROVIDER_UNAVAILABLE, assessment.accessStatus)
    }

    @Test
    fun contentResolver_absentFromPersistedUriPermissionsButOpenable_classifiedAsTemporaryAndClosed() = runBlocking {
        val uri = Uri.parse("content://media/picker/0/com.android.providers.media.photopicker/media/502")
        val shadowResolver = Shadows.shadowOf(context.contentResolver)
        val trackedStream = CloseTrackingInputStream("image-data".toByteArray())
        shadowResolver.registerInputStream(uri, trackedStream)

        assertTrue(
            "Precondition: URI must not be in persistedUriPermissions",
            context.contentResolver.persistedUriPermissions.none { it.uri == uri }
        )

        val assessment = viewModel.assessUriAccess(uri, context)
        assertEquals(
            "Openable URI absent from persistedUriPermissions must be TEMPORARY, not EXPIRED",
            UriAccessLifetime.TEMPORARY,
            assessment.lifetime
        )
        assertEquals(FileAccessStatus.READABLE, assessment.accessStatus)
        assertTrue("Probe InputStream must be closed safely", trackedStream.closed)
    }

    @Test
    fun contentResolver_absentFromPersistedAndProviderMissing_classifiedAsUnavailableNotExpired() = runBlocking {
        val uri = Uri.parse("content://media/picker/0/com.android.providers.media.photopicker/media/503")

        val assessment = viewModel.assessUriAccess(uri, context)
        assertEquals(
            "Missing stream/provider must map to UNAVAILABLE rather than falsely reporting EXPIRED",
            UriAccessLifetime.UNAVAILABLE,
            assessment.lifetime
        )
        assertEquals(FileAccessStatus.PROVIDER_UNAVAILABLE, assessment.accessStatus)
    }

    @Test
    fun processAndRefreshWithRealContentResolver_handlesPersistedTemporaryUnavailableAndExpired() = runBlocking {
        val persistedUri = Uri.parse("content://media/picker/0/com.android.providers.media.photopicker/media/601")
        val temporaryUri = Uri.parse("content://media/picker/0/com.android.providers.media.photopicker/media/602")
        val unavailableUri = Uri.parse("content://media/picker/0/com.android.providers.media.photopicker/media/603")
        val expiredUri = Uri.parse("content://media/picker/0/com.android.providers.media.photopicker/media/604")

        val shadowResolver = Shadows.shadowOf(context.contentResolver)
        context.contentResolver.takePersistableUriPermission(persistedUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        shadowResolver.registerInputStream(persistedUri, ByteArrayInputStream("persisted".toByteArray()))
        shadowResolver.registerInputStream(temporaryUri, ByteArrayInputStream("temporary".toByteArray()))

        val testHasher = FileAccessAndHasher(
            openInputStream = { uri ->
                if (uri == expiredUri) throw SecurityException("Permission denied")
                context.contentResolver.openInputStream(uri)
            },
            ioDispatcher = Dispatchers.Unconfined
        )
        val vm = MediaStorePickerViewModel(
            mediaStoreManager = MediaStoreAccessManager(
                checkPermission = { true },
                queryCategory = { _, _ -> MediaStoreQueryResult(emptyList()) },
                fileHasher = testHasher,
                sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
                ioDispatcher = Dispatchers.Unconfined
            ),
            edgeCaseRunner = EdgeCaseTestRunner(ioDispatcher = Dispatchers.Unconfined),
            coroutineScope = CoroutineScope(Dispatchers.Unconfined),
            fileHasher = testHasher,
            tryTakePersistablePermission = { uri ->
                MediaStorePickerViewModel.hasPersistedReadPermission(context.contentResolver, uri)
            },
            probeUriAccess = { uri ->
                if (uri == expiredUri) FileAccessStatus.PERMISSION_DENIED
                else MediaStorePickerViewModel.probeUriAccessStatus(context.contentResolver, uri)
            },
            ioDispatcher = Dispatchers.Unconfined
        )

        vm.processPickedUris(listOf(persistedUri, temporaryUri, unavailableUri, expiredUri), context)
        val processed = vm.uiState.value.pickedUrisScanResult
        assertNotNull(processed)
        assertEquals(UriAccessLifetime.PERSISTABLE, processed!!.items[0].accessLifetime)
        assertEquals(UriAccessLifetime.TEMPORARY, processed.items[1].accessLifetime)
        assertEquals(UriAccessLifetime.UNAVAILABLE, processed.items[2].accessLifetime)
        assertEquals(FileAccessStatus.PROVIDER_UNAVAILABLE, processed.items[2].accessStatus)
        assertEquals(UriAccessLifetime.EXPIRED, processed.items[3].accessLifetime)
        assertEquals(FileAccessStatus.PERMISSION_DENIED, processed.items[3].accessStatus)

        // Refresh while persistedUri & temporaryUri are still openable
        shadowResolver.registerInputStream(persistedUri, ByteArrayInputStream("persisted-again".toByteArray()))
        val refreshStream = CloseTrackingInputStream("temporary-again".toByteArray())
        shadowResolver.registerInputStream(temporaryUri, refreshStream)
        vm.refreshPickedUrisAccess(context)

        val refreshed = vm.uiState.value.pickedUrisScanResult!!
        assertEquals(UriAccessLifetime.PERSISTABLE, refreshed.items[0].accessLifetime)
        assertEquals(FileAccessStatus.READABLE, refreshed.items[0].accessStatus)

        assertEquals(UriAccessLifetime.TEMPORARY, refreshed.items[1].accessLifetime)
        assertEquals(FileAccessStatus.READABLE, refreshed.items[1].accessStatus)
        assertTrue(refreshStream.closed)

        assertEquals(UriAccessLifetime.UNAVAILABLE, refreshed.items[2].accessLifetime)
        assertEquals(FileAccessStatus.PROVIDER_UNAVAILABLE, refreshed.items[2].accessStatus)

        assertEquals(UriAccessLifetime.EXPIRED, refreshed.items[3].accessLifetime)
        assertEquals(FileAccessStatus.PERMISSION_DENIED, refreshed.items[3].accessStatus)
        assertFalse(refreshed.isComplete)
    }
}
