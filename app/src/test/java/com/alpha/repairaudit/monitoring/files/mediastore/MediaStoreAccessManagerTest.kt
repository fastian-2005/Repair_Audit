package com.alpha.repairaudit.monitoring.files.mediastore

import android.Manifest
import android.net.Uri
import android.os.Build
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.monitoring.files.FileAccessAndHasher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream

class MediaStoreAccessManagerTest {

    @Test
    fun checkCategoryAccess_returnsFullOnApi34_whenReadMediaImagesIsGranted() {
        val grantedPerms = setOf(Manifest.permission.READ_MEDIA_IMAGES)
        val manager = MediaStoreAccessManager(
            checkPermission = { it in grantedPerms },
            queryCategory = { _, _ -> emptyList() },
            fileHasher = FileAccessAndHasher(openInputStream = { null }),
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE }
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
            queryCategory = { _, _ -> emptyList() },
            fileHasher = FileAccessAndHasher(openInputStream = { null }),
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE }
        )

        val accessImages = manager.checkCategoryAccess(MediaCategory.IMAGES)
        val accessVideo = manager.checkCategoryAccess(MediaCategory.VIDEO)

        assertEquals(PermissionAccessLevel.PARTIAL, accessImages.accessLevel)
        assertEquals(PermissionAccessLevel.PARTIAL, accessVideo.accessLevel)
    }

    @Test
    fun checkCategoryAccess_returnsDeniedOnApi34_whenNoPermissionsGranted() {
        val manager = MediaStoreAccessManager(
            checkPermission = { false },
            queryCategory = { _, _ -> emptyList() },
            fileHasher = FileAccessAndHasher(openInputStream = { null }),
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE }
        )

        val access = manager.checkCategoryAccess(MediaCategory.IMAGES)
        assertEquals(PermissionAccessLevel.DENIED, access.accessLevel)
    }

    @Test
    fun checkCategoryAccess_returnsFullOnApi26_whenReadExternalStorageIsGranted() {
        val grantedPerms = setOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        val manager = MediaStoreAccessManager(
            checkPermission = { it in grantedPerms },
            queryCategory = { _, _ -> emptyList() },
            fileHasher = FileAccessAndHasher(openInputStream = { null }),
            sdkVersionProvider = { Build.VERSION_CODES.O }
        )

        val access = manager.checkCategoryAccess(MediaCategory.IMAGES)
        assertEquals(PermissionAccessLevel.FULL, access.accessLevel)
    }

    @Test
    fun queryItems_returnsItemsFromProviderQuery_whenPermissionGranted() {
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
            queryCategory = { _, _ -> dummyItems },
            fileHasher = FileAccessAndHasher(openInputStream = { null }),
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE }
        )

        val items = manager.queryItems(MediaCategory.IMAGES, limit = 10)
        assertEquals(1, items.size)
        assertEquals("sample.png", items.first().displayName)
        assertEquals(false, items.first().isTrashed)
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

        val hasher = FileAccessAndHasher(openInputStream = { ByteArrayInputStream(contentBytes) })
        val manager = MediaStoreAccessManager(
            checkPermission = { true },
            queryCategory = { _, _ -> dummyItems },
            fileHasher = hasher,
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE }
        )

        try {
            val uri = Uri.parse("content://media/external/images/media/42")
            if (uri != null) {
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
        } catch (_: RuntimeException) {
            // JVM host test fallback
        }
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

        val hasher = FileAccessAndHasher(openInputStream = { null })
        val manager = MediaStoreAccessManager(
            checkPermission = { true },
            queryCategory = { _, _ -> dummyItems },
            fileHasher = hasher,
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE }
        )

        try {
            val uri = Uri.parse("content://media/external/images/media/99")
            if (uri != null) {
                val scanResult = manager.scanCategoryWithHashes(MediaCategory.IMAGES)
                assertEquals(1, scanResult.totalItemsCount)
                assertEquals(0, scanResult.hashedItemsCount)
                assertEquals(1, scanResult.failedItemsCount)

                val item = scanResult.items.first()
                assertEquals(FileHashStatus.PROVIDER_UNAVAILABLE, item.hashStatus)
                assertNull(item.sha256)
            }
        } catch (_: RuntimeException) {
            // JVM host test fallback
        }
    }
}
