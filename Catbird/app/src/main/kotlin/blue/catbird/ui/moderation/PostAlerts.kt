package blue.catbird.ui.moderation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import blue.catbird.services.moderation.LabelSeverity
import blue.catbird.services.moderation.ModerationCause

@Composable
fun PostAlerts(
    causes: List<ModerationCause>,
    modifier: Modifier = Modifier,
    onShowDetails: ((ModerationCause) -> Unit)? = null,
) {
    val alertCauses = causes.filter {
        when (it) {
            is ModerationCause.Label -> it.def.severity in listOf(LabelSeverity.ALERT, LabelSeverity.INFORM)
            is ModerationCause.Muted, is ModerationCause.MutedWord, is ModerationCause.HiddenPost -> true
            else -> false
        }
    }.distinctBy { cause ->
        if (cause is ModerationCause.Label) {
            "label:${cause.label}:${cause.labelerDid}"
        } else {
            cause.toString()
        }
    }

    if (alertCauses.isEmpty()) return

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        for (cause in alertCauses) {
            val isAlert = (cause as? ModerationCause.Label)?.def?.severity == LabelSeverity.ALERT
            val bgColor = if (isAlert) {
                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
            }
            val contentColor = if (isAlert) {
                MaterialTheme.colorScheme.onErrorContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }

            val desc = ModerationCauseStrings.describe(cause)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(bgColor)
                    .then(
                        if (onShowDetails != null) Modifier.clickable { onShowDetails(cause) }
                        else Modifier
                    )
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = if (isAlert) Icons.Default.Warning else Icons.Default.Info,
                    contentDescription = null,
                    tint = contentColor
                )
                Text(
                    text = desc.name,
                    style = MaterialTheme.typography.labelMedium,
                    color = contentColor
                )
            }
        }
    }
}

/**
 * "+n" / "n labels applied" pill — the Labels-on-me entry point (M5).
 */
@Composable
fun LabelsAppliedPill(
    count: Int,
    standalone: Boolean = false,
    onClick: () -> Unit = {}
) {
    if (count <= 0) return

    val text = if (standalone) {
        if (count == 1) "1 label applied" else "$count labels applied"
    } else {
        "+$count"
    }

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.Label,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 2.dp)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
