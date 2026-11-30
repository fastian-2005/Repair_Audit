package com.alpha.repairaudit.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.alpha.repairaudit.security.pin.PinAuthManager
import com.alpha.repairaudit.security.pin.PinRetryPolicy
import com.alpha.repairaudit.security.pin.PinVerificationOutcome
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
 * Immutable UI state for B5.3 PIN Verification and B5.4 Retry Protection.
 */
data class PinVerificationUiState(
    val enteredPin: String = "",
    val isPinVisible: Boolean = false,
    val isVerifying: Boolean = false,
    val isCheckingConfig: Boolean = true,
    val hasConfiguredPin: Boolean = true,
    val isBlocked: Boolean = false,
    val isLockout: Boolean = false,
    val remainingBlockMillis: Long = 0L,
    val failedAttempts: Int = 0,
    val attemptsRemainingBeforeLockout: Int = PinRetryPolicy.DEFAULT_MAX_ATTEMPTS_BEFORE_LOCKOUT,
    val errorMessage: String? = null
) {
    val remainingBlockSeconds: Long
        get() = PinAuthManager.ceilSeconds(remainingBlockMillis)

    val canSubmit: Boolean
        get() = !isCheckingConfig &&
            hasConfiguredPin &&
            !isVerifying &&
            !isBlocked &&
            enteredPin.isNotEmpty()
}

/**
 * One-shot navigation actions from [PinVerificationViewModel].
 */
sealed interface PinVerificationAction {
    data object AccessGranted : PinVerificationAction
    data object NavigateToPinSetup : PinVerificationAction
}

/**
 * ViewModel handling credential verification and retry/lockout protection (B5.3, B5.4).
 */
class PinVerificationViewModel(
    private val pinAuthManager: PinAuthManager,
    coroutineScope: CoroutineScope? = null,
    private val enableCountdownTicker: Boolean = true,
    private val tickIntervalMillis: Long = 500L
) : ViewModel() {

    private val scope: CoroutineScope = coroutineScope ?: viewModelScope

    private val _uiState = MutableStateFlow(PinVerificationUiState())
    val uiState: StateFlow<PinVerificationUiState> = _uiState.asStateFlow()

    private val _actions = MutableSharedFlow<PinVerificationAction>(extraBufferCapacity = 4)
    val actions: SharedFlow<PinVerificationAction> = _actions.asSharedFlow()

    private var tickerJob: Job? = null

    init {
        refreshBlockStatus()
    }

    fun refreshBlockStatus() {
        scope.launch {
            try {
                val hasPin = pinAuthManager.hasPin()
                val status = pinAuthManager.getCurrentBlockStatus()
                _uiState.value = _uiState.value.copy(
                    isCheckingConfig = false,
                    hasConfiguredPin = hasPin,
                    isBlocked = status.isBlocked,
                    isLockout = status.isLockout,
                    remainingBlockMillis = status.remainingMillis,
                    failedAttempts = status.failedAttempts,
                    attemptsRemainingBeforeLockout = status.attemptsRemainingBeforeLockout,
                    errorMessage = if (status.isBlocked) {
                        PinAuthManager.formatBlockedMessage(status.remainingMillis, status.isLockout)
                    } else if (_uiState.value.isBlocked) {
                        null
                    } else {
                        _uiState.value.errorMessage
                    }
                )
                if (status.isBlocked) {
                    startCountdownTickerIfEnabled()
                } else {
                    stopCountdownTicker()
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                _uiState.value = _uiState.value.copy(
                    isCheckingConfig = false,
                    errorMessage = "Unable to check PIN verification state: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            }
        }
    }

    fun onPinChanged(value: String) {
        val current = _uiState.value
        _uiState.value = current.copy(
            enteredPin = value,
            errorMessage = if (current.isBlocked) current.errorMessage else null
        )
    }

    fun onTogglePinVisibility() {
        _uiState.value = _uiState.value.copy(isPinVisible = !_uiState.value.isPinVisible)
    }

    fun onVerifySubmit() {
        val current = _uiState.value
        if (!current.canSubmit) return

        val candidate = current.enteredPin
        _uiState.value = current.copy(isVerifying = true, errorMessage = null)

        scope.launch {
            try {
                when (val outcome = pinAuthManager.verifyPin(candidate)) {
                    PinVerificationOutcome.Success -> {
                        stopCountdownTicker()
                        _uiState.value = _uiState.value.copy(
                            enteredPin = "",
                            isVerifying = false,
                            isBlocked = false,
                            isLockout = false,
                            remainingBlockMillis = 0L,
                            failedAttempts = 0,
                            attemptsRemainingBeforeLockout = PinRetryPolicy.DEFAULT_MAX_ATTEMPTS_BEFORE_LOCKOUT,
                            errorMessage = null
                        )
                        _actions.tryEmit(PinVerificationAction.AccessGranted)
                    }
                    is PinVerificationOutcome.InvalidPin -> {
                        val blocked = outcome.appliedBlockMillis > 0L
                        _uiState.value = _uiState.value.copy(
                            enteredPin = "",
                            isVerifying = false,
                            isBlocked = blocked,
                            isLockout = outcome.isLockout,
                            remainingBlockMillis = outcome.appliedBlockMillis,
                            failedAttempts = outcome.failedAttempts,
                            attemptsRemainingBeforeLockout = outcome.attemptsRemainingBeforeLockout,
                            errorMessage = outcome.message
                        )
                        if (blocked) {
                            startCountdownTickerIfEnabled()
                        }
                    }
                    is PinVerificationOutcome.Blocked -> {
                        _uiState.value = _uiState.value.copy(
                            enteredPin = "",
                            isVerifying = false,
                            isBlocked = true,
                            isLockout = outcome.isLockout,
                            remainingBlockMillis = outcome.remainingMillis,
                            failedAttempts = outcome.failedAttempts,
                            errorMessage = outcome.message
                        )
                        startCountdownTickerIfEnabled()
                    }
                    PinVerificationOutcome.NotConfigured -> {
                        stopCountdownTicker()
                        _uiState.value = _uiState.value.copy(
                            enteredPin = "",
                            isVerifying = false,
                            hasConfiguredPin = false,
                            isBlocked = false,
                            remainingBlockMillis = 0L,
                            errorMessage = "No owner PIN is stored yet. Set up an owner PIN to continue."
                        )
                    }
                    is PinVerificationOutcome.StorageError -> {
                        _uiState.value = _uiState.value.copy(
                            enteredPin = "",
                            isVerifying = false,
                            errorMessage = outcome.message
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            }
        }
    }

    fun onSetupMissingPinClick() {
        if (!_uiState.value.hasConfiguredPin) {
            _actions.tryEmit(PinVerificationAction.NavigateToPinSetup)
        }
    }

    private fun startCountdownTickerIfEnabled() {
        if (!enableCountdownTicker) return
        if (tickerJob?.isActive == true) return
        tickerJob = scope.launch {
            while (true) {
                delay(tickIntervalMillis)
                val status = pinAuthManager.getCurrentBlockStatus()
                if (!status.isBlocked) {
                    _uiState.value = _uiState.value.copy(
                        isBlocked = false,
                        isLockout = false,
                        remainingBlockMillis = 0L,
                        failedAttempts = status.failedAttempts,
                        attemptsRemainingBeforeLockout = status.attemptsRemainingBeforeLockout,
                        errorMessage = null
                    )
                    break
                } else {
                    _uiState.value = _uiState.value.copy(
                        isBlocked = true,
                        isLockout = status.isLockout,
                        remainingBlockMillis = status.remainingMillis,
                        failedAttempts = status.failedAttempts,
                        attemptsRemainingBeforeLockout = status.attemptsRemainingBeforeLockout,
                        errorMessage = PinAuthManager.formatBlockedMessage(
                            remainingMillis = status.remainingMillis,
                            isLockout = status.isLockout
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
        private val pinAuthManager: PinAuthManager
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(PinVerificationViewModel::class.java)) {
                return PinVerificationViewModel(pinAuthManager) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
