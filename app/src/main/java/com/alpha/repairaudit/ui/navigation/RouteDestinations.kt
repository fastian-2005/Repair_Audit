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
            text = if (isSetup) "Configure Owner Authentication" else "Owner Verification Required",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = if (isSetup) {
                "Protect repair baselines, session controls, and audit reports from unauthorized changes while the device is unlocked."
            } else {
                "Verify owner identity to access repair session controls, timelines, and audit reports."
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
                    text = "This route hosts the owner PIN/biometric verification flow before entering the authenticated Dashboard.",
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
            Text(if (isSetup) "Save Auth Setup & Enter Dashboard" else "Unlock & Enter Dashboard")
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
            text = "Audit Dashboard",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Manage storage monitoring scope, verify Usage Access, configure Lightweight Standby, launch repair sessions, and review coverage reports.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        RouteActionCard(
            title = "Start Full Repair Session",
            description = "Inspect selected monitoring scope, required permissions, and setup rules, then capture a baseline scan.",
            actionLabel = "Full Session Setup",
            onClick = onOpenFullSessionSetup
        )

        RouteActionCard(
            title = "Lightweight Standby Status",
            description = "View enabled/paused/disabled status, latest successful collection time, actual WorkManager delays, and recorded gaps.",
            actionLabel = "View Standby Status",
            onClick = onOpenStandbyStatus
        )

        OutlinedButton(
            onClick = onOpenStandbySettings,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text("Standby Settings (Enable / Pause / Disable)")
        }

        RouteActionCard(
            title = "Permission Readiness",
            description = "Inspect all required permissions and capabilities, see what is available, restricted, or unavailable, and resolve gaps.",
            actionLabel = "Check Readiness",
            onClick = onOpenPermissionReadiness
        )

        RouteActionCard(
            title = "Pre-Repair Handover Checklist",
            description = "Verify readiness, monitoring scope, standby/session status, and save your baseline receipt externally before technician handover.",
            actionLabel = "Open Checklist",
            onClick = onOpenPreRepairChecklist
        )

        RouteActionCard(
            title = "SAF Monitored Folders",
            description = "Manage persistent Storage Access Framework folder permissions, verify usability, and run folder enumerations.",
            actionLabel = "Open SAF Folders",
            onClick = onOpenSafFolders
        )

        RouteActionCard(
            title = "MediaStore & Photo Picker",
            description = "Configure selected media scope, handle full/limited/denied permissions, and inspect Photo Picker URI lifetimes.",
            actionLabel = "Open MediaStore Scope",
            onClick = onOpenMediaStoreAccess
        )

        RouteActionCard(
            title = "Usage Access Guidance",
            description = "Check Usage Access status and open Android settings so supported app-activity transitions can be collected.",
            actionLabel = "Check Usage Access",
            onClick = onOpenUsageAccess
        )

        OutlinedButton(
            onClick = onOpenCapabilities,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text("Review Capabilities & Limitations")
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
                Text("Sessions")
            }
            OutlinedButton(
                onClick = onOpenTimeline,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Timeline")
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
            text = "Activity Timeline",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = if (sessionId.isNullOrBlank()) {
                "Displays chronological foreground app events, screen/keyguard state changes, and USB observation signals."
            } else {
                "Filtered timeline for session: $sessionId"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = "USB signals indicate attachment/charging/transfer-capability state only; exact files transferred over USB/MTP cannot be identified.",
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
            text = "Audit Reports",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = if (sessionId.isNullOrBlank()) {
                "Compare baseline vs. final file inventories within selected scope, inspect evidence gaps, and verify report coverage (FULL or PARTIAL)."
            } else {
                "Report summary for session: $sessionId"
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
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "Settings",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Manage monitoring scope, Usage Access permissions, WorkManager lightweight standby preferences, and owner access controls.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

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
                    text = "Owner Security & App Lock",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Owner PIN: ${if (hasConfiguredAuth) "Configured" else "Not Configured"}",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "Background monitoring (WorkManager standby and active repair sessions) runs independently of UI lock state.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (hasConfiguredAuth) {
                    Text(
                        text = "Auto-Lock After Leaving App",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    AppLockTimeout.entries.forEach { option ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectBackgroundLockTimeout(option.timeoutMillis) }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            RadioButton(
                                selected = selectedTimeout == option,
                                onClick = { onSelectBackgroundLockTimeout(option.timeoutMillis) }
                            )
                            Text(
                                text = option.label,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = onOpenCredentialReset,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Change or Reset Owner PIN")
                    }

                    Button(
                        onClick = onLockApp,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Lock Session Now")
                    }
                } else {
                    Button(
                        onClick = onOpenPinSetup,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Set Up Owner PIN")
                    }
                }
            }
        }

        RouteActionCard(
            title = "Lightweight Standby Mode",
            description = "Enable, pause, or disable periodic WorkManager standby and inspect collection delays and monitoring gaps.",
            actionLabel = "Standby Settings",
            onClick = onOpenStandbySettings
        )

        OutlinedButton(
            onClick = onOpenStandbyStatus,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text("View Standby Status & Delays")
        }

        RouteActionCard(
            title = "Monitored Storage Scope",
            description = "Update SAF folder permissions or verify previously selected folders remain usable.",
            actionLabel = "Manage SAF Folders",
            onClick = onOpenSafFolders
        )

        OutlinedButton(
            onClick = onOpenPermissionReadiness,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text("Permission Readiness Check")
        }

        if (onOpenMonitoringHealth != null) {
            OutlinedButton(
                onClick = onOpenMonitoringHealth,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Monitoring Health & Gaps")
            }
        }

        OutlinedButton(
            onClick = onOpenMediaStoreAccess,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text("Manage MediaStore & Photo Picker Access")
        }

        OutlinedButton(
            onClick = onOpenUsageAccess,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text("Usage Access Permission & Guidance")
        }

        OutlinedButton(
            onClick = onOpenCapabilities,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text("Capabilities & Limitations")
        }

        OutlinedButton(
            onClick = onReplayWelcome,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text("Open Welcome & Onboarding Guide")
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
