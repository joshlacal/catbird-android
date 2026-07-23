package blue.catbird.ui.search.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.RssFeed
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.FeedGenerator
import blue.catbird.domain.model.ProfileView
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.CatbirdButton
import blue.catbird.ui.components.CatbirdButtonStyle
import blue.catbird.ui.theme.CatbirdTheme
import blue.catbird.ui.theme.CatbirdThemePreview

@Composable
fun FeedGeneratorCard(
  feed: FeedGenerator,
  onClick: () -> Unit,
  onSubscribe: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val spacing = CatbirdTheme.spacing

  Card(
    modifier = modifier
      .fillMaxWidth()
      .clickable(onClick = onClick),
    colors = CardDefaults.cardColors(
      containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ),
  ) {
    Column(
      modifier = Modifier.padding(spacing.large),
      verticalArrangement = Arrangement.spacedBy(spacing.medium),
    ) {
      Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(spacing.medium),
      ) {
        AvatarImage(
          avatarUrl = feed.avatarUrl,
          displayName = feed.displayName,
          size = 52.dp,
        )

        Column(
          modifier = Modifier.weight(1f),
          verticalArrangement = Arrangement.spacedBy(spacing.xSmall),
        ) {
          Text(
            text = feed.displayName,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = "by @${feed.creator.handle}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          if (!feed.description.isNullOrBlank()) {
            Text(
              text = feed.description,
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 3,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }

      BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val compactActions = maxWidth < 360.dp

        if (compactActions) {
          Column(verticalArrangement = Arrangement.spacedBy(spacing.medium)) {
            FeedStatChip(count = feed.likeCount)
            CatbirdButton(
              text = "Add",
              onClick = onSubscribe,
              style = CatbirdButtonStyle.Tonal,
              modifier = Modifier.fillMaxWidth(),
              leadingIcon = {
                Icon(
                  imageVector = Icons.Outlined.RssFeed,
                  contentDescription = null,
                  modifier = Modifier.size(16.dp),
                )
              },
            )
          }
        } else {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.medium),
          ) {
            FeedStatChip(count = feed.likeCount)
            Spacer(modifier = Modifier.weight(1f))
            CatbirdButton(
              text = "Add",
              onClick = onSubscribe,
              style = CatbirdButtonStyle.Tonal,
              leadingIcon = {
                Icon(
                  imageVector = Icons.Outlined.RssFeed,
                  contentDescription = null,
                  modifier = Modifier.size(16.dp),
                )
              },
            )
          }
        }
      }
    }
  }
}

@Composable
private fun FeedStatChip(count: Int) {
  val spacing = CatbirdTheme.spacing

  Surface(
    shape = MaterialTheme.shapes.large,
    color = MaterialTheme.colorScheme.surfaceContainerHighest,
  ) {
    Row(
      modifier = Modifier.padding(horizontal = spacing.medium, vertical = spacing.small),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(spacing.small),
    ) {
      Icon(
        imageVector = Icons.Default.Favorite,
        contentDescription = null,
        modifier = Modifier.size(16.dp),
        tint = MaterialTheme.colorScheme.primary,
      )
      Text(
        text = "${formatCount(count)} likes",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

private fun formatCount(count: Int): String = when {
  count >= 1_000_000 -> "${count / 1_000_000}M"
  count >= 1_000 -> "${count / 1_000}K"
  else -> count.toString()
}

@Preview(showBackground = true)
@Composable
private fun FeedGeneratorCardPreview() {
  CatbirdThemePreview {
    FeedGeneratorCard(
      feed = FeedGenerator(
        uri = "at://did:plc:xxx/app.bsky.feed.generator/my-feed",
        cid = "bafyrei...",
        did = "did:plc:xxx",
        creator = ProfileView(
          did = "did:plc:xxx",
          handle = "alice.bsky.social",
          displayName = "Alice",
          avatarUrl = null,
          description = null,
          isFollowing = false,
          followUri = null,
          isFollowedBy = false,
        ),
        displayName = "What's Hot",
        description = "The most popular posts on Bluesky right now.",
        avatarUrl = null,
        likeCount = 12345,
        isOnline = true,
        isValid = true,
      ),
      onClick = {},
      onSubscribe = {},
    )
  }
}
