package com.alpha.repairaudit.monitoring.files.ui

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.repository.FileInventoryRepository
import com.alpha.repairaudit.monitoring.files.FolderAccessStatus
import com.alpha.repairaudit.monitoring.files.FolderEnumerationResult
import com.alpha.repairaudit.monitoring.files.MonitoredFolder
import com.alpha.repairaudit.monitoring.files.SafFolderManager
import com.alpha.repairaudit.monitoring.files.SafFolderResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * UI State for the SAF folder picker screen.
 */
data class FolderPickerUiState(
    val message: String? = null,
    val isError: Boolean = false,
    val lastTarget: ScanTarget? = null,
    val isCheckingAccess: Boolean = false,
    val hasRevokedOrUnavailableAccess: Boolean = false,
    val usableFoldersCount: Int = 0,
    val unusableFoldersCount: Int = 0,
    val pendingReGrantTargetId: String? = null,
    val isEnumerating: Boolean = false,
    val enumeratingTargetId: String? = null,
    val lastEnumerationResult: FolderEnumerationResult? = null
)

/**
 * ViewModel managing SAF folder picking, persistent permission lifecycle, access verification,
 * and recursive folder enumeration.
 */
class FolderPickerViewModel(
    private val safFolderManager: SafFolderManager,
    coroutineScope: CoroutineScope? = null,
    private val parseUri: (String) -> Uri? = { raw ->
        try {
            Uri.parse(raw)
        } catch (_: Exception) {
            null
        }
    }
) : ViewModel() {

    private val scope: CoroutineScope = coroutineScope ?: viewModelScope

    val folders: StateFlow<List<ScanTarget>> = safFolderManager.observeFolders()
        .stateIn(
            scope = scope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    private val _monitoredFolders = MutableStateFlow<List<MonitoredFolder>>(emptyList())
    val monitoredFolders: StateFlow<List<MonitoredFolder>> = _monitoredFolders.asStateFlow()

    private val _uiState = MutableStateFlow(FolderPickerUiState())
    val uiState: StateFlow<FolderPickerUiState> = _uiState.asStateFlow()

    init {
        // Automatically check and refresh access status whenever the registered targets change
        scope.launch {
            safFolderManager.observeFolders().collect {
                refreshAccessStatus()
            }
        }
    }

    /**
     * Checks and refreshes the live access status across all previously selected monitored folders,
     * verifying persisted permissions and provider usability (B4.3).
     */
    fun refreshAccessStatus(notifySummary: Boolean = false) {
        scope.launch {
            _uiState.value = _uiState.value.copy(isCheckingAccess = true)
            try {
                val updated = safFolderManager.getMonitoredFoldersWithStatus()
                _monitoredFolders.value = updated

                val usableCount = updated.count { it.accessStatus is FolderAccessStatus.Accessible }
                val unusableCount = updated.size - usableCount
                val anyAccessIssue = unusableCount > 0

                val summaryMessage = if (notifySummary) {
                    when {
                        updated.isEmpty() -> "No SAF folders are selected yet. Select a folder to grant access."
                        !anyAccessIssue -> "Verified: all $usableCount monitored folder permission(s) remain usable."
                        else -> "$unusableCount of ${updated.size} folder permission(s) are no longer usable and need re-granting."
                    }
                } else {
                    _uiState.value.message
                }

                _uiState.value = _uiState.value.copy(
                    isCheckingAccess = false,
                    hasRevokedOrUnavailableAccess = anyAccessIssue,
                    usableFoldersCount = usableCount,
                    unusableFoldersCount = unusableCount,
                    message = summaryMessage,
                    isError = if (notifySummary) anyAccessIssue else _uiState.value.isError
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isCheckingAccess = false,
                    hasRevokedOrUnavailableAccess = true,
                    message = "Failed to verify folder access: ${ex.localizedMessage ?: ex::class.java.simpleName}",
                    isError = true
                )
            }
        }
    }

    /**
     * Prepares an initial [Uri] hint when re-granting access to a previously selected SAF folder (B4.3).
     */
    fun prepareReGrant(target: ScanTarget): Uri? {
        _uiState.value = _uiState.value.copy(pendingReGrantTargetId = target.id)
        return target.uri?.let(parseUri)
    }

    /**
     * Returns true when all currently registered SAF folders have usable permissions.
     */
    fun areAllSelectedFoldersUsable(): Boolean =
        _monitoredFolders.value.all { it.accessStatus is FolderAccessStatus.Accessible }

    /**
     * Runs recursive folder enumeration and incremental SHA-256 hashing on a specific monitored target.
     */
    fun enumerateFolder(target: ScanTarget) {
        scope.launch {
            _uiState.value = _uiState.value.copy(
                isEnumerating = true,
                enumeratingTargetId = target.id
            )
            try {
                val (enumResult, inspectedFiles) = safFolderManager.inspectTargetFiles(target)

                val successfulHashes = inspectedFiles.count { it.hashResult.hashStatus == FileHashStatus.SUCCESS }
                val failedHashes = inspectedFiles.size - successfulHashes

                val currentList = _monitoredFolders.value
                _monitoredFolders.value = currentList.map { item ->
                    if (item.target.id == target.id) {
                        item.copy(
                            enumerationSummary = enumResult,
                            hashedFilesCount = successfulHashes,
                            failedHashFilesCount = failedHashes
                        )
                    } else {
                        item
                    }
                }

                val summaryMsg = if (enumResult.isComplete) {
                    "Scanned \"${target.displayName}\": ${enumResult.totalFilesCount} files ($successfulHashes hashed), ${enumResult.totalDirectoriesCount} subfolders."
                } else {
                    "Scan partial for \"${target.displayName}\": ${enumResult.totalFilesCount} files, ${enumResult.errors.size} inaccessible descendant/error(s)."
                }

                _uiState.value = _uiState.value.copy(
                    isEnumerating = false,
                    enumeratingTargetId = null,
                    lastEnumerationResult = enumResult,
                    message = summaryMsg,
                    isError = !enumResult.isComplete && enumResult.errors.any { it.isFatal }
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isEnumerating = false,
                    enumeratingTargetId = null,
                    message = "Failed to enumerate \"${target.displayName}\": ${ex.localizedMessage ?: ex::class.java.simpleName}",
                    isError = true
                )
            }
        }
    }

    /**
     * Handles the folder URI returned by the SAF OpenDocumentTree contract.
     */
    fun onFolderSelected(uri: Uri?) {
        scope.launch {
            val reGrantId = _uiState.value.pendingReGrantTargetId
            try {
                when (val result = safFolderManager.addFolder(uri)) {
                    is SafFolderResult.Success -> {
                        val extraNote = if (reGrantId != null) {
                            " (Added as a separate folder; original revoked folder remains listed until removed or re-selected.)"
                        } else {
                            ""
                        }
                        _uiState.value = _uiState.value.copy(
                            message = "Folder \"${result.target.displayName}\" added to monitored scope.$extraNote",
                            isError = false,
                            lastTarget = result.target,
                            pendingReGrantTargetId = null
                        )
                        refreshAccessStatus()
                    }
                    is SafFolderResult.ReGranted -> {
                        _uiState.value = _uiState.value.copy(
                            message = "Access re-granted for folder \"${result.target.displayName}\".",
                            isError = false,
                            lastTarget = result.target,
                            pendingReGrantTargetId = null
                        )
                        refreshAccessStatus()
                    }
                    is SafFolderResult.Duplicate -> {
                        _uiState.value = _uiState.value.copy(
                            message = "Folder \"${result.existingTarget.displayName}\" is already monitored (root accessible).",
                            isError = false,
                            lastTarget = result.existingTarget,
                            pendingReGrantTargetId = null
                        )
                    }
                    is SafFolderResult.Cancelled -> {
                        _uiState.value = _uiState.value.copy(
                            message = "Folder selection was cancelled.",
                            isError = false,
                            pendingReGrantTargetId = null
                        )
                    }
                    is SafFolderResult.Error -> {
                        _uiState.value = _uiState.value.copy(
                            message = result.message,
                            isError = true,
                            pendingReGrantTargetId = null
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    message = "Unexpected error adding folder: ${ex.localizedMessage ?: ex::class.java.simpleName}",
                    isError = true,
                    pendingReGrantTargetId = null
                )
            }
        }
    }

    /**
     * Removes a folder from the monitored scope and releases its persistable permission.
     */
    fun onRemoveFolder(targetId: String) {
        scope.launch {
            try {
                val removed = safFolderManager.removeFolder(targetId)
                if (removed) {
                    _uiState.value = _uiState.value.copy(
                        message = "Folder removed from monitoring and permission released.",
                        isError = false
                    )
                    refreshAccessStatus()
                } else {
                    _uiState.value = _uiState.value.copy(
                        message = "Failed to remove folder.",
                        isError = true
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    message = "Failed to remove folder: ${ex.localizedMessage ?: ex::class.java.simpleName}",
                    isError = true
                )
            }
        }
    }

    /**
     * Clears current status notification banner.
     */
    fun clearMessage() {
        _uiState.value = _uiState.value.copy(message = null, isError = false)
    }

    class Factory(
        private val context: Context,
        private val repository: FileInventoryRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(FolderPickerViewModel::class.java)) {
                val manager = SafFolderManager.create(context.applicationContext, repository)
                return FolderPickerViewModel(manager) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
