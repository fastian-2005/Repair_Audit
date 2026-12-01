package com.alpha.repairaudit.monitoring.packages

import android.app.Application
import android.content.Context
import androidx.room.Room
import org.robolectric.RuntimeEnvironment
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.PackageInventorySource
import com.alpha.repairaudit.data.local.*
import com.alpha.repairaudit.data.local.repository.*
import com.alpha.repairaudit.reporting.*
import com.alpha.repairaudit.ui.timeline.*
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class PackageMonitoringTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: RoomPackageChangeRepository
    private lateinit var monitor: PackageMonitor
    private var apps = emptyList<InstalledPackage>()
    private var now = 100L
    private fun app(version: Long = 1, enabled: Int = 0) = InstalledPackage(
        "example.app", "Example", version.toString(), version, 1L, version * 10,
        enabled, mapOf("example.app.Main" to enabled), PackageMetadataStatus.AVAILABLE)
    @Before fun setup() = runBlocking {
        val context: Context = RuntimeEnvironment.getApplication()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        RoomSessionRepository(db).createSession(RepairSession("s", SessionStatus.PREPARING, 1, null, null,
            MonitoringConfiguration(emptyList(), emptyList(), null, false)))
        repo = RoomPackageChangeRepository(db)
        monitor = PackageMonitor(PackageInventorySource { PackageInventory(PackageVisibility.BROAD_CURRENT_PROFILE, apps) }, repo) { now++ }
    }
    @After fun close() { db.close() }
    @Test fun installUninstallReinstallAndDuplicateBroadcasts() = runBlocking {
        monitor.capture("s", PackageSnapshotPhase.BASELINE)
        apps = listOf(app())
        monitor.broadcast("s", "android.intent.action.PACKAGE_ADDED", false, "example.app")
        monitor.broadcast("s", "android.intent.action.PACKAGE_ADDED", false, "example.app")
        apps = emptyList()
        monitor.broadcast("s", "android.intent.action.PACKAGE_REMOVED", false, "example.app")
        monitor.broadcast("s", "android.intent.action.PACKAGE_REMOVED", false, "example.app")
        apps = listOf(app())
        monitor.broadcast("s", "android.intent.action.PACKAGE_ADDED", false, "example.app")
        assertEquals(listOf(PackageChangeType.APP_INSTALLED, PackageChangeType.APP_UNINSTALLED, PackageChangeType.APP_INSTALLED), repo.events("s").map { it.type })
    }
    @Test fun replacingRemovalIsNotUninstallAndUpdatePairIsDeduplicatedAcrossRestart() = runBlocking {
        apps = listOf(app()); monitor.capture("s", PackageSnapshotPhase.BASELINE)
        monitor.broadcast("s", "android.intent.action.PACKAGE_REMOVED", true, "example.app")
        apps = listOf(app(2))
        monitor.broadcast("s", "android.intent.action.PACKAGE_ADDED", true, "example.app")
        val restarted = PackageMonitor(PackageInventorySource { PackageInventory(PackageVisibility.BROAD_CURRENT_PROFILE, apps) }, repo) { now++ }
        restarted.broadcast("s", "android.intent.action.PACKAGE_REPLACED", true, "example.app")
        assertEquals(listOf(PackageChangeType.APP_UPDATED), repo.events("s").map { it.type })
        monitor.capture("s", PackageSnapshotPhase.FINAL)
        assertEquals(1, repo.events("s").size)
    }
    @Test fun componentChangeIsSeparateFromUpdate() = runBlocking {
        apps = listOf(app()); monitor.capture("s", PackageSnapshotPhase.BASELINE)
        apps = listOf(app(enabled = 2))
        monitor.broadcast("s", "android.intent.action.PACKAGE_CHANGED", false, "example.app")
        monitor.broadcast("s", "android.intent.action.PACKAGE_CHANGED", false, "example.app")
        assertEquals(PackageChangeType.APP_COMPONENTS_CHANGED, repo.events("s").single().type)
    }
    @Test fun missedUpdateRecoveredOnceWithUnknownEventTimeAndEvidence() = runBlocking {
        apps = listOf(app()); monitor.capture("s", PackageSnapshotPhase.BASELINE)
        apps = listOf(app(3)); monitor.capture("s", PackageSnapshotPhase.FINAL)
        monitor.capture("s", PackageSnapshotPhase.FINAL)
        val e = repo.events("s").single()
        assertEquals(PackageChangeType.APP_UPDATED, e.type)
        assertNull(e.eventAtEpochMillis)
        assertEquals(EvidenceClassification.INFERRED, e.classification)
        val evidence = RoomEvidenceRepository(db).getEvidence(RecordScope.Session("s"))
        assertEquals(e.id, evidence.single().sourceReference.id)
        assertEquals(2, RoomReportDataProvider(db).getReportData("s")!!.packageSnapshots.size)
    }
    @Test fun inventoryAddRemoveAndLimitedVisibility() {
        val broad = PackageInventory(PackageVisibility.BROAD_CURRENT_PROFILE, emptyList())
        val populated = broad.copy(packages = listOf(app()))
        assertEquals(PackageChangeType.APP_INSTALLED, PackageChangeEngine.differences(broad, populated).single().first)
        assertEquals(PackageChangeType.APP_UNINSTALLED, PackageChangeEngine.differences(populated, broad).single().first)
        assertTrue(PackageChangeEngine.differences(populated, broad.copy(visibility = PackageVisibility.LIMITED)).isEmpty())
        assertTrue(PackageChangeEngine.differences(broad.copy(visibility = PackageVisibility.LIMITED), populated).isEmpty())
        assertTrue(PackageChangeEngine.differences(populated, broad.copy(visibility = PackageVisibility.UNAVAILABLE)).isEmpty())
        assertTrue(PackageChangeEngine.differences(populated, populated).isEmpty())
    }
    @Test fun packageEventsReachTimelineAndJsonPdfReports() = runBlocking {
        monitor.capture("s", PackageSnapshotPhase.BASELINE)
        apps = listOf(app()); monitor.broadcast("s", "android.intent.action.PACKAGE_ADDED", false, "example.app")
        val data = RoomReportDataProvider(db).getReportData("s")!!
        val doc = AuditReportAssembler(clock = { now }).assemble(data)
        assertEquals(data.packageChanges, doc.packageChanges)
        val json = AuditReportSerializer.toJson(doc, now)
        assertTrue(json.contains("APP_INSTALLED")); assertTrue(json.contains("versionCode"))
        assertTrue(AuditReportSerializer.toPlainTextReport(doc, now).contains("APP_INSTALLED"))
        assertTrue(String(AuditReportSerializer.toPdfBytes(doc, now), Charsets.US_ASCII).contains("APP_INSTALLED"))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val modes = com.alpha.repairaudit.fake.FakeOperatingModeRepository(com.alpha.repairaudit.fake.FakeStore())
            val vm = ActivityTimelineViewModel(RoomAppActivityRepository(db), RoomSessionRepository(db), modes,
                coroutineScope = scope, packageChangeRepository = repo)
            vm.loadSession("s")
            withTimeout(5000) {
                while (vm.uiState.value.allEntries.none { it is TimelineEntry.PackageEvent }) delay(10)
            }
            assertEquals(data.packageChanges.single(), (vm.uiState.value.allEntries.single() as TimelineEntry.PackageEvent).event)
        } finally { scope.cancel() }
    }
}
