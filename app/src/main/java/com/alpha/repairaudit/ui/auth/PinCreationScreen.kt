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
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.alpha.repairaudit.security.pin.PinValidator
import com.alpha.repairaudit.ui.theme.RepairAuditTheme

/**
 * Stateful first-time / owner PIN creation screen (B5.1).
 */
@Composable
fun PinCreationScreen(
    viewModel: PinCreationViewModel,
    onPinCreated: () -> Unit,
    onBackClick: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsState()

    LaunchedEffect(viewModel) {
        viewModel.actions.collect { action ->
            when (action) {
                PinCreationAction.PinCreated -> onPinCreated()
            }
        }
    }

    PinCreationContent(
        uiState = uiState,
        onPinChanged = viewModel::onPinChanged,
        onConfirmPinChanged = viewModel::onConfirmPinChanged,
        onTogglePinVisibility = viewModel::onTogglePinVisibility,
        onToggleConfirmPinVisibility = viewModel::onToggleConfirmPinVisibility,
        onSubmitClick = viewModel::onCreatePinSubmit,
        onBackClick = onBackClick,
        modifier = modifier
    )
}

/**
 * Stateless PIN creation form with validation feedback and accessibility toggles.
 */
@Composable
fun PinCreationContent(
    uiState: PinCreationUiState,
    onPinChanged: (String) -> Unit,
    onConfirmPinChanged: (String) -> Unit,
    onTogglePinVisibility: () -> Unit,
    onToggleConfirmPinVisibility: () -> Unit,
    onSubmitClick: () -> Unit,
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
                text = if (uiState.isReplacingExistingPin) {
                    "Update Owner PIN"
                } else {
                    "Create Owner PIN"
                },
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
        }

        Text(
            text = "Protect repair baselines, active session controls, and audit reports from unauthorized changes if the device is unlocked during repair.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "PIN Requirements",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "• Use ${PinValidator.MIN_PIN_LENGTH} to ${PinValidator.MAX_PIN_LENGTH} numeric digits (0–9).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "• Avoid repeated digits (e.g., 0000) or simple sequences (e.g., 1234).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "• Stored only as a salted PBKDF2-HMAC-SHA256 verifier protected by Android Keystore.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (!uiState.generalError.isNullOrBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = uiState.generalError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        OutlinedTextField(
            value = uiState.pin,
            onValueChange = onPinChanged,
            label = { Text("Enter Owner PIN") },
            placeholder = { Text("${PinValidator.MIN_PIN_LENGTH}–${PinValidator.MAX_PIN_LENGTH} digits") },
            singleLine = true,
            enabled = !uiState.isSaving,
            isError = uiState.pinError != null,
            supportingText = uiState.pinError?.let { error -> { Text(error) } },
            visualTransformation = if (uiState.isPinVisible) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.NumberPassword,
                imeAction = ImeAction.Next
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

        OutlinedTextField(
            value = uiState.confirmPin,
            onValueChange = onConfirmPinChanged,
            label = { Text("Confirm Owner PIN") },
            placeholder = { Text("Re-enter PIN") },
            singleLine = true,
            enabled = !uiState.isSaving,
            isError = uiState.confirmError != null,
            supportingText = uiState.confirmError?.let { error -> { Text(error) } },
            visualTransformation = if (uiState.isConfirmPinVisible) {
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
                    if (uiState.canSubmit) onSubmitClick()
                }
            ),
            trailingIcon = {
                IconButton(onClick = onToggleConfirmPinVisibility) {
                    Icon(
                        imageVector = if (uiState.isConfirmPinVisible) {
                            Icons.Default.VisibilityOff
                        } else {
                            Icons.Default.Visibility
                        },
                        contentDescription = if (uiState.isConfirmPinVisible) {
                            "Hide confirmation PIN"
                        } else {
                            "Show confirmation PIN"
                        }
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
            if (uiState.isSaving) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Securing PIN...")
            } else {
                Text(
                    if (uiState.isReplacingExistingPin) {
                        "Save New Owner PIN"
                    } else {
                        "Save PIN & Continue"
                    }
                )
            }
        }

        if (onBackClick != null) {
            TextButton(
                onClick = onBackClick,
                enabled = !uiState.isSaving,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Back")
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PinCreationScreenPreview() {
    RepairAuditTheme {
        PinCreationContent(
            uiState = PinCreationUiState(
                pin = "2580",
                confirmPin = "2581",
                confirmError = "PINs do not match."
            ),
            onPinChanged = {},
            onConfirmPinChanged = {},
            onTogglePinVisibility = {},
            onToggleConfirmPinVisibility = {},
            onSubmitClick = {},
            onBackClick = {}
        )
    }
}
