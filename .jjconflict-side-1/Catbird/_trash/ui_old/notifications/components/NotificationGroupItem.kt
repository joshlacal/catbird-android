package blue.catbird.ui.notifications.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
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
import blue.catbird.ui.theme.CatbirdTheme
import blue.catbird.util.DateTimeUtils

@Composable
fun NotificationGroupItem(
  group: NotificationGroup,
  onNavigateToProfile: (String) -> Unit,
  onNavigateToPost: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val spacing = CatbirdTheme.spacing
  val containerColor = if (group.isRead) {
    MaterialTheme.colorScheme.surfaceContainerLow
  } else {
    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f)
  }
  val border = if (group.isRead) {
    null
  } else {
    BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.24f))
  }

  Card(
    modifier = modifier
      .fillMaxWidth()
      .clickable {
        when (group.reason) {
          NotificationReason.FOLLOW -> {
            group.authors.firstOrNull()?.let { onNavigateToProfile(it.did) }
          }
          else -> {
            group.subjectUri?.let(onNavigateToPost)
              ?: group.authors.firstOrNull()?.let { onNavigateToProfile(it.did) }
          }
        }
      },
    shape = MaterialTheme.shapes.large,
    colors = CardDefaults.cardColors(containerColor = containerColor),
    border = border,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(spacing.large),
      verticalArrangement = Arrangement.spacedBy(spacing.medium),
    ) {
      Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(spacing.medium),
      ) {
        NotificationIconBadge(reason = group.reason)

        Column(
          modifier = Modifier.weight(1f),
          verticalArrangement = Arrangement.spacedBy(spacing.small),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.small),
          ) {
            NotificationReasonPill(reason = group.reason)
            Spacer(modifier = Modifier.weight(1f))
            Text(
              text = formatNotificationTime(group.indexedAt),
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }

          StackedAvatars(
            authors = group.authors,
            onAuthorClick = onNavigateToProfile,
          )

          Text(
            text = buildDescriptionText(group),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
          )

          group.subjectText?.takeIf { it.isNotBlank() }?.let { subjectText ->
            Surface(
              shape = MaterialTheme.shapes.medium,
              color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f),
            ) {
              Text(
                text = subjectText,
                modifier = Modifier.padding(spacing.medium),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun NotificationIconBadge(reason: NotificationReason) {
  Surface(
    shape = MaterialTheme.shapes.extraLarge,
    color = MaterialTheme.colorScheme.surfaceContainerHighest,
  ) {
    Box(
      modifier = Modifier.size(40.dp),
      contentAlignment = Alignment.Center,
    ) {
      NotificationIcon(
        reason = reason,
        modifier = Modifier.size(20.dp),
      )
    }
  }
}

@Composable
private fun NotificationReasonPill(reason: NotificationReason) {
  val spacing = CatbirdTheme.spacing

  Surface(
    shape = MaterialTheme.shapes.large,
    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
  ) {
    Text(
      text = reasonLabel(reason),
      modifier = Modifier.padding(horizontal = spacing.medium, vertical = spacing.xSmall),
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

@Composable
private fun StackedAvatars(
  authors: List<NotificationAuthor>,
  onAuthorClick: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val visibleAuthors = authors.take(3)
  val avatarSize = 32.dp
  val overlap = 12.dp
  val containerWidth = avatarSize + (avatarSize - overlap) * (visibleAuthors.size - 1).coerceAtLeast(0)

  Box(
    modifier = modifier
      .height(avatarSize)
      .width(containerWidth),
  ) {
    visibleAuthors.forEachIndexed { index, author ->
      AvatarImage(
        avatarUrl = author.avatarUrl,
        displayName = author.displayName ?: author.handle,
        size = avatarSize,
        modifier = Modifier
          .padding(start = (avatarSize - overlap) * index)
          .clip(MaterialTheme.shapes.extraLarge)
          .clickable { onAuthorClick(author.did) },
      )
    }
  }
}

private fun buildDescriptionText(group: NotificationGroup) = buildAnnotatedString {
  val first = group.authors.firstOrNull() ?: return@buildAnnotatedString
  withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
    append(first.displayName ?: first.handle)
  }

  val othersCount = group.count - 1
  if (othersCount == 1) {
    append(" and ")
    group.authors.getOrNull(1)?.let { second ->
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
    },
  )
}

private fun reasonLabel(reason: NotificationReason): String = when (reason) {
  NotificationReason.LIKE -> "Likes"
  NotificationReason.REPOST -> "Reposts"
  NotificationReason.FOLLOW -> "Follows"
  NotificationReason.MENTION -> "Mentions"
  NotificationReason.REPLY -> "Replies"
  NotificationReason.QUOTE -> "Quotes"
  NotificationReason.STARTERPACK_JOINED -> "Starter pack"
}

private fun formatNotificationTime(indexedAt: String): String {
  return try {
    val instant = java.time.Instant.parse(indexedAt)
    DateTimeUtils.formatRelativeTime(instant.toEpochMilli())
  } catch (_: Exception) {
    indexedAt
  }
}
