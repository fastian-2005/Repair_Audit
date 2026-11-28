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
    coroutineScope: CoroutineScope? = null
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
     * Checks and refreshes the persistent access status across all monitored folders.
     */
    fun refreshAccessStatus() {
        scope.launch {
            _uiState.value = _uiState.value.copy(isCheckingAccess = true)
            val updated = safFolderManager.getMonitoredFoldersWithStatus()
            _monitoredFolders.value = updated

            val anyRevokedOrUnavailable = updated.any {
                (it.accessStatus is FolderAccessStatus.PermissionRevoked) ||
                        (it.accessStatus is FolderAccessStatus.TargetUnavailable)
            }

            _uiState.value = _uiState.value.copy(
                isCheckingAccess = false,
                hasRevokedOrUnavailableAccess = anyRevokedOrUnavailable
            )
        }
    }

    /**
     * Runs recursive folder enumeration and incremental SHA-256 hashing on a specific monitored target.
     */
    fun enumerateFolder(target: ScanTarget) {
        scope.launch {
            _uiState.value = _uiState.value.copy(
                isEnumerating = true,
                enumeratingTargetId = target.id
            )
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
                "Scan partial for \"${target.displayName}\": ${enumResult.totalFilesCount} files, ${enumResult.errors.size} error(s)."
            }

            _uiState.value = _uiState.value.copy(
                isEnumerating = false,
                enumeratingTargetId = null,
                lastEnumerationResult = enumResult,
                message = summaryMsg,
                isError = !enumResult.isComplete && enumResult.errors.any { it.isFatal }
            )
        }
    }

    /**
     * Handles the folder URI returned by the SAF OpenDocumentTree contract.
     */
    fun onFolderSelected(uri: Uri?) {
        scope.launch {
            when (val result = safFolderManager.addFolder(uri)) {
                is SafFolderResult.Success -> {
                    _uiState.value = _uiState.value.copy(
                        message = "Folder \"${result.target.displayName}\" added to monitored scope.",
                        isError = false,
                        lastTarget = result.target
                    )
                    refreshAccessStatus()
                }
                is SafFolderResult.ReGranted -> {
                    _uiState.value = _uiState.value.copy(
                        message = "Access re-granted for folder \"${result.target.displayName}\".",
                        isError = false,
                        lastTarget = result.target
                    )
                    refreshAccessStatus()
                }
                is SafFolderResult.Duplicate -> {
                    _uiState.value = _uiState.value.copy(
                        message = "Folder \"${result.existingTarget.displayName}\" is already monitored and accessible.",
                        isError = false,
                        lastTarget = result.existingTarget
                    )
                }
                is SafFolderResult.Cancelled -> {
                    _uiState.value = _uiState.value.copy(
                        message = "Folder selection was cancelled.",
                        isError = false
                    )
                }
                is SafFolderResult.Error -> {
                    _uiState.value = _uiState.value.copy(
                        message = result.message,
                        isError = true
                    )
                }
            }
        }
    }

    /**
     * Removes a folder from the monitored scope and releases its persistable permission.
     */
    fun onRemoveFolder(targetId: String) {
        scope.launch {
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
