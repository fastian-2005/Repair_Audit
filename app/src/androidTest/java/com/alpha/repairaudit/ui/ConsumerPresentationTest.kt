package com.alpha.repairaudit.ui

import androidx.compose.material3.Surface
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alpha.repairaudit.ui.theme.RepairAuditTheme
import com.alpha.repairaudit.ui.welcome.WelcomeContent
import com.alpha.repairaudit.ui.welcome.WelcomeUiState
import com.alpha.repairaudit.ui.components.RepairGuide
import com.alpha.repairaudit.ui.components.ReviewSection
import androidx.compose.material3.Text
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConsumerPresentationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun firstLaunchOffersSetupWithoutTechnicalLimitations() {
        var clicked = false
        compose.setContent { RepairAuditTheme { Surface {
            WelcomeContent(WelcomeUiState(), { clicked = true }, {})
        } } }
        compose.onNodeWithText("Repair Audit").assertIsDisplayed()
        compose.onNodeWithText("Start Setup").assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(clicked) }
        compose.onNodeWithText("Scope & Honest Boundaries").assertDoesNotExist()
    }

    @Test fun tutorialCoversBeforeDuringAndAfterAndKeepsBackAvailable() {
        var completed = false
        compose.setContent { RepairAuditTheme { Surface { RepairGuide({}, { completed = true }) } } }
        compose.onNodeWithText("Choose what to check").assertIsDisplayed()
        compose.onNodeWithText("Next").performScrollTo().performClick()
        compose.onNodeWithText("Before you hand over your phone").assertIsDisplayed()
        compose.onNodeWithText("Next").performScrollTo().performClick()
        compose.onNodeWithText("While your phone is being repaired").assertIsDisplayed()
        compose.onNodeWithText("Next").performScrollTo().performClick()
        compose.onNodeWithText("When your phone comes back").assertIsDisplayed()
        compose.onNodeWithText("Back").assertExists()
        compose.onNodeWithText("Continue setup").performScrollTo().performClick()
        compose.runOnIdle { assertTrue(completed) }
    }

    @Test fun mediaAccessDoesNotShowTechnicalDetailsOrDiagnostics() {
        compose.setContent { RepairAuditTheme { Surface {
            com.alpha.repairaudit.monitoring.files.ui.MediaStorePickerContent(
                uiState = com.alpha.repairaudit.monitoring.files.ui.MediaStoreUiState(
                    permissionOutcome = com.alpha.repairaudit.ui.permissions.StoragePermissionOutcome.DENIED,
                    permissionGuidanceMessage = "Internal permission details"
                ),
                onRefreshAccess = {},
                onScanCategory = {},
                onRunEdgeCases = {},
                onLaunchPhotoPicker = {},
                onRequestPermissions = {},
                onDismissMessage = {}
            )
        } } }
        compose.onNodeWithText("Allow access").assertExists()
        compose.onNodeWithText("Internal permission details").assertDoesNotExist()
        compose.onNodeWithText("MediaStore", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Advanced diagnostics").assertDoesNotExist()
        compose.onNodeWithText("Run Self-Test").assertDoesNotExist()
    }

    @Test fun settingsGroupsKeepExistingActionsReachable() {
        val actions = mutableListOf<String>()
        compose.setContent { RepairAuditTheme { Surface {
            com.alpha.repairaudit.ui.navigation.SettingsDestinationScreen(
                hasConfiguredAuth = true,
                backgroundLockTimeoutMillis = 0L,
                onSelectBackgroundLockTimeout = { actions.add("timeout") },
                onOpenPinSetup = { actions.add("pin") },
                onOpenCredentialReset = { actions.add("reset") },
                onOpenStandbySettings = { actions.add("background-settings") },
                onOpenStandbyStatus = { actions.add("background-status") },
                onOpenSafFolders = { actions.add("folders") },
                onOpenMediaStoreAccess = { actions.add("media") },
                onOpenUsageAccess = { actions.add("usage") },
                onOpenPermissionReadiness = { actions.add("access") },
                onOpenCapabilities = { actions.add("limits") },
                onReplayWelcome = { actions.add("guide") },
                onLockApp = { actions.add("lock") },
                onOpenMonitoringHealth = { actions.add("health") }
            )
        } } }
        listOf("Choose folders", "Choose photos, videos and audio",
            "Allow app activity checks", "Review access").forEach {
            compose.onNodeWithText(it).performScrollTo().performClick()
        }
        compose.onNodeWithText("Files and access").performScrollTo().performClick()
        compose.onNodeWithText("Background checks", substring = false).performScrollTo().performClick()
        listOf("Manage background checks", "View recent checks", "Review interruptions").forEach {
            compose.onNodeWithText(it).performScrollTo().performClick()
        }
        compose.onNodeWithText("Background checks", substring = false).performScrollTo().performClick()
        compose.onNodeWithText("Help and setup").performScrollTo().performClick()
        listOf("What the app can check", "Open setup guide").forEach {
            compose.onNodeWithText(it).performScrollTo().performClick()
        }
        compose.onNodeWithText("App lock · PIN set").performScrollTo().performClick()
        listOf("Change or reset PIN", "Lock app now").forEach {
            compose.onNodeWithText(it).performScrollTo().performClick()
        }
        compose.runOnIdle {
            assertEquals(listOf("folders", "media", "usage", "access", "background-settings",
                "background-status", "health", "limits", "guide", "reset", "lock"), actions)
        }
    }

    @Test fun expandableInformationDoesNotRevealTechnicalDetails() {
        compose.setContent { RepairAuditTheme { Surface {
            ReviewSection("More information") {
                Text(com.alpha.repairaudit.ui.components.consumerCopy(
                    "Session ID: 8f32ab91 SHA-256 package com.example.internal"
                ))
            }
        } } }
        compose.onNodeWithText("More information").performClick()
        compose.onNodeWithText("Session ID", substring = true).assertDoesNotExist()
        compose.onNodeWithText("SHA-256", substring = true).assertDoesNotExist()
        compose.onNodeWithText("com.example.internal", substring = true).assertDoesNotExist()
    }
}
