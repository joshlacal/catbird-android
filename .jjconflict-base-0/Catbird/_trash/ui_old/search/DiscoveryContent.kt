package blue.catbird.ui.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.FeedGenerator
import blue.catbird.domain.model.ProfileView
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.LoadingView
import blue.catbird.ui.search.components.FeedGeneratorCard
import blue.catbird.ui.theme.CatbirdTheme
import blue.catbird.ui.theme.CatbirdThemePreview

@Composable
fun DiscoveryContent(
  suggestedFollows: List<ProfileView>,
  suggestedFeeds: List<FeedGenerator>,
  isLoading: Boolean,
  onProfileClick: (String) -> Unit,
  onFeedClick: (FeedGenerator) -> Unit,
  onSubscribeFeed: (FeedGenerator) -> Unit,
  modifier: Modifier = Modifier,
) {
  val spacing = CatbirdTheme.spacing

  if (isLoading && suggestedFollows.isEmpty() && suggestedFeeds.isEmpty()) {
    LoadingView(message = "Loading suggestions…")
    return
  }

  BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
    val followCardWidth = if (maxWidth >= 720.dp) 188.dp else 156.dp

    Column(
      verticalArrangement = Arrangement.spacedBy(spacing.sectionGap),
    ) {
      if (suggestedFollows.isNotEmpty()) {
        Surface(
          shape = MaterialTheme.shapes.extraLarge,
          color = MaterialTheme.colorScheme.surfaceContainerLowest,
        ) {
          Column(
            modifier = Modifier.padding(vertical = spacing.large),
            verticalArrangement = Arrangement.spacedBy(spacing.medium),
          ) {
            DiscoverySectionHeader(
              title = "Suggested follows",
              subtitle = "People worth checking in on right now.",
              modifier = Modifier.padding(horizontal = spacing.large),
            )
            LazyRow(
              contentPadding = PaddingValues(horizontal = spacing.large),
              horizontalArrangement = Arrangement.spacedBy(spacing.medium),
            ) {
              items(suggestedFollows, key = { it.did }) { profile ->
                SuggestedFollowCard(
                  profile = profile,
                  cardWidth = followCardWidth,
                  onClick = { onProfileClick(profile.did) },
                )
              }
            }
          }
        }
      }

      if (suggestedFeeds.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(spacing.medium)) {
          DiscoverySectionHeader(
            title = "Discover feeds",
            subtitle = "Browse curated timelines from around the network.",
          )
          suggestedFeeds.forEach { feed ->
            FeedGeneratorCard(
              feed = feed,
              onClick = { onFeedClick(feed) },
              onSubscribe = { onSubscribeFeed(feed) },
            )
          }
        }
      }
    }
  }
}

@Composable
private fun DiscoverySectionHeader(
  title: String,
  subtitle: String,
  modifier: Modifier = Modifier,
) {
  val spacing = CatbirdTheme.spacing

  Column(
    modifier = modifier,
    verticalArrangement = Arrangement.spacedBy(spacing.xSmall),
  ) {
    Text(
      text = title,
      style = MaterialTheme.typography.titleMedium,
      color = MaterialTheme.colorScheme.onSurface,
    )
    Text(
      text = subtitle,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

@Composable
private fun SuggestedFollowCard(
  profile: ProfileView,
  cardWidth: androidx.compose.ui.unit.Dp,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val spacing = CatbirdTheme.spacing

  Card(
    modifier = modifier
      .width(cardWidth)
      .clickable(onClick = onClick),
    colors = CardDefaults.cardColors(
      containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(spacing.large),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(spacing.small),
    ) {
      AvatarImage(
        avatarUrl = profile.avatarUrl,
        displayName = profile.displayName ?: profile.handle,
        size = 60.dp,
      )
      Text(
        text = profile.displayName ?: profile.handle,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Center,
      )
      Text(
        text = "@${profile.handle}",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Center,
      )
      if (!profile.description.isNullOrBlank()) {
        Text(
          text = profile.description,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 3,
          overflow = TextOverflow.Ellipsis,
          textAlign = TextAlign.Center,
        )
      } else {
        Spacer(modifier = Modifier.height(spacing.small))
      }
    }
  }
}

@Preview(showBackground = true)
@Composable
private fun DiscoveryContentPreview() {
  CatbirdThemePreview {
    DiscoveryContent(
      suggestedFollows = listOf(
        ProfileView("did:1", "alice.bsky.social", "Alice", null, "Ships design systems.", false, null, false),
        ProfileView("did:2", "bob.bsky.social", "Bob", null, "Builds on ATProto.", false, null, false),
      ),
      suggestedFeeds = emptyList(),
      isLoading = false,
      onProfileClick = {},
      onFeedClick = {},
      onSubscribeFeed = {},
    )
  }
}
