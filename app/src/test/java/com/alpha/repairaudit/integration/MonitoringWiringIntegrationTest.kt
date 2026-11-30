package com.alpha.repairaudit.integration

import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import com.alpha.repairaudit.RepairAuditApplication
import com.alpha.repairaudit.monitoring.background.MonitoringServices
import com.alpha.repairaudit.monitoring.scheduling.WorkManagerMonitoringScheduler
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = RepairAuditApplication::class)
class MonitoringWiringIntegrationTest {
    @Test fun uiAndBackgroundShareRepositoriesControllerAndInstalledScanner() {
        val app = RuntimeEnvironment.getApplication() as RepairAuditApplication
        WorkManagerTestInitHelper.initializeTestWorkManager(app, Configuration.Builder().build())
        val container = app.container
        val runtime = MonitoringServices.get(app)
        val layer = container.productionDataLayer
        assertSame(runtime, MonitoringServices.get(app.applicationContext))
        assertSame(layer.operatingMode, runtime.operatingMode)
        assertSame(layer.standbySettings, runtime.standbySettings)
        assertSame(layer.standbyRuns, runtime.standbyRuns)
        assertSame(layer.evidence, runtime.evidence)
        assertSame(layer.reports, runtime.reports)
        assertSame(layer.monitoring, runtime.defaultController)
        assertSame(container.monitoringController, runtime.controller)
        assertSame(container.fileScanExecutor, runtime.fileScanExecutor)
    }

    @Test fun uiScheduleStatusUsesCanonicalUniqueJobs() {
        assertEquals("standby-collection", WorkManagerMonitoringScheduler.STANDBY_WORK_NAME)
        assertEquals("session-periodic-scan", WorkManagerMonitoringScheduler.PERIODIC_SCAN_WORK_NAME)
        assertEquals(30L, WorkManagerMonitoringScheduler.STANDBY_INTERVAL_MINUTES)
    }
}
