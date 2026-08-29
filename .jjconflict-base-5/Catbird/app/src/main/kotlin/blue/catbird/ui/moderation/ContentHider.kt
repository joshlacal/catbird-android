package blue.catbird.ui.moderation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import blue.catbird.services.moderation.ModerationCause
import blue.catbird.services.moderation.ModerationUi

@Composable
fun ContentHider(
    modui: ModerationUi?,
    modifier: Modifier = Modifier,
    ignoreMute: Boolean = false,
    onShowDetails: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    if (modui == null || !modui.blur) {
        content()
        return
    }

    if (ignoreMute && modui.primaryCause is ModerationCause.Muted) {
        content()
        return
    }

    var isRevealed by remember { mutableStateOf(false) }
    val desc = ModerationCauseStrings.describe(modui.primaryCause)

    if (isRevealed) {
        Column(modifier = modifier) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Content warning: ${desc.name}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(onClick = { isRevealed = false }) {
                    Icon(Icons.Default.VisibilityOff, contentDescription = null, modifier = Modifier.padding(end = 4.dp))
                    Text("Hide")
                }
            }
            content()
        }
    } else {
        Box(
            modifier = modifier
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f))
                .then(
                    if (modui.noOverride && onShowDetails != null) Modifier.clickable(onClick = onShowDetails)
                    else Modifier
                )
                .padding(16.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                Text(
                    text = desc.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = desc.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 4.dp)
                )

                if (desc.source != null) {
                    val sourceText = if (desc.source == "the author") {
                        "Labeled by the author."
                    } else {
                        "Labeled by ${desc.source}. Learn more."
                    }
                    Text(
                        text = sourceText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(bottom = 4.dp)
                            .then(
                                if (onShowDetails != null) Modifier.clickable(onClick = onShowDetails)
                                else Modifier
                            )
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!modui.noOverride) {
                        OutlinedButton(onClick = { isRevealed = true }) {
                            Icon(Icons.Default.Visibility, contentDescription = null, modifier = Modifier.padding(end = 4.dp))
                            Text("Show")
                        }
                    }
                    if (onShowDetails != null) {
                        IconButton(onClick = onShowDetails) {
                            Icon(Icons.Default.Info, contentDescription = "Moderation details")
                        }
                    }
                }
            }
        }
    }
}
