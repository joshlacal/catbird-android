package blue.catbird.feature.settings.privacy

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Key
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/**
 * App passwords cannot be managed from inside Catbird. Every Catbird session is an OAuth
 * session (through the nest gateway, or direct OAuth), and:
 * - the reference PDS refuses `com.atproto.server.listAppPasswords`, `createAppPassword` and
 *   `revokeAppPassword` for OAuth credentials ("OAuth credentials are not supported for this
 *   endpoint");
 * - nest additionally never proxies `createAppPassword` / `revokeAppPassword`.
 *
 * So instead of a screen that can only fail, Privacy and Security explains this and links to
 * the Bluesky web app, where a password sign-in can manage app passwords.
 */
object AppPasswordLinks {
    const val MANAGE_URL = "https://bsky.app/settings/app-passwords"
}

internal const val APP_PASSWORDS_ROW_TITLE = "App passwords"
internal const val APP_PASSWORDS_ROW_ACTION_LABEL = "Manage app passwords on bsky.app"

@Composable
internal fun AppPasswordsInfoRow(
    onOpenManagePage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        ListItem(
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            headlineContent = { Text(APP_PASSWORDS_ROW_TITLE) },
            supportingContent = {
                Text(
                    "Passwords for other apps are managed by your account's host, not by " +
                        "Catbird. Open bsky.app and sign in with your account password to " +
                        "create or revoke them.",
                )
            },
            leadingContent = {
                PrivacyIconBadge(
                    icon = Icons.Filled.Key,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            trailingContent = {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = null,
                )
            },
            modifier =
                Modifier.clickable(
                    onClickLabel = APP_PASSWORDS_ROW_ACTION_LABEL,
                    role = Role.Button,
                    onClick = onOpenManagePage,
                ),
        )
    }
}
