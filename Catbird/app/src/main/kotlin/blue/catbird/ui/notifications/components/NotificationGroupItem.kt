package blue.catbird.ui.notifications.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.NotificationAuthor
import blue.catbird.domain.model.NotificationGroup
import blue.catbird.domain.model.NotificationReason
import blue.catbird.ui.components.AvatarImage
import blue.catbird.util.DateTimeUtils

/**
 * A composable that renders a single grouped notification row.
 *
 * Shows stacked avatars (up to 3), a reason icon, a rich-text description,
 * an optional subject-post preview, and a relative timestamp.
 */
@Composable
fun NotificationGroupItem(
  group: NotificationGroup,
  onNavigateToProfile: (String) -> Unit,
  onNavigateToPost: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val unreadBackground = if (!group.isRead) {
    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.08f)
  } else {
    MaterialTheme.colorScheme.surface
  }

  Row(
    modifier = modifier
      .fillMaxWidth()
      .background(unreadBackground)
      .clickable {
        when (group.reason) {
          NotificationReason.FOLLOW -> {
            group.authors
              .firstOrNull()
              ?.let { onNavigateToProfile(it.did) }
          }
          else -> {
            group.subjectUri?.let { onNavigateToPost(it) }
              ?: group.authors
                .firstOrNull()
                ?.let { onNavigateToProfile(it.did) }
          }
        }
      }
      .padding(horizontal = 16.dp, vertical = 12.dp),
    verticalAlignment = Alignment.Top,
  ) {
    // Reason icon
    NotificationIcon(
      reason = group.reason,
      modifier = Modifier
        .size(24.dp)
        .padding(top = 2.dp),
    )

    Spacer(modifier = Modifier.width(12.dp))

    Column(modifier = Modifier.weight(1f)) {
      // Stacked avatars
      StackedAvatars(
        authors = group.authors,
        onAuthorClick = onNavigateToProfile,
      )

      Spacer(modifier = Modifier.height(4.dp))

      // Description text
      Text(
        text = buildDescriptionText(group),
        style = MaterialTheme.typography.bodyMedium,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )

      // Subject post preview
      if (group.subjectText != null) {
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text = group.subjectText,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }

      // Timestamp
      Spacer(modifier = Modifier.height(4.dp))
      Text(
        text = formatNotificationTime(group.indexedAt),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

/**
 * Overlapping row of up to 3 author avatars.
 */
@Composable
private fun StackedAvatars(
  authors: List<NotificationAuthor>,
  onAuthorClick: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val visible = authors.take(3)
  val avatarSize = 28.dp
  val overlap = 10.dp

  Box(modifier = modifier.height(avatarSize)) {
    visible.forEachIndexed { index, author ->
      AvatarImage(
        avatarUrl = author.avatarUrl,
        displayName = author.displayName ?: author.handle,
        size = avatarSize,
        modifier = Modifier
          .offset(x = (avatarSize - overlap) * index)
          .clip(CircleShape)
          .clickable { onAuthorClick(author.did) },
      )
    }
  }
}

@Composable
private fun buildDescriptionText(group: NotificationGroup) = buildAnnotatedString {
  val first = group.authors.firstOrNull() ?: return@buildAnnotatedString
  withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
    append(first.displayName ?: first.handle)
  }

  val othersCount = group.count - 1
  if (othersCount == 1) {
    append(" and ")
    val second = group.authors.getOrNull(1)
    if (second != null) {
      withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
        append(second.displayName ?: second.handle)
      }
    }
  } else if (othersCount > 1) {
    append(" and $othersCount others")
  }

  append(" ")
  append(
    when (group.reason) {
      NotificationReason.LIKE -> "liked your post"
      NotificationReason.REPOST -> "reposted your post"
      NotificationReason.FOLLOW -> "followed you"
      NotificationReason.MENTION -> "mentioned you"
      NotificationReason.REPLY -> "replied to your post"
      NotificationReason.QUOTE -> "quoted your post"
      NotificationReason.STARTERPACK_JOINED -> "joined your starter pack"
    }
  )
}

private fun formatNotificationTime(indexedAt: String): String {
  return try {
    val instant = java.time.Instant.parse(indexedAt)
    DateTimeUtils.formatRelativeTime(instant.toEpochMilli())
  } catch (_: Exception) {
    indexedAt
  }
}
