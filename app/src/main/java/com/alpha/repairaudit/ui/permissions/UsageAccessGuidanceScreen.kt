package com.alpha.repairaudit.ui.permissions

import android.content.ActivityNotFoundException
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.alpha.repairaudit.ui.auth.LocalExternalSystemFlowNotifier
import com.alpha.repairaudit.ui.theme.RepairAuditTheme

/**
 * Stateful Usage Access Guidance screen (B4.1).
 * Automatically refreshes permission status when the user returns from Android Settings.
 */
@Composable
fun UsageAccessGuidanceScreen(
    viewModel: UsageAccessViewModel,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val notifyExternalFlow = LocalExternalSystemFlowNotifier.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    UsageAccessGuidanceContent(
        uiState = uiState,
        onOpenUsageAccessSettings = {
            try {
                notifyExternalFlow()
                val intent = UsageAccessManager.buildUsageAccessSettingsIntent(context)
                context.startActivity(intent)
            } catch (ex: ActivityNotFoundException) {
                viewModel.onSettingsLaunchFailed(
                    "Could not open phone settings. Find this app in Settings and allow app activity access."
                )
            } catch (ex: Exception) {
                viewModel.onSettingsLaunchFailed(
                    "Could not open phone settings. Find this app in Settings and allow app activity access."
                )
            }
        },
        onRefreshStatus = { viewModel.refreshStatus() },
        onDismissLaunchError = { viewModel.clearLaunchError() },
        modifier = modifier
    )
}

/**
 * Stateless app-activity access guide and shortcut to phone settings.
 */
@Composable
fun UsageAccessGuidanceContent(
    uiState: UsageAccessGuidanceUiState,
    onOpenUsageAccessSettings: () -> Unit,
    onRefreshStatus: () -> Unit,
    onDismissLaunchError: () -> Unit,
    modifier: Modifier = Modifier
) {
    val (statusContainer, statusContent, statusBadge, statusIcon) = when (uiState.status) {
        UsageAccessStatus.GRANTED -> Quadruple(
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
            "Allowed",
            Icons.Default.CheckCircle
        )
        UsageAccessStatus.DENIED -> Quadruple(
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
            "Needs access",
            Icons.Default.WarningAmber
        )
        UsageAccessStatus.UNAVAILABLE -> Quadruple(
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant,
            "Could not check",
            Icons.Default.ErrorOutline
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Live Permission Status Card
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = statusContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = statusIcon,
                        contentDescription = null,
                        tint = statusContent,
                        modifier = Modifier.size(24.dp)
                    )
                    Text(
                        text = "App activity access: $statusBadge",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = statusContent
                    )
                }
                Text(
                    text = when (uiState.status) {
                        UsageAccessStatus.GRANTED -> "The app can list which apps were opened during the repair."
                        UsageAccessStatus.DENIED -> "Allow this so the app can list which apps were opened during the repair."
                        UsageAccessStatus.UNAVAILABLE -> "Your phone could not check this access."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = statusContent
                )
            }
        }

        if (!uiState.settingsLaunchError.isNullOrBlank()) {
            Card(
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Could not open phone settings. Find this app in Settings and allow app activity access.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onDismissLaunchError) {
                        Text("Dismiss", color = MaterialTheme.colorScheme.onErrorContainer)
                    }
                }
            }
        }

        // Explain why app activity access is useful.
        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.History,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Why allow app activity?",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Text(
                    text = "This lets the app list which apps were opened during the repair. It cannot see what happened inside an app.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        // Be clear about what stays private.
        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Text(
                        text = "What stays private",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
                Text(
                    text = "The app cannot see private files inside other apps or tell which files were copied through a cable.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        }

        // Open phone settings or check access again.
        Button(
            onClick = onOpenUsageAccessSettings,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Settings,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = if (uiState.isGranted) {
                    "Manage access in phone settings"
                } else {
                    "Open phone settings"
                }
            )
        }

        OutlinedButton(
            onClick = onRefreshStatus,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Refresh,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text("Check again")
        }
    }
}

private data class Quadruple<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D
)

@Preview(showBackground = true)
@Composable
private fun UsageAccessGuidanceDeniedPreview() {
    RepairAuditTheme {
        UsageAccessGuidanceContent(
            uiState = UsageAccessGuidanceUiState(
                status = UsageAccessStatus.DENIED,
                statusMessage = "Usage Access is not granted yet. Open Android Settings to enable Usage Access for Repair Session Audit."
            ),
            onOpenUsageAccessSettings = {},
            onRefreshStatus = {},
            onDismissLaunchError = {}
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun UsageAccessGuidanceGrantedPreview() {
    RepairAuditTheme {
        UsageAccessGuidanceContent(
            uiState = UsageAccessGuidanceUiState(
                status = UsageAccessStatus.GRANTED,
                statusMessage = "Usage Access is granted. Supported open app app activity can be collected during repair sessions."
            ),
            onOpenUsageAccessSettings = {},
            onRefreshStatus = {},
            onDismissLaunchError = {}
        )
    }
}
