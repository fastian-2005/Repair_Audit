package com.alpha.repairaudit

import android.app.Application
import com.alpha.repairaudit.di.AppContainer

class RepairAuditApplication : Application() {
    lateinit var container: AppContainer

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}