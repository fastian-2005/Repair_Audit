package com.alpha.repairaudit.ui.checklist

import android.Manifest
import android.app.AppOpsManager
import android.net.TestUri
import android.os.Build
import com.alpha.repairaudit.core.model.CapabilityStatus
import com.alpha.repairaudit.core.model.FileScanResult
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.ScanRun
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.model.TargetScanOutcome
import com.alpha.repairaudit.core.model.TargetScanStatus
import com.alpha.repairaudit.fake.FakeFileInventoryRepository
import com.alpha.repairaudit.fake.FakeOperatingModeRepository
import com.alpha.repairaudit.fake.FakeSessionRepository
import com.alpha.repairaudit.fake.FakeStore
import com.alpha.repairaudit.fixtures.RepairAuditFixtures
import com.alpha.repairaudit.monitoring.files.FileAccessAndHasher
import com.alpha.repairaudit.monitoring.files.FolderAccessStatus
import com.alpha.repairaudit.monitoring.files.SafFolderManager
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreAccessManager
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreQueryResult
import com.alpha.repairaudit.ui.permissions.PermissionStatusChecker
import com.alpha.repairaudit.ui.permissions.UsageAccessManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreRepairChecklistViewModelTest {

    private fun buildVm(
        store: FakeStore,
        scope: CoroutineScope,
        usageGranted: Boolean = true,
        safStatusByUri: Map<String, FolderAccessStatus> = emptyMap(),
        mediaPerms: Set<String> = setOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_AUDIO
        )
    ): PreRepairChecklistViewModel {
        val inventory = FakeFileInventoryRepository(store)
        val safManager = SafFolderManager(
            repository = inventory,
            takePersistablePermission = {},
            releasePersistablePermission = {},
            checkFolderAccess = { uri -> safStatusByUri[uri] ?: FolderAccessStatus.Accessible },
            resolveDisplayName = { "Folder" },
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
        val checker = PermissionStatusChecker(
            usageAccessManager = UsageAccessManager(
                checkAppOpsMode = {
                    if (usageGranted) AppOpsManager.MODE_ALLOWED else AppOpsManager.MODE_ERRORED
                },
                checkManifestPermissionGranted = { false }
            ),
            mediaStoreAccessManager = mediaManager,
            safFolderManager = safManager,
            checkNotificationStatus = { CapabilityStatus.GRANTED },
            checkBatteryOptimizationStatus = { CapabilityStatus.GRANTED },
            checkBackgroundExecutionStatus = { CapabilityStatus.GRANTED },
            checkUsbObservationStatus = { CapabilityStatus.GRANTED },
            checkPackageLookupStatus = { CapabilityStatus.GRANTED }
        )

        return PreRepairChecklistViewModel(
            permissionStatusChecker = checker,
            safFolderManager = safManager,
            mediaStoreAccessManager = mediaManager,
            operatingModeRepository = FakeOperatingModeRepository(store),
            sessionRepository = FakeSessionRepository(store),
            fileInventoryRepository = inventory,
            coroutineScope = scope
        )
    }

    @Test
    fun activeSessionWithBaselineAndFullScope_requiresExternalReceiptBeforeHandover() = runBlocking {
        val store = FakeStore()
        val inventory = FakeFileInventoryRepository(store)
        val sessions = FakeSessionRepository(store)
        val modes = FakeOperatingModeRepository(store)

        inventory.replaceScanTargets(
            listOf(
                ScanTarget(
                    RepairAuditFixtures.TARGET_ID,
                    ScanTargetType.SAF_FOLDER,
                    "Documents",
                    RepairAuditFixtures.TARGET_URI
                )
            )
        )

        val sessionId = RepairAuditFixtures.SESSION_ID
        val preparing = RepairAuditFixtures.session(SessionStatus.PREPARING, sessionId)
        sessions.createSession(preparing)
        val baselineId = "baseline-$sessionId"
        val baseline = ScanRun(
            id = baselineId,
            sessionId = sessionId,
            type = ScanType.BASELINE,
            status = ScanStatus.COMPLETED,
            requestedAtEpochMillis = RepairAuditFixtures.REFERENCE_TIME,
            startedAtEpochMillis = RepairAuditFixtures.REFERENCE_TIME,
            endedAtEpochMillis = RepairAuditFixtures.REFERENCE_TIME + 100L,
            targetIds = listOf(RepairAuditFixtures.TARGET_ID),
            targetOutcomes = listOf(
                com.alpha.repairaudit.core.model.TargetScanOutcome(
                    RepairAuditFixtures.TARGET_ID,
                    com.alpha.repairaudit.core.model.TargetScanStatus.COMPLETE,
                    0,
                    0
                )
            ),
            itemCount = 0,
            hashedCount = 0
        )
        inventory.saveScanResult(FileScanResult(baseline, emptyList()))
        sessions.updateSession(
            sessionId,
            SessionStatus.PREPARING,
            preparing.copy(
                status = SessionStatus.READY,
                startedAtEpochMillis = RepairAuditFixtures.REFERENCE_TIME,
                baselineScanId = baselineId
            )
        )
        val readySession = sessions.getSession(sessionId)!!
        sessions.updateSession(
            sessionId,
            SessionStatus.READY,
            readySession.copy(status = SessionStatus.ACTIVE)
        )
        modes.setStandbyEnabled(true)
        modes.updateOperatingMode(
            OperatingMode.INACTIVE,
            null,
            OperatingMode.FULL_REPAIR_SESSION,
            sessionId,
            RepairAuditFixtures.REFERENCE_TIME
        )

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val collectedActions = mutableListOf<PreRepairChecklistAction>()
        try {
            val vm = buildVm(store, scope)
            val collectJob = scope.launch {
                vm.actions.collect { collectedActions.add(it) }
            }

            val state = vm.uiState.value
            assertFalse(state.isLoading)
            assertEquals(ChecklistItemState.READY, state.permissionReadinessState)
            assertEquals(ChecklistItemState.READY, state.scopeState)
            assertEquals(ChecklistItemState.READY, state.standbyAndSessionState)
            assertEquals(OperatingMode.FULL_REPAIR_SESSION, state.operatingMode)
            assertTrue(state.isStandbyEnabled)
            assertEquals(sessionId, state.currentSessionId)
            assertEquals(baselineId, state.baselineScanId)
            assertFalse(state.requiresWarningAcknowledgment)
            assertFalse(state.canProceedToHandover)

            vm.onConfirmHandoverReady()
            assertTrue(collectedActions.isEmpty())

            vm.onExternalReceiptSavedChanged(true)
            assertTrue(vm.uiState.value.canProceedToHandover)

            vm.onConfirmHandoverReady()
            assertEquals(listOf(PreRepairChecklistAction.ProceedToRepairSessions), collectedActions)
            collectJob.cancel()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun warningsPresent_requiresBothExternalReceiptAndWarningAcknowledgment() = runBlocking {
        val store = FakeStore()
        val inventory = FakeFileInventoryRepository(store)
        val modes = FakeOperatingModeRepository(store)

        inventory.replaceScanTargets(
            listOf(
                ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "Docs", "content://tree/docs"),
                ScanTarget("saf-2", ScanTargetType.SAF_FOLDER, "Pics", "content://tree/pics")
            )
        )
        modes.setStandbyEnabled(true)
        modes.updateOperatingMode(
            OperatingMode.INACTIVE,
            null,
            OperatingMode.LIGHTWEIGHT_STANDBY,
            null,
            RepairAuditFixtures.REFERENCE_TIME
        )

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val vm = buildVm(
                store = store,
                scope = scope,
                usageGranted = false,
                safStatusByUri = mapOf(
                    "content://tree/docs" to FolderAccessStatus.Accessible,
                    "content://tree/pics" to FolderAccessStatus.PermissionRevoked("Revoked")
                ),
                mediaPerms = setOf(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            )

            val state = vm.uiState.value
            assertEquals(ChecklistItemState.ATTENTION_REQUIRED, state.permissionReadinessState)
            assertEquals(ChecklistItemState.WARNING, state.scopeState)
            assertEquals(ChecklistItemState.WARNING, state.standbyAndSessionState)
            assertEquals(2, state.safFoldersTotal)
            assertEquals(1, state.safFoldersUsable)
            assertEquals(2, state.partialMediaCategoriesCount)
            assertTrue(state.requiresWarningAcknowledgment)
            assertFalse(state.canProceedToHandover)

            vm.onExternalReceiptSavedChanged(true)
            assertFalse(vm.uiState.value.canProceedToHandover)

            vm.onAcknowledgeWarningsChanged(true)
            assertFalse(vm.uiState.value.hasValidActiveBaseline)
            assertFalse(vm.uiState.value.canProceedToHandover)

            val emitted = mutableListOf<PreRepairChecklistAction>()
            val job = scope.launch { vm.actions.collect { emitted.add(it) } }
            vm.onResolvePermissionsClick()
            vm.onConfigureSafFoldersClick()
            vm.onConfigureMediaStoreClick()
            assertEquals(
                listOf(
                    PreRepairChecklistAction.OpenPermissionReadiness,
                    PreRepairChecklistAction.OpenSafFolders,
                    PreRepairChecklistAction.OpenMediaStoreScope
                ),
                emitted
            )
            job.cancel()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun incompleteBaselineCannotBeAcknowledgedAsHandoverReadiness() = runBlocking {
        val store = FakeStore()
        val inventory = FakeFileInventoryRepository(store)
        val sessions = FakeSessionRepository(store)
        val modes = FakeOperatingModeRepository(store)
        val target = ScanTarget(
            RepairAuditFixtures.TARGET_ID,
            ScanTargetType.SAF_FOLDER,
            "Documents",
            RepairAuditFixtures.TARGET_URI
        )
        val session = RepairAuditFixtures.session(SessionStatus.PREPARING, "s-incomplete-handover").let {
            it.copy(configuration = it.configuration.copy(scanTargets = listOf(target)))
        }
        sessions.createSession(session)
        modes.updateOperatingMode(
            OperatingMode.INACTIVE,
            null,
            OperatingMode.FULL_REPAIR_SESSION,
            session.id,
            RepairAuditFixtures.REFERENCE_TIME
        )
        val partialRun = ScanRun(
            id = "partial-${session.id}",
            sessionId = session.id,
            type = ScanType.BASELINE,
            status = ScanStatus.PARTIAL,
            requestedAtEpochMillis = RepairAuditFixtures.REFERENCE_TIME,
            startedAtEpochMillis = RepairAuditFixtures.REFERENCE_TIME + 1,
            endedAtEpochMillis = RepairAuditFixtures.REFERENCE_TIME + 2,
            targetIds = listOf(target.id),
            targetOutcomes = listOf(
                TargetScanOutcome(target.id, TargetScanStatus.PARTIAL, 0, 0, "Enumeration incomplete")
            ),
            itemCount = 0,
            hashedCount = 0,
            details = "Partial baseline"
        )
        inventory.saveScanResult(FileScanResult(partialRun, emptyList()))

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val vm = buildVm(store, scope)
            vm.onExternalReceiptSavedChanged(true)
            vm.onAcknowledgeWarningsChanged(true)

            assertEquals(ChecklistItemState.ATTENTION_REQUIRED, vm.uiState.value.standbyAndSessionState)
            assertFalse(vm.uiState.value.hasValidActiveBaseline)
            assertFalse(vm.uiState.value.canProceedToHandover)
        } finally {
            scope.cancel()
        }
    }
}
