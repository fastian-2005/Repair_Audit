package com.alpha.repairaudit.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val PACKAGE_MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS package_change_events (id TEXT NOT NULL, sessionId TEXT NOT NULL, collectedAt INTEGER NOT NULL, payload TEXT NOT NULL, PRIMARY KEY(id), FOREIGN KEY(sessionId) REFERENCES sessions(id) ON UPDATE NO ACTION ON DELETE RESTRICT)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_package_change_events_sessionId ON package_change_events(sessionId)")
        db.execSQL("CREATE TABLE IF NOT EXISTS package_inventory_snapshots (id TEXT NOT NULL, sessionId TEXT NOT NULL, phase TEXT NOT NULL, capturedAt INTEGER NOT NULL, payload TEXT NOT NULL, PRIMARY KEY(id), FOREIGN KEY(sessionId) REFERENCES sessions(id) ON UPDATE NO ACTION ON DELETE RESTRICT)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_package_inventory_snapshots_sessionId_phase ON package_inventory_snapshots(sessionId, phase)")
    }
}
