package com.alpha.repairaudit.ui.components

import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.fixtures.RepairAuditFixtures
import com.alpha.repairaudit.reporting.AuditReportAssembler
import com.alpha.repairaudit.reporting.AuditReportSerializer
import com.alpha.repairaudit.reporting.readableReportLimitations
import org.junit.Assert.*
import org.junit.Test

class ConsumerBoundaryTest {
    private val internalWords = Regex(
        "(?i)sha-?256|content://|file://|com\\.android\\.|session-demo|scan-baseline|workmanager|mediastore|usb_state|mtp|ptp|adb|\\b(?:sdk|api|database|collector|keyguard|epoch|heuristic)\\b|\\b[A-Z]+(?:_[A-Z]+)+\\b"
    )

    private fun assertReadable(text: String) {
        assertFalse("Internal wording in: $text", internalWords.containsMatchIn(text))
    }

    @Test fun everyCapabilityHasAPlainName() {
        CapabilityId.entries.forEach { assertReadable(capabilityName(it)) }
        assertEquals("Apps opened", capabilityName(CapabilityId.USAGE_ACCESS))
        assertEquals("Chosen folder", capabilityName(CapabilityId.SAF_FOLDER_ACCESS))
    }

    @Test fun activityLabelsDistinguishAppsScreenAndLock() {
        assertEquals("App opened", activityName(AppActivityType.RESUMED))
        assertEquals("App left", activityName(AppActivityType.PAUSED))
        assertEquals("App closed", activityName(AppActivityType.STOPPED))
        assertEquals("Screen turned on", activityName(AppActivityType.SCREEN_INTERACTIVE))
        assertEquals("Screen turned off", activityName(AppActivityType.SCREEN_NON_INTERACTIVE))
        assertEquals("Phone locked", activityName(AppActivityType.KEYGUARD_SHOWN))
        assertEquals("Phone unlocked", activityName(AppActivityType.KEYGUARD_HIDDEN))
        AppActivityType.entries.forEach { assertReadable(activityName(it)) }
    }

    @Test fun changesStayUncertainAndUnavailableDoesNotMeanDeleted() {
        FileChangeType.entries.forEach { assertReadable(findingDescription(it)) }
        assertTrue(findingDescription(FileChangeType.LIKELY_MOVED_OR_RENAMED).contains("may have"))
        assertTrue(findingDescription(FileChangeType.UNAVAILABLE).contains("not counted as deleted"))
    }

    @Test fun appNamesNeverFallBackToPackagesClassesOrLocations() {
        assertEquals("Photos", friendlyAppName("Photos", "com.example.photos"))
        listOf("com.example.app", "com.example.app/MainActivity", "content://example/apps").forEach {
            assertEquals("App", friendlyAppName(it, "com.example.app"))
        }
        assertEquals("Phone system", friendlyAppName(null, "com.android.settings"))
    }

    @Test fun locationsHidePathsButKeepFamiliarFolderNames() {
        assertEquals("Documents", friendlyLocation("/storage/emulated/0/Documents"))
        assertEquals("Selected folder", friendlyLocation("content://documents/tree/private"))
        assertEquals("Selected folder", friendlyLocation("target-documents (Holiday photo.jpg)"))
        assertEquals("Selected folder", friendlyLocation("12345678-abcd-1234-abcd-123456789abc"))
        assertEquals("Selected item", friendlyFileName("a".repeat(64)))
        assertEquals("Matching files", friendlyFileName("Duplicate SHA-256: " + "a".repeat(64)))
        assertEquals("résumé_فائل.apk", friendlyFileName("résumé_فائل.apk"))
    }

    @Test fun generatedMessagesHideReferencesBeforeTranslatingWords() {
        val value = consumerCopy("Session ID: session-demo-001 Scan ID: scan-baseline-001 at 1735689600000")
        assertFalse(value.contains("session-demo"))
        assertFalse(value.contains("scan-baseline"))
        assertFalse(value.contains("1735689600000"))
        assertFalse(value.contains(" ID", ignoreCase = true))
    }

    @Test fun unknownDiagnosticsGetASafeActionableMessage() {
        listOf(
            "SQLiteException: disk query failed",
            "Unable to store owner PIN securely: InternalKey slot 8",
            "MediaStore IMAGES scan failed: Unknown column _data",
            "PERMISSION_REVOKED from collector",
            "API 37 at content://private/report",
            "WorkManager worker checkpoint",
            "SHA256=" + "b".repeat(64)
        ).forEach { assertReadable(consumerCopy(it)) }
        assertReadable(friendlyErrorMessage())
    }

    @Test fun savedCopyChecksStillExplainWhetherTheCopyMatches() {
        VerificationStatus.entries.forEach { assertReadable(savedCopyCheck(it)) }
        assertTrue(savedCopyCheck(VerificationStatus.VERIFIED).contains("matches"))
        assertTrue(savedCopyCheck(VerificationStatus.FAILED).contains("does not match"))
        assertTrue(savedCopyCheck(VerificationStatus.NOT_PERFORMED).contains("has not been checked"))
    }

    @Test fun statusesKeepFailureAccessAndMissingChecksDistinct() {
        assertNotEquals(friendlyStatus("DENIED"), friendlyStatus("FAILED"))
        assertNotEquals(friendlyStatus("UNKNOWN"), friendlyStatus("COMPLETED"))
        assertEquals("Checks restored", friendlyStatus("RECOVERED"))
        assertReadable(friendlyStatus("NEW_INTERNAL_STATUS"))
    }

    @Test fun readableReportsHideInternalsWhileSavedDataKeepsThem() = kotlinx.coroutines.runBlocking {
        val report = AuditReportAssembler(clock = { RepairAuditFixtures.REFERENCE_TIME })
            .assemble(RepairAuditFixtures.reportData())
        val readable = AuditReportSerializer.toPlainTextReport(report, RepairAuditFixtures.REFERENCE_TIME)
        assertReadable(readable)
        assertFalse(readable.contains(report.overview.sessionId))
        assertFalse(readable.contains("Session ID"))
        readableReportLimitations(report).forEach(::assertReadable)
        val saved = AuditReportSerializer.toJson(report, RepairAuditFixtures.REFERENCE_TIME)
        assertTrue(saved.contains(report.overview.sessionId))
        assertTrue(saved.contains("com.google.android.apps.photos"))
    }
}
