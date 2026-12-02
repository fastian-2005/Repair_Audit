package com.alpha.repairaudit.ui.components

import org.junit.Assert.*
import org.junit.Test

class ConsumerCopyTest {
    @Test fun navigationTitlesUseTheSameLabelsAsSetup() {
        assertEquals("Folders to check", consumerCopy("SAF Folder Scope"))
        assertEquals("Photos, videos and audio", consumerCopy("MediaStore & Photo Picker"))
        assertEquals("Review access", consumerCopy("Permission Readiness"))
    }
    @Test fun inactiveMonitoringWarningIsStillExplicit() {
        assertEquals("Checks are off. Phone activity is not being recorded.",
            consumerCopy("Monitoring is currently INACTIVE; activity is not being observed."))
    }
    @Test fun backgroundServiceIsNotPresentedAsAnAppOpening() {
        assertEquals("Continuous background checks", consumerCopy("Foreground Service Monitoring"))
        assertEquals("Background checks", consumerCopy("Background WorkManager Execution"))
    }
    @Test fun permissionLabelsDoNotExposeInternalUsbTerminology() {
        assertEquals("Files copied by cable", consumerCopy("Privileged USB / MTP Transfer Details"))
        assertEquals("Your phone does not tell this app which files were copied through a cable.",
            consumerCopy("Standard unprivileged Android apps cannot inspect individual file identities transferred over USB/MTP."))
    }
    @Test fun specificPhrasesTakePriorityOverSingleWords() {
        assertEquals("Apps opened", consumerCopy("Foreground App Transitions"))
        assertEquals("Background checks", consumerCopy("Lightweight Standby"))
    }
    @Test fun internalIdentifiersAndTechnicalDiagnosticsAreHidden() {
        val copy = consumerCopy(
            "Session ID: 8f32ab91 SHA-256 hash for package com.example.internal"
        )
        assertFalse(copy.contains("8f32ab91"))
        assertFalse(copy.contains("Session ID", ignoreCase = true))
        assertFalse(copy.contains("SHA-256", ignoreCase = true))
        assertFalse(copy.contains("com.example.internal"))
    }
}
