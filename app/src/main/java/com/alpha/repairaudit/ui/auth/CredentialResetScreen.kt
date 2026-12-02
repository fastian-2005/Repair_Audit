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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.LockReset
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import com.alpha.repairaudit.security.pin.PinValidator
import com.alpha.repairaudit.ui.theme.RepairAuditTheme

/**
 * Stateful Credential Reset screen (B5.6) allowing safe PIN rotation or removal after verifying
 * the current PIN, without deleting or compromising stored session/evidence data.
 */
@Composable
fun CredentialResetScreen(
    viewModel: CredentialResetViewModel,
    onOpenCreatePin: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshStatus()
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
                CredentialResetAction.OpenCreatePin -> onOpenCreatePin()
                CredentialResetAction.Done -> onDone()
            }
        }
    }

    CredentialResetContent(
        uiState = uiState,
        onModeSelected = viewModel::onModeSelected,
        onCurrentPinChanged = viewModel::onCurrentPinChanged,
        onNewPinChanged = viewModel::onNewPinChanged,
        onConfirmNewPinChanged = viewModel::onConfirmNewPinChanged,
        onToggleCurrentPinVisibility = viewModel::onToggleCurrentPinVisibility,
        onToggleNewPinVisibility = viewModel::onToggleNewPinVisibility,
        onToggleConfirmPinVisibility = viewModel::onToggleConfirmPinVisibility,
        onAcknowledgeRemoveChanged = viewModel::onAcknowledgeRemoveChanged,
        onSubmitClick = viewModel::onSubmit,
        onCreatePinClick = viewModel::onCreatePinClick,
        onDoneClick = viewModel::onDoneClick,
        modifier = modifier
    )
}

/**
 * Stateless Credential Reset UI.
 */
@Composable
fun CredentialResetContent(
    uiState: CredentialResetUiState,
    onModeSelected: (CredentialResetMode) -> Unit,
    onCurrentPinChanged: (String) -> Unit,
    onNewPinChanged: (String) -> Unit,
    onConfirmNewPinChanged: (String) -> Unit,
    onToggleCurrentPinVisibility: () -> Unit,
    onToggleNewPinVisibility: () -> Unit,
    onToggleConfirmPinVisibility: () -> Unit,
    onAcknowledgeRemoveChanged: (Boolean) -> Unit,
    onSubmitClick: () -> Unit,
    onCreatePinClick: () -> Unit,
    onDoneClick: () -> Unit,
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
                imageVector = Icons.Default.LockReset,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Text(
                text = "Change or remove your PIN",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
        }

        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top
            ) {
                Icon(
                    imageVector = Icons.Default.Shield,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Your repair checks and reports stay saved",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Text(
                        text = "Changing your PIN does not delete your repair checks or reports.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }
        }

        if (!uiState.successMessage.isNullOrBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Text(
                        text = if (uiState.successMessage.contains("removed", ignoreCase = true)) {
                            "PIN lock is off. Your repair checks and reports are still here."
                        } else {
                            "Your PIN was updated. Your repair checks and reports are still here."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        }

        if (!uiState.hasConfiguredPin) {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "No PIN set yet",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Create a PIN to protect your repair checks and reports.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = onCreatePinClick,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Create App PIN")
                    }
                    OutlinedButton(
                        onClick = onDoneClick,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Back to Settings")
                    }
                }
            }
            return@Column
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FilterChip(
                selected = uiState.mode == CredentialResetMode.CHANGE_PIN,
                onClick = { onModeSelected(CredentialResetMode.CHANGE_PIN) },
                label = { Text("Change PIN") },
                modifier = Modifier.weight(1f)
            )
            FilterChip(
                selected = uiState.mode == CredentialResetMode.REMOVE_PIN,
                onClick = { onModeSelected(CredentialResetMode.REMOVE_PIN) },
                label = { Text("Remove PIN") },
                modifier = Modifier.weight(1f)
            )
        }

        if (uiState.isBlocked || !uiState.generalError.isNullOrBlank()) {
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
                    if (uiState.isBlocked) {
                        Icon(
                            imageVector = Icons.Default.Timer,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                    Text(
                        text = uiState.generalError?.let { com.alpha.repairaudit.ui.components.consumerCopy(it) }
                            ?: "Please wait before trying again."
                            ?: "Retry delay active (${uiState.remainingBlockSeconds}s).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
        }

        OutlinedTextField(
            value = uiState.currentPin,
            onValueChange = onCurrentPinChanged,
            label = { Text("Current App PIN") },
            placeholder = { Text("Enter your current PIN") },
            singleLine = true,
            enabled = !uiState.isSubmitting && !uiState.isBlocked,
            isError = uiState.currentPinError != null,
            supportingText = uiState.currentPinError?.let { error -> { Text(error) } },
            visualTransformation = if (uiState.isCurrentPinVisible) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.NumberPassword,
                imeAction = if (uiState.mode == CredentialResetMode.CHANGE_PIN) {
                    ImeAction.Next
                } else {
                    ImeAction.Done
                }
            ),
            trailingIcon = {
                IconButton(onClick = onToggleCurrentPinVisibility) {
                    Icon(
                        imageVector = if (uiState.isCurrentPinVisible) {
                            Icons.Default.VisibilityOff
                        } else {
                            Icons.Default.Visibility
                        },
                        contentDescription = if (uiState.isCurrentPinVisible) "Hide PIN" else "Show PIN"
                    )
                }
            },
            modifier = Modifier.fillMaxWidth()
        )

        if (uiState.mode == CredentialResetMode.CHANGE_PIN) {
            OutlinedTextField(
                value = uiState.newPin,
                onValueChange = onNewPinChanged,
                label = { Text("New App PIN") },
                placeholder = { Text("${PinValidator.MIN_PIN_LENGTH}–${PinValidator.MAX_PIN_LENGTH} digits") },
                singleLine = true,
                enabled = !uiState.isSubmitting && !uiState.isBlocked,
                isError = uiState.newPinError != null,
                supportingText = uiState.newPinError?.let { error -> { Text(error) } },
                visualTransformation = if (uiState.isNewPinVisible) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.NumberPassword,
                    imeAction = ImeAction.Next
                ),
                trailingIcon = {
                    IconButton(onClick = onToggleNewPinVisibility) {
                        Icon(
                            imageVector = if (uiState.isNewPinVisible) {
                                Icons.Default.VisibilityOff
                            } else {
                                Icons.Default.Visibility
                            },
                            contentDescription = if (uiState.isNewPinVisible) "Hide PIN" else "Show PIN"
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = uiState.confirmNewPin,
                onValueChange = onConfirmNewPinChanged,
                label = { Text("Confirm New App PIN") },
                placeholder = { Text("Re-enter new PIN") },
                singleLine = true,
                enabled = !uiState.isSubmitting && !uiState.isBlocked,
                isError = uiState.confirmPinError != null,
                supportingText = uiState.confirmPinError?.let { error -> { Text(error) } },
                visualTransformation = if (uiState.isConfirmPinVisible) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.NumberPassword,
                    imeAction = ImeAction.Done
                ),
                trailingIcon = {
                    IconButton(onClick = onToggleConfirmPinVisibility) {
                        Icon(
                            imageVector = if (uiState.isConfirmPinVisible) {
                                Icons.Default.VisibilityOff
                            } else {
                                Icons.Default.Visibility
                            },
                            contentDescription = if (uiState.isConfirmPinVisible) "Hide PIN" else "Show PIN"
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )

            Button(
                onClick = onSubmitClick,
                enabled = uiState.canSubmit,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
            ) {
                if (uiState.isSubmitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Updating PIN...")
                } else if (uiState.isBlocked) {
                    Text("Wait ${uiState.remainingBlockSeconds}s")
                } else {
                    Text("Save new PIN")
                }
            }
        } else {
            Card(
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.65f)
                ),
                onClick = { onAcknowledgeRemoveChanged(!uiState.acknowledgeRemovePinConsequence) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Checkbox(
                        checked = uiState.acknowledgeRemovePinConsequence,
                        onCheckedChange = onAcknowledgeRemoveChanged
                    )
                    Text(
                        text = "Without a PIN, anyone who can open the app can view your repair checks and reports.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                }
            }

            Button(
                onClick = onSubmitClick,
                enabled = uiState.canSubmit,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
            ) {
                if (uiState.isSubmitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onError
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Removing PIN...")
                } else if (uiState.isBlocked) {
                    Text("Wait ${uiState.remainingBlockSeconds}s")
                } else {
                    Text("Remove PIN")
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun CredentialResetPreview() {
    RepairAuditTheme {
        CredentialResetContent(
            uiState = CredentialResetUiState(
                mode = CredentialResetMode.CHANGE_PIN,
                hasConfiguredPin = true,
                currentPin = "2580",
                newPin = "7531",
                confirmNewPin = "7531"
            ),
            onModeSelected = {},
            onCurrentPinChanged = {},
            onNewPinChanged = {},
            onConfirmNewPinChanged = {},
            onToggleCurrentPinVisibility = {},
            onToggleNewPinVisibility = {},
            onToggleConfirmPinVisibility = {},
            onAcknowledgeRemoveChanged = {},
            onSubmitClick = {},
            onCreatePinClick = {},
            onDoneClick = {}
        )
    }
}
