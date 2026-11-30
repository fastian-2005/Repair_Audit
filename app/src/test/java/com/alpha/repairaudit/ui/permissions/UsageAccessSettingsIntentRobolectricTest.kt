package com.alpha.repairaudit.ui.permissions

import android.content.Intent
import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class UsageAccessSettingsIntentRobolectricTest {

    @Test
    fun buildUsageAccessSettingsIntent_fallsBackSafelyToAppDetailsOrUsageSettings() {
        val context = RuntimeEnvironment.getApplication()
        val intent = UsageAccessManager.buildUsageAccessSettingsIntent(context)

        val validActions = setOf(
            Settings.ACTION_USAGE_ACCESS_SETTINGS,
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS
        )
        assertTrue(intent.action in validActions)
        if (intent.action == Settings.ACTION_APPLICATION_DETAILS_SETTINGS) {
            assertEquals("package:${context.packageName}", intent.dataString)
        }
    }

    @Test
    fun buildAppSettingsIntent_targetsPackageUri() {
        val context = RuntimeEnvironment.getApplication()
        val intent = StoragePermissionController.buildAppSettingsIntent(context)

        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, intent.action)
        assertEquals("package:${context.packageName}", intent.dataString)
        assertEquals(0, intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
