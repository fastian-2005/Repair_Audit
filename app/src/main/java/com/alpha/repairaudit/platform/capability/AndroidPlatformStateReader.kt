package com.alpha.repairaudit.platform.capability

import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.monitoring.usage.AndroidUsageAccessProbe

class AndroidPlatformStateReader(context: Context) : PlatformStateReader {
    private val context = context.applicationContext
    private val usageAccess = AndroidUsageAccessProbe(this.context)

    override val sdkInt: Int get() = Build.VERSION.SDK_INT

    override fun usageAccessGranted(): Boolean = usageAccess.isGranted()

    override fun notificationsEnabled(): Boolean =
        requireNotNull(context.getSystemService(NotificationManager::class.java)).areNotificationsEnabled()

    override fun batteryOptimizationIgnored(): Boolean =
        requireNotNull(context.getSystemService(PowerManager::class.java))
            .isIgnoringBatteryOptimizations(context.packageName)

    override fun backgroundRestricted(): Boolean? = if (Build.VERSION.SDK_INT >= 28)
        requireNotNull(context.getSystemService(ActivityManager::class.java)).isBackgroundRestricted
    else null

    override fun hasPersistedReadGrant(uri: String): Boolean =
        context.contentResolver.persistedUriPermissions.any { it.uri.toString() == uri && it.isReadPermission }

    override fun mediaAccess(type: ScanTargetType): MediaAccess {
        if (type == ScanTargetType.SAF_FOLDER || type == ScanTargetType.MEDIASTORE_FILES)
            return MediaAccess.DENIED
        val permission = if (sdkInt >= 33) when (type) {
            ScanTargetType.MEDIASTORE_IMAGES -> "android.permission.READ_MEDIA_IMAGES"
            ScanTargetType.MEDIASTORE_VIDEO -> "android.permission.READ_MEDIA_VIDEO"
            ScanTargetType.MEDIASTORE_AUDIO -> "android.permission.READ_MEDIA_AUDIO"
            else -> return MediaAccess.DENIED
        } else "android.permission.READ_EXTERNAL_STORAGE"
        if (granted(permission)) return MediaAccess.FULL
        if (sdkInt >= 34 && type in setOf(ScanTargetType.MEDIASTORE_IMAGES, ScanTargetType.MEDIASTORE_VIDEO) &&
            granted("android.permission.READ_MEDIA_VISUAL_USER_SELECTED"))
            return MediaAccess.PARTIAL
        return if (permission in declaredPermissions()) MediaAccess.DENIED else MediaAccess.NOT_DECLARED
    }

    private fun granted(permission: String): Boolean =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    @Suppress("DEPRECATION")
    private fun declaredPermissions(): Set<String> {
        val packageInfo = if (Build.VERSION.SDK_INT >= 33)
            context.packageManager.getPackageInfo(context.packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()))
        else context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        return packageInfo.requestedPermissions?.toSet().orEmpty()
    }
}
