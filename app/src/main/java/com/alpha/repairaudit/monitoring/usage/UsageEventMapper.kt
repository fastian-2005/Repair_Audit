package com.alpha.repairaudit.monitoring.usage

import com.alpha.repairaudit.core.model.AppActivityType

/** Numeric values verified against the installed API 37 android.jar with javap -constants. */
object UsageEventMapper {
    const val RESUMED = 1
    const val PAUSED = 2
    const val SCREEN_INTERACTIVE = 15
    const val SCREEN_NON_INTERACTIVE = 16
    const val KEYGUARD_SHOWN = 17
    const val KEYGUARD_HIDDEN = 18
    const val FOREGROUND_SERVICE_START = 19
    const val FOREGROUND_SERVICE_STOP = 20
    const val ACTIVITY_STOPPED = 23
    const val DEVICE_SHUTDOWN = 26
    const val DEVICE_STARTUP = 27

    fun map(platformType: Int): AppActivityType? = when (platformType) {
        RESUMED -> AppActivityType.RESUMED
        PAUSED -> AppActivityType.PAUSED
        ACTIVITY_STOPPED -> AppActivityType.STOPPED
        SCREEN_INTERACTIVE -> AppActivityType.SCREEN_INTERACTIVE
        SCREEN_NON_INTERACTIVE -> AppActivityType.SCREEN_NON_INTERACTIVE
        KEYGUARD_SHOWN -> AppActivityType.KEYGUARD_SHOWN
        KEYGUARD_HIDDEN -> AppActivityType.KEYGUARD_HIDDEN
        FOREGROUND_SERVICE_START, FOREGROUND_SERVICE_STOP, DEVICE_SHUTDOWN, DEVICE_STARTUP -> AppActivityType.OTHER
        else -> null
    }

    fun isSystemEvent(platformType: Int): Boolean = platformType in SCREEN_INTERACTIVE..KEYGUARD_HIDDEN ||
        platformType == DEVICE_SHUTDOWN || platformType == DEVICE_STARTUP
}
