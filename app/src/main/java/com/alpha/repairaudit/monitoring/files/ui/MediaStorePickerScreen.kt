package com.alpha.repairaudit.monitoring.files.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.monitoring.files.edgecase.EdgeCaseReport
import com.alpha.repairaudit.monitoring.files.edgecase.EdgeCaseTestStatus
import com.alpha.repairaudit.monitoring.files.mediastore.MediaCategory
import com.alpha.repairaudit.monitoring.files.mediastore.MediaCategoryAccess
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreItem
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreScanResult
import com.alpha.repairaudit.monitoring.files.mediastore.PermissionAccessLevel
import com.alpha.repairaudit.monitoring.files.mediastore.UriAccessLifetime
import com.alpha.repairaudit.ui.auth.LocalExternalSystemFlowNotifier
import com.alpha.repairaudit.ui.permissions.StoragePermissionController
import com.alpha.repairaudit.ui.permissions.StoragePermissionOutcome
import com.alpha.repairaudit.ui.theme.RepairAuditTheme

/**
 * Stateful entry composable for MediaStore Access & Simulated Self-Test Screen.
 */
@Composable
fun MediaStorePickerScreen(
    viewModel: MediaStorePickerViewModel,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val notifyExternalFlow = LocalExternalSystemFlowNotifier.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshCategoryAccess()
                viewModel.refreshPickedUrisAccess(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            viewModel.processPickedUris(uris, context)
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grantResults ->
        val activity = context.findActivity()
        val rationaleMap = grantResults.keys.associateWith { perm ->
            activity?.let { ActivityCompat.shouldShowRequestPermissionRationale(it, perm) } ?: true
        }
        viewModel.onPermissionRequestResult(
            grantResults = grantResults,
            shouldShowRationale = rationaleMap
        )
    }

    val requestScopePermissions = {
        val plan = viewModel.getPermissionsForSelectedScope()
        if (plan.permissionsToRequest.isEmpty()) {
            viewModel.onEmptyScopePermissionRequest()
        } else {
            notifyExternalFlow()
            permissionLauncher.launch(plan.permissionsToRequest.toTypedArray())
        }
    }

    MediaStorePickerContent(
        uiState = uiState,
        onRefreshAccess = { viewModel.refreshCategoryAccess() },
        onScanCategory = { category -> viewModel.scanCategory(category) },
        onToggleScopeCategory = { category -> viewModel.toggleScopeCategory(category) },
        onRunEdgeCases = { viewModel.runEdgeCaseDiagnostics() },
        onLaunchPhotoPicker = {
            notifyExternalFlow()
            photoPickerLauncher.launch(
                PickVisualMediaRequest(
                    ActivityResultContracts.PickVisualMedia.ImageAndVideo
                )
            )
        },
        onRequestPermissions = requestScopePermissions,
        onOpenAppSettings = {
            notifyExternalFlow()
            runCatching {
                context.startActivity(StoragePermissionController.buildAppSettingsIntent(context))
            }
        },
        onDismissMessage = { viewModel.clearMessage() },
        modifier = modifier
    )
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Stateless UI content for MediaStore permissions inspection, scope-based permission requests,
 * category scanning, system photo picker scoped selection, and simulated self-test verification.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaStorePickerContent(
    uiState: MediaStoreUiState,
    onRefreshAccess: () -> Unit,
    onScanCategory: (MediaCategory) -> Unit,
    onRunEdgeCases: () -> Unit,
    onLaunchPhotoPicker: () -> Unit,
    onRequestPermissions: () -> Unit,
    onDismissMessage: () -> Unit,
    modifier: Modifier = Modifier,
    onToggleScopeCategory: (MediaCategory) -> Unit = {},
    onOpenAppSettings: () -> Unit = {}
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("MediaStore & Self-Test") },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                ),
                actions = {
                    TextButton(onClick = onRefreshAccess) {
                        Text(
                            text = "Refresh",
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
                        text = "MediaStore & Android 14+ Partial Access (B1.7, B1.8)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Detects Full, Partial (User-Selected), and Denied media permissions across Images, Video, and Audio. Use System Photo Picker for scoped selections without broad permissions, or use the SAF Folder Picker for non-media folders and Downloads.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Selected monitoring scope toggles (B4.2)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Selected Monitoring Scope (B4.2)",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MediaCategory.entries.forEach { category ->
                        val selected = category in uiState.selectedScopeCategories
                        FilterChip(
                            selected = selected,
                            onClick = { onToggleScopeCategory(category) },
                            label = { Text(category.name) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // Action row: Request permissions for selected scope & System Photo Picker
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onRequestPermissions,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text("Request Scope Access", fontSize = 13.sp)
                }
                OutlinedButton(
                    onClick = onLaunchPhotoPicker,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text("System Photo Picker", fontSize = 13.sp)
                }
            }

            // Permission outcome banner (GRANTED / LIMITED / DENIED / PERMANENTLY_DENIED)
            uiState.permissionOutcome?.let { outcome ->
                if (outcome != StoragePermissionOutcome.GRANTED) {
                    val (cardColor, textColor, badgeLabel) = when (outcome) {
                        StoragePermissionOutcome.LIMITED -> Triple(
                            MaterialTheme.colorScheme.tertiaryContainer,
                            MaterialTheme.colorScheme.onTertiaryContainer,
                            "LIMITED ACCESS"
                        )
                        StoragePermissionOutcome.PERMANENTLY_DENIED -> Triple(
                            MaterialTheme.colorScheme.errorContainer,
                            MaterialTheme.colorScheme.onErrorContainer,
                            "SETTINGS REQUIRED"
                        )
                        StoragePermissionOutcome.DENIED -> Triple(
                            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f),
                            MaterialTheme.colorScheme.onErrorContainer,
                            "PERMISSION DENIED"
                        )
                        StoragePermissionOutcome.NO_SCOPE_SELECTED -> Triple(
                            MaterialTheme.colorScheme.surfaceVariant,
                            MaterialTheme.colorScheme.onSurfaceVariant,
                            "NO SCOPE SELECTED"
                        )
                        StoragePermissionOutcome.GRANTED -> Triple(
                            MaterialTheme.colorScheme.primaryContainer,
                            MaterialTheme.colorScheme.onPrimaryContainer,
                            "GRANTED"
                        )
                    }

                    Card(
                        colors = CardDefaults.cardColors(containerColor = cardColor),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Scope Permission Status: $badgeLabel",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = textColor
                            )
                            uiState.permissionGuidanceMessage?.let { guidance ->
                                Text(
                                    text = guidance,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = textColor
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (uiState.shouldOfferSelectMoreVisualMedia) {
                                    OutlinedButton(
                                        onClick = onRequestPermissions,
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text("Select More Media", fontSize = 12.sp)
                                    }
                                }
                                if (uiState.shouldOfferAppSettings) {
                                    Button(
                                        onClick = onOpenAppSettings,
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text("Open App Settings", fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Status message banner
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

            // MediaStore Categories List
            Text(
                text = "Media Categories & Permissions",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MediaCategory.entries.forEach { category ->
                    val access = uiState.categoryAccessMap[category]
                    CategoryChipCard(
                        category = category,
                        access = access,
                        isSelected = uiState.selectedCategory == category,
                        isScanning = uiState.isScanning && uiState.selectedCategory == category,
                        onClick = { onScanCategory(category) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Simulated Self-Test Action Card
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Simulated Self-Test (7 Scenarios)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                        Text(
                            text = "Runs an in-memory simulated self-test of large streams, deep nesting, offline cloud errors, I/O errors, permission denial, missing folders, and null streams.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                    Button(
                        onClick = onRunEdgeCases,
                        enabled = !uiState.isRunningEdgeCases,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(if (uiState.isRunningEdgeCases) "Running..." else "Run Self-Test")
                    }
                }
            }

            // Render Simulated Self-Test Summary if available
            uiState.edgeCaseReport?.let { report ->
                EdgeCaseReportCard(report = report)
            }

            // Render Category Scan Results Item List (or Photo Picker picked results)
            val activeScanResult = uiState.pickedUrisScanResult ?: uiState.scanResult
            if (activeScanResult != null) {
                val sectionTitle = if (activeScanResult.isPhotoPickerSelection) {
                    "Photo Picker Selections (${activeScanResult.items.size} items — scoped picker access)"
                } else {
                    "MediaStore Collection: ${activeScanResult.category?.name ?: "UNKNOWN"} (${activeScanResult.items.size} items)"
                }
                Text(
                    text = sectionTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )

                if (activeScanResult.isPhotoPickerSelection) {
                    val persistableCount = activeScanResult.items.count { it.accessLifetime == UriAccessLifetime.PERSISTABLE }
                    val temporaryCount = activeScanResult.items.count { it.accessLifetime == UriAccessLifetime.TEMPORARY }
                    val expiredCount = activeScanResult.items.count { it.accessLifetime == UriAccessLifetime.EXPIRED }
                    val unavailableCount = activeScanResult.items.count { it.accessLifetime == UriAccessLifetime.UNAVAILABLE }
                    Text(
                        text = "Separate from MediaStore permissions • Persistable: $persistableCount, Temporary (session-only): $temporaryCount, Expired/Revoked: $expiredCount, Unavailable/Offline: $unavailableCount",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }

                if (activeScanResult.isTruncated || activeScanResult.errors.isNotEmpty()) {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f)
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            if (activeScanResult.isTruncated) {
                                Text(
                                    text = "Partial result: query was truncated at limit; additional items exist.",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                            activeScanResult.errors.firstOrNull()?.let { firstErr ->
                                Text(
                                    text = firstErr,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    }
                }

                if (activeScanResult.items.isEmpty()) {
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
                        Text(
                            text = if (activeScanResult.errors.isNotEmpty()) {
                                "Collection query failed; see notice above."
                            } else {
                                "No accessible items found."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(activeScanResult.items, key = { it.documentUri }) { item ->
                            MediaStoreItemCard(item = item)
                        }
                    }
                }
            } else {
                Spacer(modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
fun CategoryChipCard(
    category: MediaCategory,
    access: MediaCategoryAccess?,
    isSelected: Boolean,
    isScanning: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val level = access?.accessLevel ?: PermissionAccessLevel.UNSUPPORTED

    val badgeColor = when (level) {
        PermissionAccessLevel.FULL -> MaterialTheme.colorScheme.primaryContainer
        PermissionAccessLevel.PARTIAL -> MaterialTheme.colorScheme.tertiaryContainer
        PermissionAccessLevel.DENIED -> MaterialTheme.colorScheme.errorContainer
        PermissionAccessLevel.UNSUPPORTED -> MaterialTheme.colorScheme.surfaceContainerHigh
    }

    val textColor = when (level) {
        PermissionAccessLevel.FULL -> MaterialTheme.colorScheme.onPrimaryContainer
        PermissionAccessLevel.PARTIAL -> MaterialTheme.colorScheme.onTertiaryContainer
        PermissionAccessLevel.DENIED -> MaterialTheme.colorScheme.onErrorContainer
        PermissionAccessLevel.UNSUPPORTED -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = category.name,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
            Surface(
                color = badgeColor,
                shape = RoundedCornerShape(4.dp)
            ) {
                Text(
                    text = level.name,
                    style = MaterialTheme.typography.labelSmall,
                    color = textColor,
                    fontSize = 10.sp,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                )
            }
            if (isScanning) {
                Text("Scan...", fontSize = 10.sp, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
fun EdgeCaseReportCard(
    report: EdgeCaseReport,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (report.isResilientNoCrashes) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
            } else {
                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f)
            }
        )
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "Simulated Self-Test Report: ${report.passedCount}/${report.totalCases} Scenarios Passed",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            report.results.forEach { res ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${res.edgeCaseType.name}:",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    Surface(
                        color = if (res.status == EdgeCaseTestStatus.PASSED) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(4.dp)
                    ) {
                        Text(
                            text = res.status.name,
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 10.sp,
                            color = if (res.status == EdgeCaseTestStatus.PASSED) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun MediaStoreItemCard(
    item: MediaStoreItem,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = item.displayName ?: item.mediaId?.let { "ID: $it" } ?: "Unnamed item",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                if (item.isTrashed == true) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(4.dp)
                    ) {
                        Text(
                            text = "TRASHED",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            fontSize = 10.sp,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                        )
                    }
                }
            }

            Text(
                text = "Category: ${item.category?.name ?: "UNKNOWN"} | MIME: ${item.mimeType ?: "unknown"} | Size: ${item.sizeBytes?.let { "$it B" } ?: "unknown"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline
            )

            item.accessLifetime?.let { lifetime ->
                val (label, bgColor, fgColor) = when (lifetime) {
                    UriAccessLifetime.PERSISTABLE -> Triple(
                        "PERSISTABLE GRANT",
                        MaterialTheme.colorScheme.primaryContainer,
                        MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    UriAccessLifetime.TEMPORARY -> Triple(
                        "TEMPORARY (May expire on restart)",
                        MaterialTheme.colorScheme.tertiaryContainer,
                        MaterialTheme.colorScheme.onTertiaryContainer
                    )
                    UriAccessLifetime.EXPIRED -> Triple(
                        "EXPIRED / REVOKED",
                        MaterialTheme.colorScheme.errorContainer,
                        MaterialTheme.colorScheme.onErrorContainer
                    )
                    UriAccessLifetime.UNAVAILABLE -> {
                        val unavailableLabel = when (item.accessStatus) {
                            FileAccessStatus.CLOUD_ITEM_OFFLINE -> "UNAVAILABLE (Cloud offline)"
                            FileAccessStatus.READ_ERROR -> "UNAVAILABLE (Temporary I/O error)"
                            FileAccessStatus.PROVIDER_UNAVAILABLE -> "UNAVAILABLE (Provider offline)"
                            else -> "UNAVAILABLE / UNKNOWN"
                        }
                        Triple(
                            unavailableLabel,
                            MaterialTheme.colorScheme.surfaceContainerHighest,
                            MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Surface(
                    color = bgColor,
                    shape = RoundedCornerShape(4.dp)
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 10.sp,
                        color = fgColor,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "SHA-256: ${item.sha256?.take(16) ?: "null"}...",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = if (item.hashStatus == FileHashStatus.SUCCESS) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                )
                Surface(
                    color = if (item.hashStatus == FileHashStatus.SUCCESS) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(4.dp)
                ) {
                    Text(
                        text = item.hashStatus.name,
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 10.sp,
                        color = if (item.hashStatus == FileHashStatus.SUCCESS) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
fun MediaStorePickerContentPreview() {
    RepairAuditTheme {
        MediaStorePickerContent(
            uiState = MediaStoreUiState(
                categoryAccessMap = mapOf(
                    MediaCategory.IMAGES to MediaCategoryAccess(MediaCategory.IMAGES, PermissionAccessLevel.FULL, emptyList(), emptyList()),
                    MediaCategory.VIDEO to MediaCategoryAccess(MediaCategory.VIDEO, PermissionAccessLevel.PARTIAL, emptyList(), emptyList()),
                    MediaCategory.AUDIO to MediaCategoryAccess(MediaCategory.AUDIO, PermissionAccessLevel.DENIED, emptyList(), emptyList())
                ),
                scanResult = MediaStoreScanResult(
                    category = MediaCategory.IMAGES,
                    accessLevel = PermissionAccessLevel.FULL,
                    totalItemsCount = 1,
                    hashedItemsCount = 1,
                    failedItemsCount = 0,
                    items = listOf(
                        MediaStoreItem(
                            documentUri = "content://media/external/images/media/1",
                            mediaId = "1",
                            displayName = "IMG_20261128.jpg",
                            mimeType = "image/jpeg",
                            sizeBytes = 2048576,
                            dateModifiedEpochMillis = 1700000000000L,
                            category = MediaCategory.IMAGES,
                            sha256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                            hashStatus = FileHashStatus.SUCCESS,
                            accessStatus = FileAccessStatus.READABLE
                        )
                    )
                )
            ),
            onRefreshAccess = {},
            onScanCategory = {},
            onRunEdgeCases = {},
            onLaunchPhotoPicker = {},
            onRequestPermissions = {},
            onDismissMessage = {}
        )
    }
}
