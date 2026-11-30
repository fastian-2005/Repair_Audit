package com.alpha.repairaudit.ui.permissions

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Immutable UI state for [UsageAccessGuidanceScreen].
 */
data class UsageAccessGuidanceUiState(
    val status: UsageAccessStatus = UsageAccessStatus.DENIED,
    val statusMessage: String = "",
    val lastCheckedEpochMillis: Long? = null,
    val whyRequiredSummary: String = "Android requires explicit Usage Access permission before an app can read UsageStatsManager foreground and background transition events.",
    val collectedSignals: List<String> = defaultCollectedSignals(),
    val privacyBoundaries: List<String> = defaultPrivacyBoundaries(),
    val settingsLaunchError: String? = null
) {
    val isGranted: Boolean
        get() = status == UsageAccessStatus.GRANTED

    companion object {
        fun defaultCollectedSignals(): List<String> = listOf(
            "Which app packages moved to the foreground or background during an active repair session.",
            "Chronological app-activity timeline entries paired with screen/keyguard and USB state events.",
            "Accurate gap reporting if Usage Access is missing or revoked before or during a session."
        )

        fun defaultPrivacyBoundaries(): List<String> = listOf(
            "Does NOT read screen contents, passwords, messages, or keystrokes inside other apps.",
            "Does NOT grant access to other apps' private internal files or exact USB/MTP file names.",
            "Used only for supported app-activity collection; never runs full file scans in Lightweight standby."
        )
    }
}

/**
 * ViewModel managing Usage Access permission status inspection and settings guidance (B4.1).
 */
class UsageAccessViewModel(
    private val usageAccessManager: UsageAccessManager
) : ViewModel() {

    private val _uiState = MutableStateFlow(UsageAccessGuidanceUiState())
    val uiState: StateFlow<UsageAccessGuidanceUiState> = _uiState.asStateFlow()

    init {
        refreshStatus()
    }

    /**
     * Re-evaluates the current Usage Access permission status.
     */
    fun refreshStatus() {
        val result = usageAccessManager.checkStatus()
        _uiState.value = _uiState.value.copy(
            status = result.status,
            statusMessage = result.statusMessage,
            lastCheckedEpochMillis = result.checkedAtEpochMillis
        )
    }

    /**
     * Records an actionable message if launching Android's Usage Access settings failed.
     */
    fun onSettingsLaunchFailed(reason: String) {
        _uiState.value = _uiState.value.copy(
            settingsLaunchError = reason
        )
    }

    fun clearLaunchError() {
        _uiState.value = _uiState.value.copy(settingsLaunchError = null)
    }

    class Factory(
        private val context: Context
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(UsageAccessViewModel::class.java)) {
                return UsageAccessViewModel(UsageAccessManager.create(context.applicationContext)) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
