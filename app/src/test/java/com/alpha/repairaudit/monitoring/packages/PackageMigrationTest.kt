package com.alpha.repairaudit.monitoring.packages

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.data.local.*
import com.alpha.repairaudit.data.local.repository.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class PackageMigrationTest {
    @Test fun migratesActualHistoricalSchemaAndKeepsSessionData() = runBlocking {
        val context: Context = RuntimeEnvironment.getApplication()
        val name = "package-migration-test"
        context.deleteDatabase(name)
        val path = "schemas/com.alpha.repairaudit.data.local.AppDatabase/1.json"
        val schema = JSONObject(sequenceOf(File(path), File("app/$path")).first { it.exists() }.readText()).getJSONObject("database")
        val helper = FrameworkSQLiteOpenHelperFactory().create(SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(name).callback(object : SupportSQLiteOpenHelper.Callback(1) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    val entities = schema.getJSONArray("entities")
                    for (i in 0 until entities.length()) {
                        val entity = entities.getJSONObject(i)
                        val table = entity.getString("tableName")
                        db.execSQL(entity.getString("createSql").replace("${'$'}{TABLE_NAME}", table))
                        val indices = entity.optJSONArray("indices") ?: org.json.JSONArray()
                        for (j in 0 until indices.length()) db.execSQL(indices.getJSONObject(j).getString("createSql").replace("${'$'}{TABLE_NAME}", table))
                    }
                }
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }).build())
        helper.writableDatabase.execSQL("INSERT INTO watched_apps(packageName, appLabelSnapshot) VALUES ('existing.app', 'Preserved')")
        helper.close()
        val db = Room.databaseBuilder(context, AppDatabase::class.java, name).addMigrations(PACKAGE_MIGRATION_1_2).allowMainThreadQueries().build()
        try {
            assertEquals("Preserved", db.watchedApps().getAll().single().appLabelSnapshot)
            assertEquals(2, db.openHelper.writableDatabase.version)
            val session = RepairSession("s", SessionStatus.PREPARING, 1, null, null,
                MonitoringConfiguration(emptyList(), emptyList(), null, false))
            RoomSessionRepository(db).createSession(session)
            val repo = RoomPackageChangeRepository(db)
            val app = InstalledPackage("new.app", null, null, 1, null, null, null, null, PackageMetadataStatus.PARTIAL)
            val event = PackageChangeEvent("stable", "s", PackageChangeType.APP_INSTALLED, null, app, 10, 10, EvidenceClassification.OBSERVED)
            repo.saveEvent(event); repo.saveEvent(event)
            assertEquals(listOf(event), repo.events("s"))
        } finally { db.close() }
        val reopened = Room.databaseBuilder(context, AppDatabase::class.java, name).addMigrations(PACKAGE_MIGRATION_1_2).build()
        try { assertEquals("stable", RoomPackageChangeRepository(reopened).events("s").single().id) }
        finally { reopened.close(); context.deleteDatabase(name) }
    }
}
