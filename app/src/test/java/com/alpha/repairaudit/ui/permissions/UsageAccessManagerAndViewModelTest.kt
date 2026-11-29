package com.alpha.repairaudit.ui.permissions

import android.app.AppOpsManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageAccessManagerAndViewModelTest {

    @Test
    fun checkStatus_mapsAllowedDefaultIgnoredAndExceptions() {
        var mode = AppOpsManager.MODE_ALLOWED
        var manifestGranted = false
        var shouldThrow = false

        val manager = UsageAccessManager(
            checkAppOpsMode = {
                if (shouldThrow) throw IllegalStateException("AppOps unavailable")
                mode
            },
            checkManifestPermissionGranted = { manifestGranted },
            clock = { 123456L }
        )

        val allowed = manager.checkStatus()
        assertEquals(UsageAccessStatus.GRANTED, allowed.status)
        assertEquals(123456L, allowed.checkedAtEpochMillis)

        mode = AppOpsManager.MODE_DEFAULT
        manifestGranted = false
        assertEquals(UsageAccessStatus.DENIED, manager.checkStatus().status)

        manifestGranted = true
        assertEquals(UsageAccessStatus.GRANTED, manager.checkStatus().status)

        mode = AppOpsManager.MODE_IGNORED
        assertEquals(UsageAccessStatus.DENIED, manager.checkStatus().status)

        shouldThrow = true
        val unavailable = manager.checkStatus()
        assertEquals(UsageAccessStatus.UNAVAILABLE, unavailable.status)
        assertTrue(unavailable.statusMessage.contains("AppOps unavailable"))
    }

    @Test
    fun viewModel_refreshesStatusAndHandlesSettingsLaunchErrors() {
        var mode = AppOpsManager.MODE_IGNORED
        val manager = UsageAccessManager(
            checkAppOpsMode = { mode },
            checkManifestPermissionGranted = { false },
            clock = { 999L }
        )

        val viewModel = UsageAccessViewModel(manager)
        assertEquals(UsageAccessStatus.DENIED, viewModel.uiState.value.status)
        assertFalse(viewModel.uiState.value.isGranted)
        assertTrue(viewModel.uiState.value.whyRequiredSummary.contains("UsageStatsManager"))
        assertTrue(viewModel.uiState.value.privacyBoundaries.any { it.contains("NOT") })

        mode = AppOpsManager.MODE_ALLOWED
        viewModel.refreshStatus()
        assertEquals(UsageAccessStatus.GRANTED, viewModel.uiState.value.status)
        assertTrue(viewModel.uiState.value.isGranted)

        viewModel.onSettingsLaunchFailed("No activity found")
        assertEquals("No activity found", viewModel.uiState.value.settingsLaunchError)

        viewModel.clearLaunchError()
        assertNull(viewModel.uiState.value.settingsLaunchError)
    }
}
