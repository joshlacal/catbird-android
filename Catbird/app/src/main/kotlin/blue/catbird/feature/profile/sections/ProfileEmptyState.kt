package blue.catbird.feature.profile.sections

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import blue.catbird.ui.components.CatbirdEmptyState

/**
 * Compatibility delegate to [CatbirdEmptyState] for existing callers and UI tests.
 * Prefer calling [CatbirdEmptyState] directly in new code.
 */
@Composable
fun ProfileEmptyState(
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    CatbirdEmptyState(
        title = message,
        icon = Icons.Outlined.Inbox,
        actionLabel = actionLabel,
        onAction = onAction,
        modifier = modifier,
    )
}
