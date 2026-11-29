package com.alpha.repairaudit.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.alpha.repairaudit.security.pin.PinAuthManager
import com.alpha.repairaudit.security.pin.PinResetResult
import com.alpha.repairaudit.security.pin.PinRetryPolicy
import com.alpha.repairaudit.ui.navigation.SetupStateStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Credential reset operation mode for B5.6.
 */
enum class CredentialResetMode {
    CHANGE_PIN,
    REMOVE_PIN
}

/**
 * Immutable UI state for B5.6 Safe Credential Reset.
 */
data class CredentialResetUiState(
    val mode: CredentialResetMode = CredentialResetMode.CHANGE_PIN,
    val hasConfiguredPin: Boolean = true,
    val currentPin: String = "",
    val newPin: String = "",
    val confirmNewPin: String = "",
    val isCurrentPinVisible: Boolean = false,
    val isNewPinVisible: Boolean = false,
    val isConfirmPinVisible: Boolean = false,
    val acknowledgeRemovePinConsequence: Boolean = false,
    val currentPinError: String? = null,
    val newPinError: String? = null,
    val confirmPinError: String? = null,
    val generalError: String? = null,
    val successMessage: String? = null,
    val isSubmitting: Boolean = false,
    val isBlocked: Boolean = false,
    val isLockout: Boolean = false,
    val remainingBlockMillis: Long = 0L,
    val failedAttempts: Int = 0,
    val attemptsRemainingBeforeLockout: Int = PinRetryPolicy.DEFAULT_MAX_ATTEMPTS_BEFORE_LOCKOUT
) {
    val remainingBlockSeconds: Long
        get() = PinAuthManager.ceilSeconds(remainingBlockMillis)

    val canSubmit: Boolean
        get() = hasConfiguredPin &&
            !isSubmitting &&
            !isBlocked &&
            currentPin.isNotEmpty() &&
            when (mode) {
                CredentialResetMode.CHANGE_PIN ->
                    newPin.isNotEmpty() && confirmNewPin.isNotEmpty()
                CredentialResetMode.REMOVE_PIN ->
                    acknowledgeRemovePinConsequence
            }
}

/**
 * One-shot navigation actions emitted by [CredentialResetViewModel].
 */
sealed interface CredentialResetAction {
    data object OpenCreatePin : CredentialResetAction
    data object Done : CredentialResetAction
}

/**
 * Coordinates safe PIN rotation and credential removal (B5.6) with current-PIN verification,
 * retry/lockout protection, and strict preservation of all session and evidence records.
 */
class CredentialResetViewModel(
    private val pinAuthManager: PinAuthManager,
    private val setupStateStore: SetupStateStore,
    coroutineScope: CoroutineScope? = null,
    private val enableCountdownTicker: Boolean = true,
    private val tickIntervalMillis: Long = 500L
) : ViewModel() {

    private val scope: CoroutineScope = coroutineScope ?: viewModelScope

    private val _uiState = MutableStateFlow(CredentialResetUiState())
    val uiState: StateFlow<CredentialResetUiState> = _uiState.asStateFlow()

    private val _actions = MutableSharedFlow<CredentialResetAction>(extraBufferCapacity = 4)
    val actions: SharedFlow<CredentialResetAction> = _actions.asSharedFlow()

    private var tickerJob: Job? = null

    init {
        refreshStatus()
    }

    fun refreshStatus() {
        scope.launch {
            try {
                val hasPin = pinAuthManager.hasPin()
                val block = pinAuthManager.getCurrentBlockStatus()
                _uiState.value = _uiState.value.copy(
                    hasConfiguredPin = hasPin,
                    isBlocked = block.isBlocked,
                    isLockout = block.isLockout,
                    remainingBlockMillis = block.remainingMillis,
                    failedAttempts = block.failedAttempts,
                    attemptsRemainingBeforeLockout = block.attemptsRemainingBeforeLockout,
                    generalError = if (block.isBlocked) {
                        PinAuthManager.formatBlockedMessage(block.remainingMillis, block.isLockout)
                    } else if (_uiState.value.isBlocked) {
                        null
                    } else {
                        _uiState.value.generalError
                    }
                )
                if (block.isBlocked) {
                    startCountdownTickerIfEnabled()
                } else {
                    stopCountdownTicker()
                }
            } catch (ce: CancellationException) {
                throw ce
            }
        }
    }

    fun onModeSelected(mode: CredentialResetMode) {
        _uiState.value = _uiState.value.copy(
            mode = mode,
            currentPinError = null,
            newPinError = null,
            confirmPinError = null,
            generalError = if (_uiState.value.isBlocked) _uiState.value.generalError else null,
            successMessage = null
        )
    }

    fun onCurrentPinChanged(value: String) {
        _uiState.value = _uiState.value.copy(
            currentPin = value,
            currentPinError = null,
            generalError = if (_uiState.value.isBlocked) _uiState.value.generalError else null,
            successMessage = null
        )
    }

    fun onNewPinChanged(value: String) {
        val current = _uiState.value
        val confirmErr = if (current.confirmNewPin.isNotEmpty() && value != current.confirmNewPin) {
            "PINs do not match."
        } else {
            null
        }
        _uiState.value = current.copy(
            newPin = value,
            newPinError = null,
            confirmPinError = confirmErr,
            generalError = if (current.isBlocked) current.generalError else null,
            successMessage = null
        )
    }

    fun onConfirmNewPinChanged(value: String) {
        val current = _uiState.value
        val confirmErr = if (value.isNotEmpty() && value != current.newPin) {
            "PINs do not match."
        } else {
            null
        }
        _uiState.value = current.copy(
            confirmNewPin = value,
            confirmPinError = confirmErr,
            generalError = if (current.isBlocked) current.generalError else null,
            successMessage = null
        )
    }

    fun onToggleCurrentPinVisibility() {
        _uiState.value = _uiState.value.copy(
            isCurrentPinVisible = !_uiState.value.isCurrentPinVisible
        )
    }

    fun onToggleNewPinVisibility() {
        _uiState.value = _uiState.value.copy(
            isNewPinVisible = !_uiState.value.isNewPinVisible
        )
    }

    fun onToggleConfirmPinVisibility() {
        _uiState.value = _uiState.value.copy(
            isConfirmPinVisible = !_uiState.value.isConfirmPinVisible
        )
    }

    fun onAcknowledgeRemoveChanged(acknowledged: Boolean) {
        _uiState.value = _uiState.value.copy(
            acknowledgeRemovePinConsequence = acknowledged,
            successMessage = null
        )
    }

    fun onSubmit() {
        val state = _uiState.value
        if (!state.canSubmit) return

        _uiState.value = state.copy(
            isSubmitting = true,
            currentPinError = null,
            newPinError = null,
            confirmPinError = null,
            generalError = null,
            successMessage = null
        )

        scope.launch {
            try {
                val result = when (state.mode) {
                    CredentialResetMode.CHANGE_PIN -> pinAuthManager.changePin(
                        currentPin = state.currentPin,
                        newPin = state.newPin,
                        confirmNewPin = state.confirmNewPin
                    )
                    CredentialResetMode.REMOVE_PIN -> pinAuthManager.resetAndClearCredentials(
                        currentPin = state.currentPin
                    )
                }

                when (result) {
                    PinResetResult.PinUpdated -> {
                        stopCountdownTicker()
                        setupStateStore.markAuthConfigured()
                        _uiState.value = _uiState.value.copy(
                            hasConfiguredPin = true,
                            currentPin = "",
                            newPin = "",
                            confirmNewPin = "",
                            isSubmitting = false,
                            isBlocked = false,
                            isLockout = false,
                            remainingBlockMillis = 0L,
                            failedAttempts = 0,
                            attemptsRemainingBeforeLockout = PinRetryPolicy.DEFAULT_MAX_ATTEMPTS_BEFORE_LOCKOUT,
                            successMessage = "Owner PIN updated with a new salted PBKDF2 verifier. All existing session records and evidence remain preserved."
                        )
                    }
                    PinResetResult.CredentialsCleared -> {
                        stopCountdownTicker()
                        setupStateStore.clearAuthConfiguration()
                        _uiState.value = _uiState.value.copy(
                            hasConfiguredPin = false,
                            currentPin = "",
                            newPin = "",
                            confirmNewPin = "",
                            acknowledgeRemovePinConsequence = false,
                            isSubmitting = false,
                            isBlocked = false,
                            isLockout = false,
                            remainingBlockMillis = 0L,
                            failedAttempts = 0,
                            attemptsRemainingBeforeLockout = PinRetryPolicy.DEFAULT_MAX_ATTEMPTS_BEFORE_LOCKOUT,
                            successMessage = "Owner PIN lock removed safely. Existing repair sessions, scans, and evidence records were not deleted."
                        )
                    }
                    is PinResetResult.ValidationFailed -> {
                        _uiState.value = _uiState.value.copy(
                            isSubmitting = false,
                            currentPinError = result.currentPinError,
                            newPinError = result.newPinError,
                            confirmPinError = result.confirmPinError
                        )
                    }
                    is PinResetResult.AuthFailed -> {
                        val blocked = result.appliedBlockMillis > 0L
                        _uiState.value = _uiState.value.copy(
                            currentPin = "",
                            isSubmitting = false,
                            isBlocked = blocked,
                            isLockout = result.isLockout,
                            remainingBlockMillis = result.appliedBlockMillis,
                            failedAttempts = result.failedAttempts,
                            attemptsRemainingBeforeLockout = result.attemptsRemainingBeforeLockout,
                            currentPinError = if (!blocked) result.message else null,
                            generalError = if (blocked) result.message else null
                        )
                        if (blocked) {
                            startCountdownTickerIfEnabled()
                        }
                    }
                    is PinResetResult.Blocked -> {
                        _uiState.value = _uiState.value.copy(
                            currentPin = "",
                            isSubmitting = false,
                            isBlocked = true,
                            isLockout = result.isLockout,
                            remainingBlockMillis = result.remainingMillis,
                            failedAttempts = result.failedAttempts,
                            generalError = result.message
                        )
                        startCountdownTickerIfEnabled()
                    }
                    PinResetResult.NotConfigured -> {
                        stopCountdownTicker()
                        _uiState.value = _uiState.value.copy(
                            hasConfiguredPin = false,
                            currentPin = "",
                            isSubmitting = false,
                            generalError = "No owner PIN is currently configured."
                        )
                    }
                    is PinResetResult.Error -> {
                        _uiState.value = _uiState.value.copy(
                            isSubmitting = false,
                            generalError = result.message
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            }
        }
    }

    fun onCreatePinClick() {
        _actions.tryEmit(CredentialResetAction.OpenCreatePin)
    }

    fun onDoneClick() {
        _actions.tryEmit(CredentialResetAction.Done)
    }

    private fun startCountdownTickerIfEnabled() {
        if (!enableCountdownTicker) return
        if (tickerJob?.isActive == true) return
        tickerJob = scope.launch {
            while (true) {
                delay(tickIntervalMillis)
                val block = pinAuthManager.getCurrentBlockStatus()
                if (!block.isBlocked) {
                    _uiState.value = _uiState.value.copy(
                        isBlocked = false,
                        isLockout = false,
                        remainingBlockMillis = 0L,
                        failedAttempts = block.failedAttempts,
                        attemptsRemainingBeforeLockout = block.attemptsRemainingBeforeLockout,
                        generalError = null
                    )
                    break
                } else {
                    _uiState.value = _uiState.value.copy(
                        isBlocked = true,
                        isLockout = block.isLockout,
                        remainingBlockMillis = block.remainingMillis,
                        failedAttempts = block.failedAttempts,
                        attemptsRemainingBeforeLockout = block.attemptsRemainingBeforeLockout,
                        generalError = PinAuthManager.formatBlockedMessage(
                            remainingMillis = block.remainingMillis,
                            isLockout = block.isLockout
                        )
                    )
                }
            }
            tickerJob = null
        }
    }

    private fun stopCountdownTicker() {
        tickerJob?.cancel()
        tickerJob = null
    }

    override fun onCleared() {
        stopCountdownTicker()
        super.onCleared()
    }

    class Factory(
        private val pinAuthManager: PinAuthManager,
        private val setupStateStore: SetupStateStore
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(CredentialResetViewModel::class.java)) {
                return CredentialResetViewModel(pinAuthManager, setupStateStore) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
