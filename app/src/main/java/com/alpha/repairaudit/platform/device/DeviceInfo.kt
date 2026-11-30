package com.alpha.repairaudit.platform.device

import android.content.Context
import android.os.Build

data class DeviceInfo(
    val manufacturer: String,
    val model: String,
    val androidRelease: String,
    val sdkInt: Int,
    val appVersionName: String
)

fun interface DeviceInfoSource {
    fun read(): DeviceInfo
}

class AndroidDeviceInfoSource(context: Context) : DeviceInfoSource {
    private val context = context.applicationContext

    @Suppress("DEPRECATION")
    override fun read(): DeviceInfo = DeviceInfo(
        Build.MANUFACTURER, Build.MODEL, Build.VERSION.RELEASE, Build.VERSION.SDK_INT,
        requireNotNull(context.packageManager.getPackageInfo(context.packageName, 0).versionName)
    )
}
