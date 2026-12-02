package com.alpha.repairaudit.ui.permissions

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import com.alpha.repairaudit.core.model.CapabilityId
import com.alpha.repairaudit.core.model.CapabilityStatus
import com.alpha.repairaudit.ui.auth.LocalExternalSystemFlowNotifier
import com.alpha.repairaudit.ui.theme.RepairAuditTheme

/**
 * Stateful Permission Readiness screen (B4.5).
 * Automatically refreshes readiness when returning from Android Settings or pickers.
 */
@Composable
fun PermissionReadinessScreen(
    viewModel: PermissionReadinessViewModel,
    onOpenUsageAccess: () -> Unit,
    onOpenMediaStoreScope: () -> Unit,
    onOpenSafFolders: () -> Unit,
    onOpenPreRepairChecklist: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val notifyExternalFlow = LocalExternalSystemFlowNotifier.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshReadiness()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.onNotificationPermissionResult(granted)
    }

    PermissionReadinessContent(
        uiState = uiState,
        onRefreshClick = { viewModel.refreshReadiness() },
        onResolveAction = { action ->
            when (action) {
                PermissionResolutionAction.OPEN_USAGE_ACCESS -> onOpenUsageAccess()
                PermissionResolutionAction.OPEN_MEDIASTORE_SCOPE -> onOpenMediaStoreScope()
                PermissionResolutionAction.OPEN_SAF_FOLDERS -> onOpenSafFolders()
                PermissionResolutionAction.REQUEST_NOTIFICATIONS -> {
                    notifyExternalFlow()
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        runCatching {
                            context.startActivity(StoragePermissionController.buildAppSettingsIntent(context))
                        }.onFailure {
                            viewModel.onResolutionLaunchFailed("Unable to open notification settings.")
                        }
                    }
                }
                PermissionResolutionAction.OPEN_BATTERY_SETTINGS -> {
                    notifyExternalFlow()
                    runCatching {
                        context.startActivity(
                            PermissionStatusChecker.buildBatteryOptimizationSettingsIntent(context)
                        )
                    }.onFailure {
                        viewModel.onResolutionLaunchFailed("Unable to open battery optimization settings.")
                    }
                }
                PermissionResolutionAction.OPEN_APP_SETTINGS -> {
                    notifyExternalFlow()
                    runCatching {
                        context.startActivity(StoragePermissionController.buildAppSettingsIntent(context))
                    }.onFailure {
                        viewModel.onResolutionLaunchFailed("Unable to open application settings.")
                    }
                }
                PermissionResolutionAction.NONE -> Unit
            }
        },
        onOpenPreRepairChecklist = onOpenPreRepairChecklist,
        onDismissMessage = { viewModel.clearMessage() },
        modifier = modifier
    )
}

/**
 * Stateless Permission Readiness UI grouping capabilities into Available, Restricted,
 * Missing/Denied, and Unsupported/Unavailable sections with direct resolution actions.
 */
@Composable
fun PermissionReadinessContent(
    uiState: PermissionReadinessUiState,
    onRefreshClick: () -> Unit,
    onResolveAction: (PermissionResolutionAction) -> Unit,
    onOpenPreRepairChecklist: () -> Unit,
    onDismissMessage: () -> Unit,
    modifier: Modifier = Modifier
) {
    val (bannerColor, bannerTextColor, bannerTitle, bannerSummary) = when (uiState.readinessLevel) {
        ReadinessLevel.READY_FULL -> ReadinessBannerStyle(
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
            "Ready to start",
            "Your selected checks have the access they need."
        )
        ReadinessLevel.READY_WITH_RESTRICTIONS -> ReadinessBannerStyle(
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer,
            "Some checks are limited",
            "Review the limited checks below so you know what may be missed."
        )
        ReadinessLevel.ACTION_REQUIRED -> ReadinessBannerStyle(
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
            "Access needed",
            "Review the checks below. Choose what you want to allow before starting a repair."
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = bannerColor,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = bannerTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = bannerTextColor
                )
                Text(
                    text = bannerSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = bannerTextColor
                )
                Text(
                    text = "Ready: ${uiState.availableItems.size} • Limited: ${uiState.restrictedItems.size} • Needs access: ${uiState.deniedItems.size} • Could not check: ${uiState.unavailableOrUnsupportedItems.size}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = bannerTextColor
                )
            }
        }

        if (uiState.isChecking) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        if (!uiState.statusMessage.isNullOrBlank()) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = com.alpha.repairaudit.ui.components.consumerCopy(uiState.statusMessage),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onDismissMessage) {
                        Text("Dismiss")
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onRefreshClick,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Re-check All")
            }
            Button(
                onClick = onOpenPreRepairChecklist,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.FactCheck,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Checklist")
            }
        }

        if (uiState.deniedItems.isNotEmpty()) {
            ReadinessSectionHeader("Access to review")
            uiState.deniedItems.forEach { item ->
                ReadinessItemCard(item = item, onResolveAction = onResolveAction)
            }
        }

        if (uiState.restrictedItems.isNotEmpty()) {
            ReadinessSectionHeader("Limited access")
            uiState.restrictedItems.forEach { item ->
                ReadinessItemCard(item = item, onResolveAction = onResolveAction)
            }
        }

        if (uiState.availableItems.isNotEmpty()) {
            ReadinessSectionHeader("Available")
            uiState.availableItems.forEach { item ->
                ReadinessItemCard(item = item, onResolveAction = onResolveAction)
            }
        }

        if (uiState.unavailableOrUnsupportedItems.isNotEmpty()) {
            ReadinessSectionHeader("Checks not available")
            uiState.unavailableOrUnsupportedItems.forEach { item ->
                ReadinessItemCard(item = item, onResolveAction = onResolveAction)
            }
        }
    }
}

@Composable
private fun ReadinessSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurface
    )
}

@Composable
private fun ReadinessItemCard(
    item: CheckedPermissionItem,
    onResolveAction: (PermissionResolutionAction) -> Unit
) {
    val (chipBg, chipFg, icon) = when (item.status) {
        CapabilityStatus.GRANTED -> Triple(
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
            Icons.Default.CheckCircle
        )
        CapabilityStatus.LIMITED -> Triple(
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer,
            Icons.Default.WarningAmber
        )
        CapabilityStatus.DENIED -> Triple(
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
            Icons.Default.WarningAmber
        )
        CapabilityStatus.UNSUPPORTED,
        CapabilityStatus.UNAVAILABLE -> Triple(
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant,
            Icons.Default.Block
        )
    }

    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = chipFg,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = com.alpha.repairaudit.ui.components.consumerCopy(item.title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Surface(color = chipBg, shape = RoundedCornerShape(6.dp)) {
                    Text(
                        text = com.alpha.repairaudit.ui.components.friendlyStatus(item.status.name),
                        style = MaterialTheme.typography.labelSmall,
                        color = chipFg,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            Text(
                text = when (item.capability) {
                    CapabilityId.USAGE_ACCESS -> if (item.status == CapabilityStatus.GRANTED)
                        "Available app-opening activity can be recorded. Activity inside apps stays private."
                        else "Allow app activity access in phone settings to see which apps are opened. Activity inside apps stays private."
                    CapabilityId.SAF_FOLDER_ACCESS -> "Choose the folders you want checked. Only folders with working access can be compared."
                    CapabilityId.MEDIASTORE_ACCESS -> "Only photos, videos and audio you allow can be checked. Selected-only access may miss other files."
                    CapabilityId.POST_NOTIFICATIONS -> "Shows repair reminders and alerts."
                    CapabilityId.BATTERY_OPTIMIZATION_EXEMPTION -> "Your phone may pause checks to save battery. Review battery settings if checks are being interrupted."
                    CapabilityId.FOREGROUND_SERVICE_START -> "Continuous checks between repairs are not available."
                    CapabilityId.BACKGROUND_EXECUTION -> "Background checks run occasionally. Your phone may delay them."
                    CapabilityId.USB_CONNECTION_OBSERVATION -> "Available cable connections may be recorded. A connection does not confirm that files were copied."
                    CapabilityId.EXPERIMENTAL_USB_MODE -> "Your phone does not tell this app which files were copied through a cable."
                    CapabilityId.PACKAGE_LABEL_LOOKUP -> "Your phone may hide some app names."
                },
                style = MaterialTheme.typography.bodyMedium
            )
            if (item.resolutionAction != PermissionResolutionAction.NONE) {
                val actionLabel = when (item.resolutionAction) {
                    PermissionResolutionAction.OPEN_USAGE_ACCESS -> "Allow app activity checks"
                    PermissionResolutionAction.OPEN_MEDIASTORE_SCOPE -> "Choose media access"
                    PermissionResolutionAction.OPEN_SAF_FOLDERS -> "Choose folders"
                    PermissionResolutionAction.REQUEST_NOTIFICATIONS -> "Allow alerts"
                    PermissionResolutionAction.OPEN_BATTERY_SETTINGS -> "Review battery settings"
                    PermissionResolutionAction.OPEN_APP_SETTINGS -> "Open App Settings"
                    PermissionResolutionAction.NONE -> ""
                }
                OutlinedButton(
                    onClick = { onResolveAction(item.resolutionAction) },
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Text(actionLabel)
                }
            }
        }
    }
}

private data class ReadinessBannerStyle(
    val container: androidx.compose.ui.graphics.Color,
    val content: androidx.compose.ui.graphics.Color,
    val title: String,
    val summary: String
)

@Preview(showBackground = true)
@Composable
private fun PermissionReadinessPreview() {
    RepairAuditTheme {
        PermissionReadinessContent(
            uiState = PermissionReadinessUiState(
                isChecking = false,
                readinessLevel = ReadinessLevel.ACTION_REQUIRED,
                availableItems = listOf(
                    CheckedPermissionItem(
                        capability = CapabilityId.SAF_FOLDER_ACCESS,
                        title = "Folders to check",
                        status = CapabilityStatus.GRANTED,
                        details = "2 selected Folder access folders have usable persisted permissions.",
                        functionalImpact = "Selected folders can be scanned before and after repair.",
                        isCriticalForFullSession = true,
                        resolutionAction = PermissionResolutionAction.NONE,
                        checkedAtEpochMillis = 0L
                    )
                ),
                restrictedItems = listOf(
                    CheckedPermissionItem(
                        capability = CapabilityId.MEDIASTORE_ACCESS,
                        title = "Photos and videos & Photo Access",
                        status = CapabilityStatus.LIMITED,
                        details = "User-selected visual media access granted.",
                        functionalImpact = "Only user-selected media is visible.",
                        isCriticalForFullSession = true,
                        resolutionAction = PermissionResolutionAction.OPEN_MEDIASTORE_SCOPE,
                        checkedAtEpochMillis = 0L
                    )
                ),
                deniedItems = listOf(
                    CheckedPermissionItem(
                        capability = CapabilityId.USAGE_ACCESS,
                        title = "Usage Access (App Activity)",
                        status = CapabilityStatus.DENIED,
                        details = "Usage Access is not granted.",
                        functionalImpact = "Apps opened app transitions unavailable.",
                        isCriticalForFullSession = true,
                        resolutionAction = PermissionResolutionAction.OPEN_USAGE_ACCESS,
                        checkedAtEpochMillis = 0L
                    )
                )
            ),
            onRefreshClick = {},
            onResolveAction = {},
            onOpenPreRepairChecklist = {},
            onDismissMessage = {}
        )
    }
}
