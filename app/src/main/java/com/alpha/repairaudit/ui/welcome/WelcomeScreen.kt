package com.alpha.repairaudit.ui.welcome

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
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.alpha.repairaudit.ui.theme.RepairAuditTheme

/**
 * Stateful Welcome screen connected to [WelcomeViewModel].
 */
@Composable
fun WelcomeScreen(
    viewModel: WelcomeViewModel,
    onNavigateToOnboarding: () -> Unit,
    onNavigateToAuthentication: () -> Unit,
    onNavigateToDashboard: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsState()

    LaunchedEffect(viewModel) {
        viewModel.navigationActions.collect { action ->
            when (action) {
                WelcomeNavigationAction.ToOnboarding -> onNavigateToOnboarding()
                WelcomeNavigationAction.ToAuthentication -> onNavigateToAuthentication()
                WelcomeNavigationAction.ToDashboard -> onNavigateToDashboard()
            }
        }
    }

    WelcomeContent(
        uiState = uiState,
        onStartFirstTimeSetupClick = viewModel::onStartFirstTimeSetupClick,
        onContinueExistingSetupClick = viewModel::onContinueExistingSetupClick,
        modifier = modifier
    )
}

/**
 * Stateless Welcome UI explaining the Repair Session Audit purpose, honest scope boundaries,
 * and first-time setup entry actions.
 */
@Composable
fun WelcomeContent(
    uiState: WelcomeUiState,
    onStartFirstTimeSetupClick: () -> Unit,
    onContinueExistingSetupClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(56.dp))
        Text("Repair Audit", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        Text("Know what changed during a repair.", style = MaterialTheme.typography.headlineSmall)
        Text("Check your selected files before handing over your phone. When it comes back, see what changed in one clear report.",
            style = MaterialTheme.typography.bodyLarge)
        Button(onClick = onStartFirstTimeSetupClick, modifier = Modifier.fillMaxWidth().height(56.dp)) {
            Text(if (uiState.hasCompletedOnboarding) "Review setup" else "Start Setup")
        }
        if (uiState.secondaryActionLabel != null) {
            OutlinedButton(onClick = onContinueExistingSetupClick, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Text(if (uiState.hasConfiguredAuth && !uiState.isSessionUnlocked) "Unlock Repair Audit" else "Go to home")
            }
        }
        listOf(
            "1  Choose your folders" to "You decide which files and photos to check.",
            "2  Start a repair check" to "Save a starting record before handing over your phone.",
            "3  Review the results" to "Compare your files and see recorded phone activity after repair."
        ).forEach { (title, description) ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(description, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

    }
}

@Preview(showBackground = true)
@Composable
private fun WelcomeScreenFirstTimePreview() {
    RepairAuditTheme {
        WelcomeContent(
            uiState = WelcomeUiState(hasCompletedOnboarding = false),
            onStartFirstTimeSetupClick = {},
            onContinueExistingSetupClick = {}
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun WelcomeScreenReturningUserPreview() {
    RepairAuditTheme {
        WelcomeContent(
            uiState = WelcomeUiState(
                hasCompletedOnboarding = true,
                hasConfiguredAuth = true,
                isSessionUnlocked = false
            ),
            onStartFirstTimeSetupClick = {},
            onContinueExistingSetupClick = {}
        )
    }
}
