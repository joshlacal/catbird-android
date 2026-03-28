package blue.catbird.ui.notifications.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import blue.catbird.domain.model.NotificationReason

/**
 * Renders a Material icon for the given notification reason.
 */
@Composable
fun NotificationIcon(
  reason: NotificationReason,
  modifier: Modifier = Modifier,
) {
  val (icon, tint, description) = when (reason) {
    NotificationReason.LIKE -> Triple(
      Icons.Default.Favorite,
      Color(0xFFE0245E),
      "Liked",
    )
    NotificationReason.REPOST -> Triple(
      Icons.Default.Repeat,
      Color(0xFF17BF63),
      "Reposted",
    )
    NotificationReason.FOLLOW -> Triple(
      Icons.Default.PersonAdd,
      MaterialTheme.colorScheme.primary,
      "Followed",
    )
    NotificationReason.MENTION -> Triple(
      Icons.Default.AlternateEmail,
      MaterialTheme.colorScheme.primary,
      "Mentioned",
    )
    NotificationReason.REPLY -> Triple(
      Icons.AutoMirrored.Filled.Reply,
      MaterialTheme.colorScheme.primary,
      "Replied",
    )
    NotificationReason.QUOTE -> Triple(
      Icons.Default.FormatQuote,
      MaterialTheme.colorScheme.primary,
      "Quoted",
    )
    NotificationReason.STARTERPACK_JOINED -> Triple(
      Icons.Default.Group,
      MaterialTheme.colorScheme.primary,
      "Joined starter pack",
    )
  }

  Icon(
    imageVector = icon,
    contentDescription = description,
    tint = tint,
    modifier = modifier,
  )
}
