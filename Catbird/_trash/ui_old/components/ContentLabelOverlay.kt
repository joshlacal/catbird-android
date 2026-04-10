package blue.catbird.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import blue.catbird.ui.theme.CatbirdThemePreview

/**
 * Overlay that blurs / hides content behind a content warning.
 *
 * @param label Content warning label (e.g. "Sensitive Content", "NSFW").
 * @param isRevealed Whether the content behind the overlay is currently revealed.
 * @param onToggleReveal Callback to toggle the revealed state.
 * @param modifier Modifier applied to the outer container.
 * @param content The composable content that may be hidden.
 */
@Composable
fun ContentLabelOverlay(
    label: String,
    isRevealed: Boolean,
    onToggleReveal: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(modifier = modifier) {
        // Underlying content — blur when not revealed
        Box(
            modifier = if (!isRevealed) {
                Modifier.blur(24.dp)
            } else {
                Modifier
            },
        ) {
            content()
        }

        // Overlay scrim + label
        if (!isRevealed) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.6f))
                    .clickable(onClick = onToggleReveal),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(16.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.VisibilityOff,
                        contentDescription = null,
                        modifier = Modifier.size(32.dp),
                        tint = MaterialTheme.colorScheme.inverseOnSurface,
                    )
                    Text(
                        text = label,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.inverseOnSurface,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    TextButton(onClick = onToggleReveal) {
                        Text(
                            text = "Tap to reveal",
                            color = MaterialTheme.colorScheme.inversePrimary,
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Previews
// ---------------------------------------------------------------------------

@Preview(showBackground = true)
@Composable
private fun ContentLabelOverlayHiddenPreview() {
    CatbirdThemePreview {
        ContentLabelOverlay(
            label = "Sensitive Content",
            isRevealed = false,
            onToggleReveal = {},
            modifier = Modifier.size(200.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Text("Hidden content")
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ContentLabelOverlayRevealedPreview() {
    CatbirdThemePreview {
        ContentLabelOverlay(
            label = "Sensitive Content",
            isRevealed = true,
            onToggleReveal = {},
            modifier = Modifier.size(200.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Text("Revealed content")
            }
        }
    }
}

@Preview(showBackground = true, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ContentLabelOverlayDarkPreview() {
    CatbirdThemePreview(darkTheme = true) {
        ContentLabelOverlay(
            label = "NSFW",
            isRevealed = false,
            onToggleReveal = {},
            modifier = Modifier.size(200.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Text("Hidden content")
            }
        }
    }
}
