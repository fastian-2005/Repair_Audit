package com.alpha.repairaudit.monitoring.files.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.monitoring.files.EnumeratedFile
import com.alpha.repairaudit.monitoring.files.FolderAccessStatus
import com.alpha.repairaudit.monitoring.files.FolderEnumerationResult
import com.alpha.repairaudit.monitoring.files.MonitoredFolder
import com.alpha.repairaudit.ui.auth.LocalExternalSystemFlowNotifier
import com.alpha.repairaudit.ui.theme.RepairAuditTheme

/**
 * Stateful entry composable for SAF Folder Picker screen.
 */
@Composable
fun SafFolderPickerScreen(
    viewModel: FolderPickerViewModel,
    modifier: Modifier = Modifier
) {
    val monitoredFolders by viewModel.monitoredFolders.collectAsState()
    val uiState by viewModel.uiState.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    val notifyExternalFlow = LocalExternalSystemFlowNotifier.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshAccessStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        viewModel.onFolderSelected(uri)
    }

    SafFolderPickerContent(
        monitoredFolders = monitoredFolders,
        uiState = uiState,
        onPickFolderClick = {
            notifyExternalFlow()
            launcher.launch(null)
        },
        onReGrantTarget = { target ->
            notifyExternalFlow()
            launcher.launch(viewModel.prepareReGrant(target))
        },
        onRefreshAccess = { viewModel.refreshAccessStatus(notifySummary = true) },
        onEnumerateFolder = { target -> viewModel.enumerateFolder(target) },
        onRemoveFolder = { targetId -> viewModel.onRemoveFolder(targetId) },
        onDismissMessage = { viewModel.clearMessage() },
        modifier = modifier
    )
}

/**
 * Stateless UI content for SAF folder picking, persistent permission lifecycle,
 * access verification, and recursive enumeration.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SafFolderPickerContent(
    monitoredFolders: List<MonitoredFolder>,
    uiState: FolderPickerUiState,
    onPickFolderClick: () -> Unit,
    onRefreshAccess: () -> Unit,
    onEnumerateFolder: (ScanTarget) -> Unit,
    onRemoveFolder: (String) -> Unit,
    onDismissMessage: () -> Unit,
    modifier: Modifier = Modifier,
    onReGrantTarget: (ScanTarget) -> Unit = { onPickFolderClick() }
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Monitored Folders (SAF)") },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                ),
                actions = {
                    TextButton(onClick = onRefreshAccess) {
                        Text(
                            text = if (uiState.isCheckingAccess) "Checking..." else "Verify Access",
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            )
        },
        modifier = modifier.fillMaxSize()
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Explanatory guidance card
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "Storage Access Framework (SAF)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Browse storage to select folders to monitor. Persisted URI permissions allow access across reboots while the folder and storage provider remain available. Access checks verify the tree root only; individual subfolders and files are verified during scanning.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Warning banner if any folder has revoked, unavailable, or error access state
            if (uiState.hasRevokedOrUnavailableAccess) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Warning: Monitored Folder Access Issue",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Text(
                            text = "One or more monitored folders have revoked permissions, are unavailable (e.g. deleted, moved, or storage disconnected), or failed verification. Re-select the folder using the button below to re-grant access.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }

            // Primary action button to browse device storage
            Button(
                onClick = onPickFolderClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text("+ Select Folder to Monitor", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }

            // Notification message banner (success / duplicate / error / enumeration summary)
            if (!uiState.message.isNullOrBlank()) {
                val bannerColor = if (uiState.isError) {
                    MaterialTheme.colorScheme.errorContainer
                } else {
                    MaterialTheme.colorScheme.secondaryContainer
                }
                val contentColor = if (uiState.isError) {
                    MaterialTheme.colorScheme.onErrorContainer
                } else {
                    MaterialTheme.colorScheme.onSecondaryContainer
                }

                Card(
                    colors = CardDefaults.cardColors(containerColor = bannerColor),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = uiState.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = contentColor,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onDismissMessage) {
                            Text("Dismiss", color = contentColor, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // Header for Selected Folders with B4.3 usability count
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Monitored Folders (${uiState.usableFoldersCount}/${monitoredFolders.size} usable)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                if (uiState.isCheckingAccess) {
                    Text(
                        text = "Verifying...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
            }

            // List of selected folders or empty state
            if (monitoredFolders.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .background(
                            color = MaterialTheme.colorScheme.surfaceContainerLowest,
                            shape = RoundedCornerShape(12.dp)
                        )
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "No folders selected",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.outline
                        )
                        Text(
                            text = "Tap the button above to browse and select a folder.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(monitoredFolders, key = { it.target.id }) { item ->
                        FolderItemCard(
                            monitoredFolder = item,
                            isEnumerating = uiState.isEnumerating && uiState.enumeratingTargetId == item.target.id,
                            onEnumerateClick = { onEnumerateFolder(item.target) },
                            onReGrantClick = { onReGrantTarget(item.target) },
                            onRemove = { onRemoveFolder(item.target.id) }
                        )
                    }
                }
            }
        }
    }
}

/**
 * Individual card item representing a monitored SAF folder with its runtime access health and enumeration summary.
 */
@Composable
fun FolderItemCard(
    monitoredFolder: MonitoredFolder,
    isEnumerating: Boolean,
    onEnumerateClick: () -> Unit,
    onReGrantClick: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier
) {
    val target = monitoredFolder.target
    val status = monitoredFolder.accessStatus
    val enumSummary = monitoredFolder.enumerationSummary

    val isIssue = status !is FolderAccessStatus.Accessible
    val cardBackground = if (isIssue) {
        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = cardBackground)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = target.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(4.dp)
                    ) {
                        Text(
                            text = "SAF",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (isIssue) {
                        TextButton(onClick = onReGrantClick) {
                            Text(
                                text = "Re-grant",
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    } else {
                        TextButton(
                            onClick = onEnumerateClick,
                            enabled = !isEnumerating
                        ) {
                            Text(
                                text = if (isEnumerating) "Scanning..." else "Enumerate",
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                    TextButton(onClick = onRemove) {
                        Text(
                            text = "Remove",
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            // Access Status Indicator Chip & Description
            when (status) {
                is FolderAccessStatus.Accessible -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(4.dp)
                        ) {
                            Text(
                                text = "ROOT ACCESSIBLE",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Text(
                            text = "Persisted permission present; root accessible. Descendant access is verified during scanning.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                }
                is FolderAccessStatus.PermissionRevoked -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.error,
                            shape = RoundedCornerShape(4.dp)
                        ) {
                            Text(
                                text = "REVOKED",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onError,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Text(
                            text = status.reason,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
                is FolderAccessStatus.TargetUnavailable -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = RoundedCornerShape(4.dp)
                        ) {
                            Text(
                                text = "UNAVAILABLE",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Text(
                            text = "Persisted permission present; root unavailable — ${status.reason}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
                is FolderAccessStatus.Error -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = RoundedCornerShape(4.dp)
                        ) {
                            Text(
                                text = "ERROR",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Text(
                            text = status.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            // Display Enumeration and Hash Summary if available
            if (enumSummary != null) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "Enumerated: ${enumSummary.totalFilesCount} files, ${enumSummary.totalDirectoriesCount} folders (${formatBytes(enumSummary.totalSizeBytes)})",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (monitoredFolder.hashedFilesCount > 0 || monitoredFolder.failedHashFilesCount > 0) {
                            Text(
                                text = "SHA-256 Hashing: ${monitoredFolder.hashedFilesCount} computed" +
                                        if (monitoredFolder.failedHashFilesCount > 0) ", ${monitoredFolder.failedHashFilesCount} unreadable/restricted" else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        if (enumSummary.errors.isNotEmpty()) {
                            Text(
                                text = "Partial scan: ${enumSummary.errors.size} inaccessible descendant/error(s) detected during scanning.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            Text(
                                text = enumSummary.errors.first().reason,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        } else if (enumSummary.isComplete) {
                            Text(
                                text = "All enumerated descendants in this scan were accessible.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.outline
                            )
                        }
                    }
                }
            }

            target.uri?.let { uriStr ->
                Text(
                    text = uriStr,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 2
                )
            }
        }
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val exp = (Math.log(bytes.toDouble()) / Math.log(1024.0)).toInt()
    val pre = "KMGTPE"[exp - 1]
    return String.format("%.1f %sB", bytes / Math.pow(1024.0, exp.toDouble()), pre)
}

@Preview(showBackground = true)
@Composable
fun SafFolderPickerContentEmptyPreview() {
    RepairAuditTheme {
        SafFolderPickerContent(
            monitoredFolders = emptyList(),
            uiState = FolderPickerUiState(),
            onPickFolderClick = {},
            onRefreshAccess = {},
            onEnumerateFolder = {},
            onRemoveFolder = {},
            onDismissMessage = {}
        )
    }
}

@Preview(showBackground = true)
@Composable
fun SafFolderPickerContentPopulatedPreview() {
    RepairAuditTheme {
        SafFolderPickerContent(
            monitoredFolders = listOf(
                MonitoredFolder(
                    target = ScanTarget(
                        id = "saf-1",
                        type = ScanTargetType.SAF_FOLDER,
                        displayName = "Documents",
                        uri = "content://com.android.externalstorage.documents/tree/primary%3ADocuments"
                    ),
                    accessStatus = FolderAccessStatus.Accessible,
                    enumerationSummary = FolderEnumerationResult(
                        rootUri = "content://com.android.externalstorage.documents/tree/primary%3ADocuments",
                        totalFilesCount = 12,
                        totalDirectoriesCount = 3,
                        totalSizeBytes = 1048576,
                        files = listOf(
                            EnumeratedFile(
                                documentUri = "content://test/doc1",
                                documentId = "doc1",
                                displayName = "report.pdf",
                                mimeType = "application/pdf",
                                sizeBytes = 1048576,
                                lastModifiedEpochMillis = 1700000000000L,
                                isDirectory = false,
                                relativePath = "report.pdf"
                            )
                        )
                    )
                ),
                MonitoredFolder(
                    target = ScanTarget(
                        id = "saf-2",
                        type = ScanTargetType.SAF_FOLDER,
                        displayName = "Download",
                        uri = "content://com.android.externalstorage.documents/tree/primary%3ADownload"
                    ),
                    accessStatus = FolderAccessStatus.PermissionRevoked("Permission revoked by user or system")
                )
            ),
            uiState = FolderPickerUiState(
                message = "Folder \"Documents\" added to monitored scope.",
                isError = false,
                hasRevokedOrUnavailableAccess = true
            ),
            onPickFolderClick = {},
            onRefreshAccess = {},
            onEnumerateFolder = {},
            onRemoveFolder = {},
            onDismissMessage = {}
        )
    }
}
