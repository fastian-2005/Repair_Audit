package com.alpha.repairaudit.monitoring.packages

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.PackageInventorySource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class AndroidPackageInventorySource(private val context: Context) : PackageInventorySource {
    private val flags = PackageManager.GET_ACTIVITIES or PackageManager.GET_RECEIVERS or
        PackageManager.GET_SERVICES or PackageManager.GET_PROVIDERS or PackageManager.MATCH_DISABLED_COMPONENTS

    @Suppress("DEPRECATION")
    override suspend fun capture(): PackageInventory = withContext(Dispatchers.IO) {
        try {
            var raced = false
            val packages = context.packageManager.getInstalledPackages(flags).mapNotNull { p ->
                try { read(p) } catch (_: IllegalArgumentException) {
                    // A package/component disappeared between listing and reading its settings.
                    raced = true
                    null
                }
            }
            val broad = Build.VERSION.SDK_INT < 30 ||
                context.checkSelfPermission(Manifest.permission.QUERY_ALL_PACKAGES) == PackageManager.PERMISSION_GRANTED
            PackageInventory(if (broad && !raced) PackageVisibility.BROAD_CURRENT_PROFILE else PackageVisibility.LIMITED, packages)
        } catch (_: SecurityException) {
            PackageInventory(PackageVisibility.UNAVAILABLE, emptyList())
        }
    }

    /** Broadcast work queries only the affected package, keeping goAsync work bounded. */
    @Suppress("DEPRECATION")
    override suspend fun find(packageName: String): InstalledPackage? = withContext(Dispatchers.IO) {
        try { read(context.packageManager.getPackageInfo(packageName, flags)) }
        catch (_: PackageManager.NameNotFoundException) { null }
        catch (_: SecurityException) { null }
        catch (_: IllegalArgumentException) { null } // Package/component disappeared during the query.
    }

    @Suppress("DEPRECATION")
    private fun read(p: PackageInfo): InstalledPackage {
        val pm = context.packageManager
        val info = p.applicationInfo
        val label = info?.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() }
        val components = (p.activities.orEmpty().toList() + p.receivers.orEmpty().toList() +
            p.services.orEmpty().toList() + p.providers.orEmpty().toList()).associate { c ->
            c.name to pm.getComponentEnabledSetting(ComponentName(p.packageName, c.name))
        }
        return InstalledPackage(p.packageName, label,
            p.versionName?.takeIf { it.isNotBlank() }, if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else p.versionCode.toLong(),
            p.firstInstallTime.takeIf { it > 0 }, p.lastUpdateTime.takeIf { it > 0 },
            pm.getApplicationEnabledSetting(p.packageName), components,
            if (label == null || p.versionName.isNullOrBlank() || p.firstInstallTime <= 0 || p.lastUpdateTime <= 0)
                PackageMetadataStatus.PARTIAL else PackageMetadataStatus.AVAILABLE)
    }
}
