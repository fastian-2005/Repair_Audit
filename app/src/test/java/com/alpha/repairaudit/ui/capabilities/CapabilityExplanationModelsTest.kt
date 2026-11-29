package com.alpha.repairaudit.ui.capabilities

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CapabilityExplanationModelsTest {

    @Test
    fun canMonitorItems_coverPermittedScopeAndRemainMonitorable() {
        val items = CapabilityExplanationUiState.defaultCanMonitorItems()

        assertTrue(items.isNotEmpty())
        assertTrue(items.all { it.isMonitorable })
        assertTrue(items.any { it.id == "saf_folders" && it.summary.contains("SHA-256") })
        assertTrue(items.any { it.id == "mediastore_collections" && it.summary.contains("Photo Picker") })
        assertTrue(items.any { it.id == "foreground_app_activity" })
        assertTrue(items.any { it.id == "device_usb_signals" })
        assertTrue(items.any { it.id == "coverage_and_gaps" && it.summary.contains("PARTIAL") })
    }

    @Test
    fun cannotMonitorItems_explicitlyExplainRequiredPlatformLimitations() {
        val items = CapabilityExplanationUiState.defaultCannotMonitorItems()

        assertTrue(items.isNotEmpty())
        assertTrue(items.none { it.isMonitorable })

        val privateFiles = items.first { it.id == "private_app_files" }
        assertTrue(privateFiles.title.contains("Private App Files", ignoreCase = true))
        assertTrue(privateFiles.technicalReason.contains("/data/data"))

        val fileOpenEvents = items.first { it.id == "file_open_events" }
        assertTrue(fileOpenEvents.title.contains("File-Open", ignoreCase = true))
        assertTrue(fileOpenEvents.summary.contains("opens or views", ignoreCase = true))

        val usbMtp = items.first { it.id == "usb_mtp_identities" }
        assertTrue(usbMtp.title.contains("USB / MTP", ignoreCase = true))
        assertTrue(usbMtp.summary.contains("Cannot identify exact file names", ignoreCase = true))

        val outsideScope = items.first { it.id == "outside_selected_scope" }
        assertTrue(outsideScope.summary.contains("did not grant", ignoreCase = true))

        val standbyLimits = items.first { it.id == "standby_and_unlocked_limits" }
        assertFalse(standbyLimits.isMonitorable)
        assertTrue(standbyLimits.summary.contains("Lightweight standby", ignoreCase = true))
        assertTrue(standbyLimits.technicalReason.contains("WorkManager"))
    }
}
