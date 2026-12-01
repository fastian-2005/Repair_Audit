package com.alpha.repairaudit.monitoring.packages

import com.alpha.repairaudit.core.model.*

object PackageChangeEngine {
    fun broadcastType(action: String, replacing: Boolean): PackageChangeType? = when (action) {
        "android.intent.action.PACKAGE_ADDED" -> if (replacing) PackageChangeType.APP_UPDATED else PackageChangeType.APP_INSTALLED
        "android.intent.action.PACKAGE_REMOVED" -> if (replacing) null else PackageChangeType.APP_UNINSTALLED
        "android.intent.action.PACKAGE_REPLACED" -> PackageChangeType.APP_UPDATED
        "android.intent.action.PACKAGE_CHANGED" -> PackageChangeType.APP_COMPONENTS_CHANGED
        else -> null
    }
    fun differences(before: PackageInventory, after: PackageInventory): List<Triple<PackageChangeType, InstalledPackage?, InstalledPackage?>> {
        if (before.visibility == PackageVisibility.UNAVAILABLE || after.visibility == PackageVisibility.UNAVAILABLE) return emptyList()
        val old = before.packages.associateBy { it.packageName }
        val new = after.packages.associateBy { it.packageName }
        return (old.keys + new.keys).sorted().mapNotNull { name ->
            val a = old[name]; val b = new[name]
            val type = when {
                a == null && before.visibility == PackageVisibility.BROAD_CURRENT_PROFILE -> PackageChangeType.APP_INSTALLED
                b == null && after.visibility == PackageVisibility.BROAD_CURRENT_PROFILE -> PackageChangeType.APP_UNINSTALLED
                a == null || b == null -> null
                a.firstInstallAtEpochMillis != null && b.firstInstallAtEpochMillis != null &&
                    a.firstInstallAtEpochMillis != b.firstInstallAtEpochMillis -> PackageChangeType.APP_INSTALLED
                a.versionCode != null && b.versionCode != null && a.versionCode != b.versionCode ||
                    a.lastUpdateAtEpochMillis != null && b.lastUpdateAtEpochMillis != null &&
                    a.lastUpdateAtEpochMillis != b.lastUpdateAtEpochMillis -> PackageChangeType.APP_UPDATED
                a.enabledState != null && b.enabledState != null && a.enabledState != b.enabledState ||
                    a.componentStates != null && b.componentStates != null && a.componentStates != b.componentStates -> PackageChangeType.APP_COMPONENTS_CHANGED
                else -> null
            }
            type?.let { Triple(it, a, b) }
        }
    }
}
