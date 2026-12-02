package com.alpha.repairaudit.ui.evidence

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.ui.theme.RepairAuditTheme

/**
 * UI presentation metadata for [EvidenceClassification] (B8.5).
 * Ensures [EvidenceClassification.INFERRED] findings are never presented as confirmed events.
 */
data class EvidenceClassificationPresentation(
    val label: String,
    val shortLabel: String,
    val caveatText: String,
    val icon: ImageVector
)

fun EvidenceClassification.presentation(): EvidenceClassificationPresentation = when (this) {
    EvidenceClassification.OBSERVED -> EvidenceClassificationPresentation(
        label = "Observed",
        shortLabel = "Observed",
        caveatText = "Directly captured from an Android API, provider query, or file read at the recorded timestamp.",
        icon = Icons.Default.Visibility
    )
    EvidenceClassification.INFERRED -> EvidenceClassificationPresentation(
        label = "Inferred (Not Confirmed)",
        shortLabel = "Inferred",
        caveatText = "Derived by comparing baseline and follow-up scans or heuristics. Does not prove who acted, exact change time, or confirmed file identity.",
        icon = Icons.AutoMirrored.Filled.CompareArrows
    )
    EvidenceClassification.UNAVAILABLE -> EvidenceClassificationPresentation(
        label = "Unavailable",
        shortLabel = "Unavailable",
        caveatText = "Could not be observed or verified due to revoked access, provider failure, or monitoring gap. Never fabricated or assumed deleted.",
        icon = Icons.Default.WarningAmber
    )
}

@Composable
private fun EvidenceClassification.colors(): Pair<Color, Color> = when (this) {
    EvidenceClassification.OBSERVED ->
        MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
    EvidenceClassification.INFERRED ->
        MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
    EvidenceClassification.UNAVAILABLE ->
        MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
}

/**
 * Reusable pill badge visually distinguishing OBSERVED, INFERRED, and UNAVAILABLE evidence (B8.5).
 */
@Composable
fun EvidenceClassificationBadge(
    classification: EvidenceClassification,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val meta = classification.presentation()
    val (bg, fg) = classification.colors()
    Surface(
        color = bg,
        shape = RoundedCornerShape(8.dp),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = meta.icon,
                contentDescription = com.alpha.repairaudit.ui.components.friendlyStatus(classification.name),
                tint = fg,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = com.alpha.repairaudit.ui.components.friendlyStatus(classification.name),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = fg
            )
        }
    }
}

/**
 * Detailed classification callout banner explaining evidence reliability boundaries (B8.5).
 */
@Composable
fun EvidenceClassificationCallout(
    classification: EvidenceClassification,
    modifier: Modifier = Modifier
) {
    val meta = classification.presentation()
    val (bg, fg) = classification.colors()
    Surface(
        color = bg.copy(alpha = 0.85f),
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                imageVector = meta.icon,
                contentDescription = com.alpha.repairaudit.ui.components.friendlyStatus(classification.name),
                tint = fg,
                modifier = Modifier.size(20.dp)
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = com.alpha.repairaudit.ui.components.friendlyStatus(classification.name),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = fg
                )
                Text(
                    text = when (classification) {
                        EvidenceClassification.OBSERVED -> "Recorded by the app at the time shown."
                        EvidenceClassification.INFERRED -> "Found by comparing checks. This does not show who acted or exactly when."
                        EvidenceClassification.UNAVAILABLE -> "The app could not check this. Missing access does not mean a file was deleted."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = fg
                )
            }
        }
    }
}

/**
 * Compact legend card explaining how OBSERVED, INFERRED, and UNAVAILABLE evidence differ (B8.5).
 */
@Composable
fun EvidenceClassificationLegendCard(modifier: Modifier = Modifier) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
        ),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "How to read results",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            EvidenceClassification.entries.forEach { classification ->
                val meta = classification.presentation()
                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    EvidenceClassificationBadge(
                        classification = classification,
                        compact = true
                    )
                    Text(
                        text = when (classification) {
                        EvidenceClassification.OBSERVED -> "Recorded by the app at the time shown."
                        EvidenceClassification.INFERRED -> "Found by comparing checks. This does not show who acted or exactly when."
                        EvidenceClassification.UNAVAILABLE -> "The app could not check this. Missing access does not mean a file was deleted."
                    },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun EvidenceClassificationComponentsPreview() {
    RepairAuditTheme {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EvidenceClassificationBadge(EvidenceClassification.OBSERVED)
                EvidenceClassificationBadge(EvidenceClassification.INFERRED)
                EvidenceClassificationBadge(EvidenceClassification.UNAVAILABLE)
            }
            EvidenceClassificationCallout(EvidenceClassification.INFERRED)
            EvidenceClassificationLegendCard()
        }
    }
}
