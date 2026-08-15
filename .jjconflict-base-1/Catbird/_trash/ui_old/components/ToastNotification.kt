package blue.catbird.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import blue.catbird.ui.theme.CatbirdTheme
import blue.catbird.ui.theme.CatbirdThemePreview

/** Severity levels for [ToastNotification]. */
enum class ToastSeverity { Success, Info, Warning, Error }

/**
 * Custom [SnackbarVisuals] that carries a [ToastSeverity].
 */
class CatbirdSnackbarVisuals(
    override val message: String,
    val severity: ToastSeverity = ToastSeverity.Info,
    override val actionLabel: String? = null,
    override val withDismissAction: Boolean = true,
    override val duration: SnackbarDuration = SnackbarDuration.Short,
) : SnackbarVisuals

/**
 * Snackbar host that renders severity-aware toast notifications.
 *
 * Place this inside a [Scaffold]'s `snackbarHost` slot and pass the shared
 * [SnackbarHostState]. Show toasts via:
 * ```
 * snackbarHostState.showSnackbar(
 *     CatbirdSnackbarVisuals(message = "Saved!", severity = ToastSeverity.Success)
 * )
 * ```
 *
 * @param hostState The [SnackbarHostState] driving visibility.
 * @param modifier Modifier applied to the host.
 */
@Composable
fun ToastNotificationHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
    SnackbarHost(
        hostState = hostState,
        modifier = modifier,
    ) { data ->
        ToastNotification(data = data)
    }
}

/**
 * Single toast notification snackbar with icon and color tinted by severity.
 */
@Composable
fun ToastNotification(
    data: SnackbarData,
    modifier: Modifier = Modifier,
) {
    val visuals = data.visuals
    val severity = (visuals as? CatbirdSnackbarVisuals)?.severity ?: ToastSeverity.Info
    val (icon, containerColor, contentColor) = severityStyle(severity)

    Snackbar(
        modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        action = if (visuals.actionLabel != null) {
            {
                TextButton(onClick = { data.performAction() }) {
                    Text(
                        text = visuals.actionLabel!!,
                        color = contentColor,
                    )
                }
            }
        } else {
            null
        },
        dismissAction = if (visuals.withDismissAction) {
            {
                TextButton(onClick = { data.dismiss() }) {
                    Text("Dismiss", color = contentColor)
                }
            }
        } else {
            null
        },
        containerColor = containerColor,
        contentColor = contentColor,
    ) {
        Row {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.padding(end = 8.dp),
            )
            Text(text = visuals.message)
        }
    }
}

@Composable
private fun severityStyle(severity: ToastSeverity): Triple<ImageVector, Color, Color> {
    val extended = CatbirdTheme.extendedColors
    return when (severity) {
        ToastSeverity.Success -> Triple(
            Icons.Default.CheckCircle,
            extended.successContainer,
            extended.onSuccessContainer,
        )
        ToastSeverity.Info -> Triple(
            Icons.Default.Info,
            extended.infoContainer,
            extended.onInfoContainer,
        )
        ToastSeverity.Warning -> Triple(
            Icons.Default.Warning,
            extended.warningContainer,
            extended.onWarningContainer,
        )
        ToastSeverity.Error -> Triple(
            Icons.Default.Warning,
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
        )
    }
}

// ---------------------------------------------------------------------------
// Previews
// ---------------------------------------------------------------------------

@Preview(showBackground = true)
@Composable
private fun ToastSuccessPreview() {
    CatbirdThemePreview {
        val hostState = remember { SnackbarHostState() }
        ToastNotification(
            data = PreviewSnackbarData(
                CatbirdSnackbarVisuals("Message sent!", severity = ToastSeverity.Success)
            ),
        )
    }
}

@Preview(showBackground = true, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ToastErrorDarkPreview() {
    CatbirdThemePreview(darkTheme = true) {
        ToastNotification(
            data = PreviewSnackbarData(
                CatbirdSnackbarVisuals("Failed to send.", severity = ToastSeverity.Error)
            ),
        )
    }
}

/** Minimal [SnackbarData] for Compose previews. */
private class PreviewSnackbarData(
    override val visuals: SnackbarVisuals,
) : SnackbarData {
    override fun dismiss() {}
    override fun performAction() {}
}
