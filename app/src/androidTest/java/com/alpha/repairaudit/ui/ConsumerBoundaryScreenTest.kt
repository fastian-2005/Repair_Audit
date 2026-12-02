package com.alpha.repairaudit.ui

import androidx.activity.ComponentActivity
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.fixtures.RepairAuditFixtures as F
import com.alpha.repairaudit.reporting.*
import com.alpha.repairaudit.ui.evidence.*
import com.alpha.repairaudit.ui.reports.*
import com.alpha.repairaudit.ui.theme.RepairAuditTheme
import com.alpha.repairaudit.ui.timeline.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConsumerBoundaryScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val forbidden = Regex(
        "(?i)sha-?256|content://|file://|session-demo|scan-baseline|target-documents|item-private|finding-private|scan-final-private|com\\.example|workmanager|mediastore|usb_state|\\b(?:mtp|ptp|adb|sdk|api|database|collector|keyguard|epoch|heuristic|inferred)\\b|[A-Z]+(?:_[A-Z]+)+"
    )

    private fun checkAllText() {
        val nodes = compose.onAllNodes(
            SemanticsMatcher("text or spoken description") {
                it.config.contains(SemanticsProperties.Text) || it.config.contains(SemanticsProperties.ContentDescription)
            }, useUnmergedTree = true
        ).fetchSemanticsNodes()
        assertTrue(nodes.isNotEmpty())
        nodes.forEach { node ->
            val text = node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty()
            val spoken = node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ").orEmpty()
            assertFalse("Internal information visible: $text $spoken", forbidden.containsMatchIn("$text $spoken"))
        }
    }

    private fun saveScreen(name: String) {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val file = java.io.File(context.getExternalFilesDir(null), "$name.png")
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun expandSections() {
        repeat(16) {
            if (compose.onAllNodesWithText("View", substring = false).fetchSemanticsNodes().isEmpty()) return
            compose.onAllNodesWithText("View", substring = false).onFirst().performScrollTo().performClick()
        }
    }

    @Test fun reportAndExpandedSectionsHideInternalsWithoutRemovingSaveActions() {
        val base = runBlocking { AuditReportAssembler(clock = { F.REFERENCE_TIME }).assemble(F.reportData()) }
        val report = base.copy(
            overview = base.overview.copy(overallMonitoringCoverageDetail = "WorkManager session-demo-001"),
            fileIntegrity = base.fileIntegrity.copy(duplicateFiles = listOf(
                ReportFileItemEntry("finding-private", FileChangeType.DUPLICATE, EvidenceClassification.INFERRED,
                    "Duplicate SHA-256 " + "a".repeat(64), "content://private/items",
                    explanation = "SHA-256 diagnostic internals")
            )),
            limitations = base.limitations.copy(entries = listOf(
                ReportLimitationEntry("SQL_INTERNAL", "Database", "WorkManager content://private")
            )),
            exports = listOf(F.reportExport())
        )
        compose.setContent { RepairAuditTheme { Surface {
            ReportsContent(ReportsUiState(isLoading = false, availableSessions = listOf(report.session),
                selectedSessionId = report.session.id, report = report,
                errorMessage = "SQLiteException: content://private/database"),
                {}, {}, {}, {})
        } } }
        expandSections()
        compose.onNodeWithText("Save report", substring = false).assertExists()
        compose.onNodeWithText("Save data copy", substring = false).assertExists()
        compose.onNodeWithText("Matching files", substring = false).assertExists()
        checkAllText()
        compose.onNodeWithText("Repair reports").performScrollTo()
        saveScreen("report-readable")
    }

    @Test fun changeDetailsUseNamesAndDescriptionsInsteadOfRawRecords() {
        val finding = F.finding("finding-private", FileChangeType.ADDED, "scan-baseline-private",
            "scan-final-private", emptyList(), listOf("item-private"))
        compose.setContent { RepairAuditTheme { Surface {
            EvidenceDetailContent(EvidenceDetailUiState(
                isLoading = false, finding = finding,
                headline = "ADDED / SHA-256",
                summaryExplanation = "WorkManager session-demo-001 content://private",
                classification = EvidenceClassification.INFERRED,
                comparisonFileItems = listOf(F.fileItem("item-private", "scan-final-private", name = "Holiday photo.jpg")),
                timestampDetails = listOf(EvidenceTimestampDetail("Actual change time", null, "Time not known"))
            ), {})
        } } }
        expandSections()
        compose.onNodeWithText("Holiday photo.jpg").assertExists()
        compose.onNodeWithText("Folder name not available").assertExists()
        compose.onNodeWithText("target-documents", substring = true).assertDoesNotExist()
        checkAllText()
        compose.onNodeWithText("New file", substring = false).performScrollTo()
        saveScreen("change-readable")
    }

    @Test fun appsOpenedDoesNotRevealPackageClassOrEventCode() {
        val entry = TimelineEntry.AppEvent("event-private", F.REFERENCE_TIME, F.REFERENCE_TIME,
            "com.example.private", "com.example.private/MainActivity", AppActivityType.RESUMED,
            "ACTIVITY_RESUMED", 1, false, true, EvidenceSource.USAGE_STATS_EVENTS, EvidenceClassification.OBSERVED)
        compose.setContent { RepairAuditTheme { Surface {
            ActivityTimelineContent(ActivityTimelineUiState(isLoading = false,
                allEntries = listOf(entry), filteredEntries = listOf(entry), appActivityCount = 1),
                {}, {}, {})
        } } }
        compose.onNodeWithText("App opened").assertExists()
        checkAllText()
        saveScreen("activity-readable")
    }
}
