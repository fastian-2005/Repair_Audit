package com.alpha.repairaudit.ui.sessions

import android.content.Context
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.alpha.repairaudit.core.model.CapabilityId
import com.alpha.repairaudit.core.model.CapabilityRequest
import com.alpha.repairaudit.core.model.CapabilityStatus
import com.alpha.repairaudit.core.model.DeviceObservation
import com.alpha.repairaudit.core.model.MonitoringCommandResult
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.PermissionSnapshot
import com.alpha.repairaudit.core.model.RepairSession
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.model.StartRepairSessionRequest
import com.alpha.repairaudit.core.model.WatchedApp
import com.alpha.repairaudit.core.repository.AppActivityRepository
import com.alpha.repairaudit.core.repository.FileInventoryRepository
import com.alpha.repairaudit.core.repository.MonitoringController
import com.alpha.repairaudit.core.repository.OperatingModeRepository
import com.alpha.repairaudit.core.repository.SessionRepository
import com.alpha.repairaudit.monitoring.files.MonitoredFolder
import com.alpha.repairaudit.monitoring.files.SafFolderManager
import com.alpha.repairaudit.monitoring.files.ScanConfigurationManager
import com.alpha.repairaudit.monitoring.files.mediastore.MediaCategory
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreAccessManager
import com.alpha.repairaudit.monitoring.files.mediastore.PermissionAccessLevel
import com.alpha.repairaudit.ui.permissions.CheckedPermissionItem
import com.alpha.repairaudit.ui.permissions.PermissionReadinessReport
import com.alpha.repairaudit.ui.permissions.PermissionStatusChecker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Selectable MediaStore collection target shown in Full Session Setup (B3.3).
 */
data class SelectableMediaTarget(
    val category: MediaCategory,
    val target: ScanTarget,
    val accessLevel: PermissionAccessLevel,
    val isSelected: Boolean
) {
    val isAccessible: Boolean
        get() = accessLevel == PermissionAccessLevel.FULL || accessLevel == PermissionAccessLevel.PARTIAL

    /**
     * A MediaStore category target covers every item in that collection, so it can only be
     * selected with FULL access. Limited ("selected photos") access yields PARTIAL coverage,
     * which can never activate monitoring (D-027), so it is not selectable for a session.
     */
    val isSelectable: Boolean
        get() = accessLevel == PermissionAccessLevel.FULL
}

/**
 * Selectable watched app shown in Full Session Setup (B3.3).
 */
data class SelectableWatchedApp(
    val app: WatchedApp,
    val isSelected: Boolean
)

/**
 * Immutable UI state for B3.3 Full Session Setup.
 */
data class FullSessionSetupUiState(
    val isLoading: Boolean = true,
    val isStarting: Boolean = false,
    val isRetryingBaseline: Boolean = false,
    val operatingMode: OperatingMode = OperatingMode.INACTIVE,
    val isStandbyEnabled: Boolean = false,
    val currentSession: RepairSession? = null,
    val safFolders: List<MonitoredFolder> = emptyList(),
    val selectedSafTargetIds: Set<String> = emptySet(),
    val mediaTargets: List<SelectableMediaTarget> = emptyList(),
    val watchedApps: List<SelectableWatchedApp> = emptyList(),
    val periodicScanIntervalMinutes: Long? = 60L,
    val permissionReport: PermissionReadinessReport? = null,
    val missingRequiredCapabilities: List<CheckedPermissionItem> = emptyList(),
    val hasAcknowledgedSetupLimitations: Boolean = false,
    val isConfirmationDialogVisible: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null
) {
    val selectedSafTargets: List<ScanTarget>
        get() = safFolders
            .filter { it.target.id in selectedSafTargetIds }
            .map { it.target }

    val selectedMediaTargets: List<ScanTarget>
        get() = mediaTargets
            .filter { it.isSelected }
            .map { it.target }

    val selectedTargets: List<ScanTarget>
        get() = selectedSafTargets + selectedMediaTargets

    val selectedWatchedApps: List<WatchedApp>
        get() = watchedApps.filter { it.isSelected }.map { it.app }

    /** True when at least one folder, media category or app was explicitly selected. */
    val hasAnySelectedSource: Boolean
        get() = selectedTargets.isNotEmpty() || selectedWatchedApps.isNotEmpty()

    val hasActiveOrPreparingSession: Boolean
        get() = operatingMode == OperatingMode.FULL_REPAIR_SESSION || currentSession != null

    val isPreparingWithIncompleteBaseline: Boolean
        get() = currentSession?.status == SessionStatus.PREPARING &&
            currentSession.baselineScanId.isNullOrBlank()

    val canStartSession: Boolean
        get() = !isLoading &&
            !isStarting &&
            !hasActiveOrPreparingSession &&
            hasAnySelectedSource &&
            missingRequiredCapabilities.isEmpty() &&
            hasAcknowledgedSetupLimitations
}

/**
 * Navigation actions emitted by [FullSessionSetupViewModel].
 */
sealed interface FullSessionSetupAction {
    data class OpenSessionDetail(val sessionId: String) : FullSessionSetupAction
    data object OpenSafFolders : FullSessionSetupAction
    data object OpenMediaStoreScope : FullSessionSetupAction
    data object OpenUsageAccess : FullSessionSetupAction
    data object OpenPermissionReadiness : FullSessionSetupAction
    data object OpenPreRepairChecklist : FullSessionSetupAction
}

/**
 * ViewModel preparing a Full Repair Session (B3.3): displays selected monitoring scope,
 * required permissions, and setup disclosures, then initiates the session via [MonitoringController].
 */
class FullSessionSetupViewModel(
    private val monitoringController: MonitoringController,
    private val operatingModeRepository: OperatingModeRepository,
    private val sessionRepository: SessionRepository,
    private val appActivityRepository: AppActivityRepository,
    private val permissionStatusChecker: PermissionStatusChecker,
    private val safFolderManager: SafFolderManager,
    private val mediaStoreAccessManager: MediaStoreAccessManager,
    coroutineScope: CoroutineScope? = null,
    private val scanConfigurationManager: ScanConfigurationManager? = null,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val appVersion: String? = null
) : ViewModel() {

    private val scope: CoroutineScope = coroutineScope ?: viewModelScope

    private val _uiState = MutableStateFlow(FullSessionSetupUiState())
    val uiState: StateFlow<FullSessionSetupUiState> = _uiState.asStateFlow()

    private val _actions = MutableSharedFlow<FullSessionSetupAction>(extraBufferCapacity = 4)
    val actions: SharedFlow<FullSessionSetupAction> = _actions.asSharedFlow()

    private var hasInitializedSelections = false

    init {
        observeControllerState()
        refreshSetup()
    }

    private fun observeControllerState() {
        scope.launch {
            combine(
                monitoringController.observeModeState(),
                operatingModeRepository.observeStandbyEnabled(),
                sessionRepository.observeCurrentSession()
            ) { modeState, standbyEnabled, currentSession ->
                Triple(modeState.mode, standbyEnabled, currentSession)
            }.collect { (mode, standbyEnabled, currentSession) ->
                _uiState.value = _uiState.value.copy(
                    operatingMode = mode,
                    isStandbyEnabled = standbyEnabled,
                    currentSession = currentSession
                )
            }
        }
    }

    fun refreshSetup() {
        scope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, errorMessage = null)
            try {
                val safFolders = safFolderManager.getMonitoredFoldersWithStatus()
                val mediaMap = mediaStoreAccessManager.checkAllCategoriesAccess()
                val storedApps = appActivityRepository.getWatchedApps()
                val modeState = operatingModeRepository.getModeState()
                val standbyEnabled = operatingModeRepository.isStandbyEnabled()
                val currentSession = sessionRepository.getCurrentSession()

                val currentState = _uiState.value
                // Folders are never pre-selected: the owner ticks each folder for this session.
                val safIds = if (!hasInitializedSelections) {
                    emptySet()
                } else {
                    val availableIds = safFolders.map { it.target.id }.toSet()
                    currentState.selectedSafTargetIds.intersect(availableIds)
                }

                val storedConfig = scanConfigurationManager?.getConfiguration()
                val storedMediaCategories = storedConfig?.selectedMediaCategories.orEmpty()

                val previousMediaSelection = currentState.mediaTargets
                    .associate { it.category to it.isSelected }
                val mediaItems = MediaCategory.entries.map { category ->
                    val access = mediaMap[category]?.accessLevel ?: PermissionAccessLevel.DENIED
                    val selectable = access == PermissionAccessLevel.FULL
                    // Only an explicit stored or current choice selects a category. An empty
                    // stored choice selects nothing; it never expands to every accessible category.
                    val isSelected = if (!hasInitializedSelections) {
                        (category in storedMediaCategories) && selectable
                    } else {
                        (previousMediaSelection[category] ?: false) && selectable
                    }
                    SelectableMediaTarget(
                        category = category,
                        target = defaultMediaTarget(category),
                        accessLevel = access,
                        isSelected = isSelected
                    )
                }

                // Stored watched apps are the owner's previous explicit choice. The default list is
                // only offered as unselected suggestions and never silently joins the scope.
                val storedPackages = storedApps.map { it.packageName }.toSet()
                val appsSource = storedApps.ifEmpty { DEFAULT_WATCHED_APPS }
                val previousAppsSelection = currentState.watchedApps
                    .associate { it.app.packageName to it.isSelected }
                val appItems = appsSource.map { app ->
                    SelectableWatchedApp(
                        app = app,
                        isSelected = if (!hasInitializedSelections) {
                            app.packageName in storedPackages
                        } else {
                            previousAppsSelection[app.packageName] ?: false
                        }
                    )
                }

                hasInitializedSelections = true

                val selectedMediaSet = mediaItems
                    .filter { it.isSelected }
                    .map { it.category }
                    .toSet()
                // Only the selected categories are checked; an empty selection checks none.
                val report = permissionStatusChecker.checkAll(
                    selectedMediaCategories = selectedMediaSet
                )

                val missingRequired = computeMissingRequiredCapabilities(
                    report = report,
                    selectedSafCount = safIds.size,
                    selectedMediaCount = selectedMediaSet.size
                )

                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    operatingMode = modeState.mode,
                    isStandbyEnabled = standbyEnabled,
                    currentSession = currentSession,
                    safFolders = safFolders,
                    selectedSafTargetIds = safIds,
                    mediaTargets = mediaItems,
                    watchedApps = appItems,
                    permissionReport = report,
                    missingRequiredCapabilities = missingRequired
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = "Unable to load Full Session Setup: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }
        }
    }

    fun onToggleSafTarget(targetId: String) {
        val current = _uiState.value
        val updatedIds = if (targetId in current.selectedSafTargetIds) {
            current.selectedSafTargetIds - targetId
        } else {
            current.selectedSafTargetIds + targetId
        }
        val missing = current.permissionReport?.let { report ->
            computeMissingRequiredCapabilities(
                report = report,
                selectedSafCount = updatedIds.size,
                selectedMediaCount = current.selectedMediaTargets.size
            )
        } ?: current.missingRequiredCapabilities

        _uiState.value = current.copy(
            selectedSafTargetIds = updatedIds,
            missingRequiredCapabilities = missing,
            errorMessage = null
        )
    }

    fun onToggleMediaTarget(category: MediaCategory) {
        val current = _uiState.value
        val toggled = current.mediaTargets.firstOrNull { it.category == category } ?: return
        if (!toggled.isSelected && !toggled.isSelectable) {
            _uiState.value = current.copy(
                errorMessage = if (toggled.accessLevel == PermissionAccessLevel.PARTIAL) {
                    "${toggled.target.displayName}: only some items are shared with Repair Audit. " +
                        "A repair session checks the whole ${toggled.target.displayName} collection, " +
                        "so allow access to all ${toggled.target.displayName.lowercase()} first."
                } else {
                    "${toggled.target.displayName}: allow access in permissions before selecting it."
                }
            )
            return
        }
        val updatedMedia = current.mediaTargets.map { item ->
            if (item.category == category) {
                item.copy(isSelected = !item.isSelected)
            } else {
                item
            }
        }
        val selectedMediaCount = updatedMedia.count { it.isSelected }
        val missing = current.permissionReport?.let { report ->
            computeMissingRequiredCapabilities(
                report = report,
                selectedSafCount = current.selectedSafTargetIds.size,
                selectedMediaCount = selectedMediaCount
            )
        } ?: current.missingRequiredCapabilities

        _uiState.value = current.copy(
            mediaTargets = updatedMedia,
            missingRequiredCapabilities = missing,
            errorMessage = null
        )

        scanConfigurationManager?.let { manager ->
            val selectedCategories = updatedMedia
                .filter { it.isSelected }
                .map { it.category }
                .toSet()
            scope.launch {
                try {
                    manager.replaceMediaCategories(selectedCategories)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    // Best-effort persistence; UI state remains consistent
                }
            }
        }
    }

    fun onToggleWatchedApp(packageName: String) {
        val current = _uiState.value
        _uiState.value = current.copy(
            watchedApps = current.watchedApps.map { item ->
                if (item.app.packageName == packageName) {
                    item.copy(isSelected = !item.isSelected)
                } else {
                    item
                }
            }
        )
    }

    fun onSelectPeriodicScanInterval(minutes: Long?) {
        require(minutes == null || minutes > 0L)
        _uiState.value = _uiState.value.copy(periodicScanIntervalMinutes = minutes)
    }

    fun onAcknowledgeSetupLimitationsChanged(acknowledged: Boolean) {
        _uiState.value = _uiState.value.copy(hasAcknowledgedSetupLimitations = acknowledged)
    }

    /**
     * Opens the explicit session-creation confirmation step (B3.4) without creating a session yet.
     */
    fun onStartFullSession() {
        onRequestSessionConfirmation()
    }

    /**
     * Validates preconditions and presents the explicit B3.4 confirmation step explaining that
     * starting creates a new session ID and fresh baseline.
     */
    fun onRequestSessionConfirmation() {
        val state = _uiState.value
        if (state.isStarting) return
        if (state.hasActiveOrPreparingSession) {
            _uiState.value = state.copy(
                isConfirmationDialogVisible = false,
                errorMessage = "A repair session is already active or awaiting completion."
            )
            return
        }
        if (!state.hasAnySelectedSource) {
            _uiState.value = state.copy(
                isConfirmationDialogVisible = false,
                errorMessage = EMPTY_SELECTION_MESSAGE
            )
            return
        }
        if (state.missingRequiredCapabilities.isNotEmpty()) {
            _uiState.value = state.copy(
                isConfirmationDialogVisible = false,
                errorMessage = "Grant all required permissions before confirming a repair session."
            )
            return
        }
        if (!state.hasAcknowledgedSetupLimitations) {
            _uiState.value = state.copy(
                isConfirmationDialogVisible = false,
                errorMessage = "Please confirm that you reviewed the setup requirements and V1 limitations."
            )
            return
        }

        _uiState.value = state.copy(
            isConfirmationDialogVisible = true,
            statusMessage = null,
            errorMessage = null
        )
    }

    /**
     * Cancels the pending confirmation step without creating a repair session.
     */
    fun onDismissSessionConfirmation() {
        _uiState.value = _uiState.value.copy(isConfirmationDialogVisible = false)
    }

    /**
     * Executes repair session creation and baseline capture only after explicit confirmation (B3.4).
     */
    fun onConfirmStartFullSession() {
        val state = _uiState.value
        if (state.isStarting) return
        if (!state.isConfirmationDialogVisible) {
            _uiState.value = state.copy(
                errorMessage = "Explicit session confirmation is required before creating a repair session."
            )
            return
        }
        if (state.hasActiveOrPreparingSession) {
            _uiState.value = state.copy(
                isConfirmationDialogVisible = false,
                errorMessage = "A repair session is already active or awaiting completion."
            )
            return
        }
        if (!state.hasAnySelectedSource) {
            _uiState.value = state.copy(
                isConfirmationDialogVisible = false,
                errorMessage = EMPTY_SELECTION_MESSAGE
            )
            return
        }

        _uiState.value = state.copy(
            isConfirmationDialogVisible = false,
            isStarting = true,
            statusMessage = null,
            errorMessage = null
        )

        scope.launch {
            try {
                val watched = state.selectedWatchedApps
                appActivityRepository.replaceWatchedApps(watched)

                val request = StartRepairSessionRequest(
                    watchedApps = watched,
                    scanTargets = state.selectedTargets,
                    periodicScanIntervalMinutes = state.periodicScanIntervalMinutes
                )
                when (val result = monitoringController.startFullRepairSession(request)) {
                    is MonitoringCommandResult.Success -> {
                        val session = result.session?.let { created ->
                            recordInitialSessionContext(created)
                        }
                        val message = when (session?.status) {
                            SessionStatus.ACTIVE,
                            SessionStatus.READY ->
                                "Full repair session ${session.id} created with a fresh baseline (${session.baselineScanId ?: "ready"})."
                            SessionStatus.PREPARING ->
                                "Session ${session.id} remains PREPARING because the baseline is incomplete. Confirming authorizes a retry only; monitoring has not started."
                            else ->
                                "Full repair session started."
                        }
                        _uiState.value = _uiState.value.copy(
                            isStarting = false,
                            operatingMode = result.modeState.mode,
                            currentSession = session,
                            statusMessage = message
                        )
                    }
                    is MonitoringCommandResult.Rejected -> {
                        val missingLabels = result.missingCapabilities.joinToString(", ") { it.name }
                        val message = result.message ?: buildString {
                            append("Unable to start Full Repair Session (${result.reason.name})")
                            if (missingLabels.isNotBlank()) {
                                append(": missing $missingLabels")
                            }
                        }
                        _uiState.value = _uiState.value.copy(
                            isStarting = false,
                            errorMessage = message
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isStarting = false,
                    errorMessage = "Failed to start repair session: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }
        }
    }

    fun onConfirmContinueIncompleteBaseline() {
        val sessionId = _uiState.value.currentSession?.id ?: return
        _uiState.value = _uiState.value.copy(
            isRetryingBaseline = true,
            statusMessage = null,
            errorMessage = null
        )
        scope.launch {
            try {
                when (val result = monitoringController.continuePartialBaselineAfterOwnerConfirmation(
                    sessionId = sessionId,
                    ownerConfirmed = true
                )) {
                    is MonitoringCommandResult.Success -> {
                        _uiState.value = _uiState.value.copy(
                            isRetryingBaseline = false,
                            operatingMode = result.modeState.mode,
                            currentSession = result.session,
                            statusMessage = if (result.session?.status == SessionStatus.ACTIVE) {
                                "Baseline scan completed and session ${sessionId} is now ACTIVE."
                            } else {
                                "Baseline scan remained incomplete; session stays in PREPARING."
                            }
                        )
                    }
                    is MonitoringCommandResult.Rejected -> {
                        _uiState.value = _uiState.value.copy(
                            isRetryingBaseline = false,
                            errorMessage = result.message ?: "Unable to continue baseline (${result.reason.name})."
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isRetryingBaseline = false,
                    errorMessage = "Failed to continue baseline: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }
        }
    }

    fun onOpenSessionDetail(sessionId: String) {
        _actions.tryEmit(FullSessionSetupAction.OpenSessionDetail(sessionId))
    }

    fun onOpenSafFolders() {
        _actions.tryEmit(FullSessionSetupAction.OpenSafFolders)
    }

    fun onOpenMediaStoreScope() {
        _actions.tryEmit(FullSessionSetupAction.OpenMediaStoreScope)
    }

    fun onOpenUsageAccess() {
        _actions.tryEmit(FullSessionSetupAction.OpenUsageAccess)
    }

    fun onOpenPermissionReadiness() {
        _actions.tryEmit(FullSessionSetupAction.OpenPermissionReadiness)
    }

    fun onOpenPreRepairChecklist() {
        _actions.tryEmit(FullSessionSetupAction.OpenPreRepairChecklist)
    }

    private suspend fun recordInitialSessionContext(session: RepairSession): RepairSession {
        val now = clock().coerceAtLeast(session.createdAtEpochMillis)
        if (session.deviceObservationId == null) {
            try {
                val observation = DeviceObservation(
                    id = "device-${session.id}",
                    sessionId = session.id,
                    manufacturer = Build.MANUFACTURER?.takeIf { it.isNotBlank() },
                    model = Build.MODEL?.takeIf { it.isNotBlank() },
                    androidVersion = Build.VERSION.RELEASE?.takeIf { it.isNotBlank() },
                    apiLevel = Build.VERSION.SDK_INT.takeIf { it > 0 },
                    appVersion = appVersion?.takeIf { it.isNotBlank() },
                    observedAtEpochMillis = now
                )
                sessionRepository.saveDeviceObservation(observation)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                // Non-fatal: session creation already succeeded
            }
        }
        if (session.initialPermissionSnapshotId == null) {
            try {
                val requests = buildList {
                    add(CapabilityRequest(CapabilityId.USAGE_ACCESS))
                    add(CapabilityRequest(CapabilityId.SAF_FOLDER_ACCESS))
                    add(CapabilityRequest(CapabilityId.MEDIASTORE_ACCESS))
                    add(CapabilityRequest(CapabilityId.POST_NOTIFICATIONS))
                    add(CapabilityRequest(CapabilityId.BATTERY_OPTIMIZATION_EXEMPTION))
                    add(CapabilityRequest(CapabilityId.BACKGROUND_EXECUTION))
                    add(CapabilityRequest(CapabilityId.USB_CONNECTION_OBSERVATION))
                    add(CapabilityRequest(CapabilityId.PACKAGE_LABEL_LOOKUP))
                    session.configuration.scanTargets.forEach { target ->
                        val cap = if (target.type == ScanTargetType.SAF_FOLDER) {
                            CapabilityId.SAF_FOLDER_ACCESS
                        } else {
                            CapabilityId.MEDIASTORE_ACCESS
                        }
                        add(CapabilityRequest(cap, target.id))
                    }
                }.distinctBy { it.capability to it.targetId }

                val results = requests.map { req ->
                    permissionStatusChecker.inspect(req, now)
                }
                val snapshot = PermissionSnapshot(
                    id = "perm-${session.id}",
                    sessionId = session.id,
                    capturedAtEpochMillis = now,
                    results = results
                )
                sessionRepository.savePermissionSnapshot(snapshot)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                // Non-fatal: session creation already succeeded
            }
        }
        return sessionRepository.getSession(session.id) ?: session
    }

    private fun computeMissingRequiredCapabilities(
        report: PermissionReadinessReport,
        selectedSafCount: Int,
        selectedMediaCount: Int
    ): List<CheckedPermissionItem> {
        val requiredIds = buildSet {
            add(CapabilityId.USAGE_ACCESS)
            if (selectedSafCount > 0) add(CapabilityId.SAF_FOLDER_ACCESS)
            if (selectedMediaCount > 0) add(CapabilityId.MEDIASTORE_ACCESS)
        }
        return report.items.filter { item ->
            item.capability in requiredIds &&
                item.status != CapabilityStatus.GRANTED &&
                item.status != CapabilityStatus.LIMITED
        }
    }

    companion object {
        const val EMPTY_SELECTION_MESSAGE =
            "Select at least one folder, media category or app before starting."

        val DEFAULT_WATCHED_APPS: List<WatchedApp> = listOf(
            WatchedApp("com.android.settings", "Settings"),
            WatchedApp("com.google.android.apps.photos", "Photos"),
            WatchedApp("com.android.documentsui", "Files"),
            WatchedApp("com.google.android.documentsui", "Files by Google")
        )

        fun defaultMediaTarget(category: MediaCategory): ScanTarget = when (category) {
            MediaCategory.IMAGES -> ScanTarget("target-images", ScanTargetType.MEDIASTORE_IMAGES, "Images")
            MediaCategory.VIDEO -> ScanTarget("target-video", ScanTargetType.MEDIASTORE_VIDEO, "Videos")
            MediaCategory.AUDIO -> ScanTarget("target-audio", ScanTargetType.MEDIASTORE_AUDIO, "Audio")
        }
    }

    class Factory(
        private val context: Context,
        private val monitoringController: MonitoringController,
        private val operatingModeRepository: OperatingModeRepository,
        private val sessionRepository: SessionRepository,
        private val inventoryRepository: FileInventoryRepository,
        private val appActivityRepository: AppActivityRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST", "DEPRECATION")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(FullSessionSetupViewModel::class.java)) {
                val appContext = context.applicationContext
                val versionName = try {
                    appContext.packageManager
                        .getPackageInfo(appContext.packageName, 0)
                        ?.versionName
                } catch (_: Exception) {
                    null
                }
                return FullSessionSetupViewModel(
                    monitoringController = monitoringController,
                    operatingModeRepository = operatingModeRepository,
                    sessionRepository = sessionRepository,
                    appActivityRepository = appActivityRepository,
                    permissionStatusChecker = PermissionStatusChecker.create(appContext, inventoryRepository),
                    safFolderManager = SafFolderManager.create(appContext, inventoryRepository),
                    mediaStoreAccessManager = MediaStoreAccessManager.create(appContext),
                    scanConfigurationManager = ScanConfigurationManager(inventoryRepository),
                    appVersion = versionName
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
