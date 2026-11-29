package com.alpha.repairaudit.ui.permissions

import android.Manifest
import android.app.AppOpsManager
import android.net.TestUri
import android.os.Build
import com.alpha.repairaudit.core.model.CapabilityId
import com.alpha.repairaudit.core.model.CapabilityRequest
import com.alpha.repairaudit.core.model.CapabilityStatus
import com.alpha.repairaudit.core.model.EvidenceSource
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.fake.FakeFileInventoryRepository
import com.alpha.repairaudit.fake.FakeStore
import com.alpha.repairaudit.monitoring.files.FileAccessAndHasher
import com.alpha.repairaudit.monitoring.files.FolderAccessStatus
import com.alpha.repairaudit.monitoring.files.SafFolderManager
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreAccessManager
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreQueryResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionStatusCheckerTest {

    private fun createSafManager(
        repository: FakeFileInventoryRepository,
        statusByUri: Map<String, FolderAccessStatus> = emptyMap(),
        defaultStatus: FolderAccessStatus = FolderAccessStatus.Accessible
    ): SafFolderManager {
        return SafFolderManager(
            repository = repository,
            takePersistablePermission = {},
            releasePersistablePermission = {},
            checkFolderAccess = { uri -> statusByUri[uri] ?: defaultStatus },
            resolveDisplayName = { "Folder" },
            parseUri = { TestUri(it) },
            ioDispatcher = Dispatchers.Unconfined
        )
    }

    private fun createMediaStoreManager(
        grantedPermissions: Set<String>,
        sdk: Int = Build.VERSION_CODES.UPSIDE_DOWN_CAKE
    ): MediaStoreAccessManager {
        return MediaStoreAccessManager(
            checkPermission = { it in grantedPermissions },
            queryCategory = { _, _ -> MediaStoreQueryResult(emptyList()) },
            fileHasher = FileAccessAndHasher(openInputStream = { null }),
            parseUri = { TestUri(it) },
            sdkVersionProvider = { sdk },
            ioDispatcher = Dispatchers.Unconfined
        )
    }

    @Test
    fun checkAll_returnsAllFiveDistinctCapabilityStatuses() = runBlocking {
        val store = FakeStore()
        val inventory = FakeFileInventoryRepository(store)
        inventory.replaceScanTargets(
            listOf(
                ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "Docs", "content://tree/docs"),
                ScanTarget("saf-2", ScanTargetType.SAF_FOLDER, "Downloads", "content://tree/downloads")
            )
        )

        val safManager = createSafManager(
            repository = inventory,
            statusByUri = mapOf(
                "content://tree/docs" to FolderAccessStatus.Accessible,
                "content://tree/downloads" to FolderAccessStatus.PermissionRevoked("Revoked")
            )
        )
        val usageAccessManager = UsageAccessManager(
            checkAppOpsMode = { AppOpsManager.MODE_ALLOWED },
            checkManifestPermissionGranted = { false },
            clock = { 1000L }
        )
        val mediaStoreManager = createMediaStoreManager(
            grantedPermissions = setOf(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        )

        val checker = PermissionStatusChecker(
            usageAccessManager = usageAccessManager,
            mediaStoreAccessManager = mediaStoreManager,
            safFolderManager = safManager,
            checkNotificationStatus = { CapabilityStatus.DENIED },
            checkBatteryOptimizationStatus = { CapabilityStatus.UNAVAILABLE },
            checkBackgroundExecutionStatus = { CapabilityStatus.GRANTED },
            checkUsbObservationStatus = { CapabilityStatus.GRANTED },
            checkPackageLookupStatus = { CapabilityStatus.LIMITED },
            checkUsageStatsServiceSupported = { true },
            clock = { 5000L }
        )

        val report = checker.checkAll()
        val byId = report.items.associateBy { it.capability }

        assertEquals(CapabilityStatus.GRANTED, byId[CapabilityId.USAGE_ACCESS]?.status)
        assertEquals(CapabilityStatus.LIMITED, byId[CapabilityId.SAF_FOLDER_ACCESS]?.status)
        assertEquals(CapabilityStatus.LIMITED, byId[CapabilityId.MEDIASTORE_ACCESS]?.status)
        assertEquals(CapabilityStatus.DENIED, byId[CapabilityId.POST_NOTIFICATIONS]?.status)
        assertEquals(CapabilityStatus.UNAVAILABLE, byId[CapabilityId.BATTERY_OPTIMIZATION_EXEMPTION]?.status)
        assertEquals(CapabilityStatus.GRANTED, byId[CapabilityId.BACKGROUND_EXECUTION]?.status)
        assertEquals(CapabilityStatus.GRANTED, byId[CapabilityId.USB_CONNECTION_OBSERVATION]?.status)
        assertEquals(CapabilityStatus.LIMITED, byId[CapabilityId.PACKAGE_LABEL_LOOKUP]?.status)
        assertEquals(CapabilityStatus.UNSUPPORTED, byId[CapabilityId.FOREGROUND_SERVICE_START]?.status)
        assertEquals(CapabilityStatus.UNSUPPORTED, byId[CapabilityId.EXPERIMENTAL_USB_MODE]?.status)

        val distinctStatuses = report.items.map { it.status }.toSet()
        assertTrue(CapabilityStatus.GRANTED in distinctStatuses)
        assertTrue(CapabilityStatus.DENIED in distinctStatuses)
        assertTrue(CapabilityStatus.LIMITED in distinctStatuses)
        assertTrue(CapabilityStatus.UNSUPPORTED in distinctStatuses)
        assertTrue(CapabilityStatus.UNAVAILABLE in distinctStatuses)
        assertEquals(5000L, report.checkedAtEpochMillis)
        assertTrue(report.hasActionableGaps)
    }

    @Test
    fun checkAll_handlesAllGrantedCriticalCapabilitiesAndNoActionableGaps() = runBlocking {
        val store = FakeStore()
        val inventory = FakeFileInventoryRepository(store)
        inventory.replaceScanTargets(
            listOf(ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "Docs", "content://tree/docs"))
        )

        val checker = PermissionStatusChecker(
            usageAccessManager = UsageAccessManager(
                checkAppOpsMode = { AppOpsManager.MODE_ALLOWED },
                checkManifestPermissionGranted = { true }
            ),
            mediaStoreAccessManager = createMediaStoreManager(
                grantedPermissions = setOf(
                    Manifest.permission.READ_MEDIA_IMAGES,
                    Manifest.permission.READ_MEDIA_VIDEO,
                    Manifest.permission.READ_MEDIA_AUDIO
                )
            ),
            safFolderManager = createSafManager(inventory),
            checkNotificationStatus = { CapabilityStatus.GRANTED },
            checkBatteryOptimizationStatus = { CapabilityStatus.GRANTED },
            checkBackgroundExecutionStatus = { CapabilityStatus.GRANTED },
            checkUsbObservationStatus = { CapabilityStatus.GRANTED },
            checkPackageLookupStatus = { CapabilityStatus.GRANTED },
            clock = { 2000L }
        )

        val report = checker.checkAll()
        assertFalse(report.hasActionableGaps)
        assertEquals(8, report.grantedCount)
        assertEquals(2, report.unsupportedCount)
        assertEquals(0, report.deniedCount)
        assertEquals(0, report.limitedCount)
        assertEquals(0, report.unavailableCount)
    }

    @Test
    fun checkSafAndUsageAccess_distinguishDeniedUnsupportedAndUnavailable() = runBlocking {
        val store = FakeStore()
        val inventory = FakeFileInventoryRepository(store)
        inventory.replaceScanTargets(
            listOf(ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "SD", "content://tree/sd"))
        )

        val unavailableSafChecker = PermissionStatusChecker(
            usageAccessManager = UsageAccessManager(
                checkAppOpsMode = { throw SecurityException("AppOps unavailable") },
                checkManifestPermissionGranted = { false }
            ),
            mediaStoreAccessManager = createMediaStoreManager(emptySet()),
            safFolderManager = createSafManager(
                repository = inventory,
                defaultStatus = FolderAccessStatus.TargetUnavailable("Unmounted")
            ),
            checkNotificationStatus = { throw IllegalStateException("NotificationManager null") },
            checkBatteryOptimizationStatus = { CapabilityStatus.UNSUPPORTED },
            checkBackgroundExecutionStatus = { CapabilityStatus.LIMITED },
            checkUsbObservationStatus = { CapabilityStatus.UNSUPPORTED },
            checkPackageLookupStatus = { CapabilityStatus.LIMITED },
            checkUsageStatsServiceSupported = { true }
        )

        val report = unavailableSafChecker.checkAll()
        val byId = report.items.associateBy { it.capability }

        assertEquals(CapabilityStatus.UNAVAILABLE, byId[CapabilityId.USAGE_ACCESS]?.status)
        assertEquals(CapabilityStatus.UNAVAILABLE, byId[CapabilityId.SAF_FOLDER_ACCESS]?.status)
        assertEquals(CapabilityStatus.DENIED, byId[CapabilityId.MEDIASTORE_ACCESS]?.status)
        assertEquals(CapabilityStatus.UNAVAILABLE, byId[CapabilityId.POST_NOTIFICATIONS]?.status)
        assertEquals(CapabilityStatus.UNSUPPORTED, byId[CapabilityId.USB_CONNECTION_OBSERVATION]?.status)

        val unsupportedUsageChecker = PermissionStatusChecker(
            usageAccessManager = UsageAccessManager({ AppOpsManager.MODE_ERRORED }, { false }),
            mediaStoreAccessManager = createMediaStoreManager(emptySet()),
            safFolderManager = createSafManager(FakeFileInventoryRepository(FakeStore())),
            checkNotificationStatus = { CapabilityStatus.GRANTED },
            checkBatteryOptimizationStatus = { CapabilityStatus.GRANTED },
            checkBackgroundExecutionStatus = { CapabilityStatus.GRANTED },
            checkUsbObservationStatus = { CapabilityStatus.GRANTED },
            checkPackageLookupStatus = { CapabilityStatus.GRANTED },
            checkUsageStatsServiceSupported = { false }
        )

        val usageResult = unsupportedUsageChecker.inspect(
            request = CapabilityRequest(CapabilityId.USAGE_ACCESS, targetId = "usage"),
            checkedAtEpochMillis = 9999L
        )
        assertEquals(CapabilityStatus.UNSUPPORTED, usageResult.status)
        assertEquals(9999L, usageResult.checkedAtEpochMillis)
        assertEquals("usage", usageResult.targetId)
        assertEquals(EvidenceSource.CAPABILITY_CHECK, usageResult.source)
    }
}
