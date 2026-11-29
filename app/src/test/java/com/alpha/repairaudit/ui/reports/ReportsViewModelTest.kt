package com.alpha.repairaudit.ui.reports

import com.alpha.repairaudit.core.model.ReportExportFormat
import com.alpha.repairaudit.core.model.ScanRun
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.model.TargetScanOutcome
import com.alpha.repairaudit.core.model.TargetScanStatus
import com.alpha.repairaudit.fake.FakeAppActivityRepository
import com.alpha.repairaudit.fake.FakeEvidenceRepository
import com.alpha.repairaudit.fake.FakeFileInventoryRepository
import com.alpha.repairaudit.fake.FakeReportDataProvider
import com.alpha.repairaudit.fake.FakeSessionRepository
import com.alpha.repairaudit.fake.FakeStore
import com.alpha.repairaudit.fake.FakeUsbObservationRepository
import com.alpha.repairaudit.fixtures.RepairAuditFixtures
import com.alpha.repairaudit.reporting.AuditReportAssembler
import com.alpha.repairaudit.reporting.LocalReportExporter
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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReportsViewModelTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private var now = RepairAuditFixtures.REFERENCE_TIME
    private lateinit var store: FakeStore
    private lateinit var sessions: FakeSessionRepository
    private lateinit var inventory: FakeFileInventoryRepository
    private lateinit var apps: FakeAppActivityRepository
    private lateinit var usb: FakeUsbObservationRepository
    private lateinit var evidence: FakeEvidenceRepository
    private lateinit var reportProvider: FakeReportDataProvider
    private lateinit var scope: CoroutineScope

    private val target = ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "Documents", "content://tree/docs")

    @Before
    fun setUp() {
        store = FakeStore()
        sessions = FakeSessionRepository(store)
        inventory = FakeFileInventoryRepository(store)
        apps = FakeAppActivityRepository(store)
        usb = FakeUsbObservationRepository(store)
        evidence = FakeEvidenceRepository(store)
        reportProvider = FakeReportDataProvider(store, apps, inventory, evidence, usb, sessions)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun autoSelectsSessionFilterAndExportsLocally() = runBlocking {
        val sessionId = "s-ui-rep-1"
        val baseId = "base-$sessionId"
        val prep = RepairAuditFixtures.session(SessionStatus.PREPARING, sessionId).let {
            it.copy(configuration = it.configuration.copy(scanTargets = listOf(target)))
        }
        sessions.createSession(prep)
        inventory.saveScanResult(
            com.alpha.repairaudit.core.model.FileScanResult(
                run = ScanRun(
                    id = baseId,
                    sessionId = sessionId,
                    type = ScanType.BASELINE,
                    status = ScanStatus.COMPLETED,
                    requestedAtEpochMillis = now,
                    startedAtEpochMillis = now + 5,
                    endedAtEpochMillis = now + 20,
                    targetIds = listOf(target.id),
                    targetOutcomes = listOf(TargetScanOutcome(target.id, TargetScanStatus.COMPLETE, 0, 0))
                ),
                items = emptyList()
            )
        )
        val ready = prep.copy(status = SessionStatus.READY, startedAtEpochMillis = now, baselineScanId = baseId)
        assertTrue(sessions.updateSession(sessionId, SessionStatus.PREPARING, ready))
        assertTrue(sessions.updateSession(sessionId, SessionStatus.READY, ready.copy(status = SessionStatus.ACTIVE)))

        val exportDir = tempFolder.newFolder("vm_exports")
        val exporter = LocalReportExporter(
            reportDataProvider = reportProvider,
            sessionRepository = sessions,
            fileInventoryRepository = inventory,
            assembler = AuditReportAssembler(fileInventoryRepository = inventory, clock = { now + 100 }),
            ioDispatcher = Dispatchers.Unconfined,
            clock = { now + 100 }
        )
        val vm = ReportsViewModel(
            exporter = exporter,
            defaultLocalExportDir = exportDir,
            coroutineScope = scope
        )

        vm.loadSession(null)

        val state = vm.uiState.value
        assertFalse(state.isLoading)
        assertNull(state.errorMessage)
        assertEquals(sessionId, state.selectedSessionId)
        assertNotNull(state.report)

        vm.onSelectFilter(ReportSectionFilter.LIMITATIONS)
        assertEquals(ReportSectionFilter.LIMITATIONS, vm.uiState.value.selectedFilter)

        vm.onExportToAppStorage(ReportExportFormat.JSON)
        val afterExport = vm.uiState.value
        assertFalse(afterExport.isExporting)
        assertTrue(afterExport.statusMessage?.contains("Saved JSON report locally") == true)
        assertEquals(1, afterExport.report?.exports?.size)
    }
}
