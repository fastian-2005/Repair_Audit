package com.alpha.repairaudit.monitoring.files.ui

import android.Manifest
import android.os.Build
import com.alpha.repairaudit.monitoring.files.FileAccessAndHasher
import com.alpha.repairaudit.monitoring.files.mediastore.MediaCategory
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreAccessManager
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreQueryResult
import com.alpha.repairaudit.ui.permissions.StoragePermissionOutcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class MediaStorePickerPermissionScopeTest {

    @Test
    fun scopeSelectionAndPermissionCallbacks_handleGrantedLimitedDeniedAndPermanentlyDenied() {
        val grantedPermissions = mutableSetOf<String>()
        val manager = MediaStoreAccessManager(
            checkPermission = { perm -> perm in grantedPermissions },
            queryCategory = { _, _ -> MediaStoreQueryResult(emptyList()) },
            fileHasher = FileAccessAndHasher(
                openInputStream = { ByteArrayInputStream(ByteArray(0)) },
                ioDispatcher = Dispatchers.Unconfined
            ),
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined
        )

        val viewModel = MediaStorePickerViewModel(
            mediaStoreManager = manager,
            coroutineScope = CoroutineScope(Dispatchers.Unconfined)
        )

        // Restrict scope to IMAGES only
        viewModel.setSelectedScopeCategories(setOf(MediaCategory.IMAGES))
        val plan = viewModel.getPermissionsForSelectedScope(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        assertEquals(
            listOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            ),
            plan.permissionsToRequest
        )

        // 1. Denied with rationale=true -> DENIED
        viewModel.onPermissionRequestResult(
            grantResults = mapOf(Manifest.permission.READ_MEDIA_IMAGES to false),
            shouldShowRationale = mapOf(Manifest.permission.READ_MEDIA_IMAGES to true)
        )
        assertEquals(StoragePermissionOutcome.DENIED, viewModel.uiState.value.permissionOutcome)
        assertTrue(viewModel.uiState.value.isError)
        assertTrue(viewModel.uiState.value.shouldOfferAppSettings)

        // 2. Denied with rationale=false -> PERMANENTLY_DENIED
        viewModel.onPermissionRequestResult(
            grantResults = mapOf(Manifest.permission.READ_MEDIA_IMAGES to false),
            shouldShowRationale = mapOf(Manifest.permission.READ_MEDIA_IMAGES to false)
        )
        assertEquals(StoragePermissionOutcome.PERMANENTLY_DENIED, viewModel.uiState.value.permissionOutcome)
        assertTrue(viewModel.uiState.value.shouldOfferAppSettings)

        // 3. Android 14+ limited visual access granted -> LIMITED
        grantedPermissions.add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        viewModel.onPermissionRequestResult(
            grantResults = mapOf(
                Manifest.permission.READ_MEDIA_IMAGES to false,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED to true
            )
        )
        assertEquals(StoragePermissionOutcome.LIMITED, viewModel.uiState.value.permissionOutcome)
        assertFalse(viewModel.uiState.value.isError)
        assertTrue(viewModel.uiState.value.shouldOfferSelectMoreVisualMedia)

        // 4. Full permission granted -> GRANTED
        grantedPermissions.add(Manifest.permission.READ_MEDIA_IMAGES)
        viewModel.onPermissionRequestResult(
            grantResults = mapOf(Manifest.permission.READ_MEDIA_IMAGES to true)
        )
        assertEquals(StoragePermissionOutcome.GRANTED, viewModel.uiState.value.permissionOutcome)
        assertFalse(viewModel.uiState.value.isError)
        assertFalse(viewModel.uiState.value.shouldOfferAppSettings)
    }

    @Test
    fun toggleScopeCategory_andEmptyScopeRequest_updateStateSafely() {
        val manager = MediaStoreAccessManager(
            checkPermission = { false },
            queryCategory = { _, _ -> MediaStoreQueryResult(emptyList()) },
            fileHasher = FileAccessAndHasher(
                openInputStream = { ByteArrayInputStream(ByteArray(0)) },
                ioDispatcher = Dispatchers.Unconfined
            ),
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined
        )
        val viewModel = MediaStorePickerViewModel(
            mediaStoreManager = manager,
            coroutineScope = CoroutineScope(Dispatchers.Unconfined)
        )

        viewModel.toggleScopeCategory(MediaCategory.IMAGES)
        viewModel.toggleScopeCategory(MediaCategory.VIDEO)
        viewModel.toggleScopeCategory(MediaCategory.AUDIO)
        assertTrue(viewModel.uiState.value.selectedScopeCategories.isEmpty())
        assertEquals(StoragePermissionOutcome.NO_SCOPE_SELECTED, viewModel.uiState.value.permissionOutcome)

        viewModel.onEmptyScopePermissionRequest()
        assertTrue(viewModel.uiState.value.isError)
    }
}
