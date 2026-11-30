package com.alpha.repairaudit.monitoring.usage

import com.alpha.repairaudit.core.model.AppActivityType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class UsageEventMapperTest {
    @Test fun mapsEachSupportedPlatformType() = runBlocking {
        val expected = mapOf(
            1 to AppActivityType.RESUMED,
            2 to AppActivityType.PAUSED,
            23 to AppActivityType.STOPPED,
            15 to AppActivityType.SCREEN_INTERACTIVE,
            16 to AppActivityType.SCREEN_NON_INTERACTIVE,
            17 to AppActivityType.KEYGUARD_SHOWN,
            18 to AppActivityType.KEYGUARD_HIDDEN,
            19 to AppActivityType.OTHER,
            20 to AppActivityType.OTHER,
            26 to AppActivityType.OTHER,
            27 to AppActivityType.OTHER)
        expected.forEach { (platformType, type) -> assertEquals(type, UsageEventMapper.map(platformType)) }
    }

    @Test fun dropsEveryOtherType() = runBlocking {
        val supported = setOf(1, 2, 15, 16, 17, 18, 19, 20, 23, 26, 27)
        for (platformType in (-2..30).toList() + listOf(Int.MIN_VALUE, Int.MAX_VALUE)) {
            if (platformType !in supported) assertNull(UsageEventMapper.map(platformType))
        }
    }

    @Test fun screenKeyguardAndDeviceLifecycleTypesAreSystemEvents() = runBlocking {
        for (platformType in -2..30) {
            assertEquals(platformType in 15..18 || platformType == 26 || platformType == 27, UsageEventMapper.isSystemEvent(platformType))
        }
    }
}
