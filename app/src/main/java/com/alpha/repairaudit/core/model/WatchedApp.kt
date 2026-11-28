package com.alpha.repairaudit.core.model

data class WatchedApp(val packageName: String, val appLabelSnapshot: String?) {
    init { require(packageName.isNotBlank()) }
}
