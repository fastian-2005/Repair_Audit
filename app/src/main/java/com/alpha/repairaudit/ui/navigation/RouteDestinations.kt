package com.alpha.repairaudit.ui.navigation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.alpha.repairaudit.security.pin.AppLockTimeout

/**
 * Owner authentication gate route destination (setup or unlock).
 */
@Composable
fun AuthenticationDestinationScreen(
    mode: AuthMode,
    onAuthSucceeded: (isInitialSetup: Boolean) -> Unit,
    onBackClick: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    val isSetup = mode == AuthMode.SETUP
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = if (isSetup) "Configure Owner Authentication" else "Unlock Repair Audit",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = if (isSetup) {
                "Protect repair starting checks, session controls, and repair reports from unauthorized changes while the device is unlocked."
            } else {
                "Verify owner identity to access repair session controls, timelines, and repair reports."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Authentication Gate Ready",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "This route hosts the owner PIN/biometric verification flow before entering the authenticated Home.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Button(
            onClick = { onAuthSucceeded(isSetup) },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text(if (isSetup) "Save Auth Setup & Enter Home" else "Unlock & Enter Home")
        }

        if (onBackClick != null) {
            TextButton(
                onClick = onBackClick,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Back")
            }
        }
    }
}

/**
 * Main authenticated Dashboard destination linking monitoring setup and core audit workflows.
 */
@Composable
fun DashboardDestinationScreen(
    onOpenRepairSessions: () -> Unit,
    onOpenFullSessionSetup: () -> Unit,
    onOpenStandbyStatus: () -> Unit,
    onOpenStandbySettings: () -> Unit,
    onOpenTimeline: () -> Unit,
    onOpenReports: () -> Unit,
    onOpenSafFolders: () -> Unit,
    onOpenMediaStoreAccess: () -> Unit,
    onOpenUsageAccess: () -> Unit,
    onOpenPermissionReadiness: () -> Unit,
    onOpenPreRepairChecklist: () -> Unit,
    onOpenCapabilities: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "Your phone",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Choose what to check, set up background checks, start a repair check, and review the results.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        RouteActionCard(
            title = "Start a repair check",
            description = "Choose your files and apps, then save a starting record before handing over your phone.",
            actionLabel = "Set up a repair check",
            onClick = onOpenFullSessionSetup
        )

        RouteActionCard(
            title = "Background check status",
            description = "See when background checks last ran and whether anything was missed.",
            actionLabel = "View background checks",
            onClick = onOpenStandbyStatus
        )

        OutlinedButton(
            onClick = onOpenStandbySettings,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text("Background check settings")
        }

        RouteActionCard(
            title = "Review access",
            description = "See which checks are ready and choose what the app may access.",
            actionLabel = "Review access",
            onClick = onOpenPermissionReadiness
        )

        RouteActionCard(
            title = "Before handing over your phone",
            description = "Check your files and access settings before giving your phone to a repairer.",
            actionLabel = "Open checklist",
            onClick = onOpenPreRepairChecklist
        )

        RouteActionCard(
            title = "Folders to check",
            description = "Choose folders that the app can check before and after repair.",
            actionLabel = "Choose folders",
            onClick = onOpenSafFolders
        )

        RouteActionCard(
            title = "Photos, videos and audio",
            description = "Choose which photos, videos and audio the app may check.",
            actionLabel = "Choose media",
            onClick = onOpenMediaStoreAccess
        )

        RouteActionCard(
            title = "App activity",
            description = "Allow the app to list which apps were opened during repair. It cannot see inside those apps.",
            actionLabel = "Allow app activity",
            onClick = onOpenUsageAccess
        )

        OutlinedButton(
            onClick = onOpenCapabilities,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text("What the app can check")
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onOpenRepairSessions,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Repair checks")
            }
            OutlinedButton(
                onClick = onOpenTimeline,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Activity")
            }
            OutlinedButton(
                onClick = onOpenReports,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Reports")
            }
        }
    }
}

/**
 * Chronological timeline route destination (optional [sessionId] filter).
 */
@Composable
fun TimelineDestinationScreen(
    sessionId: String?,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Phone Activity",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = if (sessionId.isNullOrBlank()) {
                "Displays chronological open app app events, screen/phone lock state changes, and USB observation signals."
            } else {
                "Filtered timeline for session: $sessionId"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = "A cable connection does not confirm that files were copied.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * Audit reports route destination (optional [sessionId] filter).
 */
@Composable
fun ReportsDestinationScreen(
    sessionId: String?,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Repair reports",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = if (sessionId.isNullOrBlank()) {
                "See what changed, which apps were opened, and what the app could not check."
            } else {
                "Your repair report"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * Application settings route destination.
 */
@Composable
fun SettingsDestinationScreen(
    hasConfiguredAuth: Boolean,
    backgroundLockTimeoutMillis: Long,
    onSelectBackgroundLockTimeout: (Long) -> Unit,
    onOpenPinSetup: () -> Unit,
    onOpenCredentialReset: () -> Unit,
    onOpenStandbySettings: () -> Unit,
    onOpenStandbyStatus: () -> Unit,
    onOpenSafFolders: () -> Unit,
    onOpenMediaStoreAccess: () -> Unit,
    onOpenUsageAccess: () -> Unit,
    onOpenPermissionReadiness: () -> Unit,
    onOpenCapabilities: () -> Unit,
    onReplayWelcome: () -> Unit,
    onLockApp: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenMonitoringHealth: (() -> Unit)? = null
) {
    val selectedTimeout = AppLockTimeout.fromMillis(backgroundLockTimeoutMillis)
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text("Choose what to check and protect access to your reports.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)

        com.alpha.repairaudit.ui.components.ReviewSection(
            title = if (hasConfiguredAuth) "App lock · PIN set" else "App lock · Set a PIN"
        ) {
            Text("Checks continue when the app is locked.", style = MaterialTheme.typography.bodyMedium)
            if (hasConfiguredAuth) {
                Text("Lock after leaving the app", style = MaterialTheme.typography.titleSmall)
                AppLockTimeout.entries.forEach { option ->
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .clickable { onSelectBackgroundLockTimeout(option.timeoutMillis) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        RadioButton(selected = selectedTimeout == option,
                            onClick = { onSelectBackgroundLockTimeout(option.timeoutMillis) })
                        Text(option.label, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                OutlinedButton(onClick = onOpenCredentialReset, modifier = Modifier.fillMaxWidth()) {
                    Text("Change or reset PIN")
                }
                Button(onClick = onLockApp, modifier = Modifier.fillMaxWidth()) { Text("Lock app now") }
            } else {
                Button(onClick = onOpenPinSetup, modifier = Modifier.fillMaxWidth()) { Text("Set up app PIN") }
            }
        }

        com.alpha.repairaudit.ui.components.ReviewSection(title = "Files and access", initiallyExpanded = true) {
            Text("Choose the folders and media to check before a repair.",
                style = MaterialTheme.typography.bodyMedium)
            Button(onClick = onOpenSafFolders, modifier = Modifier.fillMaxWidth()) { Text("Choose folders") }
            OutlinedButton(onClick = onOpenMediaStoreAccess, modifier = Modifier.fillMaxWidth()) {
                Text("Choose photos, videos and audio")
            }
            OutlinedButton(onClick = onOpenUsageAccess, modifier = Modifier.fillMaxWidth()) {
                Text("Allow app activity checks")
            }
            OutlinedButton(onClick = onOpenPermissionReadiness, modifier = Modifier.fillMaxWidth()) {
                Text("Review access")
            }
        }

        com.alpha.repairaudit.ui.components.ReviewSection(title = "Background checks") {
            Text("Optional checks between repairs. Your phone may delay them.",
                style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = onOpenStandbySettings, modifier = Modifier.fillMaxWidth()) {
                Text("Manage background checks")
            }
            OutlinedButton(onClick = onOpenStandbyStatus, modifier = Modifier.fillMaxWidth()) {
                Text("View recent checks")
            }
            if (onOpenMonitoringHealth != null) {
                OutlinedButton(onClick = onOpenMonitoringHealth, modifier = Modifier.fillMaxWidth()) {
                    Text("Review interruptions")
                }
            }
        }

        com.alpha.repairaudit.ui.components.ReviewSection(title = "Help and setup") {
            OutlinedButton(onClick = onOpenCapabilities, modifier = Modifier.fillMaxWidth()) {
                Text("What the app can check")
            }
            OutlinedButton(onClick = onReplayWelcome, modifier = Modifier.fillMaxWidth()) {
                Text("Open setup guide")
            }
        }
    }
}

@Composable
private fun RouteActionCard(
    title: String,
    description: String,
    actionLabel: String,
    onClick: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(
                onClick = onClick,
                shape = RoundedCornerShape(10.dp)
            ) {
                Text(actionLabel)
            }
        }
    }
}
