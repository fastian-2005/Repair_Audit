package com.alpha.repairaudit

import android.Manifest
import android.content.pm.PackageManager
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ManifestPermissionRegressionTest {

    @Test
    @Suppress("DEPRECATION")
    fun postNotificationsIsDeclaredForRuntimeRequestAndSessionNotifications() {
        val context = RuntimeEnvironment.getApplication()
        val requestedPermissions = context.packageManager
            .getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions
            .orEmpty()

        assertTrue(Manifest.permission.POST_NOTIFICATIONS in requestedPermissions)
    }
}
