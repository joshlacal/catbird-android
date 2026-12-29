package blue.catbird.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import blue.catbird.theme.LocalAccessibilityPreferences
import blue.catbird.theme.LocalUiPreferences

@Composable
@ReadOnlyComposable
internal fun isHighContrastOverlayEnabled(): Boolean =
    LocalUiPreferences.current.increaseContrast ||
        LocalAccessibilityPreferences.current.systemContrast > 0f

/**
 * Stateless, high-contrast circular icon button for controls placed over photos or video frames.
 *
 * Uses opaque [MaterialTheme.colorScheme.inverseSurface] and [MaterialTheme.colorScheme.inverseOnSurface]
 * so the icon maintains >=3:1 contrast regardless of underlying media brightness, and reserves at
 * least 48x48dp of interactive layout space. When high-contrast accommodation is enabled, adds a
 * contrasting circular border around the opaque surface.
 */
@Composable
fun MediaOverlayIconButton(
    onClick: () -> Unit,
    imageVector: ImageVector,
    contentDescription: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    visualSize: Dp = 40.dp,
    iconSize: Dp = 20.dp,
) {
    val colorScheme = MaterialTheme.colorScheme
    val highContrast = isHighContrastOverlayEnabled()
    val containerColor =
        if (selected) {
            colorScheme.primaryContainer
        } else {
            colorScheme.inverseSurface
        }
    val baseContentColor =
        if (selected) {
            colorScheme.onPrimaryContainer
        } else {
            colorScheme.inverseOnSurface
        }
    val contentColor =
        if (enabled) {
            baseContentColor
        } else {
            baseContentColor.copy(alpha = 0.38f)
        }
    val border =
        if (highContrast) {
            BorderStroke(1.5.dp, baseContentColor)
        } else {
            null
        }

    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
    ) {
        Surface(
            shape = CircleShape,
            color = containerColor,
            contentColor = contentColor,
            border = border,
            modifier = Modifier.size(visualSize),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = imageVector,
                    contentDescription = contentDescription,
                    modifier = Modifier.size(iconSize),
                )
            }
        }
    }
}

/**
 * Stateless, non-interactive circular icon badge for indicators placed over photos or media
 * whose parent container already handles clicks (such as profile banner/avatar edit surfaces).
 */
@Composable
fun MediaOverlayIconBadge(
    imageVector: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    badgeSize: Dp = 40.dp,
    iconSize: Dp = 20.dp,
) {
    val colorScheme = MaterialTheme.colorScheme
    val highContrast = isHighContrastOverlayEnabled()
    val border =
        if (highContrast) {
            BorderStroke(1.5.dp, colorScheme.inverseOnSurface)
        } else {
            null
        }

    Surface(
        shape = CircleShape,
        color = colorScheme.inverseSurface,
        contentColor = colorScheme.inverseOnSurface,
        border = border,
        modifier = modifier.size(badgeSize),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = imageVector,
                contentDescription = contentDescription,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}
