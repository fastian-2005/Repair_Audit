package com.alpha.repairaudit.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.data.local.AppDatabase
import com.alpha.repairaudit.data.local.repository.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PackagePersistenceTest {
    @Test fun persistsPackageEventsSnapshotsAndEvidenceAcrossReopen() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "package-persistence-test"
        context.deleteDatabase(name)
        var db = Room.databaseBuilder(context, AppDatabase::class.java, name).build()
        try {
            RoomSessionRepository(db).createSession(RepairSession("s", SessionStatus.PREPARING, 1, null, null,
                MonitoringConfiguration(emptyList(), emptyList(), null, false)))
            val repo = RoomPackageChangeRepository(db)
            val app = InstalledPackage("example.app", "Example", "1", 1, 1, 1, 0, emptyMap(), PackageMetadataStatus.AVAILABLE)
            val event = PackageChangeEvent("stable", "s", PackageChangeType.APP_INSTALLED, null, app, 10, 10, EvidenceClassification.OBSERVED)
            repo.saveEvent(event); repo.saveEvent(event)
            repo.saveSnapshot(PackageInventorySnapshot("baseline", "s", PackageSnapshotPhase.BASELINE, 5,
                PackageInventory(PackageVisibility.LIMITED, emptyList())))
            db.close()
            db = Room.databaseBuilder(context, AppDatabase::class.java, name).build()
            assertEquals(listOf(event), RoomPackageChangeRepository(db).events("s"))
            assertEquals(PackageVisibility.LIMITED, RoomPackageChangeRepository(db).snapshot("s", PackageSnapshotPhase.BASELINE)!!.inventory.visibility)
            assertEquals(event.id, RoomEvidenceRepository(db).getEvidence(RecordScope.Session("s")).single().sourceReference.id)
            assertEquals(listOf(event), RoomReportDataProvider(db).getReportData("s")!!.packageChanges)
        } finally { db.close(); context.deleteDatabase(name) }
    }
}
