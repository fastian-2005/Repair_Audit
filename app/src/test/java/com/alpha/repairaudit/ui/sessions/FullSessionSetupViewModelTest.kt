package com.alpha.repairaudit.ui.sessions

import android.Manifest
import android.app.AppOpsManager
import android.net.TestUri
import android.os.Build
import com.alpha.repairaudit.core.model.CapabilityId
import com.alpha.repairaudit.core.model.CapabilityStatus
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.fake.FakeAppActivityRepository
import com.alpha.repairaudit.fake.FakeCapabilityChecker
import com.alpha.repairaudit.fake.FakeEvidenceRepository
import com.alpha.repairaudit.fake.FakeFileInventoryRepository
import com.alpha.repairaudit.fake.FakeFileScanExecutor
import com.alpha.repairaudit.fake.FakeMonitoringController
import com.alpha.repairaudit.fake.FakeOperatingModeRepository
import com.alpha.repairaudit.fake.FakeSessionRepository
import com.alpha.repairaudit.fake.FakeStore
import com.alpha.repairaudit.fixtures.RepairAuditFixtures
import com.alpha.repairaudit.monitoring.files.FileAccessAndHasher
import com.alpha.repairaudit.monitoring.files.FolderAccessStatus
import com.alpha.repairaudit.monitoring.files.SafFolderManager
import com.alpha.repairaudit.monitoring.files.mediastore.MediaCategory
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreAccessManager
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreQueryResult
import com.alpha.repairaudit.ui.permissions.PermissionStatusChecker
import com.alpha.repairaudit.ui.permissions.UsageAccessManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FullSessionSetupViewModelTest {

    private var now = RepairAuditFixtures.REFERENCE_TIME
    private lateinit var store: FakeStore
    private lateinit var inventory: FakeFileInventoryRepository
    private lateinit var sessions: FakeSessionRepository
    private lateinit var modes: FakeOperatingModeRepository
    private lateinit var appActivity: FakeAppActivityRepository
    private lateinit var controller: FakeMonitoringController
    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        store = FakeStore()
        inventory = FakeFileInventoryRepository(store)
        sessions = FakeSessionRepository(store)
        modes = FakeOperatingModeRepository(store)
        appActivity = FakeAppActivityRepository(store)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun buildVm(
        usageGranted: Boolean = true,
        safStatus: FolderAccessStatus = FolderAccessStatus.Accessible,
        mediaPerms: Set<String> = setOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_AUDIO
        ),
        incompleteBaseline: Boolean = false
    ): FullSessionSetupViewModel {
        val safManager = SafFolderManager(
            repository = inventory,
            takePersistablePermission = {},
            releasePersistablePermission = {},
            checkFolderAccess = { safStatus },
            resolveDisplayName = { "Documents" },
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

        val fakeCapabilityChecker = FakeCapabilityChecker({ now++ }).apply {
            setStatus(
                CapabilityId.USAGE_ACCESS,
                if (usageGranted) CapabilityStatus.GRANTED else CapabilityStatus.DENIED
            )
            setStatus(
                CapabilityId.SAF_FOLDER_ACCESS,
                if (safStatus is FolderAccessStatus.Accessible) CapabilityStatus.GRANTED else CapabilityStatus.DENIED,
                RepairAuditFixtures.TARGET_ID
            )
            setStatus(CapabilityId.MEDIASTORE_ACCESS, CapabilityStatus.GRANTED, "target-images")
            setStatus(CapabilityId.MEDIASTORE_ACCESS, CapabilityStatus.GRANTED, "target-video")
            setStatus(CapabilityId.MEDIASTORE_ACCESS, CapabilityStatus.GRANTED, "target-audio")
        }

        val scanExecutor = object : com.alpha.repairaudit.core.repository.FileScanExecutor {
            private var returnPartial = incompleteBaseline
            private val delegate = FakeFileScanExecutor(inventory) { now++ }
            override suspend fun execute(
                request: com.alpha.repairaudit.core.model.FileScanRequest
            ): com.alpha.repairaudit.core.model.FileScanResult {
                if (!returnPartial) {
                    return delegate.execute(request)
                }
                returnPartial = false
                val started = now++
                val ended = now++
                val outcomes = request.targets.map {
                    com.alpha.repairaudit.core.model.TargetScanOutcome(
                        targetId = it.id,
                        status = com.alpha.repairaudit.core.model.TargetScanStatus.PARTIAL,
                        enumeratedCount = 0,
                        hashedCount = 0,
                        details = "Simulated incomplete target"
                    )
                }
                val run = com.alpha.repairaudit.core.model.ScanRun(
                    id = request.scanRunId,
                    sessionId = request.sessionId,
                    type = request.type,
                    status = com.alpha.repairaudit.core.model.ScanStatus.PARTIAL,
                    requestedAtEpochMillis = request.requestedAtEpochMillis,
                    startedAtEpochMillis = started,
                    endedAtEpochMillis = ended,
                    targetIds = request.targets.map { it.id },
                    targetOutcomes = outcomes,
                    itemCount = 0,
                    hashedCount = 0,
                    details = "Simulated incomplete baseline"
                )
                val result = com.alpha.repairaudit.core.model.FileScanResult(run, emptyList())
                inventory.saveScanResult(result)
                return result
            }
        }
        controller = FakeMonitoringController(
            store = store,
            modes = modes,
            sessions = sessions,
            inventory = inventory,
            scanExecutor = scanExecutor,
            capabilities = fakeCapabilityChecker,
            evidence = FakeEvidenceRepository(store),
            now = { now++ }
        )

        return FullSessionSetupViewModel(
            monitoringController = controller,
            operatingModeRepository = modes,
            sessionRepository = sessions,
            appActivityRepository = appActivity,
            permissionStatusChecker = checker,
            safFolderManager = safManager,
            mediaStoreAccessManager = mediaManager,
            coroutineScope = scope
        )
    }

    @Test
    fun init_populatesScopePermissionsAndWatchedApps() = runBlocking {
        inventory.replaceScanTargets(
            listOf(
                ScanTarget(
                    id = RepairAuditFixtures.TARGET_ID,
                    type = ScanTargetType.SAF_FOLDER,
                    displayName = "Documents",
                    uri = RepairAuditFixtures.TARGET_URI
                )
            )
        )
        val vm = buildVm()

        val state = vm.uiState.value
        assertFalse(state.isLoading)
        assertEquals(1, state.safFolders.size)
        // Nothing is pre-selected: folders, media categories and apps all start unselected.
        assertEquals(0, state.selectedSafTargetIds.size)
        assertEquals(0, state.selectedMediaTargets.size)
        assertEquals(0, state.selectedTargets.size)
        assertTrue(state.selectedWatchedApps.isEmpty())
        assertEquals(3, state.mediaTargets.size)
        assertTrue(state.missingRequiredCapabilities.isEmpty())
        assertTrue(state.watchedApps.isNotEmpty())
        vm.onAcknowledgeSetupLimitationsChanged(true)
        assertFalse(vm.uiState.value.canStartSession)

        vm.onToggleSafTarget(RepairAuditFixtures.TARGET_ID)
        assertEquals(1, vm.uiState.value.selectedTargets.size)
        assertTrue(vm.uiState.value.canStartSession)
    }

    @Test
    fun missingUsageAccess_blocksStartWithMissingCapabilityMessage() = runBlocking {
        inventory.replaceScanTargets(
            listOf(
                ScanTarget(
                    id = RepairAuditFixtures.TARGET_ID,
                    type = ScanTargetType.SAF_FOLDER,
                    displayName = "Documents",
                    uri = RepairAuditFixtures.TARGET_URI
                )
            )
        )
        val vm = buildVm(usageGranted = false)
        vm.onAcknowledgeSetupLimitationsChanged(true)

        val state = vm.uiState.value
        assertTrue(state.missingRequiredCapabilities.any { it.capability == CapabilityId.USAGE_ACCESS })
        assertFalse(state.canStartSession)
    }

    @Test
    fun requestConfirmation_showsDialogWithoutCreatingSessionUntilConfirmed() = runBlocking {
        inventory.replaceScanTargets(
            listOf(
                ScanTarget(
                    id = RepairAuditFixtures.TARGET_ID,
                    type = ScanTargetType.SAF_FOLDER,
                    displayName = "Documents",
                    uri = RepairAuditFixtures.TARGET_URI
                )
            )
        )
        val vm = buildVm()
        vm.onToggleSafTarget(RepairAuditFixtures.TARGET_ID)
        vm.onAcknowledgeSetupLimitationsChanged(true)

        // Direct confirmation without opening confirmation step is rejected
        vm.onConfirmStartFullSession()
        assertEquals(OperatingMode.INACTIVE, vm.uiState.value.operatingMode)
        assertEquals(null, vm.uiState.value.currentSession)
        assertNotNull(vm.uiState.value.errorMessage)

        // Opening confirmation step does not create a session yet
        vm.onRequestSessionConfirmation()
        assertTrue(vm.uiState.value.isConfirmationDialogVisible)
        assertEquals(OperatingMode.INACTIVE, vm.uiState.value.operatingMode)
        assertEquals(null, vm.uiState.value.currentSession)

        // Dismissing confirmation leaves no session created
        vm.onDismissSessionConfirmation()
        assertFalse(vm.uiState.value.isConfirmationDialogVisible)
        assertEquals(OperatingMode.INACTIVE, vm.uiState.value.operatingMode)
        assertEquals(null, vm.uiState.value.currentSession)
    }

    @Test
    fun confirmStartFullSession_validConfiguration_createsNewSessionAndFreshBaseline() = runBlocking {
        inventory.replaceScanTargets(
            listOf(
                ScanTarget(
                    id = RepairAuditFixtures.TARGET_ID,
                    type = ScanTargetType.SAF_FOLDER,
                    displayName = "Documents",
                    uri = RepairAuditFixtures.TARGET_URI
                )
            )
        )
        val vm = buildVm()
        vm.onToggleSafTarget(RepairAuditFixtures.TARGET_ID)
        vm.onToggleWatchedApp(vm.uiState.value.watchedApps.first().app.packageName)
        vm.onSelectPeriodicScanInterval(30L)
        vm.onAcknowledgeSetupLimitationsChanged(true)
        vm.onRequestSessionConfirmation()
        assertTrue(vm.uiState.value.isConfirmationDialogVisible)

        vm.onConfirmStartFullSession()

        val state = vm.uiState.value
        assertFalse(state.isConfirmationDialogVisible)
        assertFalse(state.isStarting)
        assertEquals(OperatingMode.FULL_REPAIR_SESSION, state.operatingMode)
        assertNotNull(state.currentSession)
        assertNotNull(state.currentSession?.baselineScanId)
        assertEquals(SessionStatus.ACTIVE, state.currentSession?.status)
        assertEquals(30L, state.currentSession?.configuration?.periodicScanIntervalMinutes)
        assertTrue(appActivity.getWatchedApps().isNotEmpty())
        assertNotNull(state.statusMessage)
    }

    @Test
    fun confirmStartFullSession_incompleteBaseline_keepsPreparingUntilOwnerConfirmsRetry() = runBlocking {
        inventory.replaceScanTargets(
            listOf(
                ScanTarget(
                    id = RepairAuditFixtures.TARGET_ID,
                    type = ScanTargetType.SAF_FOLDER,
                    displayName = "Documents",
                    uri = RepairAuditFixtures.TARGET_URI
                )
            )
        )
        val vm = buildVm(incompleteBaseline = true)
        vm.onToggleMediaTarget(MediaCategory.IMAGES) // selects Images only
        vm.onAcknowledgeSetupLimitationsChanged(true)
        vm.onRequestSessionConfirmation()
        vm.onConfirmStartFullSession()

        val afterStart = vm.uiState.value
        assertTrue(afterStart.isPreparingWithIncompleteBaseline)
        assertEquals(SessionStatus.PREPARING, afterStart.currentSession?.status)

        vm.onConfirmContinueIncompleteBaseline()
        val afterConfirm = vm.uiState.value
        assertEquals(SessionStatus.ACTIVE, afterConfirm.currentSession?.status)
        assertFalse(afterConfirm.isPreparingWithIncompleteBaseline)
    }

    private fun safTarget() = ScanTarget(
        id = RepairAuditFixtures.TARGET_ID,
        type = ScanTargetType.SAF_FOLDER,
        displayName = "Documents",
        uri = RepairAuditFixtures.TARGET_URI
    )

    private fun startWith(
        vm: FullSessionSetupViewModel,
        folder: Boolean = false,
        media: Set<MediaCategory> = emptySet(),
        apps: Boolean = false
    ) {
        if (folder) vm.onToggleSafTarget(RepairAuditFixtures.TARGET_ID)
        media.forEach(vm::onToggleMediaTarget)
        if (apps) vm.onToggleWatchedApp(vm.uiState.value.watchedApps.first().app.packageName)
        vm.onAcknowledgeSetupLimitationsChanged(true)
        vm.onRequestSessionConfirmation()
        vm.onConfirmStartFullSession()
    }

    @Test
    fun emptySelection_neverExpandsAndCannotStart() = runBlocking {
        inventory.replaceScanTargets(listOf(safTarget()))
        val vm = buildVm()
        vm.onAcknowledgeSetupLimitationsChanged(true)

        val state = vm.uiState.value
        assertTrue(state.selectedTargets.isEmpty())
        assertTrue(state.selectedWatchedApps.isEmpty())
        assertFalse(state.canStartSession)
        // No media selected, so MediaStore access is not demanded for the session.
        assertTrue(state.missingRequiredCapabilities.none { it.capability == CapabilityId.MEDIASTORE_ACCESS })

        vm.onRequestSessionConfirmation()
        assertFalse(vm.uiState.value.isConfirmationDialogVisible)
        assertEquals(FullSessionSetupViewModel.EMPTY_SELECTION_MESSAGE, vm.uiState.value.errorMessage)
        assertEquals(null, vm.uiState.value.currentSession)
        assertEquals(OperatingMode.INACTIVE, vm.uiState.value.operatingMode)
    }

    @Test
    fun appsOnly_startsSessionWithNoFileTargets() = runBlocking {
        val vm = buildVm()
        startWith(vm, apps = true)

        val session = vm.uiState.value.currentSession
        assertEquals(SessionStatus.ACTIVE, session?.status)
        assertTrue(session!!.configuration.scanTargets.isEmpty())
        assertEquals(1, session.configuration.watchedApps.size)
        assertEquals(OperatingMode.FULL_REPAIR_SESSION, vm.uiState.value.operatingMode)
    }

    @Test
    fun selectionCombinations_freezeExactlyTheSelectedSources() = runBlocking {
        val images = MediaCategory.IMAGES
        val video = MediaCategory.VIDEO
        val audio = MediaCategory.AUDIO
        data class Case(val folder: Boolean, val media: Set<MediaCategory>, val apps: Boolean)
        val cases = listOf(
            Case(true, emptySet(), false),
            Case(false, setOf(images), false),
            Case(false, setOf(video), false),
            Case(false, setOf(audio), false),
            Case(false, setOf(images, video), false),
            Case(false, setOf(images, audio), false),
            Case(false, setOf(video, audio), false),
            Case(true, setOf(images), true),
            Case(true, setOf(images, video, audio), true)
        )
        for (case in cases) {
            scope.cancel()
            setUp()
            inventory.replaceScanTargets(listOf(safTarget()))
            val vm = buildVm()
            startWith(vm, folder = case.folder, media = case.media, apps = case.apps)

            val session = vm.uiState.value.currentSession
            assertEquals("$case", SessionStatus.ACTIVE, session?.status)
            val expectedIds = buildSet {
                if (case.folder) add(RepairAuditFixtures.TARGET_ID)
                case.media.forEach { add(FullSessionSetupViewModel.defaultMediaTarget(it).id) }
            }
            assertEquals("$case", expectedIds, session!!.configuration.scanTargets.map { it.id }.toSet())
            assertEquals("$case", if (case.apps) 1 else 0, session.configuration.watchedApps.size)
            val baseline = inventory.getScanRun(session.baselineScanId!!)
            assertEquals("$case", expectedIds, baseline!!.targetIds.toSet())
        }
    }

    @Test
    fun limitedPhotoAccess_categoryCannotBeSelected() = runBlocking {
        val vm = buildVm(
            mediaPerms = setOf(
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
                Manifest.permission.READ_MEDIA_AUDIO
            )
        )
        val images = vm.uiState.value.mediaTargets.first { it.category == MediaCategory.IMAGES }
        assertTrue(images.isAccessible)
        assertFalse(images.isSelectable)

        vm.onToggleMediaTarget(MediaCategory.IMAGES)
        assertTrue(vm.uiState.value.selectedMediaTargets.isEmpty())
        assertNotNull(vm.uiState.value.errorMessage)

        vm.onToggleMediaTarget(MediaCategory.AUDIO)
        assertEquals(listOf("target-audio"), vm.uiState.value.selectedMediaTargets.map { it.id })
    }
}
