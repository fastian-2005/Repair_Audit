package com.alpha.repairaudit.ui.dashboard

import android.Manifest
import android.app.AppOpsManager
import android.net.TestUri
import android.os.Build
import com.alpha.repairaudit.core.model.AppActivityEvent
import com.alpha.repairaudit.core.model.AppActivityType
import com.alpha.repairaudit.core.model.CapabilityStatus
import com.alpha.repairaudit.core.model.CollectorType
import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.EvidenceSource
import com.alpha.repairaudit.core.model.FileChangeFinding
import com.alpha.repairaudit.core.model.FileChangeType
import com.alpha.repairaudit.core.model.GapIntervalKnowledge
import com.alpha.repairaudit.core.model.GapReason
import com.alpha.repairaudit.core.model.GapRecoveryState
import com.alpha.repairaudit.core.model.MonitoringGap
import com.alpha.repairaudit.core.model.MonitoringHealth
import com.alpha.repairaudit.core.model.MonitoringStatus
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.ScanRun
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.model.TargetScanOutcome
import com.alpha.repairaudit.core.model.TargetScanStatus
import com.alpha.repairaudit.fake.FakeAppActivityRepository
import com.alpha.repairaudit.fake.FakeCapabilityChecker
import com.alpha.repairaudit.fake.FakeEvidenceRepository
import com.alpha.repairaudit.fake.FakeFileInventoryRepository
import com.alpha.repairaudit.fake.FakeFileScanExecutor
import com.alpha.repairaudit.fake.FakeMonitoringController
import com.alpha.repairaudit.fake.FakeOperatingModeRepository
import com.alpha.repairaudit.fake.FakeSessionRepository
import com.alpha.repairaudit.fake.FakeStore
import com.alpha.repairaudit.fake.FakeUsbObservationRepository
import com.alpha.repairaudit.fixtures.RepairAuditFixtures
import com.alpha.repairaudit.monitoring.files.FileAccessAndHasher
import com.alpha.repairaudit.monitoring.files.FolderAccessStatus
import com.alpha.repairaudit.monitoring.files.SafFolderManager
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreAccessManager
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreQueryResult
import com.alpha.repairaudit.ui.permissions.PermissionStatusChecker
import com.alpha.repairaudit.ui.permissions.ReadinessLevel
import com.alpha.repairaudit.ui.permissions.UsageAccessManager
import com.alpha.repairaudit.ui.sessions.SessionDisplayStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DashboardViewModelTest {

    private var now = RepairAuditFixtures.REFERENCE_TIME
    private lateinit var store: FakeStore
    private lateinit var modes: FakeOperatingModeRepository
    private lateinit var sessions: FakeSessionRepository
    private lateinit var inventory: FakeFileInventoryRepository
    private lateinit var apps: FakeAppActivityRepository
    private lateinit var usb: FakeUsbObservationRepository
    private lateinit var controller: FakeMonitoringController
    private lateinit var scope: CoroutineScope

    private val target = ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "Documents", "content://tree/docs")

    @Before
    fun setUp() {
        store = FakeStore()
        modes = FakeOperatingModeRepository(store)
        sessions = FakeSessionRepository(store)
        inventory = FakeFileInventoryRepository(store)
        apps = FakeAppActivityRepository(store)
        usb = FakeUsbObservationRepository(store)
        controller = FakeMonitoringController(
            store = store,
            modes = modes,
            sessions = sessions,
            inventory = inventory,
            scanExecutor = FakeFileScanExecutor(inventory) { now++ },
            capabilities = FakeCapabilityChecker({ now++ }),
            evidence = FakeEvidenceRepository(store),
            now = { now++ }
        )
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun buildChecker(
        usageStatus: Int = AppOpsManager.MODE_ALLOWED,
        safStatus: FolderAccessStatus = FolderAccessStatus.Accessible
    ): PermissionStatusChecker {
        runBlocking<Unit> { inventory.replaceScanTargets(listOf(target)) }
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
            checkPermission = {
                it in setOf(
                    Manifest.permission.READ_MEDIA_IMAGES,
                    Manifest.permission.READ_MEDIA_VIDEO,
                    Manifest.permission.READ_MEDIA_AUDIO
                )
            },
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
            checkNotificationStatus = { CapabilityStatus.GRANTED },
            checkBatteryOptimizationStatus = { CapabilityStatus.GRANTED },
            checkBackgroundExecutionStatus = { CapabilityStatus.GRANTED },
            checkUsbObservationStatus = { CapabilityStatus.GRANTED },
            checkPackageLookupStatus = { CapabilityStatus.GRANTED }
        )
    }

    @Test
    fun activeFullSession_aggregatesModeSessionReadinessAndRecentActivity() = runBlocking {
        val sessionId = "s-dash-1"
        val baselineId = "base-$sessionId"
        val prep = RepairAuditFixtures.session(SessionStatus.PREPARING, sessionId).let {
            it.copy(configuration = it.configuration.copy(scanTargets = listOf(target)))
        }
        sessions.createSession(prep)
        inventory.saveScanResult(
            com.alpha.repairaudit.core.model.FileScanResult(
                run = ScanRun(
                    id = baselineId,
                    sessionId = sessionId,
                    type = ScanType.BASELINE,
                    status = ScanStatus.COMPLETED,
                    requestedAtEpochMillis = now,
                    startedAtEpochMillis = now + 1,
                    endedAtEpochMillis = now + 5,
                    targetIds = listOf(target.id),
                    targetOutcomes = listOf(TargetScanOutcome(target.id, TargetScanStatus.COMPLETE, 0, 0)),
                    itemCount = 0,
                    hashedCount = 0
                ),
                items = emptyList()
            )
        )
        val periodicId = "per-1"
        val periodicItem = com.alpha.repairaudit.core.model.FileScanItem(
            id = "item-1",
            scanRunId = periodicId,
            sessionId = sessionId,
            targetId = target.id,
            displayName = "photo.jpg",
            documentUri = "uri://photo.jpg",
            mimeType = "image/jpeg",
            sizeBytes = 123L,
            createdAtEpochMillis = null,
            modifiedAtEpochMillis = now + 150,
            sha256 = "a".repeat(64),
            hashStatus = com.alpha.repairaudit.core.model.FileHashStatus.SUCCESS,
            accessStatus = com.alpha.repairaudit.core.model.FileAccessStatus.READABLE,
            scannedAtEpochMillis = now + 180,
            classification = EvidenceClassification.OBSERVED
        )
        val ready = prep.copy(status = SessionStatus.READY, startedAtEpochMillis = now, baselineScanId = baselineId)
        sessions.updateSession(sessionId, SessionStatus.PREPARING, ready)
        sessions.updateSession(sessionId, SessionStatus.READY, ready.copy(status = SessionStatus.ACTIVE))
        modes.setStandbyEnabled(true)
        modes.updateOperatingMode(OperatingMode.INACTIVE, null, OperatingMode.FULL_REPAIR_SESSION, sessionId, now)

        inventory.saveScanResult(
            com.alpha.repairaudit.core.model.FileScanResult(
                run = ScanRun(
                    id = periodicId,
                    sessionId = sessionId,
                    type = ScanType.PERIODIC,
                    status = ScanStatus.COMPLETED,
                    requestedAtEpochMillis = now + 170,
                    startedAtEpochMillis = now + 175,
                    endedAtEpochMillis = now + 190,
                    targetIds = listOf(target.id),
                    targetOutcomes = listOf(TargetScanOutcome(target.id, TargetScanStatus.COMPLETE, 1, 1)),
                    itemCount = 1,
                    hashedCount = 1
                ),
                items = listOf(periodicItem)
            )
        )

        val healthy = CollectorType.entries.associate { collector ->
            val mh = MonitoringHealth(
                id = "mh-${collector.name}",
                operatingMode = OperatingMode.FULL_REPAIR_SESSION,
                sessionId = sessionId,
                collector = collector,
                status = MonitoringStatus.RUNNING,
                checkedAtEpochMillis = now + 50,
                lastSuccessfulCollectionAtEpochMillis = now + 50
            )
            mh.id to mh
        }
        store.update { it.copy(health = it.health + healthy) }
        apps.saveEvents(
            listOf(
                AppActivityEvent(
                    id = "app-1",
                    packageName = "com.android.settings",
                    appLabelSnapshot = "Settings",
                    eventType = AppActivityType.FOREGROUND,
                    platformEventType = null,
                    eventAtEpochMillis = now + 100,
                    collectedAtEpochMillis = now + 105,
                    operatingMode = OperatingMode.FULL_REPAIR_SESSION,
                    sessionId = sessionId,
                    belongsToRepairSession = true,
                    wasWatched = true
                )
            )
        )
        inventory.saveFindings(
            listOf(
                FileChangeFinding(
                    id = "fc-1",
                    sessionId = sessionId,
                    type = FileChangeType.ADDED,
                    baselineScanId = baselineId,
                    comparisonScanId = periodicId,
                    baselineItemIds = emptyList(),
                    comparisonItemIds = listOf("item-1"),
                    classification = EvidenceClassification.INFERRED,
                    explanation = "Added photo.jpg",
                    comparedAtEpochMillis = now + 200
                )
            )
        )
        val gap = MonitoringGap(
            id = "gap-1",
            operatingMode = OperatingMode.FULL_REPAIR_SESSION,
            sessionId = sessionId,
            collector = CollectorType.USAGE,
            startedAtEpochMillis = null,
            endedAtEpochMillis = null,
            detectedAtEpochMillis = now + 300,
            reason = GapReason.SYSTEM_RESTRICTION,
            source = EvidenceSource.MONITORING_SCHEDULER,
            recoveryState = GapRecoveryState.PENDING,
            intervalKnowledge = GapIntervalKnowledge.UNKNOWN
        )
        store.update { it.copy(gaps = it.gaps + (gap.id to gap)) }

        val vm = DashboardViewModel(
            operatingModeRepository = modes,
            sessionRepository = sessions,
            monitoringController = controller,
            appActivityRepository = apps,
            fileInventoryRepository = inventory,
            usbObservationRepository = usb,
            permissionStatusChecker = buildChecker(),
            coroutineScope = scope
        )

        val state = vm.uiState.value
        assertFalse(state.isLoading)
        assertEquals(OperatingMode.FULL_REPAIR_SESSION, state.operatingModeState.mode)
        assertTrue(state.standbyPreferenceEnabled)
        assertEquals(sessionId, state.activeOrLatestSession?.id)
        assertEquals(SessionDisplayStatus.ACTIVE, state.sessionPresentation?.displayStatus)
        assertEquals(ReadinessLevel.READY_FULL, state.readinessLevel)
        assertEquals(0, state.missingCriticalCapabilityCount)
        assertEquals(0, state.unavailableCollectorCount)
        assertEquals(1, state.activeGapCount)
        assertNotNull(state.unobservableWarning)

        // Newest-first recent activity order: gap (now+300), file finding (now+200), app event (now+100)
        assertEquals(3, state.recentActivity.size)
        assertEquals(RecentActivityCategory.MONITORING_GAP, state.recentActivity[0].category)
        assertEquals(EvidenceClassification.UNAVAILABLE, state.recentActivity[0].classification)
        assertEquals(RecentActivityCategory.FILE_CHANGE, state.recentActivity[1].category)
        assertEquals(EvidenceClassification.INFERRED, state.recentActivity[1].classification)
        assertEquals("fc-1", state.recentActivity[1].findingId)
        assertEquals(baselineId, state.recentActivity[1].baselineScanId)
        assertEquals(periodicId, state.recentActivity[1].comparisonScanId)
        assertTrue(state.recentActivity[1].title.contains("inferred"))
        assertEquals(RecentActivityCategory.APP_ACTIVITY, state.recentActivity[2].category)
        assertEquals(EvidenceClassification.OBSERVED, state.recentActivity[2].classification)
    }

    @Test
    fun inactiveModeWithDeniedUsageAccess_flagsActionRequiredAndUnobservableWarning() = runBlocking {
        val vm = DashboardViewModel(
            operatingModeRepository = modes,
            sessionRepository = sessions,
            monitoringController = controller,
            appActivityRepository = apps,
            fileInventoryRepository = inventory,
            usbObservationRepository = usb,
            permissionStatusChecker = buildChecker(usageStatus = AppOpsManager.MODE_ERRORED),
            coroutineScope = scope
        )

        val state = vm.uiState.value
        assertEquals(OperatingMode.INACTIVE, state.operatingModeState.mode)
        assertNull(state.activeOrLatestSession)
        assertEquals(ReadinessLevel.ACTION_REQUIRED, state.readinessLevel)
        assertEquals(1, state.missingCriticalCapabilityCount)
        assertTrue(state.missingCriticalTitles.any { it.contains("Usage Access") })
        assertTrue(state.unobservableWarning?.contains("INACTIVE") == true)
    }

    @Test
    fun activeSessionDashboard_excludesStandbyHistoryFromSessionRecentActivity() = runBlocking {
        val sessionId = "s-dash-sep"
        val prep = RepairAuditFixtures.session(SessionStatus.PREPARING, sessionId).let {
            it.copy(configuration = it.configuration.copy(scanTargets = listOf(target)))
        }
        sessions.createSession(prep)
        modes.updateOperatingMode(OperatingMode.INACTIVE, null, OperatingMode.FULL_REPAIR_SESSION, sessionId, now)

        apps.saveEvents(
            listOf(
                AppActivityEvent(
                    id = "standby-only",
                    packageName = "com.android.chrome",
                    appLabelSnapshot = "Chrome",
                    eventType = AppActivityType.FOREGROUND,
                    platformEventType = null,
                    eventAtEpochMillis = now + 50,
                    collectedAtEpochMillis = now + 55,
                    operatingMode = OperatingMode.LIGHTWEIGHT_STANDBY,
                    sessionId = null,
                    belongsToRepairSession = false
                ),
                AppActivityEvent(
                    id = "session-only",
                    packageName = "com.android.settings",
                    appLabelSnapshot = "Settings",
                    eventType = AppActivityType.FOREGROUND,
                    platformEventType = null,
                    eventAtEpochMillis = now + 100,
                    collectedAtEpochMillis = now + 105,
                    operatingMode = OperatingMode.FULL_REPAIR_SESSION,
                    sessionId = sessionId,
                    belongsToRepairSession = true
                )
            )
        )

        val vm = DashboardViewModel(
            operatingModeRepository = modes,
            sessionRepository = sessions,
            monitoringController = controller,
            appActivityRepository = apps,
            fileInventoryRepository = inventory,
            usbObservationRepository = usb,
            permissionStatusChecker = buildChecker(),
            coroutineScope = scope
        )

        val state = vm.uiState.value
        assertEquals(listOf("app-session-only"), state.recentActivity.map { it.id })
    }
}
