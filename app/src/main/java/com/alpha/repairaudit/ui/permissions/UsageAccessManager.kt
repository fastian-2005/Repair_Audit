package com.alpha.repairaudit.ui.permissions

import android.Manifest
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * Current evaluation of Android Usage Access (`PACKAGE_USAGE_STATS`) permission.
 */
enum class UsageAccessStatus {
    GRANTED,
    DENIED,
    UNAVAILABLE
}

/**
 * Result of checking Usage Access permission along with a human-readable explanation.
 */
data class UsageAccessCheckResult(
    val status: UsageAccessStatus,
    val statusMessage: String,
    val checkedAtEpochMillis: Long
)

/**
 * Evaluates Android Usage Access status and constructs safe settings shortcut intents
 * for B4.1 Usage Access Guidance.
 */
class UsageAccessManager(
    private val checkAppOpsMode: () -> Int,
    private val checkManifestPermissionGranted: () -> Boolean,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {

    fun checkStatus(): UsageAccessCheckResult {
        val now = clock()
        return try {
            val mode = checkAppOpsMode()
            when (mode) {
                AppOpsManager.MODE_ALLOWED -> UsageAccessCheckResult(
                    status = UsageAccessStatus.GRANTED,
                    statusMessage = "Usage Access is granted. Supported foreground app activity can be collected during repair sessions.",
                    checkedAtEpochMillis = now
                )
                AppOpsManager.MODE_DEFAULT -> {
                    if (checkManifestPermissionGranted()) {
                        UsageAccessCheckResult(
                            status = UsageAccessStatus.GRANTED,
                            statusMessage = "Usage Access is granted via system default permission.",
                            checkedAtEpochMillis = now
                        )
                    } else {
                        UsageAccessCheckResult(
                            status = UsageAccessStatus.DENIED,
                            statusMessage = "Usage Access is not granted yet. Open Android Settings to enable Usage Access for Repair Session Audit.",
                            checkedAtEpochMillis = now
                        )
                    }
                }
                else -> UsageAccessCheckResult(
                    status = UsageAccessStatus.DENIED,
                    statusMessage = "Usage Access is currently denied. App activity timeline events will be unavailable until enabled.",
                    checkedAtEpochMillis = now
                )
            }
        } catch (ex: Exception) {
            UsageAccessCheckResult(
                status = UsageAccessStatus.UNAVAILABLE,
                statusMessage = "Unable to verify Usage Access status on this device: ${ex.localizedMessage ?: ex::class.java.simpleName}",
                checkedAtEpochMillis = now
            )
        }
    }

    companion object {
        fun create(context: Context): UsageAccessManager {
            val appContext = context.applicationContext
            return UsageAccessManager(
                checkAppOpsMode = {
                    val appOps = appContext.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        @Suppress("DEPRECATION")
                        appOps.unsafeCheckOpNoThrow(
                            AppOpsManager.OPSTR_GET_USAGE_STATS,
                            Process.myUid(),
                            appContext.packageName
                        )
                    } else {
                        @Suppress("DEPRECATION")
                        appOps.checkOpNoThrow(
                            AppOpsManager.OPSTR_GET_USAGE_STATS,
                            Process.myUid(),
                            appContext.packageName
                        )
                    }
                },
                checkManifestPermissionGranted = {
                    ContextCompat.checkSelfPermission(
                        appContext,
                        Manifest.permission.PACKAGE_USAGE_STATS
                    ) == PackageManager.PERMISSION_GRANTED
                }
            )
        }

        /**
         * Builds the preferred [Intent] to open Android's Usage Access settings screen,
         * falling back to general Usage Access settings or App Details if needed.
         */
        fun buildUsageAccessSettingsIntent(context: Context): Intent {
            val pm = context.packageManager
            val packageTargeted = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
            }
            if (packageTargeted.resolveActivity(pm) != null) {
                return packageTargeted
            }

            val generalUsageAccess = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            if (generalUsageAccess.resolveActivity(pm) != null) {
                return generalUsageAccess
            }

            return Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
            }
        }
    }
}
