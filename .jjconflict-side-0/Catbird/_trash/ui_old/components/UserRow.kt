package blue.catbird.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import blue.catbird.ui.theme.CatbirdTextStyles
import blue.catbird.ui.theme.CatbirdThemePreview

/**
 * Reusable row displaying a user's avatar, display name, and handle.
 *
 * Used in search results, follower lists, group member lists, etc.
 *
 * @param displayName The user's display name.
 * @param handle The user's handle (e.g. "@alice.bsky.social").
 * @param avatarUrl URL for the user's avatar image (nullable).
 * @param onClick Callback invoked when the row is tapped.
 * @param modifier Modifier applied to the row.
 * @param avatarSize Diameter of the avatar circle.
 * @param trailing Optional composable slot rendered at the trailing edge.
 */
@Composable
fun UserRow(
    displayName: String,
    handle: String,
    avatarUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    avatarSize: Dp = 44.dp,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AvatarImage(
            avatarUrl = avatarUrl,
            displayName = displayName,
            size = avatarSize,
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = displayName,
                style = CatbirdTextStyles.DisplayName,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = handle,
                style = CatbirdTextStyles.Handle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (trailing != null) {
            Spacer(modifier = Modifier.width(8.dp))
            trailing()
        }
    }
}

// ---------------------------------------------------------------------------
// Previews
// ---------------------------------------------------------------------------

@Preview(showBackground = true)
@Composable
private fun UserRowPreview() {
    CatbirdThemePreview {
        UserRow(
            displayName = "Alice Johnson",
            handle = "@alice.bsky.social",
            avatarUrl = null,
            onClick = {},
        )
    }
}

@Preview(showBackground = true, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun UserRowDarkPreview() {
    CatbirdThemePreview(darkTheme = true) {
        UserRow(
            displayName = "Bob Smith",
            handle = "@bob.bsky.social",
            avatarUrl = null,
            onClick = {},
        )
    }
}
