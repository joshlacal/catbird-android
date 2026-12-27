package blue.catbird.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import blue.catbird.domain.error.UiError
import blue.catbird.theme.CatbirdCornerShapes
import blue.catbird.theme.CatbirdTheme
import blue.catbird.theme.DarkThemeMode
import blue.catbird.theme.LocalCatbirdMaterials

/**
 * Shared centered error-recovery card using Material 3 Expressive surface tokens,
 * [LiveRegionMode.Polite] announcements, pill CTA buttons, and optional secondary action slots
 * (e.g., View author / Remove feed for feed generator errors).
 *
 * Per `docs/brand/10-delight.md`, error states strictly NEVER display a mascot or companion slot:
 * the bird keeps users company on friendly empty screens and never appears next to failures.
 */
@Composable
fun CatbirdErrorState(
    title: String,
    modifier: Modifier = Modifier,
    message: String? = null,
    onRetry: (() -> Unit)? = null,
    retryLabel: String = "Try again",
    icon: ImageVector = Icons.Filled.CloudOff,
    secondaryActions: (@Composable () -> Unit)? = null,
) {
    val surfaceMaterial = LocalCatbirdMaterials.current.glassSubtle
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = CatbirdCornerShapes.xl,
            color = surfaceMaterial.containerColor,
            tonalElevation = surfaceMaterial.tonalElevation,
            border = if (surfaceMaterial.isOpaqueFallback) surfaceMaterial.borderStroke() else null,
            modifier =
                Modifier
                    .widthIn(max = 420.dp)
                    .fillMaxWidth()
                    .semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.size(52.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() },
                )
                if (!message.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
                if (onRetry != null) {
                    Spacer(modifier = Modifier.height(18.dp))
                    Button(
                        onClick = onRetry,
                        shape = CircleShape,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(retryLabel)
                    }
                }
                if (secondaryActions != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    secondaryActions()
                }
            }
        }
    }
}

/**
 * [UiError]-aware overload of [CatbirdErrorState].
 *
 * Routes actions according to [UiError.kind] and [UiError.isRetryable]:
 * - [UiError.Kind.AUTH]: shows a "Sign in again" button wired to [onSignInAgain] (never Retry).
 * - [UiError.isRetryable] == true: shows [retryLabel] wired to [onRetry].
 * - [UiError.isRetryable] == false: hides the primary action button.
 *
 * Per `docs/brand/10-delight.md`, error states strictly NEVER display a mascot or bird illustration.
 */
@Composable
fun CatbirdErrorState(
    error: UiError,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
    onSignInAgain: (() -> Unit)? = LocalRequestReauthentication.current,
    retryLabel: String = "Try again",
    signInLabel: String = "Sign in again",
    icon: ImageVector? = null,
    secondaryActions: (@Composable () -> Unit)? = null,
) {
    val resolvedIcon =
        icon ?: when (error.kind) {
            UiError.Kind.AUTH -> Icons.Outlined.Lock
            else -> Icons.Filled.CloudOff
        }
    val primaryAction: (() -> Unit)?
    val primaryLabel: String
    when {
        error.kind == UiError.Kind.AUTH -> {
            primaryAction = onSignInAgain
            primaryLabel = signInLabel
        }
        error.isRetryable -> {
            primaryAction = onRetry
            primaryLabel = retryLabel
        }
        else -> {
            primaryAction = null
            primaryLabel = retryLabel
        }
    }

    CatbirdErrorState(
        title = error.title,
        modifier = modifier,
        message = error.message,
        onRetry = primaryAction,
        retryLabel = primaryLabel,
        icon = resolvedIcon,
        secondaryActions = secondaryActions,
    )
}

/**
 * Compact inline error banner for partial load failures or action errors where content remains visible.
 */
@Composable
fun CatbirdInlineErrorBanner(
    error: UiError,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
    onSignInAgain: (() -> Unit)? = LocalRequestReauthentication.current,
    retryLabel: String = "Try again",
    signInLabel: String = "Sign in again",
    onDismiss: (() -> Unit)? = null,
    dismissContentDescription: String = "Dismiss",
) {
    val primaryAction: (() -> Unit)?
    val primaryLabel: String
    when {
        error.kind == UiError.Kind.AUTH -> {
            primaryAction = onSignInAgain
            primaryLabel = signInLabel
        }
        error.isRetryable -> {
            primaryAction = onRetry
            primaryLabel = retryLabel
        }
        else -> {
            primaryAction = null
            primaryLabel = retryLabel
        }
    }

    CatbirdInlineErrorBanner(
        message = error.message,
        modifier = modifier,
        onRetry = primaryAction,
        retryLabel = primaryLabel,
        onDismiss = onDismiss,
        dismissContentDescription = dismissContentDescription,
    )
}

/**
 * Compact inline error banner for partial load failures or action errors where content remains visible.
 */
@Composable
fun CatbirdInlineErrorBanner(
    message: String,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
    retryLabel: String = "Try again",
    onDismiss: (() -> Unit)? = null,
    dismissContentDescription: String = "Dismiss",
) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier =
            modifier
                .fillMaxWidth()
                .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(
                        start = 14.dp,
                        top = 8.dp,
                        end = if (onDismiss != null || onRetry != null) 4.dp else 14.dp,
                        bottom = 8.dp,
                    ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.ErrorOutline,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            if (onRetry != null) {
                TextButton(onClick = onRetry) {
                    Text(
                        text = retryLabel,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            if (onDismiss != null) {
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = dismissContentDescription,
                    )
                }
            }
        }
    }
}

/**
 * Shared centered empty-state card with heading semantics, optional primary action pill,
 * and an optional [companionSlot] for friendly "nothing yet" screens (`docs/brand/10-delight.md`).
 *
 * When [companionSlot] is supplied, it sits above the 2-4 word title and single-sentence warm copy
 * with generous unclipped inset for the bird companion's 1.4x overhang.
 */
@Composable
fun CatbirdEmptyState(
    title: String,
    modifier: Modifier = Modifier,
    message: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    icon: ImageVector? = null,
    textDirection: TextDirection = TextDirection.Unspecified,
    companionSlot: (@Composable () -> Unit)? = null,
) {
    val surfaceMaterial = LocalCatbirdMaterials.current.glassSubtle
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = CatbirdCornerShapes.xl,
            color = surfaceMaterial.containerColor,
            tonalElevation = surfaceMaterial.tonalElevation,
            border = if (surfaceMaterial.isOpaqueFallback) surfaceMaterial.borderStroke() else null,
            modifier =
                Modifier
                    .widthIn(max = 420.dp)
                    .fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (companionSlot != null) {
                    Box(
                        modifier = Modifier.padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        companionSlot()
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                } else if (icon != null) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(textDirection = textDirection),
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() },
                )
                if (!message.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyMedium.copy(textDirection = textDirection),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
                if (actionLabel != null && onAction != null) {
                    Spacer(modifier = Modifier.height(18.dp))
                    Button(
                        onClick = onAction,
                        shape = CircleShape,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(
                            text = actionLabel,
                            style = LocalTextStyle.current.copy(textDirection = textDirection),
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

@Preview(name = "Error & Empty - Light", showBackground = true)
@Composable
private fun StateViewsLightPreview() {
    CatbirdTheme(darkTheme = false) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CatbirdErrorState(
                    title = "Couldn't load posts",
                    message = "Check your internet connection and try again.",
                    onRetry = {},
                    secondaryActions = {
                        OutlinedButton(onClick = {}, shape = CircleShape) {
                            Text("Remove feed")
                        }
                    },
                )
                CatbirdInlineErrorBanner(
                    message = "Couldn't refresh feed right now.",
                    onRetry = {},
                    onDismiss = {},
                    modifier = Modifier.padding(horizontal = 24.dp),
                )
                CatbirdEmptyState(
                    title = "No posts yet",
                    message = "When new posts appear, you'll see them here.",
                    icon = Icons.Filled.Inbox,
                )
            }
        }
    }
}

@Preview(name = "Error & Empty - Dim", showBackground = true)
@Composable
private fun StateViewsDimPreview() {
    CatbirdTheme(darkTheme = true, darkThemeMode = DarkThemeMode.Dim) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CatbirdErrorState(
                    title = "Couldn't load posts",
                    message = "Check your internet connection and try again.",
                    onRetry = {},
                )
                CatbirdEmptyState(
                    title = "No results found",
                    message = "Try a different search term or remove some filters.",
                    icon = Icons.Filled.Inbox,
                )
            }
        }
    }
}

@Preview(name = "Error & Empty - TrueBlack", showBackground = true)
@Composable
private fun StateViewsTrueBlackPreview() {
    CatbirdTheme(darkTheme = true, darkThemeMode = DarkThemeMode.TrueBlack) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CatbirdErrorState(
                    title = "Couldn't load video feed",
                    message = "The server took too long to respond. Please try again.",
                    onRetry = {},
                )
                CatbirdEmptyState(
                    title = "No videos found",
                    message = "There are no videos in this feed yet.",
                    icon = Icons.Filled.Inbox,
                )
            }
        }
    }
}
