package blue.catbird.ui.components

import android.content.ClipData
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import blue.catbird.R
import blue.catbird.theme.LocalAccessibilityPreferences
import blue.catbird.ui.adaptive.adaptiveDialogWidth
import kotlinx.coroutines.launch

@Composable
fun AltBadge(
    text: String,
    modifier: Modifier = Modifier,
    large: Boolean = LocalAccessibilityPreferences.current.largeAltBadgeEnabled,
) {
    if (text.isBlank()) return

    var showDialog by rememberSaveable(text) { mutableStateOf(false) }
    val description = stringResource(R.string.media_description_view)

    val scheme = MaterialTheme.colorScheme
    val highContrast = isHighContrastOverlayEnabled()
    val border =
        if (highContrast) {
            BorderStroke(1.5.dp, scheme.inverseOnSurface)
        } else {
            null
        }

    Box(
        modifier =
            modifier
                .clickable(
                    role = Role.Button,
                    onClickLabel = description,
                ) { showDialog = true }
                .semantics {
                    role = Role.Button
                    contentDescription = description
                }.minimumInteractiveComponentSize(),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(4.dp),
            color = scheme.inverseSurface,
            contentColor = scheme.inverseOnSurface,
            border = border,
        ) {
            Box(
                modifier =
                    Modifier.padding(
                        horizontal = if (large) 6.dp else 4.dp,
                        vertical = if (large) 4.dp else 2.dp,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.media_description_badge),
                    fontSize = if (large) 12.sp else 9.sp,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }

    if (showDialog) MediaDescriptionDialog(text) { showDialog = false }
}

@Composable
internal fun AltTextButton(
    text: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    onDialogVisibilityChanged: (Boolean) -> Unit = {},
) {
    var open by rememberSaveable(text) { mutableStateOf(false) }
    val highContrast = isHighContrastOverlayEnabled()

    fun setDialogOpen(next: Boolean) {
        if (open != next) {
            open = next
            onDialogVisibilityChanged(next)
        }
    }

    if (compact) {
        val colorScheme = MaterialTheme.colorScheme
        val description = stringResource(R.string.media_description_view)
        val border =
            if (highContrast) {
                BorderStroke(1.5.dp, colorScheme.inverseOnSurface)
            } else {
                null
            }
        Box(
            contentAlignment = Alignment.Center,
            modifier =
                modifier
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .clickable(
                        role = Role.Button,
                        onClickLabel = description,
                    ) { setDialogOpen(true) },
        ) {
            Surface(
                shape = CircleShape,
                color = colorScheme.inverseSurface,
                contentColor = colorScheme.inverseOnSurface,
                border = border,
                modifier = Modifier.height(40.dp),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = 14.dp),
                ) {
                    Text(
                        text = stringResource(R.string.media_description_badge),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                    )
                }
            }
        }
    } else {
        FilledTonalButton(
            onClick = { setDialogOpen(true) },
            border =
                if (highContrast) {
                    BorderStroke(1.5.dp, MaterialTheme.colorScheme.onSecondaryContainer)
                } else {
                    null
                },
            modifier = modifier.heightIn(min = 48.dp),
        ) {
            Text(stringResource(R.string.media_description_badge), style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.media_description_read))
        }
    }
    if (open) MediaDescriptionDialog(text) { setDialogOpen(false) }
}

@Composable
private fun MediaDescriptionDialog(
    text: String,
    onDismiss: () -> Unit,
) {
    var copied by remember(text) { mutableStateOf(false) }
    val title = stringResource(R.string.media_description_title)
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.adaptiveDialogWidth(),
        title = { Text(title) },
        text = {
            SelectionContainer {
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.media_description_close))
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    scope.launch {
                        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(title, text)))
                        copied = true
                    }
                },
                modifier = Modifier.heightIn(min = 48.dp).semantics { liveRegion = LiveRegionMode.Polite },
            ) {
                Text(stringResource(if (copied) R.string.media_description_copied else R.string.media_description_copy))
            }
        },
    )
}

@Composable
fun GifBadge(
    modifier: Modifier = Modifier,
    large: Boolean = LocalAccessibilityPreferences.current.largeAltBadgeEnabled,
) {
    val scheme = MaterialTheme.colorScheme
    val highContrast = isHighContrastOverlayEnabled()
    val border =
        if (highContrast) {
            BorderStroke(1.5.dp, scheme.inverseOnSurface)
        } else {
            null
        }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(4.dp),
        color = scheme.inverseSurface,
        contentColor = scheme.inverseOnSurface,
        border = border,
    ) {
        Box(
            modifier =
                Modifier.padding(
                    horizontal = if (large) 6.dp else 4.dp,
                    vertical = if (large) 4.dp else 2.dp,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.feed_gif),
                fontSize = if (large) 12.sp else 9.sp,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}
