package com.alpha.repairaudit.di

import android.content.Context
import androidx.room.Room
import com.alpha.repairaudit.data.local.AppDatabase

class AppContainer(context: Context) {

    val database: AppDatabase = Room.databaseBuilder(
        context.applicationContext,
        AppDatabase::class.java,
        "repair_audit_db"
    ).build()

    val sessionDao = database.sessions()
}