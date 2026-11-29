package com.alpha.repairaudit.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.alpha.repairaudit.security.pin.PinAuthManager
import com.alpha.repairaudit.security.pin.PinCreationResult
import com.alpha.repairaudit.security.pin.PinValidator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Immutable UI state for B5.1 PIN Creation Screen.
 */
data class PinCreationUiState(
    val pin: String = "",
    val confirmPin: String = "",
    val isPinVisible: Boolean = false,
    val isConfirmPinVisible: Boolean = false,
    val pinError: String? = null,
    val confirmError: String? = null,
    val generalError: String? = null,
    val isSaving: Boolean = false,
    val isReplacingExistingPin: Boolean = false
) {
    val canSubmit: Boolean
        get() = !isSaving && pin.isNotEmpty() && confirmPin.isNotEmpty()
}

/**
 * One-shot navigation actions from [PinCreationViewModel].
 */
sealed interface PinCreationAction {
    data object PinCreated : PinCreationAction
}

/**
 * ViewModel coordinating PIN input validation and salted PBKDF2 storage (B5.1, B5.2).
 */
class PinCreationViewModel(
    private val pinAuthManager: PinAuthManager,
    coroutineScope: CoroutineScope? = null
) : ViewModel() {

    private val scope: CoroutineScope = coroutineScope ?: viewModelScope

    private val _uiState = MutableStateFlow(PinCreationUiState())
    val uiState: StateFlow<PinCreationUiState> = _uiState.asStateFlow()

    private val _actions = MutableSharedFlow<PinCreationAction>(extraBufferCapacity = 4)
    val actions: SharedFlow<PinCreationAction> = _actions.asSharedFlow()

    init {
        scope.launch {
            pinAuthManager.observeHasPin().collect { exists ->
                _uiState.value = _uiState.value.copy(isReplacingExistingPin = exists)
            }
        }
    }

    fun onPinChanged(value: String) {
        val current = _uiState.value
        val confirmErr = if (current.confirmPin.isNotEmpty() && value != current.confirmPin) {
            "PINs do not match."
        } else {
            null
        }
        _uiState.value = current.copy(
            pin = value,
            pinError = null,
            confirmError = confirmErr,
            generalError = null
        )
    }

    fun onConfirmPinChanged(value: String) {
        val current = _uiState.value
        val confirmErr = if (value.isNotEmpty() && value != current.pin) {
            "PINs do not match."
        } else {
            null
        }
        _uiState.value = current.copy(
            confirmPin = value,
            confirmError = confirmErr,
            generalError = null
        )
    }

    fun onTogglePinVisibility() {
        _uiState.value = _uiState.value.copy(isPinVisible = !_uiState.value.isPinVisible)
    }

    fun onToggleConfirmPinVisibility() {
        _uiState.value = _uiState.value.copy(isConfirmPinVisible = !_uiState.value.isConfirmPinVisible)
    }

    fun onCreatePinSubmit() {
        val current = _uiState.value
        if (current.isSaving) return

        // Fast client-side check before invoking PBKDF2 storage
        val validation = PinValidator.validate(current.pin, current.confirmPin)
        if (validation is com.alpha.repairaudit.security.pin.PinValidationResult.Invalid) {
            _uiState.value = current.copy(
                pinError = validation.pinError,
                confirmError = validation.confirmError,
                generalError = null
            )
            return
        }

        _uiState.value = current.copy(
            isSaving = true,
            pinError = null,
            confirmError = null,
            generalError = null
        )

        scope.launch {
            try {
                when (val result = pinAuthManager.createPin(current.pin, current.confirmPin)) {
                    PinCreationResult.Success -> {
                        _uiState.value = _uiState.value.copy(
                            pin = "",
                            confirmPin = "",
                            isSaving = false,
                            pinError = null,
                            confirmError = null,
                            generalError = null
                        )
                        _actions.tryEmit(PinCreationAction.PinCreated)
                    }
                    is PinCreationResult.ValidationFailed -> {
                        _uiState.value = _uiState.value.copy(
                            isSaving = false,
                            pinError = result.pinError,
                            confirmError = result.confirmError
                        )
                    }
                    is PinCreationResult.Error -> {
                        _uiState.value = _uiState.value.copy(
                            isSaving = false,
                            generalError = result.message
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            }
        }
    }

    class Factory(
        private val pinAuthManager: PinAuthManager
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(PinCreationViewModel::class.java)) {
                return PinCreationViewModel(pinAuthManager) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
