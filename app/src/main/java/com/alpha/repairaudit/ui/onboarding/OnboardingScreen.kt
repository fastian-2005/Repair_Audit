package com.alpha.repairaudit.ui.onboarding

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.WorkHistory
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.alpha.repairaudit.ui.capabilities.CanMonitorScreen
import com.alpha.repairaudit.ui.capabilities.CannotMonitorScreen
import com.alpha.repairaudit.ui.theme.RepairAuditTheme

/**
 * Stateful Onboarding flow screen connecting capability disclosures, limitation acknowledgment,
 * storage scope selection, and setup completion tracking.
 */
@Composable
fun OnboardingScreen(
    viewModel: OnboardingViewModel,
    onOpenSafFolderPicker: () -> Unit,
    onOpenMediaStoreAccess: () -> Unit,
    onOpenUsageAccessGuidance: () -> Unit = {},
    onCompleteOnboarding: (configureAuthNow: Boolean) -> Unit,
    onReturnToDashboard: () -> Unit,
    onBackToWelcome: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsState()

    BackHandler(enabled = uiState.currentStep != OnboardingStep.CAN_MONITOR) {
        viewModel.onPreviousStep()
    }

    LaunchedEffect(viewModel) {
        viewModel.navigationActions.collect { action ->
            when (action) {
                OnboardingNavigationAction.OpenSafFolderPicker -> onOpenSafFolderPicker()
                OnboardingNavigationAction.OpenMediaStoreAccess -> onOpenMediaStoreAccess()
                OnboardingNavigationAction.OpenUsageAccessGuidance -> onOpenUsageAccessGuidance()
                is OnboardingNavigationAction.CompleteOnboarding -> {
                    onCompleteOnboarding(action.configureAuthNow)
                }
                OnboardingNavigationAction.ReturnToDashboard -> onReturnToDashboard()
                OnboardingNavigationAction.BackToWelcome -> onBackToWelcome()
            }
        }
    }

    OnboardingContent(
        uiState = uiState,
        onLimitationsAcknowledgedChange = viewModel::onLimitationsAcknowledgedChange,
        onNextStep = viewModel::onNextStep,
        onPreviousStep = viewModel::onPreviousStep,
        onOpenSafFolderSetup = viewModel::onOpenSafFolderSetup,
        onOpenMediaStoreSetup = viewModel::onOpenMediaStoreSetup,
        onOpenUsageAccessSetup = viewModel::onOpenUsageAccessSetup,
        onFinishOnboarding = viewModel::onFinishOnboarding,
        onReturnToDashboard = viewModel::onReturnToCompletedSetupDestination,
        modifier = modifier
    )
}

/**
 * Stateless UI for the 4-step first-launch onboarding experience.
 */
@Composable
fun OnboardingContent(
    uiState: OnboardingUiState,
    onLimitationsAcknowledgedChange: (Boolean) -> Unit,
    onNextStep: () -> Unit,
    onPreviousStep: () -> Unit,
    onOpenSafFolderSetup: () -> Unit,
    onOpenMediaStoreSetup: () -> Unit,
    onFinishOnboarding: (configureAuthNow: Boolean) -> Unit,
    onReturnToDashboard: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenUsageAccessSetup: () -> Unit = {}
) {
    Column(modifier = modifier.fillMaxSize()) {
        // Header + step indicator
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Step ${uiState.currentStep.stepNumber} of ${OnboardingStep.totalSteps}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = listOf("How it works", "What may be missed", "Choose files", "Protect reports")[uiState.currentStep.stepNumber - 1],
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            LinearProgressIndicator(
                progress = { uiState.progressFraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
            )

            // Re-entry safeguard banner if onboarding was already completed earlier
            if (uiState.hasCompletedOnboarding) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Setup already completed.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                        }
                        TextButton(onClick = onReturnToDashboard) {
                            Text("Skip to App")
                        }
                    }
                }
            }
        }

        // Step content
        when (uiState.currentStep) {
            OnboardingStep.CAN_MONITOR -> {
                com.alpha.repairaudit.ui.components.RepairGuide(
                    onBack = onPreviousStep, onNext = onNextStep, modifier = Modifier.weight(1f))
            }

            OnboardingStep.CANNOT_MONITOR -> {
                CannotMonitorScreen(
                    items = uiState.cannotMonitorItems,
                    requiresAcknowledgment = true,
                    isAcknowledged = uiState.limitationsAcknowledged,
                    onAcknowledgedChange = onLimitationsAcknowledgedChange,
                    secondaryButtonLabel = "Back",
                    onSecondaryClick = onPreviousStep,
                    primaryButtonLabel = "Next",
                    onPrimaryClick = onNextStep,
                    modifier = Modifier.weight(1f)
                )
            }

            OnboardingStep.SCOPE_SETUP -> {
                ScopeSetupStepContent(
                    onOpenSafFolderSetup = onOpenSafFolderSetup,
                    onOpenMediaStoreSetup = onOpenMediaStoreSetup,
                    onOpenUsageAccessSetup = onOpenUsageAccessSetup,
                    onPreviousStep = onPreviousStep,
                    onNextStep = onNextStep,
                    modifier = Modifier.weight(1f)
                )
            }

            OnboardingStep.FINISH_AND_AUTH -> {
                FinishAndAuthStepContent(
                    hasConfiguredAuth = uiState.hasConfiguredAuth,
                    isSubmitting = uiState.isSubmitting,
                    onPreviousStep = onPreviousStep,
                    onFinishWithAuthSetup = { onFinishOnboarding(true) },
                    onFinishWithoutAuthSetup = { onFinishOnboarding(false) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun ScopeSetupStepContent(
    onOpenSafFolderSetup: () -> Unit,
    onOpenMediaStoreSetup: () -> Unit,
    onOpenUsageAccessSetup: () -> Unit,
    onPreviousStep: () -> Unit,
    onNextStep: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "Choose what to check",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Open each choice below and follow the steps on your phone. Only the folders and media you allow can be checked.",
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
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.FolderOpen,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Folders to check",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Text(
                    text = "Tap Choose folders. Open Documents or Downloads, then tap Use this folder.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = onOpenSafFolderSetup,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Choose folders")
                }
            }
        }

        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.PhotoLibrary,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Photos and videos",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Text(
                    text = "Choose photos, videos or audio to check. You can allow selected items instead of your whole library.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = onOpenMediaStoreSetup,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Choose photos, videos and audio")
                }
            }
        }

        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.History,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Apps opened",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Text(
                    text = "Allow app activity access in phone settings to record which apps are opened. The app cannot see what happens inside them.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = onOpenUsageAccessSetup,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Allow app activity checks")
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "Your starting check must finish before phone activity is checked. If a folder cannot be checked, allow access and try again.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.padding(14.dp)
            )
        }

        Spacer(modifier = Modifier.weight(1f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onPreviousStep,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Back")
            }
            Button(
                onClick = onNextStep,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
            ) {
                Text("Next")
                Spacer(modifier = Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun FinishAndAuthStepContent(
    hasConfiguredAuth: Boolean,
    isSubmitting: Boolean,
    onPreviousStep: () -> Unit,
    onFinishWithAuthSetup: () -> Unit,
    onFinishWithoutAuthSetup: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "You’re ready",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Next, protect your reports with a PIN. From Home, start a repair check and wait for the starting check to finish.",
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
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.WorkHistory,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Background checks",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Optional background checks record available phone activity between repairs. They do not check your files, and your phone may delay them.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Protect your reports",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (hasConfiguredAuth) {
                            "Owner authentication is already configured."
                        } else {
                            "A PIN helps protect your repair controls and reports when someone else has your unlocked phone."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        Button(
            onClick = onFinishWithAuthSetup,
            enabled = !isSubmitting,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
        ) {
            Text(
                if (hasConfiguredAuth) {
                    "Complete Setup & Verify Lock"
                } else {
                    "Set Up Owner Lock & Finish"
                }
            )
        }

        OutlinedButton(
            onClick = onFinishWithoutAuthSetup,
            enabled = !isSubmitting,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
        ) {
            Text("Finish & Open Home")
        }

        TextButton(
            onClick = onPreviousStep,
            enabled = !isSubmitting,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Back")
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun OnboardingScopeStepPreview() {
    RepairAuditTheme {
        OnboardingContent(
            uiState = OnboardingUiState(currentStep = OnboardingStep.SCOPE_SETUP),
            onLimitationsAcknowledgedChange = {},
            onNextStep = {},
            onPreviousStep = {},
            onOpenSafFolderSetup = {},
            onOpenMediaStoreSetup = {},
            onFinishOnboarding = {},
            onReturnToDashboard = {}
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun OnboardingFinishStepPreview() {
    RepairAuditTheme {
        OnboardingContent(
            uiState = OnboardingUiState(
                currentStep = OnboardingStep.FINISH_AND_AUTH,
                hasCompletedOnboarding = true
            ),
            onLimitationsAcknowledgedChange = {},
            onNextStep = {},
            onPreviousStep = {},
            onOpenSafFolderSetup = {},
            onOpenMediaStoreSetup = {},
            onFinishOnboarding = {},
            onReturnToDashboard = {}
        )
    }
}
