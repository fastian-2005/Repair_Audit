package com.alpha.repairaudit.ui.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.alpha.repairaudit.ui.theme.RepairAuditTheme

/**
 * Stateful PIN verification screen with persisted retry delay & lockout enforcement (B5.3, B5.4).
 */
@Composable
fun PinVerificationScreen(
    viewModel: PinVerificationViewModel,
    onAccessGranted: () -> Unit,
    onNavigateToMissingPinSetup: () -> Unit,
    onBackClick: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshBlockStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.actions.collect { action ->
            when (action) {
                PinVerificationAction.AccessGranted -> onAccessGranted()
                PinVerificationAction.NavigateToPinSetup -> onNavigateToMissingPinSetup()
            }
        }
    }

    PinVerificationContent(
        uiState = uiState,
        onPinChanged = viewModel::onPinChanged,
        onTogglePinVisibility = viewModel::onTogglePinVisibility,
        onVerifyClick = viewModel::onVerifySubmit,
        onSetupMissingPinClick = viewModel::onSetupMissingPinClick,
        onBackClick = onBackClick,
        modifier = modifier
    )
}

/**
 * Stateless PIN verification UI showing retry warnings, cooldown timers, and lockout state.
 */
@Composable
fun PinVerificationContent(
    uiState: PinVerificationUiState,
    onPinChanged: (String) -> Unit,
    onTogglePinVisibility: () -> Unit,
    onVerifyClick: () -> Unit,
    onSetupMissingPinClick: () -> Unit,
    onBackClick: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Text(
                text = "Owner Verification Required",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
        }

        Text(
            text = "Enter your owner PIN to unlock protected repair session controls, activity timelines, and audit reports.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (uiState.isCheckingConfig) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        if (!uiState.isCheckingConfig && !uiState.hasConfiguredPin) {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "No Owner PIN Configured",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                    Text(
                        text = "Authentication is enabled, but no PIN verifier has been stored on this device yet. Create an owner PIN to secure protected screens.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                    Button(
                        onClick = onSetupMissingPinClick,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Create Owner PIN")
                    }
                }
            }
        } else {
            if (uiState.isBlocked) {
                val containerColor = if (uiState.isLockout) {
                    MaterialTheme.colorScheme.errorContainer
                } else {
                    MaterialTheme.colorScheme.tertiaryContainer
                }
                val contentColor = if (uiState.isLockout) {
                    MaterialTheme.colorScheme.onErrorContainer
                } else {
                    MaterialTheme.colorScheme.onTertiaryContainer
                }
                Surface(
                    color = containerColor,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Timer,
                            contentDescription = null,
                            tint = contentColor
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = if (uiState.isLockout) {
                                    "Temporary Lockout Active (${uiState.remainingBlockSeconds}s)"
                                } else {
                                    "Retry Delay Active (${uiState.remainingBlockSeconds}s)"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = contentColor
                            )
                            Text(
                                text = uiState.errorMessage ?: "Please wait before trying again.",
                                style = MaterialTheme.typography.bodySmall,
                                color = contentColor
                            )
                        }
                    }
                }
            } else if (!uiState.errorMessage.isNullOrBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.WarningAmber,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Text(
                            text = uiState.errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }

            OutlinedTextField(
                value = uiState.enteredPin,
                onValueChange = onPinChanged,
                label = { Text("Owner PIN") },
                placeholder = { Text("Enter your PIN") },
                singleLine = true,
                enabled = !uiState.isVerifying && !uiState.isBlocked && uiState.hasConfiguredPin,
                isError = !uiState.errorMessage.isNullOrBlank(),
                visualTransformation = if (uiState.isPinVisible) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.NumberPassword,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        if (uiState.canSubmit) onVerifyClick()
                    }
                ),
                trailingIcon = {
                    IconButton(onClick = onTogglePinVisibility) {
                        Icon(
                            imageVector = if (uiState.isPinVisible) {
                                Icons.Default.VisibilityOff
                            } else {
                                Icons.Default.Visibility
                            },
                            contentDescription = if (uiState.isPinVisible) "Hide PIN" else "Show PIN"
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )

            if (uiState.failedAttempts > 0 && !uiState.isBlocked) {
                Text(
                    text = "Failed attempts: ${uiState.failedAttempts} • ${uiState.attemptsRemainingBeforeLockout} attempt(s) remaining before temporary lockout",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Button(
                onClick = onVerifyClick,
                enabled = uiState.canSubmit,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
            ) {
                when {
                    uiState.isVerifying -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Verifying PIN...")
                    }
                    uiState.isBlocked -> {
                        Text("Wait ${uiState.remainingBlockSeconds}s")
                    }
                    else -> {
                        Text("Unlock & Enter Dashboard")
                    }
                }
            }
        }

        if (onBackClick != null) {
            TextButton(
                onClick = onBackClick,
                enabled = !uiState.isVerifying,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Back")
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PinVerificationLockoutPreview() {
    RepairAuditTheme {
        PinVerificationContent(
            uiState = PinVerificationUiState(
                isCheckingConfig = false,
                hasConfiguredPin = true,
                isBlocked = true,
                isLockout = true,
                remainingBlockMillis = 27_400L,
                failedAttempts = 5,
                attemptsRemainingBeforeLockout = 0,
                errorMessage = "Too many incorrect PIN attempts. Access is temporarily locked for 28s."
            ),
            onPinChanged = {},
            onTogglePinVisibility = {},
            onVerifyClick = {},
            onSetupMissingPinClick = {},
            onBackClick = {}
        )
    }
}
