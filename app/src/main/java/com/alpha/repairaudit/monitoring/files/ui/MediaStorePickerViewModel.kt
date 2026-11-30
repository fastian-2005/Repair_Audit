package com.alpha.repairaudit.monitoring.files.ui

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.repository.FileInventoryRepository
import com.alpha.repairaudit.monitoring.files.FileAccessAndHasher
import com.alpha.repairaudit.monitoring.files.ScanConfigurationManager
import com.alpha.repairaudit.monitoring.files.edgecase.EdgeCaseReport
import com.alpha.repairaudit.monitoring.files.edgecase.EdgeCaseTestRunner
import com.alpha.repairaudit.monitoring.files.mediastore.MediaCategory
import com.alpha.repairaudit.monitoring.files.mediastore.MediaCategoryAccess
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreAccessManager
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreItem
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreScanResult
import com.alpha.repairaudit.monitoring.files.mediastore.PermissionAccessLevel
import com.alpha.repairaudit.monitoring.files.mediastore.UriAccessLifetime
import com.alpha.repairaudit.ui.permissions.ScopePermissionPlan
import com.alpha.repairaudit.ui.permissions.StoragePermissionController
import com.alpha.repairaudit.ui.permissions.StoragePermissionOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException
import java.io.InputStream

/**
 * Real metadata queried from a Photo Picker [Uri]. Unavailable fields remain `null`.
 */
data class PickedUriMetadata(
    val displayName: String? = null,
    val mimeType: String? = null,
    val sizeBytes: Long? = null,
    val dateModifiedEpochMillis: Long? = null,
    val mediaId: String? = null
)

/**
 * UI State for the MediaStore Access and Simulated Self-Test screen.
 */
data class MediaStoreUiState(
    val categoryAccessMap: Map<MediaCategory, MediaCategoryAccess> = emptyMap(),
    val selectedScopeCategories: Set<MediaCategory> = MediaCategory.entries.toSet(),
    val selectedCategory: MediaCategory = MediaCategory.IMAGES,
    val scanResult: MediaStoreScanResult? = null,
    val edgeCaseReport: EdgeCaseReport? = null,
    val isScanning: Boolean = false,
    val isRunningEdgeCases: Boolean = false,
    val pickedPickerUris: List<Uri> = emptyList(),
    val pickedUrisScanResult: MediaStoreScanResult? = null,
    val permissionOutcome: StoragePermissionOutcome? = null,
    val permissionGuidanceMessage: String? = null,
    val shouldOfferSelectMoreVisualMedia: Boolean = false,
    val shouldOfferAppSettings: Boolean = false,
    val message: String? = null,
    val isError: Boolean = false
)

/**
 * ViewModel managing MediaStore category access checks, category item scanning with streaming SHA-256,
 * system photo picker scoped selections (with persistable vs temporary lifetime handling),
 * and simulated storage self-testing.
 */
class MediaStorePickerViewModel(
    private val mediaStoreManager: MediaStoreAccessManager,
    private val edgeCaseRunner: EdgeCaseTestRunner = EdgeCaseTestRunner(),
    coroutineScope: CoroutineScope? = null,
    private val fileHasher: FileAccessAndHasher? = null,
    private val inspectPickedUri: ((Uri) -> PickedUriMetadata)? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val tryTakePersistablePermission: ((Uri) -> Boolean)? = null,
    private val isUriReadable: ((Uri) -> Boolean)? = null,
    private val hasPersistedPermission: ((Uri) -> Boolean)? = null,
    private val probeUriAccess: ((Uri) -> FileAccessStatus)? = null,
    private val scanConfigurationManager: ScanConfigurationManager? = null
) : ViewModel() {

    private val scope: CoroutineScope = coroutineScope ?: viewModelScope

    private val _uiState = MutableStateFlow(MediaStoreUiState())
    val uiState: StateFlow<MediaStoreUiState> = _uiState.asStateFlow()

    init {
        refreshCategoryAccess()
    }

    /**
     * Inspects runtime permissions across all supported V1 MediaStore categories and evaluates
     * the current selected scope status.
     */
    fun refreshCategoryAccess() {
        scope.launch {
            val accessMap = mediaStoreManager.checkAllCategoriesAccess()
            val current = _uiState.value
            val evaluation = StoragePermissionController.evaluateOutcome(
                selectedCategories = current.selectedScopeCategories,
                categoryAccessMap = accessMap,
                wasRequestedByUser = false
            )
            val preservedPermanentDenial =
                current.permissionOutcome == StoragePermissionOutcome.PERMANENTLY_DENIED &&
                    evaluation.outcome == StoragePermissionOutcome.DENIED

            _uiState.value = current.copy(
                categoryAccessMap = accessMap,
                permissionOutcome = if (preservedPermanentDenial) {
                    StoragePermissionOutcome.PERMANENTLY_DENIED
                } else {
                    evaluation.outcome
                },
                permissionGuidanceMessage = if (preservedPermanentDenial) {
                    current.permissionGuidanceMessage
                } else {
                    evaluation.message
                },
                shouldOfferSelectMoreVisualMedia = evaluation.shouldOfferSelectMoreVisualMedia,
                shouldOfferAppSettings = evaluation.shouldOfferAppSettings || preservedPermanentDenial
            )
        }
    }

    /**
     * Toggles inclusion of a [MediaCategory] in the user's selected storage monitoring scope (B4.2).
     */
    fun toggleScopeCategory(category: MediaCategory) {
        val current = _uiState.value
        val updatedScope = if (category in current.selectedScopeCategories) {
            current.selectedScopeCategories - category
        } else {
            current.selectedScopeCategories + category
        }
        setSelectedScopeCategories(updatedScope)
    }

    /**
     * Updates the selected storage monitoring scope and re-evaluates permission coverage.
     */
    fun setSelectedScopeCategories(categories: Set<MediaCategory>) {
        val current = _uiState.value
        val evaluation = StoragePermissionController.evaluateOutcome(
            selectedCategories = categories,
            categoryAccessMap = current.categoryAccessMap,
            wasRequestedByUser = false
        )
        _uiState.value = current.copy(
            selectedScopeCategories = categories,
            permissionOutcome = evaluation.outcome,
            permissionGuidanceMessage = evaluation.message,
            shouldOfferSelectMoreVisualMedia = evaluation.shouldOfferSelectMoreVisualMedia,
            shouldOfferAppSettings = evaluation.shouldOfferAppSettings
        )
        scanConfigurationManager?.let { manager ->
            scope.launch {
                try {
                    manager.replaceMediaCategories(categories)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    // Best-effort persistence
                }
            }
        }
    }

    /**
     * Returns the exact Android runtime permissions needed for the currently selected scope.
     */
    fun getPermissionsForSelectedScope(sdkInt: Int = Build.VERSION.SDK_INT): ScopePermissionPlan {
        return StoragePermissionController.buildPermissionPlan(
            selectedCategories = _uiState.value.selectedScopeCategories,
            sdkInt = sdkInt
        )
    }

    /**
     * Updates state when the user requests permissions with no media categories selected.
     */
    fun onEmptyScopePermissionRequest() {
        _uiState.value = _uiState.value.copy(
            permissionOutcome = StoragePermissionOutcome.NO_SCOPE_SELECTED,
            message = "Select at least one media category (Images, Video, or Audio) in the monitoring scope first.",
            isError = true
        )
    }

    /**
     * Handles the callback from `RequestMultiplePermissions`, re-evaluating live category access
     * and classifying granted, Android 14+ limited, denied, and permanently denied states (B4.2).
     */
    fun onPermissionRequestResult(
        grantResults: Map<String, Boolean>,
        shouldShowRationale: Map<String, Boolean> = emptyMap()
    ) {
        scope.launch {
            val accessMap = mediaStoreManager.checkAllCategoriesAccess()
            val current = _uiState.value
            val evaluation = StoragePermissionController.evaluateOutcome(
                selectedCategories = current.selectedScopeCategories,
                categoryAccessMap = accessMap,
                grantResults = grantResults,
                shouldShowRationale = shouldShowRationale,
                wasRequestedByUser = true
            )
            val isErrorState = evaluation.outcome == StoragePermissionOutcome.DENIED ||
                evaluation.outcome == StoragePermissionOutcome.PERMANENTLY_DENIED ||
                evaluation.outcome == StoragePermissionOutcome.NO_SCOPE_SELECTED

            _uiState.value = current.copy(
                categoryAccessMap = accessMap,
                permissionOutcome = evaluation.outcome,
                permissionGuidanceMessage = evaluation.message,
                shouldOfferSelectMoreVisualMedia = evaluation.shouldOfferSelectMoreVisualMedia,
                shouldOfferAppSettings = evaluation.shouldOfferAppSettings,
                message = evaluation.message,
                isError = isErrorState
            )
        }
    }

    /**
     * Selects a MediaStore category and scans its items off the main thread with streaming SHA-256 hashing.
     */
    fun scanCategory(category: MediaCategory) {
        scope.launch {
            _uiState.value = _uiState.value.copy(
                isScanning = true,
                selectedCategory = category,
                pickedUrisScanResult = null,
                message = "Scanning MediaStore ${category.name} collection..."
            )

            try {
                val scanRes = mediaStoreManager.scanCategoryWithHashes(category = category, limit = 100)

                val truncationNote = if (scanRes.isTruncated) " (truncated at query limit)" else ""
                val statusMsg = if (scanRes.errors.isNotEmpty() && scanRes.totalItemsCount == 0) {
                    "MediaStore ${category.name} scan failed: ${scanRes.errors.first()}"
                } else {
                    "Scanned ${category.name}$truncationNote: ${scanRes.totalItemsCount} items (${scanRes.hashedItemsCount} hashed, ${scanRes.failedItemsCount} failed/offline)."
                }

                _uiState.value = _uiState.value.copy(
                    isScanning = false,
                    scanResult = scanRes,
                    message = statusMsg,
                    isError = !scanRes.isComplete
                )
                refreshCategoryAccess()
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isScanning = false,
                    message = "Failed to scan ${category.name}: ${ex.localizedMessage ?: ex::class.java.simpleName}",
                    isError = true
                )
            }
        }
    }

    /**
     * Processes URIs explicitly selected via the Android System Photo Picker (`PickMultipleVisualMedia`)
     * off the main thread. Attempts persistable read access where supported by the returned grant;
     * otherwise classifies selections as [UriAccessLifetime.TEMPORARY] and handles expired/denied access safely.
     * Queries real provider metadata and derives each item's category from its MIME type; unavailable
     * metadata fields remain `null`.
     */
    fun processPickedUris(uris: List<Uri>, context: Context? = null) {
        scope.launch {
            if (uris.isEmpty()) {
                _uiState.value = _uiState.value.copy(
                    isScanning = false,
                    pickedPickerUris = emptyList(),
                    pickedUrisScanResult = null
                )
                return@launch
            }

            _uiState.value = _uiState.value.copy(
                isScanning = true,
                pickedPickerUris = uris,
                message = "Processing ${uris.size} photo picker selected items..."
            )

            try {
                val result = withContext(ioDispatcher) {
                    val resolvedHasher = fileHasher
                        ?: context?.let { FileAccessAndHasher.create(it.applicationContext) }
                        ?: throw IllegalStateException("FileAccessAndHasher or Context is required to process picked URIs")

                    val items = mutableListOf<MediaStoreItem>()
                    val errors = mutableListOf<String>()
                    var hashedCount = 0
                    var failedCount = 0

                    for (uri in uris) {
                        currentCoroutineContext().ensureActive()

                        val alreadyPersisted = try {
                            when {
                                hasPersistedPermission != null -> hasPersistedPermission.invoke(uri)
                                context != null -> hasPersistedReadPermission(context.contentResolver, uri)
                                else -> false
                            }
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Exception) {
                            false
                        }

                        val isPersistable = if (alreadyPersisted) {
                            true
                        } else {
                            try {
                                tryTakePersistablePermission?.invoke(uri)
                                    ?: context?.let { tryPersistReadPermission(it.contentResolver, uri) }
                                    ?: false
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (_: Exception) {
                                false
                            }
                        }

                        val metadata = when {
                            inspectPickedUri != null -> inspectPickedUri.invoke(uri)
                            context != null -> queryPickedUriMetadata(context.contentResolver, uri)
                            else -> PickedUriMetadata()
                        }

                        val derivedCategory = MediaCategory.fromMimeType(metadata.mimeType)
                        val hashRes = resolvedHasher.hashFile(uri, expectedSizeBytes = metadata.sizeBytes)
                        if (hashRes.hashStatus == FileHashStatus.SUCCESS) {
                            hashedCount++
                        } else {
                            failedCount++
                            hashRes.details?.let { errors.add("${metadata.displayName ?: uri}: $it") }
                        }

                        val lifetime = when (hashRes.accessStatus) {
                            FileAccessStatus.READABLE ->
                                if (isPersistable) UriAccessLifetime.PERSISTABLE else UriAccessLifetime.TEMPORARY
                            FileAccessStatus.PERMISSION_DENIED ->
                                UriAccessLifetime.EXPIRED
                            FileAccessStatus.PROVIDER_UNAVAILABLE,
                            FileAccessStatus.CLOUD_ITEM_OFFLINE,
                            FileAccessStatus.READ_ERROR,
                            FileAccessStatus.UNSUPPORTED,
                            FileAccessStatus.UNKNOWN ->
                                UriAccessLifetime.UNAVAILABLE
                        }

                        items.add(
                            MediaStoreItem(
                                documentUri = uri.toString(),
                                mediaId = metadata.mediaId,
                                displayName = metadata.displayName,
                                mimeType = metadata.mimeType,
                                sizeBytes = metadata.sizeBytes,
                                dateModifiedEpochMillis = metadata.dateModifiedEpochMillis,
                                category = derivedCategory,
                                sha256 = hashRes.sha256,
                                hashStatus = hashRes.hashStatus,
                                accessStatus = hashRes.accessStatus,
                                failureDetails = hashRes.details,
                                accessLifetime = lifetime
                            )
                        )
                    }

                    val distinctCategories = items.mapNotNull { it.category }.toSet()
                    val batchCategory = if (distinctCategories.size == 1 && items.all { it.category != null }) {
                        distinctCategories.first()
                    } else {
                        null
                    }

                    MediaStoreScanResult(
                        category = batchCategory,
                        accessLevel = PermissionAccessLevel.PARTIAL,
                        totalItemsCount = items.size,
                        hashedItemsCount = hashedCount,
                        failedItemsCount = failedCount,
                        items = items,
                        errors = errors,
                        isTruncated = false,
                        isPhotoPickerSelection = true,
                        isComplete = failedCount == 0
                    )
                }

                val persistableCount = result.items.count { it.accessLifetime == UriAccessLifetime.PERSISTABLE }
                val temporaryCount = result.items.count { it.accessLifetime == UriAccessLifetime.TEMPORARY }
                val expiredCount = result.items.count { it.accessLifetime == UriAccessLifetime.EXPIRED }
                val unavailableCount = result.items.count { it.accessLifetime == UriAccessLifetime.UNAVAILABLE }

                _uiState.value = _uiState.value.copy(
                    isScanning = false,
                    pickedUrisScanResult = result,
                    message = "Processed ${result.totalItemsCount} Photo Picker item(s) " +
                        "(${result.hashedItemsCount} hashed; $persistableCount persistable, $temporaryCount temporary, $expiredCount expired/denied, $unavailableCount unavailable/offline).",
                    isError = !result.isComplete
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isScanning = false,
                    message = "Failed to process Photo Picker selections: ${ex.localizedMessage ?: ex::class.java.simpleName}",
                    isError = true
                )
            }
        }
    }

    internal data class UriAccessAssessment(
        val lifetime: UriAccessLifetime,
        val accessStatus: FileAccessStatus,
        val details: String? = null
    )

    /**
     * Evaluates a Photo Picker [Uri]'s access lifetime and [FileAccessStatus] off the main thread on [ioDispatcher]:
     * - Persisted permission exists and access remains valid -> [UriAccessLifetime.PERSISTABLE].
     * - URI readable without persisted permission -> [UriAccessLifetime.TEMPORARY].
     * - Permission genuinely revoked or denied -> [UriAccessLifetime.EXPIRED].
     * - Provider unavailable, cloud offline, or temporary I/O failure -> [UriAccessLifetime.UNAVAILABLE]
     *   preserving the underlying [FileAccessStatus] rather than falsely marking it [UriAccessLifetime.EXPIRED].
     */
    internal suspend fun assessUriAccess(
        uri: Uri,
        context: Context? = null
    ): UriAccessAssessment = withContext(ioDispatcher) {
        currentCoroutineContext().ensureActive()

        val isPersisted = try {
            when {
                hasPersistedPermission != null -> hasPersistedPermission.invoke(uri)
                context != null -> hasPersistedReadPermission(context.contentResolver, uri)
                else -> false
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            false
        }

        currentCoroutineContext().ensureActive()

        val hasAccessProbe = probeUriAccess != null || isUriReadable != null || context != null
        val probedStatus = if (hasAccessProbe) {
            try {
                when {
                    probeUriAccess != null -> probeUriAccess.invoke(uri)
                    isUriReadable != null -> {
                        if (isUriReadable.invoke(uri)) {
                            FileAccessStatus.READABLE
                        } else {
                            FileAccessStatus.PERMISSION_DENIED
                        }
                    }
                    context != null -> probeUriAccessStatus(context.contentResolver, uri)
                    else -> FileAccessStatus.UNKNOWN
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: SecurityException) {
                FileAccessStatus.PERMISSION_DENIED
            } catch (fnfEx: FileNotFoundException) {
                if (isCloudOfflineMessage(fnfEx.localizedMessage)) {
                    FileAccessStatus.CLOUD_ITEM_OFFLINE
                } else {
                    FileAccessStatus.PROVIDER_UNAVAILABLE
                }
            } catch (_: Exception) {
                FileAccessStatus.READ_ERROR
            }
        } else {
            if (isPersisted) FileAccessStatus.READABLE else FileAccessStatus.UNKNOWN
        }

        when (probedStatus) {
            FileAccessStatus.READABLE -> UriAccessAssessment(
                lifetime = if (isPersisted) UriAccessLifetime.PERSISTABLE else UriAccessLifetime.TEMPORARY,
                accessStatus = FileAccessStatus.READABLE,
                details = null
            )
            FileAccessStatus.PERMISSION_DENIED -> UriAccessAssessment(
                lifetime = UriAccessLifetime.EXPIRED,
                accessStatus = FileAccessStatus.PERMISSION_DENIED,
                details = "Scoped Photo Picker access expired or was revoked."
            )
            FileAccessStatus.PROVIDER_UNAVAILABLE -> UriAccessAssessment(
                lifetime = UriAccessLifetime.UNAVAILABLE,
                accessStatus = FileAccessStatus.PROVIDER_UNAVAILABLE,
                details = "Photo Picker provider is unavailable for this item."
            )
            FileAccessStatus.CLOUD_ITEM_OFFLINE -> UriAccessAssessment(
                lifetime = UriAccessLifetime.UNAVAILABLE,
                accessStatus = FileAccessStatus.CLOUD_ITEM_OFFLINE,
                details = "Cloud-backed Photo Picker item is offline."
            )
            FileAccessStatus.READ_ERROR -> UriAccessAssessment(
                lifetime = UriAccessLifetime.UNAVAILABLE,
                accessStatus = FileAccessStatus.READ_ERROR,
                details = "Temporary I/O failure while reading Photo Picker item."
            )
            FileAccessStatus.UNSUPPORTED, FileAccessStatus.UNKNOWN -> UriAccessAssessment(
                lifetime = UriAccessLifetime.UNAVAILABLE,
                accessStatus = probedStatus,
                details = "Photo Picker item accessibility is currently unavailable or unknown."
            )
        }
    }

    /**
     * Resolves a Photo Picker [Uri]'s [UriAccessLifetime] off the main thread on [ioDispatcher].
     */
    internal suspend fun resolveUriAccessLifetime(
        uri: Uri,
        context: Context? = null
    ): UriAccessLifetime = assessUriAccess(uri, context).lifetime

    /**
     * Re-verifies currently held Photo Picker URI grants off the main thread (for example on resume
     * or after process restoration), preserving [UriAccessLifetime.UNAVAILABLE] for provider/cloud/I/O
     * failures instead of misclassifying them as [UriAccessLifetime.EXPIRED].
     */
    fun refreshPickedUrisAccess(context: Context? = null) {
        val currentResult = _uiState.value.pickedUrisScanResult ?: return
        val currentUris = _uiState.value.pickedPickerUris
        if (currentUris.isEmpty() || currentResult.items.isEmpty()) return

        scope.launch {
            try {
                val updatedResult = withContext(ioDispatcher) {
                    currentCoroutineContext().ensureActive()

                    val uriByString = currentUris.associateBy { it.toString() }
                    val updatedErrors = mutableListOf<String>()
                    val canProbe = hasPersistedPermission != null ||
                        probeUriAccess != null ||
                        isUriReadable != null ||
                        context != null

                    val updatedItems = currentResult.items.map { item ->
                        currentCoroutineContext().ensureActive()

                        val uri = uriByString[item.documentUri] ?: try {
                            Uri.parse(item.documentUri)
                        } catch (_: Exception) {
                            null
                        }

                        if (uri == null) {
                            val reason = "Photo Picker item URI is invalid or unavailable."
                            updatedErrors.add("${item.displayName ?: item.documentUri}: $reason")
                            return@map item.copy(
                                accessStatus = FileAccessStatus.PROVIDER_UNAVAILABLE,
                                accessLifetime = UriAccessLifetime.UNAVAILABLE,
                                failureDetails = reason
                            )
                        }

                        if (!canProbe) {
                            return@map if (item.accessStatus == FileAccessStatus.READABLE) {
                                item
                            } else {
                                val preservedLifetime = when (item.accessStatus) {
                                    FileAccessStatus.PERMISSION_DENIED -> UriAccessLifetime.EXPIRED
                                    else -> UriAccessLifetime.UNAVAILABLE
                                }
                                val reason = item.failureDetails ?: "Photo Picker item access is unavailable."
                                updatedErrors.add("${item.displayName ?: item.documentUri}: $reason")
                                item.copy(
                                    accessLifetime = preservedLifetime,
                                    failureDetails = reason
                                )
                            }
                        }

                        val assessment = assessUriAccess(uri, context)
                        if (assessment.accessStatus == FileAccessStatus.READABLE) {
                            item.copy(
                                accessStatus = FileAccessStatus.READABLE,
                                accessLifetime = assessment.lifetime,
                                failureDetails = if (item.hashStatus == FileHashStatus.SUCCESS) null else item.failureDetails
                            )
                        } else {
                            val reason = assessment.details ?: "Photo Picker item access is unavailable."
                            updatedErrors.add("${item.displayName ?: item.documentUri}: $reason")
                            item.copy(
                                accessStatus = assessment.accessStatus,
                                accessLifetime = assessment.lifetime,
                                failureDetails = reason
                            )
                        }
                    }

                    currentResult.copy(
                        items = updatedItems,
                        errors = updatedErrors,
                        isComplete = updatedItems.all {
                            it.accessStatus == FileAccessStatus.READABLE &&
                                it.hashStatus == FileHashStatus.SUCCESS
                        }
                    )
                }

                _uiState.value = _uiState.value.copy(pickedUrisScanResult = updatedResult)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                // Keep existing UI state safely if re-verification probe fails
            }
        }
    }

    /**
     * Runs the simulated storage self-test suite across 7 synthetic edge-case scenarios.
     */
    fun runEdgeCaseDiagnostics() {
        scope.launch {
            _uiState.value = _uiState.value.copy(
                isRunningEdgeCases = true,
                message = "Running Simulated Self-Test (7 synthetic storage scenarios)..."
            )

            try {
                val report = edgeCaseRunner.runDiagnosticSuite()

                val msg = if (report.isResilientNoCrashes) {
                    "Simulated Self-Test Passed: ${report.passedCount}/${report.totalCases} simulated scenarios handled safely without crashes."
                } else {
                    "Simulated Self-Test Completed: ${report.passedCount}/${report.totalCases} simulated scenarios passed."
                }

                _uiState.value = _uiState.value.copy(
                    isRunningEdgeCases = false,
                    edgeCaseReport = report,
                    message = msg,
                    isError = !report.isResilientNoCrashes
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isRunningEdgeCases = false,
                    message = "Simulated Self-Test failed unexpectedly: ${ex.localizedMessage ?: ex::class.java.simpleName}",
                    isError = true
                )
            }
        }
    }

    /**
     * Clears current status notification message.
     */
    fun clearMessage() {
        _uiState.value = _uiState.value.copy(message = null, isError = false)
    }

    companion object {
        internal fun hasPersistedReadPermission(contentResolver: ContentResolver, uri: Uri): Boolean {
            return try {
                val target = uri.toString()
                contentResolver.persistedUriPermissions.any { permission ->
                    permission.isReadPermission &&
                        (permission.uri == uri || permission.uri.toString() == target)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                false
            }
        }

        internal fun tryPersistReadPermission(contentResolver: ContentResolver, uri: Uri): Boolean {
            if (hasPersistedReadPermission(contentResolver, uri)) {
                return true
            }
            return try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                true
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                false
            }
        }

        private fun isCloudOfflineMessage(message: String?): Boolean {
            if (message.isNullOrBlank()) return false
            return message.contains("cloud", ignoreCase = true) ||
                message.contains("offline", ignoreCase = true)
        }

        internal fun probeUriAccessStatus(contentResolver: ContentResolver, uri: Uri): FileAccessStatus {
            var stream: InputStream? = null
            return try {
                stream = contentResolver.openInputStream(uri)
                if (stream != null) {
                    FileAccessStatus.READABLE
                } else {
                    FileAccessStatus.PROVIDER_UNAVAILABLE
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: SecurityException) {
                FileAccessStatus.PERMISSION_DENIED
            } catch (fnfEx: FileNotFoundException) {
                if (isCloudOfflineMessage(fnfEx.localizedMessage)) {
                    FileAccessStatus.CLOUD_ITEM_OFFLINE
                } else {
                    FileAccessStatus.PROVIDER_UNAVAILABLE
                }
            } catch (_: Exception) {
                FileAccessStatus.READ_ERROR
            } finally {
                try {
                    stream?.close()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    // Safe ignore on stream close failure
                }
            }
        }

        /**
         * Queries real metadata for a Photo Picker [Uri] from [ContentResolver].
         * Never fabricates display names, sizes, or timestamps; unavailable values remain `null`.
         */
        internal fun queryPickedUriMetadata(contentResolver: ContentResolver, uri: Uri): PickedUriMetadata {
            val mimeType = try {
                contentResolver.getType(uri)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                null
            }

            var displayName: String? = null
            var sizeBytes: Long? = null
            var dateModifiedEpochMillis: Long? = null
            var mediaId: String? = null

            val extendedProjection = arrayOf(
                OpenableColumns.DISPLAY_NAME,
                OpenableColumns.SIZE,
                MediaStore.MediaColumns.DATE_MODIFIED,
                MediaStore.MediaColumns._ID
            )
            val fallbackProjection = arrayOf(
                OpenableColumns.DISPLAY_NAME,
                OpenableColumns.SIZE
            )

            val cursor = try {
                contentResolver.query(uri, extendedProjection, null, null, null)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                try {
                    contentResolver.query(uri, fallbackProjection, null, null, null)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    null
                }
            }

            cursor?.use { c ->
                if (c.moveToFirst()) {
                    val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0 && !c.isNull(nameIdx)) {
                        displayName = c.getString(nameIdx)?.takeIf { it.isNotBlank() }
                    }

                    val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !c.isNull(sizeIdx)) {
                        sizeBytes = c.getLong(sizeIdx).takeIf { it >= 0L }
                    }

                    val modIdx = c.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                    if (modIdx >= 0 && !c.isNull(modIdx)) {
                        dateModifiedEpochMillis = c.getLong(modIdx).takeIf { it >= 0L }?.let { it * 1000L }
                    }

                    val idIdx = c.getColumnIndex(MediaStore.MediaColumns._ID)
                    if (idIdx >= 0 && !c.isNull(idIdx)) {
                        mediaId = c.getString(idIdx)?.takeIf { it.isNotBlank() }
                    }
                }
            }

            return PickedUriMetadata(
                displayName = displayName,
                mimeType = mimeType,
                sizeBytes = sizeBytes,
                dateModifiedEpochMillis = dateModifiedEpochMillis,
                mediaId = mediaId
            )
        }
    }

    class Factory(
        private val context: Context,
        private val inventoryRepository: FileInventoryRepository? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(MediaStorePickerViewModel::class.java)) {
                val appContext = context.applicationContext
                val manager = MediaStoreAccessManager.create(appContext)
                return MediaStorePickerViewModel(
                    mediaStoreManager = manager,
                    fileHasher = FileAccessAndHasher.create(appContext),
                    scanConfigurationManager = inventoryRepository?.let(::ScanConfigurationManager)
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
