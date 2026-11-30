package com.alpha.repairaudit.ui.permissions

import android.Manifest
import android.os.Build
import com.alpha.repairaudit.monitoring.files.mediastore.MediaCategory
import com.alpha.repairaudit.monitoring.files.mediastore.MediaCategoryAccess
import com.alpha.repairaudit.monitoring.files.mediastore.PermissionAccessLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StoragePermissionControllerTest {

    @Test
    fun buildPermissionPlan_returnsOnlyPermissionsNeededForSelectedScopeAcrossSdkLevels() {
        // Empty scope -> no permissions
        val emptyPlan = StoragePermissionController.buildPermissionPlan(
            selectedCategories = emptySet(),
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE
        )
        assertTrue(emptyPlan.permissionsToRequest.isEmpty())

        // API 34+ visual-only scope -> IMAGES + VISUAL_USER_SELECTED (no VIDEO or AUDIO)
        val api34ImagesPlan = StoragePermissionController.buildPermissionPlan(
            selectedCategories = setOf(MediaCategory.IMAGES),
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE
        )
        assertEquals(
            listOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            ),
            api34ImagesPlan.permissionsToRequest
        )

        // API 34+ audio-only scope -> READ_MEDIA_AUDIO only (no VISUAL_USER_SELECTED)
        val api34AudioPlan = StoragePermissionController.buildPermissionPlan(
            selectedCategories = setOf(MediaCategory.AUDIO),
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE
        )
        assertEquals(
            listOf(Manifest.permission.READ_MEDIA_AUDIO),
            api34AudioPlan.permissionsToRequest
        )

        // API 33 -> granular permissions without VISUAL_USER_SELECTED
        val api33Plan = StoragePermissionController.buildPermissionPlan(
            selectedCategories = setOf(MediaCategory.IMAGES, MediaCategory.VIDEO),
            sdkInt = Build.VERSION_CODES.TIRAMISU
        )
        assertEquals(
            listOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO
            ),
            api33Plan.permissionsToRequest
        )

        // API 32 and below -> READ_EXTERNAL_STORAGE
        val legacyPlan = StoragePermissionController.buildPermissionPlan(
            selectedCategories = setOf(MediaCategory.VIDEO, MediaCategory.AUDIO),
            sdkInt = Build.VERSION_CODES.S_V2
        )
        assertEquals(
            listOf(Manifest.permission.READ_EXTERNAL_STORAGE),
            legacyPlan.permissionsToRequest
        )
    }

    @Test
    fun evaluateOutcome_handlesGrantedLimitedDeniedPermanentlyDeniedAndEmptyScope() {
        val noScope = StoragePermissionController.evaluateOutcome(
            selectedCategories = emptySet(),
            categoryAccessMap = emptyMap()
        )
        assertEquals(StoragePermissionOutcome.NO_SCOPE_SELECTED, noScope.outcome)
        assertFalse(noScope.shouldOfferAppSettings)

        val grantedMap = mapOf(
            MediaCategory.IMAGES to MediaCategoryAccess(
                MediaCategory.IMAGES, PermissionAccessLevel.FULL, emptyList(), emptyList()
            ),
            MediaCategory.VIDEO to MediaCategoryAccess(
                MediaCategory.VIDEO, PermissionAccessLevel.FULL, emptyList(), emptyList()
            )
        )
        val granted = StoragePermissionController.evaluateOutcome(
            selectedCategories = setOf(MediaCategory.IMAGES, MediaCategory.VIDEO),
            categoryAccessMap = grantedMap,
            grantResults = mapOf(
                Manifest.permission.READ_MEDIA_IMAGES to true,
                Manifest.permission.READ_MEDIA_VIDEO to true
            )
        )
        assertEquals(StoragePermissionOutcome.GRANTED, granted.outcome)
        assertFalse(granted.shouldOfferSelectMoreVisualMedia)
        assertFalse(granted.shouldOfferAppSettings)

        val limitedMap = mapOf(
            MediaCategory.IMAGES to MediaCategoryAccess(
                MediaCategory.IMAGES, PermissionAccessLevel.PARTIAL, emptyList(), emptyList()
            ),
            MediaCategory.AUDIO to MediaCategoryAccess(
                MediaCategory.AUDIO, PermissionAccessLevel.DENIED, emptyList(), emptyList()
            )
        )
        val limited = StoragePermissionController.evaluateOutcome(
            selectedCategories = setOf(MediaCategory.IMAGES, MediaCategory.AUDIO),
            categoryAccessMap = limitedMap,
            grantResults = mapOf(
                Manifest.permission.READ_MEDIA_IMAGES to false,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED to true,
                Manifest.permission.READ_MEDIA_AUDIO to false
            )
        )
        assertEquals(StoragePermissionOutcome.LIMITED, limited.outcome)
        assertTrue(limited.shouldOfferSelectMoreVisualMedia)
        assertTrue(limited.shouldOfferAppSettings)

        val deniedMap = mapOf(
            MediaCategory.IMAGES to MediaCategoryAccess(
                MediaCategory.IMAGES, PermissionAccessLevel.DENIED, emptyList(), emptyList()
            )
        )
        val denied = StoragePermissionController.evaluateOutcome(
            selectedCategories = setOf(MediaCategory.IMAGES),
            categoryAccessMap = deniedMap,
            grantResults = mapOf(Manifest.permission.READ_MEDIA_IMAGES to false),
            shouldShowRationale = mapOf(Manifest.permission.READ_MEDIA_IMAGES to true)
        )
        assertEquals(StoragePermissionOutcome.DENIED, denied.outcome)
        assertTrue(denied.shouldOfferAppSettings)

        val permanentlyDenied = StoragePermissionController.evaluateOutcome(
            selectedCategories = setOf(MediaCategory.IMAGES),
            categoryAccessMap = deniedMap,
            grantResults = mapOf(Manifest.permission.READ_MEDIA_IMAGES to false),
            shouldShowRationale = mapOf(Manifest.permission.READ_MEDIA_IMAGES to false)
        )
        assertEquals(StoragePermissionOutcome.PERMANENTLY_DENIED, permanentlyDenied.outcome)
        assertTrue(permanentlyDenied.shouldOfferAppSettings)
    }
}
