package com.alpha.repairaudit.ui.permissions

import android.Manifest
import android.app.AppOpsManager
import android.net.TestUri
import android.os.Build
import com.alpha.repairaudit.core.model.CapabilityId
import com.alpha.repairaudit.core.model.CapabilityStatus
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.fake.FakeFileInventoryRepository
import com.alpha.repairaudit.fake.FakeStore
import com.alpha.repairaudit.monitoring.files.FileAccessAndHasher
import com.alpha.repairaudit.monitoring.files.FolderAccessStatus
import com.alpha.repairaudit.monitoring.files.SafFolderManager
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreAccessManager
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreQueryResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionReadinessViewModelTest {

    private fun buildChecker(
        usageStatus: Int = AppOpsManager.MODE_ALLOWED,
        safTargets: List<ScanTarget> = listOf(
            ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "Docs", "content://tree/docs")
        ),
        mediaPerms: Set<String> = setOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_AUDIO
        ),
        notifications: () -> CapabilityStatus = { CapabilityStatus.GRANTED },
        battery: () -> CapabilityStatus = { CapabilityStatus.GRANTED },
        packageLookup: () -> CapabilityStatus = { CapabilityStatus.GRANTED }
    ): PermissionStatusChecker {
        val inventory = FakeFileInventoryRepository(FakeStore())
        runBlocking<Unit> { inventory.replaceScanTargets(safTargets) }

        val safManager = SafFolderManager(
            repository = inventory,
            takePersistablePermission = {},
            releasePersistablePermission = {},
            checkFolderAccess = { FolderAccessStatus.Accessible },
            resolveDisplayName = { "Docs" },
            parseUri = { TestUri(it) },
            ioDispatcher = Dispatchers.Unconfined
        )
        val mediaManager = MediaStoreAccessManager(
            checkPermission = { it in mediaPerms },
            queryCategory = { _, _ -> MediaStoreQueryResult(emptyList()) },
            fileHasher = FileAccessAndHasher(openInputStream = { null }),
            parseUri = { TestUri(it) },
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined
        )
        return PermissionStatusChecker(
            usageAccessManager = UsageAccessManager({ usageStatus }, { false }),
            mediaStoreAccessManager = mediaManager,
            safFolderManager = safManager,
            checkNotificationStatus = notifications,
            checkBatteryOptimizationStatus = battery,
            checkBackgroundExecutionStatus = { CapabilityStatus.GRANTED },
            checkUsbObservationStatus = { CapabilityStatus.GRANTED },
            checkPackageLookupStatus = packageLookup
        )
    }

    @Test
    fun init_groupsCapabilitiesAndSetsActionRequiredWhenCriticalDenied() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val vm = PermissionReadinessViewModel(
                statusChecker = buildChecker(
                    usageStatus = AppOpsManager.MODE_ERRORED,
                    safTargets = emptyList(),
                    mediaPerms = setOf(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
                ),
                coroutineScope = scope
            )

            val state = vm.uiState.value
            assertFalse(state.isChecking)
            assertEquals(ReadinessLevel.ACTION_REQUIRED, state.readinessLevel)
            assertTrue(state.deniedItems.any { it.capability == CapabilityId.USAGE_ACCESS })
            assertTrue(state.deniedItems.any { it.capability == CapabilityId.SAF_FOLDER_ACCESS })
            assertTrue(state.restrictedItems.any { it.capability == CapabilityId.MEDIASTORE_ACCESS })
            assertTrue(
                state.unavailableOrUnsupportedItems.any {
                    it.capability == CapabilityId.EXPERIMENTAL_USB_MODE
                }
            )
            assertEquals(10, state.totalCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun readinessLevel_isReadyWithRestrictionsWhenCriticalGrantedAndOptionalOrLimitedRemain() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val vm = PermissionReadinessViewModel(
                statusChecker = buildChecker(
                    packageLookup = { CapabilityStatus.LIMITED }
                ),
                coroutineScope = scope
            )

            val state = vm.uiState.value
            assertFalse(state.isChecking)
            assertEquals(ReadinessLevel.READY_WITH_RESTRICTIONS, state.readinessLevel)
            assertTrue(state.deniedItems.isEmpty())
            assertEquals(1, state.restrictedItems.size)
            assertEquals(2, state.unavailableOrUnsupportedItems.size)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun notificationResultAndErrorHelpers_updateStatusMessageAndRefresh() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var notifStatus = CapabilityStatus.DENIED
            val vm = PermissionReadinessViewModel(
                statusChecker = buildChecker(notifications = { notifStatus }),
                coroutineScope = scope
            )
            assertTrue(vm.uiState.value.deniedItems.any { it.capability == CapabilityId.POST_NOTIFICATIONS })

            notifStatus = CapabilityStatus.GRANTED
            vm.onNotificationPermissionResult(true)
            assertTrue(vm.uiState.value.availableItems.any { it.capability == CapabilityId.POST_NOTIFICATIONS })

            vm.onResolutionLaunchFailed("Settings unavailable")
            assertEquals("Settings unavailable", vm.uiState.value.statusMessage)
            vm.clearMessage()
            assertNull(vm.uiState.value.statusMessage)
        } finally {
            scope.cancel()
        }
    }
}
