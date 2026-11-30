package com.alpha.repairaudit.ui.health

import android.Manifest
import android.app.AppOpsManager
import android.net.TestUri
import android.os.Build
import com.alpha.repairaudit.core.model.CapabilityId
import com.alpha.repairaudit.core.model.CapabilityResult
import com.alpha.repairaudit.core.model.CapabilityStatus
import com.alpha.repairaudit.core.model.CollectorType
import com.alpha.repairaudit.core.model.EvidenceSource
import com.alpha.repairaudit.core.model.GapIntervalKnowledge
import com.alpha.repairaudit.core.model.GapReason
import com.alpha.repairaudit.core.model.GapRecoveryState
import com.alpha.repairaudit.core.model.MonitoringGap
import com.alpha.repairaudit.core.model.MonitoringHealth
import com.alpha.repairaudit.core.model.MonitoringStatus
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.PermissionSnapshot
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.SessionStatus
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

class MonitoringHealthViewModelTest {

    private var now = RepairAuditFixtures.REFERENCE_TIME
    private lateinit var store: FakeStore
    private lateinit var modes: FakeOperatingModeRepository
    private lateinit var sessions: FakeSessionRepository
    private lateinit var inventory: FakeFileInventoryRepository
    private lateinit var evidence: FakeEvidenceRepository
    private lateinit var controller: FakeMonitoringController
    private lateinit var scope: CoroutineScope

    private val target = ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "Documents", "content://tree/docs")

    @Before
    fun setUp() {
        store = FakeStore()
        modes = FakeOperatingModeRepository(store)
        sessions = FakeSessionRepository(store)
        inventory = FakeFileInventoryRepository(store)
        evidence = FakeEvidenceRepository(store)
        val capChecker = FakeCapabilityChecker({ now++ })
        controller = FakeMonitoringController(
            store = store,
            modes = modes,
            sessions = sessions,
            inventory = inventory,
            scanExecutor = FakeFileScanExecutor(inventory) { now++ },
            capabilities = capChecker,
            evidence = evidence,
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
    fun activeSessionWithUnavailableCollectorPermissionLossDelaysAndGaps_surfacesUnobservableReasons() = runBlocking {
        val sessionId = "s-health-1"
        val baselineId = "base-1"
        val prep = RepairAuditFixtures.session(SessionStatus.PREPARING, sessionId).let {
            it.copy(configuration = it.configuration.copy(scanTargets = listOf(target)))
        }
        sessions.createSession(prep)
        inventory.saveScanResult(
            com.alpha.repairaudit.core.model.FileScanResult(
                run = com.alpha.repairaudit.core.model.ScanRun(
                    id = baselineId,
                    sessionId = sessionId,
                    type = com.alpha.repairaudit.core.model.ScanType.BASELINE,
                    status = com.alpha.repairaudit.core.model.ScanStatus.COMPLETED,
                    requestedAtEpochMillis = now,
                    startedAtEpochMillis = now + 1,
                    endedAtEpochMillis = now + 5,
                    targetIds = listOf(target.id),
                    targetOutcomes = listOf(
                        com.alpha.repairaudit.core.model.TargetScanOutcome(
                            target.id,
                            com.alpha.repairaudit.core.model.TargetScanStatus.COMPLETE,
                            0,
                            0
                        )
                    ),
                    itemCount = 0,
                    hashedCount = 0
                ),
                items = emptyList()
            )
        )
        val ready = prep.copy(status = SessionStatus.READY, startedAtEpochMillis = now, baselineScanId = baselineId)
        sessions.updateSession(sessionId, SessionStatus.PREPARING, ready)
        sessions.updateSession(sessionId, SessionStatus.READY, ready.copy(status = SessionStatus.ACTIVE))
        modes.updateOperatingMode(OperatingMode.INACTIVE, null, OperatingMode.FULL_REPAIR_SESSION, sessionId, now)

        sessions.savePermissionSnapshot(
            PermissionSnapshot(
                id = "snap-1",
                sessionId = sessionId,
                capturedAtEpochMillis = now,
                results = listOf(
                    CapabilityResult(CapabilityId.USAGE_ACCESS, CapabilityStatus.GRANTED, now),
                    CapabilityResult(CapabilityId.SAF_FOLDER_ACCESS, CapabilityStatus.GRANTED, now)
                )
            )
        )

        val mhUsage = MonitoringHealth(
            id = "mh-usage",
            operatingMode = OperatingMode.FULL_REPAIR_SESSION,
            sessionId = sessionId,
            collector = CollectorType.USAGE,
            status = MonitoringStatus.INTERRUPTED,
            checkedAtEpochMillis = now + 120_000L,
            lastSuccessfulCollectionAtEpochMillis = now + 20_000L,
            details = "Usage Access revoked"
        )
        val mhFile = MonitoringHealth(
            id = "mh-file",
            operatingMode = OperatingMode.FULL_REPAIR_SESSION,
            sessionId = sessionId,
            collector = CollectorType.FILE_SCAN,
            status = MonitoringStatus.RUNNING,
            checkedAtEpochMillis = now + 120_000L,
            lastSuccessfulCollectionAtEpochMillis = now + 120_000L
        )
        val gapDelay = MonitoringGap(
            id = "gap-delay",
            operatingMode = OperatingMode.FULL_REPAIR_SESSION,
            sessionId = sessionId,
            collector = CollectorType.SESSION_CONTROLLER,
            startedAtEpochMillis = now + 10_000L,
            endedAtEpochMillis = now + 70_000L,
            detectedAtEpochMillis = now + 70_000L,
            reason = GapReason.SYSTEM_DELAYED_WORK,
            source = EvidenceSource.MONITORING_SCHEDULER,
            recoveryState = GapRecoveryState.RECOVERED,
            intervalKnowledge = GapIntervalKnowledge.ESTIMATED,
            details = "Delayed by Doze"
        )
        val gapPerm = MonitoringGap(
            id = "gap-perm",
            operatingMode = OperatingMode.FULL_REPAIR_SESSION,
            sessionId = sessionId,
            collector = CollectorType.USAGE,
            startedAtEpochMillis = null,
            endedAtEpochMillis = null,
            detectedAtEpochMillis = now + 120_000L,
            reason = GapReason.PERMISSION_REVOKED,
            source = EvidenceSource.CAPABILITY_CHECK,
            recoveryState = GapRecoveryState.MANUAL_RESUME_REQUIRED,
            intervalKnowledge = GapIntervalKnowledge.UNKNOWN,
            details = "Usage Access revoked during repair"
        )
        store.update {
            it.copy(
                health = it.health + mapOf(mhUsage.id to mhUsage, mhFile.id to mhFile),
                gaps = it.gaps + mapOf(gapDelay.id to gapDelay, gapPerm.id to gapPerm)
            )
        }

        val vm = MonitoringHealthViewModel(
            operatingModeRepository = modes,
            sessionRepository = sessions,
            monitoringController = controller,
            permissionStatusChecker = buildChecker(
                usageStatus = AppOpsManager.MODE_ERRORED,
                safStatus = FolderAccessStatus.PermissionRevoked("Permission revoked")
            ),
            coroutineScope = scope,
            clock = { now + 150_000L }
        )
        vm.loadSession(sessionId)

        val state = vm.uiState.value
        assertFalse(state.isLoading)
        assertFalse(state.canObserveFullActivity)
        assertTrue(state.unavailableCollectors.any { it.collector == CollectorType.USAGE })
        assertTrue(state.unavailableCollectors.any { it.collector == CollectorType.USB }) // missing snapshot
        assertTrue(state.permissionLosses.any { it.capability == CapabilityId.USAGE_ACCESS && it.lostSinceBaseline })
        assertTrue(state.permissionLosses.any { it.capability == CapabilityId.SAF_FOLDER_ACCESS && it.lostSinceBaseline })
        assertTrue(state.collectionDelays.any { it.delayMillis == 100_000L })
        assertTrue(state.collectionDelays.any { it.delayMillis == 60_000L })
        assertEquals(2, state.monitoringGaps.size)
        assertTrue(state.unobservableReasons.any { it.contains("exact unobservable interval is unknown") })
    }

    @Test
    fun onRunManualRecovery_triggersControllerAndPopulatesStatusMessage() = runBlocking {
        modes.setStandbyEnabled(true)
        modes.updateOperatingMode(OperatingMode.INACTIVE, null, OperatingMode.LIGHTWEIGHT_STANDBY, null, now)
        val healthy = CollectorType.entries.associate { collector ->
            val mh = MonitoringHealth(
                id = "mh-${collector.name}",
                operatingMode = OperatingMode.LIGHTWEIGHT_STANDBY,
                sessionId = null,
                collector = collector,
                status = MonitoringStatus.RUNNING,
                checkedAtEpochMillis = now,
                lastSuccessfulCollectionAtEpochMillis = now
            )
            mh.id to mh
        }
        store.update { it.copy(health = it.health + healthy) }

        val vm = MonitoringHealthViewModel(
            operatingModeRepository = modes,
            sessionRepository = sessions,
            monitoringController = controller,
            permissionStatusChecker = buildChecker(),
            coroutineScope = scope,
            clock = { now }
        )

        val initial = vm.uiState.value
        assertTrue(initial.canObserveFullActivity)
        assertEquals(MonitoringHealthScope.STANDBY, initial.selectedScope)

        vm.onRunManualRecovery()
        val after = vm.uiState.value
        assertFalse(after.isRecovering)
        assertNotNull(after.statusMessage)
        assertTrue(after.statusMessage!!.contains("Recovery check completed"))
    }
}
