package com.alpha.repairaudit.monitoring.files.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.monitoring.files.edgecase.EdgeCaseReport
import com.alpha.repairaudit.monitoring.files.edgecase.EdgeCaseResult
import com.alpha.repairaudit.monitoring.files.edgecase.EdgeCaseTestStatus
import com.alpha.repairaudit.monitoring.files.edgecase.EdgeCaseType
import com.alpha.repairaudit.monitoring.files.mediastore.MediaCategory
import com.alpha.repairaudit.monitoring.files.mediastore.MediaCategoryAccess
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreItem
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreScanResult
import com.alpha.repairaudit.monitoring.files.mediastore.PermissionAccessLevel
import com.alpha.repairaudit.ui.theme.RepairAuditTheme

/**
 * Stateful entry composable for MediaStore Access & Edge Case Testing Screen.
 */
@Composable
fun MediaStorePickerScreen(
    viewModel: MediaStorePickerViewModel,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsState()

    MediaStorePickerContent(
        uiState = uiState,
        onRefreshAccess = { viewModel.refreshCategoryAccess() },
        onScanCategory = { category -> viewModel.scanCategory(category) },
        onRunEdgeCases = { viewModel.runEdgeCaseDiagnostics() },
        onDismissMessage = { viewModel.clearMessage() },
        modifier = modifier
    )
}

/**
 * Stateless UI content for MediaStore permissions inspection, category scanning,
 * and 7-scenario storage edge case verification.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaStorePickerContent(
    uiState: MediaStoreUiState,
    onRefreshAccess: () -> Unit,
    onScanCategory: (MediaCategory) -> Unit,
    onRunEdgeCases: () -> Unit,
    onDismissMessage: () -> Unit,
    modifier: Modifier = Modifier
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("MediaStore & Edge Cases") },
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
                        text = "MediaStore Collections & Edge Cases (B1.7, B1.8)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Inspects permission levels (Full / Android 14+ Partial), queries shared media collections, streams SHA-256 hashes without loading files into memory, and audits 7 storage edge cases (large files, deep nesting, cloud offline, unreadable streams, revoked permissions, moved folders, unavailable providers).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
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
                MediaCategory.values().forEach { category ->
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

            // Edge Case Test Diagnostics Action Card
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
                            text = "Storage Edge-Case Audit (7 Scenarios)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                        Text(
                            text = "Audits large files, deep nesting, cloud offline, unreadable files, revoked permissions, moved folders & provider crashes.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                    Button(
                        onClick = onRunEdgeCases,
                        enabled = !uiState.isRunningEdgeCases,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(if (uiState.isRunningEdgeCases) "Auditing..." else "Run Suite")
                    }
                }
            }

            // Render Edge Case Diagnostic Suite Summary if available
            uiState.edgeCaseReport?.let { report ->
                EdgeCaseReportCard(report = report)
            }

            // Render Category Scan Results Item List
            val scanResult = uiState.scanResult
            if (scanResult != null) {
                Text(
                    text = "Category Results: ${scanResult.category.name} (${scanResult.items.size} items)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )

                if (scanResult.items.isEmpty()) {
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
                            text = "No accessible items found in ${scanResult.category.name} collection.",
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
                        items(scanResult.items, key = { it.documentUri }) { item ->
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
                text = "Edge Case Audit Report: ${report.passedCount}/${report.totalCases} Scenarios Passed",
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
                    text = item.displayName ?: "ID: ${item.mediaId}",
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
                text = "MIME: ${item.mimeType ?: "unknown"} | Size: ${item.sizeBytes ?: "unknown"} B",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline
            )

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
                    MediaCategory.AUDIO to MediaCategoryAccess(MediaCategory.AUDIO, PermissionAccessLevel.DENIED, emptyList(), emptyList()),
                    MediaCategory.FILES_DOWNLOADS to MediaCategoryAccess(MediaCategory.FILES_DOWNLOADS, PermissionAccessLevel.FULL, emptyList(), emptyList())
                ),
                scanResult = MediaStoreScanResult(
                    category = MediaCategory.IMAGES,
                    accessLevel = PermissionAccessLevel.FULL,
                    totalItemsCount = 2,
                    hashedItemsCount = 2,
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
            onDismissMessage = {}
        )
    }
}
