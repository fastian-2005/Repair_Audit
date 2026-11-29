package com.alpha.repairaudit.ui.timeline

import com.alpha.repairaudit.core.model.AppActivityEvent
import com.alpha.repairaudit.core.model.AppActivityType
import com.alpha.repairaudit.core.model.CapabilityStatus
import com.alpha.repairaudit.core.model.CollectorType
import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.EvidenceSource
import com.alpha.repairaudit.core.model.GapIntervalKnowledge
import com.alpha.repairaudit.core.model.GapReason
import com.alpha.repairaudit.core.model.GapRecoveryState
import com.alpha.repairaudit.core.model.MonitoringGap
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.model.UsbConnectionObservation
import com.alpha.repairaudit.core.model.UsbConnectionState
import com.alpha.repairaudit.core.model.UsbModeSource
import com.alpha.repairaudit.core.model.WatchedApp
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ActivityTimelineViewModelTest {

    private var now = RepairAuditFixtures.REFERENCE_TIME
    private lateinit var store: FakeStore
    private lateinit var modes: FakeOperatingModeRepository
    private lateinit var sessions: FakeSessionRepository
    private lateinit var apps: FakeAppActivityRepository
    private lateinit var usb: FakeUsbObservationRepository
    private lateinit var inventory: FakeFileInventoryRepository
    private lateinit var controller: FakeMonitoringController
    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        store = FakeStore()
        modes = FakeOperatingModeRepository(store)
        sessions = FakeSessionRepository(store)
        apps = FakeAppActivityRepository(store)
        usb = FakeUsbObservationRepository(store)
        inventory = FakeFileInventoryRepository(store)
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

    @Test
    fun timelineMapsAppLabelsEventTypesTimestampsScreenKeyguardUsbAndGaps() = runBlocking {
        val sessionId = "s-tl-1"
        val prep = RepairAuditFixtures.session(SessionStatus.PREPARING, sessionId).let {
            it.copy(
                configuration = it.configuration.copy(
                    watchedApps = listOf(WatchedApp("com.example.vault", "Secret Vault"))
                )
            )
        }
        sessions.createSession(prep)
        modes.updateOperatingMode(OperatingMode.INACTIVE, null, OperatingMode.FULL_REPAIR_SESSION, sessionId, now)

        apps.saveEvents(
            listOf(
                AppActivityEvent(
                    id = "ev-1",
                    packageName = "com.example.settings",
                    appLabelSnapshot = "Device Settings",
                    eventType = AppActivityType.FOREGROUND,
                    platformEventType = ActivityTimelineViewModel.PLATFORM_EVENT_ACTIVITY_RESUMED,
                    eventAtEpochMillis = now + 300,
                    collectedAtEpochMillis = now + 350,
                    operatingMode = OperatingMode.FULL_REPAIR_SESSION,
                    sessionId = sessionId,
                    belongsToRepairSession = true,
                    wasWatched = true
                ),
                // Null appLabelSnapshot resolves via session watchedApps label map
                AppActivityEvent(
                    id = "ev-2",
                    packageName = "com.example.vault",
                    appLabelSnapshot = null,
                    eventType = AppActivityType.BACKGROUND,
                    platformEventType = ActivityTimelineViewModel.PLATFORM_EVENT_ACTIVITY_PAUSED,
                    eventAtEpochMillis = now + 200,
                    collectedAtEpochMillis = now + 250,
                    operatingMode = OperatingMode.FULL_REPAIR_SESSION,
                    sessionId = sessionId,
                    belongsToRepairSession = true,
                    wasWatched = true
                ),
                // Screen / keyguard platform observation supported by shared model
                AppActivityEvent(
                    id = "ev-keyguard",
                    packageName = "android",
                    appLabelSnapshot = null,
                    eventType = AppActivityType.OTHER,
                    platformEventType = ActivityTimelineViewModel.PLATFORM_EVENT_KEYGUARD_HIDDEN,
                    eventAtEpochMillis = now + 100,
                    collectedAtEpochMillis = now + 150,
                    operatingMode = OperatingMode.FULL_REPAIR_SESSION,
                    sessionId = sessionId,
                    belongsToRepairSession = true,
                    wasWatched = false
                )
            )
        )

        usb.saveObservations(
            listOf(
                UsbConnectionObservation(
                    id = "usb-1",
                    sessionId = sessionId,
                    operatingMode = OperatingMode.FULL_REPAIR_SESSION,
                    belongsToRepairSession = true,
                    connectionState = UsbConnectionState.CONNECTION_SIGNAL,
                    usbPowerPresent = true,
                    configured = null,
                    mtpEnabled = null,
                    ptpEnabled = null,
                    modeSource = UsbModeSource.PUBLIC_SIGNAL,
                    source = EvidenceSource.USB_STATE_BROADCAST,
                    eventAtEpochMillis = now + 250,
                    collectedAtEpochMillis = now + 255,
                    connectionCapability = CapabilityStatus.GRANTED,
                    modeCapability = CapabilityStatus.UNSUPPORTED,
                    classification = EvidenceClassification.OBSERVED,
                    details = "USB attached"
                )
            )
        )

        val gap = MonitoringGap(
            id = "gap-1",
            operatingMode = OperatingMode.FULL_REPAIR_SESSION,
            sessionId = sessionId,
            collector = CollectorType.USAGE,
            startedAtEpochMillis = now + 50,
            endedAtEpochMillis = now + 90,
            detectedAtEpochMillis = now + 90,
            reason = GapReason.SYSTEM_DELAYED_WORK,
            source = EvidenceSource.MONITORING_SCHEDULER,
            recoveryState = GapRecoveryState.RECOVERED,
            intervalKnowledge = GapIntervalKnowledge.ESTIMATED
        )
        store.update { it.copy(gaps = it.gaps + (gap.id to gap)) }

        val vm = ActivityTimelineViewModel(
            appActivityRepository = apps,
            sessionRepository = sessions,
            operatingModeRepository = modes,
            usbObservationRepository = usb,
            monitoringController = controller,
            coroutineScope = scope
        )
        vm.loadSession(sessionId)

        val state = vm.uiState.value
        assertFalse(state.isLoading)
        assertEquals(2, state.appActivityCount)
        assertEquals(1, state.screenKeyguardCount)
        assertTrue(state.hasScreenKeyguardObservations)
        assertEquals(1, state.usbObservationCount)
        assertEquals(1, state.gapCount)
        assertEquals(5, state.filteredEntries.size)

        // Newest-first sort check
        assertEquals("ev-1", state.filteredEntries.first().id)

        val vaultEntry = state.allEntries.filterIsInstance<TimelineEntry.AppEvent>().first { it.id == "ev-2" }
        assertEquals("Secret Vault", vaultEntry.appLabel)
        assertEquals(now + 200, vaultEntry.timestampEpochMillis)

        // Filter to Screen & Keyguard
        vm.onSelectFilter(TimelineFilter.SCREEN_KEYGUARD)
        val screenOnly = vm.uiState.value.filteredEntries
        assertEquals(1, screenOnly.size)
        val kg = screenOnly.single() as TimelineEntry.AppEvent
        assertEquals("Keyguard Hidden (Unlocked)", kg.eventTypeLabel)
        assertEquals("Android System (Screen / Keyguard)", kg.appLabel)

        // Toggle sort order -> oldest first
        vm.onSelectFilter(TimelineFilter.ALL)
        vm.onToggleSortOrder()
        assertFalse(vm.uiState.value.newestFirst)
        assertEquals("gap-1", vm.uiState.value.filteredEntries.first().id)
    }

    @Test
    fun standbyScope_readsStandbyRecordsOnlyAndNeverReportsScreenKeyguardIfUnsupported() = runBlocking {
        apps.saveEvents(
            listOf(
                AppActivityEvent(
                    id = "st-1",
                    packageName = "com.android.chrome",
                    appLabelSnapshot = "Chrome",
                    eventType = AppActivityType.FOREGROUND,
                    platformEventType = null,
                    eventAtEpochMillis = now + 10,
                    collectedAtEpochMillis = now + 20,
                    operatingMode = OperatingMode.LIGHTWEIGHT_STANDBY,
                    sessionId = null,
                    belongsToRepairSession = false
                )
            )
        )

        val vm = ActivityTimelineViewModel(
            appActivityRepository = apps,
            sessionRepository = sessions,
            operatingModeRepository = modes,
            usbObservationRepository = usb,
            monitoringController = controller,
            coroutineScope = scope
        )

        val state = vm.uiState.value
        assertEquals(TimelineScopeOption.STANDBY, state.selectedScope)
        assertEquals(1, state.appActivityCount)
        assertEquals(0, state.screenKeyguardCount)
        assertFalse(state.hasScreenKeyguardObservations)
    }

    @Test
    fun standbyContextDisplay_keepsPreSessionStandbySeparateFromSessionEvidenceWindow() = runBlocking {
        val sessionId = "s-tl-sep"
        val sessionStart = now + 1_000L
        val prep = RepairAuditFixtures.session(SessionStatus.PREPARING, sessionId)
        sessions.createSession(prep.copy(startedAtEpochMillis = sessionStart, createdAtEpochMillis = sessionStart))
        modes.updateOperatingMode(OperatingMode.INACTIVE, null, OperatingMode.FULL_REPAIR_SESSION, sessionId, sessionStart)

        apps.saveEvents(
            listOf(
                // Pre-session standby event: must appear in preSessionStandbyEntries ONLY
                AppActivityEvent(
                    id = "st-before",
                    packageName = "com.android.settings",
                    appLabelSnapshot = "Settings",
                    eventType = AppActivityType.FOREGROUND,
                    platformEventType = null,
                    eventAtEpochMillis = sessionStart - 500L,
                    collectedAtEpochMillis = sessionStart - 450L,
                    operatingMode = OperatingMode.LIGHTWEIGHT_STANDBY,
                    sessionId = null,
                    belongsToRepairSession = false
                ),
                // Standby event at/after session start: excluded from pre-session standby context
                AppActivityEvent(
                    id = "st-after",
                    packageName = "com.android.chrome",
                    appLabelSnapshot = "Chrome",
                    eventType = AppActivityType.FOREGROUND,
                    platformEventType = null,
                    eventAtEpochMillis = sessionStart + 100L,
                    collectedAtEpochMillis = sessionStart + 120L,
                    operatingMode = OperatingMode.LIGHTWEIGHT_STANDBY,
                    sessionId = null,
                    belongsToRepairSession = false
                ),
                // Full-session event: belongs strictly to session evidence window
                AppActivityEvent(
                    id = "sess-ev",
                    packageName = "com.example.files",
                    appLabelSnapshot = "Files",
                    eventType = AppActivityType.FOREGROUND,
                    platformEventType = null,
                    eventAtEpochMillis = sessionStart + 200L,
                    collectedAtEpochMillis = sessionStart + 220L,
                    operatingMode = OperatingMode.FULL_REPAIR_SESSION,
                    sessionId = sessionId,
                    belongsToRepairSession = true
                )
            )
        )

        val vm = ActivityTimelineViewModel(
            appActivityRepository = apps,
            sessionRepository = sessions,
            operatingModeRepository = modes,
            usbObservationRepository = usb,
            monitoringController = controller,
            coroutineScope = scope
        )
        vm.loadSession(sessionId)

        val state = vm.uiState.value
        assertEquals(TimelineScopeOption.SESSION, state.selectedScope)
        assertEquals(sessionStart, state.sessionWindowStartEpochMillis)
        assertEquals(listOf("sess-ev"), state.allEntries.map { it.id })
        assertEquals(listOf("sess-ev"), state.filteredEntries.map { it.id })
        assertEquals(1, state.appActivityCount)
        assertEquals(listOf("st-before"), state.preSessionStandbyEntries.map { it.id })
        assertEquals(1, state.preSessionStandbyCount)
        assertFalse(state.showPreSessionStandbyContext)

        vm.onTogglePreSessionStandbyContext()
        assertTrue(vm.uiState.value.showPreSessionStandbyContext)
    }
}
