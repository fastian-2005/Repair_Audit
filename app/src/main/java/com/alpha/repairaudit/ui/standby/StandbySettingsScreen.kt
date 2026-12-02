package com.alpha.repairaudit.ui.standby

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.ui.theme.RepairAuditTheme

/**
 * Stateful Standby Settings screen (B3.1) wired to [StandbyViewModel] -> [MonitoringController].
 */
@Composable
fun StandbySettingsScreen(
    viewModel: StandbyViewModel,
    onOpenStandbyStatus: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsState()

    StandbySettingsContent(
        uiState = uiState,
        onEnableClick = viewModel::enableStandby,
        onPauseClick = viewModel::pauseStandby,
        onDisableClick = viewModel::disableStandby,
        onOpenStandbyStatus = onOpenStandbyStatus,
        modifier = modifier
    )
}

/**
 * Stateless Standby Settings UI (B3.1) allowing the owner to enable, pause, or disable
 * Lightweight Standby via the agreed operating-mode contract.
 */
@Composable
fun StandbySettingsContent(
    uiState: StandbyUiState,
    onEnableClick: () -> Unit,
    onPauseClick: () -> Unit,
    onDisableClick: () -> Unit,
    onOpenStandbyStatus: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "Background check settings",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Choose whether to check available phone activity between repairs.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        StandbyStateSummaryCard(uiState = uiState)

        if (!uiState.statusMessage.isNullOrBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = com.alpha.repairaudit.ui.components.consumerCopy(uiState.statusMessage),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }

        if (!uiState.errorMessage.isNullOrBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = com.alpha.repairaudit.ui.components.consumerCopy(uiState.errorMessage),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(14.dp)
                )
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
                Text(
                    text = "Background check controls",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )

                val inFullSession = uiState.operatingMode == OperatingMode.FULL_REPAIR_SESSION

                Button(
                    onClick = onEnableClick,
                    enabled = !uiState.isUpdating &&
                        !inFullSession &&
                        uiState.displayState != StandbyDisplayState.ENABLED,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (uiState.isUpdating) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    } else {
                        Icon(
                            imageVector = Icons.Default.PlayCircle,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(
                        if (uiState.displayState == StandbyDisplayState.PAUSED) {
                            "Resume / Enable Background checks"
                        } else {
                            "Enable Background checks"
                        }
                    )
                }

                OutlinedButton(
                    onClick = onPauseClick,
                    enabled = !uiState.isUpdating &&
                        !inFullSession &&
                        uiState.displayState == StandbyDisplayState.ENABLED,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Default.PauseCircle,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Pause background checks")
                }

                OutlinedButton(
                    onClick = onDisableClick,
                    enabled = !uiState.isUpdating &&
                        (uiState.displayState != StandbyDisplayState.DISABLED || uiState.standbyPreferenceEnabled),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Default.StopCircle,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Turn off background checks")
                }

                if (inFullSession) {
                    Text(
                        text = "A repair check is running. Background checks cannot start now. Turning them off here prevents them from restarting after the repair.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top
            ) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "How background checks work",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Text(
                        text = "Background checks record available app and cable activity, not file changes. Your phone may delay them. Records are kept for three days. Repair checks pause background checks.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }
        }

        OutlinedButton(
            onClick = onOpenStandbyStatus,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("See recent checks and pauses")
        }
    }
}

@Composable
internal fun StandbyStateSummaryCard(
    uiState: StandbyUiState,
    modifier: Modifier = Modifier
) {
    val (stateLabel, containerColor, contentColor) = when (uiState.displayState) {
        StandbyDisplayState.ENABLED -> Triple(
            "Enabled",
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer
        )
        StandbyDisplayState.PAUSED -> Triple(
            "Paused",
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer
        )
        StandbyDisplayState.DISABLED -> Triple(
            "Disabled",
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    val reasonText = when (uiState.pauseReason) {
        StandbyPauseReason.OWNER_PAUSED -> "Paused manually by owner. Resume when you want periodic background checks again."
        StandbyPauseReason.SYSTEM_PAUSED -> if (uiState.isWorkScheduled == false) {
            "Background checks are turned on but are not running."
        } else {
            "Your phone may have paused these checks to save battery."
        }
        StandbyPauseReason.ACTIVE_FULL_SESSION -> "Paused while your repair check runs."
        StandbyPauseReason.NONE -> when (uiState.displayState) {
            StandbyDisplayState.ENABLED -> when {
                uiState.hasVerifiedCollection ->
                    "Background checks are running."
                uiState.isWorkScheduled == true ->
                    "Waiting for the first background check."
                else ->
                    "Background checks mode is enabled."
            }
            StandbyDisplayState.DISABLED -> "Background checks is turned off."
            StandbyDisplayState.PAUSED -> "Background checks is paused."
        }
    }

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "Background checks: $stateLabel",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = contentColor
            )
            Text(
                text = reasonText,
                style = MaterialTheme.typography.bodySmall,
                color = contentColor
            )
            Text(
                text = "Your phone may pause or delay these checks to save battery.",
                style = MaterialTheme.typography.labelSmall,
                color = contentColor.copy(alpha = 0.85f)
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun StandbySettingsPreview() {
    RepairAuditTheme {
        StandbySettingsContent(
            uiState = StandbyUiState(
                isLoading = false,
                displayState = StandbyDisplayState.ENABLED,
                operatingMode = OperatingMode.LIGHTWEIGHT_STANDBY,
                standbyPreferenceEnabled = true
            ),
            onEnableClick = {},
            onPauseClick = {},
            onDisableClick = {},
            onOpenStandbyStatus = {}
        )
    }
}
