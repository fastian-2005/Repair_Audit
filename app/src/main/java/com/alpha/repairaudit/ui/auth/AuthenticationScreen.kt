package com.alpha.repairaudit.ui.auth

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.alpha.repairaudit.ui.navigation.AuthMode

/**
 * Coordinates B5.1 PIN creation and B5.3/B5.4 PIN verification for the Authentication route.
 * Prevents overwriting an existing owner PIN unless the owner is already unlocked or verifies first.
 */
@Composable
fun AuthenticationScreen(
    mode: AuthMode,
    isSessionUnlocked: Boolean,
    pinCreationViewModel: PinCreationViewModel,
    pinVerificationViewModel: PinVerificationViewModel,
    onAuthSucceeded: (isInitialSetup: Boolean) -> Unit,
    onSwitchToSetup: () -> Unit,
    onBackClick: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    val creationState by pinCreationViewModel.uiState.collectAsState()
    var verifiedCurrentPinForChange by remember(mode, isSessionUnlocked) { mutableStateOf(false) }

    val hasExistingPin = creationState.isReplacingExistingPin
    val requireVerificationBeforeSetup =
        mode == AuthMode.SETUP && hasExistingPin && !isSessionUnlocked && !verifiedCurrentPinForChange

    if (mode == AuthMode.SETUP && !requireVerificationBeforeSetup) {
        PinCreationScreen(
            viewModel = pinCreationViewModel,
            onPinCreated = { onAuthSucceeded(true) },
            onBackClick = onBackClick,
            modifier = modifier
        )
    } else {
        PinVerificationScreen(
            viewModel = pinVerificationViewModel,
            onAccessGranted = {
                if (mode == AuthMode.SETUP) {
                    verifiedCurrentPinForChange = true
                } else {
                    onAuthSucceeded(false)
                }
            },
            onNavigateToMissingPinSetup = onSwitchToSetup,
            onBackClick = onBackClick,
            modifier = modifier
        )
    }
}
