package com.alpha.repairaudit.ui.permissions

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.alpha.repairaudit.core.model.CapabilityStatus
import com.alpha.repairaudit.core.repository.FileInventoryRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Overall session readiness classification shown on [PermissionReadinessScreen].
 */
enum class ReadinessLevel {
    READY_FULL,
    READY_WITH_RESTRICTIONS,
    ACTION_REQUIRED
}

/**
 * Immutable UI state for [PermissionReadinessScreen] (B4.5).
 */
data class PermissionReadinessUiState(
    val isChecking: Boolean = true,
    val readinessLevel: ReadinessLevel = ReadinessLevel.ACTION_REQUIRED,
    val availableItems: List<CheckedPermissionItem> = emptyList(),
    val restrictedItems: List<CheckedPermissionItem> = emptyList(),
    val deniedItems: List<CheckedPermissionItem> = emptyList(),
    val unavailableOrUnsupportedItems: List<CheckedPermissionItem> = emptyList(),
    val statusMessage: String? = null
) {
    val totalCount: Int
        get() = availableItems.size + restrictedItems.size + deniedItems.size + unavailableOrUnsupportedItems.size
}

/**
 * ViewModel for B4.5 Permission Readiness Screen.
 */
class PermissionReadinessViewModel(
    private val statusChecker: PermissionStatusChecker,
    coroutineScope: CoroutineScope? = null
) : ViewModel() {

    private val scope: CoroutineScope = coroutineScope ?: viewModelScope

    private val _uiState = MutableStateFlow(PermissionReadinessUiState())
    val uiState: StateFlow<PermissionReadinessUiState> = _uiState.asStateFlow()

    init {
        refreshReadiness()
    }

    fun refreshReadiness() {
        scope.launch {
            _uiState.value = _uiState.value.copy(isChecking = true)
            try {
                val report = statusChecker.checkAll()
                val available = report.items.filter { it.status == CapabilityStatus.GRANTED }
                val restricted = report.items.filter { it.status == CapabilityStatus.LIMITED }
                val denied = report.items.filter { it.status == CapabilityStatus.DENIED }
                val unavailable = report.items.filter {
                    it.status == CapabilityStatus.UNAVAILABLE || it.status == CapabilityStatus.UNSUPPORTED
                }

                val criticalMissing = report.items.any {
                    it.isCriticalForFullSession &&
                        (it.status == CapabilityStatus.DENIED || it.status == CapabilityStatus.UNAVAILABLE)
                }
                val anyRestrictedOrOptionalMissing =
                    restricted.isNotEmpty() || denied.isNotEmpty() || unavailable.isNotEmpty()

                val level = when {
                    criticalMissing -> ReadinessLevel.ACTION_REQUIRED
                    anyRestrictedOrOptionalMissing -> ReadinessLevel.READY_WITH_RESTRICTIONS
                    else -> ReadinessLevel.READY_FULL
                }

                _uiState.value = PermissionReadinessUiState(
                    isChecking = false,
                    readinessLevel = level,
                    availableItems = available,
                    restrictedItems = restricted,
                    deniedItems = denied,
                    unavailableOrUnsupportedItems = unavailable,
                    statusMessage = null
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isChecking = false,
                    readinessLevel = ReadinessLevel.ACTION_REQUIRED,
                    statusMessage = "Failed to evaluate permission readiness: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }
        }
    }

    fun onNotificationPermissionResult(granted: Boolean) {
        _uiState.value = _uiState.value.copy(
            statusMessage = if (granted) {
                "Session notifications enabled."
            } else {
                "Notification permission denied. You can still enable notifications later in App Settings."
            }
        )
        refreshReadiness()
    }

    fun onResolutionLaunchFailed(message: String) {
        _uiState.value = _uiState.value.copy(statusMessage = message)
    }

    fun clearMessage() {
        _uiState.value = _uiState.value.copy(statusMessage = null)
    }

    class Factory(
        private val context: Context,
        private val inventoryRepository: FileInventoryRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(PermissionReadinessViewModel::class.java)) {
                return PermissionReadinessViewModel(
                    PermissionStatusChecker.create(context.applicationContext, inventoryRepository)
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
