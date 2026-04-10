package blue.catbird.ui.profile.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.theme.CatbirdTheme
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest

/**
 * Full profile header with banner, avatar, name, handle, bio, and stats.
 */
@Composable
fun ProfileHeader(
  profile: ProfileDetailed,
  isOwnProfile: Boolean,
  onFollowersClick: () -> Unit,
  onFollowingClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
    val spacing = CatbirdTheme.spacing
    val useExpandedLayout = maxWidth >= 680.dp
    val bannerHeight = if (useExpandedLayout) 220.dp else 180.dp
    val avatarSize = if (useExpandedLayout) 104.dp else 88.dp
    val horizontalPadding = if (useExpandedLayout) spacing.xxLarge else spacing.large

    Surface(
      modifier = Modifier.fillMaxWidth(),
      color = MaterialTheme.colorScheme.surfaceContainerLow,
      tonalElevation = CatbirdTheme.elevation.level1,
      shape = MaterialTheme.shapes.extraLarge,
    ) {
      Column(modifier = Modifier.fillMaxWidth()) {
        Box(modifier = Modifier.fillMaxWidth()) {
          BannerImage(
            bannerUrl = profile.bannerUrl,
            modifier = Modifier
              .fillMaxWidth()
              .height(bannerHeight),
          )

          Surface(
            modifier = Modifier
              .align(Alignment.BottomStart)
              .padding(start = horizontalPadding)
              .offset(y = avatarSize / 2),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = CatbirdTheme.elevation.level3,
          ) {
            AvatarImage(
              avatarUrl = profile.avatarUrl,
              displayName = profile.displayName ?: profile.handle,
              size = avatarSize,
              modifier = Modifier.padding(4.dp),
            )
          }
        }

        Spacer(modifier = Modifier.height(avatarSize / 2 + spacing.large))

        if (useExpandedLayout) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(
                start = horizontalPadding,
                end = horizontalPadding,
                bottom = spacing.xxLarge,
              ),
            horizontalArrangement = Arrangement.spacedBy(spacing.xxLarge),
            verticalAlignment = Alignment.Top,
          ) {
            Column(
              modifier = Modifier.widthIn(max = 280.dp),
              verticalArrangement = Arrangement.spacedBy(spacing.medium),
            ) {
              ProfileIdentity(
                profile = profile,
                isOwnProfile = isOwnProfile,
              )
            }

            Column(
              modifier = Modifier.weight(1f),
              verticalArrangement = Arrangement.spacedBy(spacing.large),
            ) {
              profile.description?.takeIf { it.isNotBlank() }?.let { bio ->
                ProfileBio(text = bio)
              }
              StatsRow(
                postsCount = profile.postsCount,
                followingCount = profile.followsCount,
                followersCount = profile.followersCount,
                onFollowersClick = onFollowersClick,
                onFollowingClick = onFollowingClick,
              )
            }
          }
        } else {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = horizontalPadding, vertical = spacing.large),
            verticalArrangement = Arrangement.spacedBy(spacing.large),
          ) {
            ProfileIdentity(
              profile = profile,
              isOwnProfile = isOwnProfile,
            )
            profile.description?.takeIf { it.isNotBlank() }?.let { bio ->
              ProfileBio(text = bio)
            }
            StatsRow(
              postsCount = profile.postsCount,
              followingCount = profile.followsCount,
              followersCount = profile.followersCount,
              onFollowersClick = onFollowersClick,
              onFollowingClick = onFollowingClick,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun ProfileIdentity(
  profile: ProfileDetailed,
  isOwnProfile: Boolean,
) {
  val spacing = CatbirdTheme.spacing

  Column(verticalArrangement = Arrangement.spacedBy(spacing.xSmall)) {
    Text(
      text = profile.displayName ?: profile.handle,
      style = MaterialTheme.typography.headlineSmall,
      fontWeight = FontWeight.Bold,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
      color = MaterialTheme.colorScheme.onSurface,
    )
    Row(
      horizontalArrangement = Arrangement.spacedBy(spacing.small),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = profile.displayHandle,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      if (!isOwnProfile && profile.isFollowedBy) {
        FollowsYouBadge()
      }
    }
  }
}

@Composable
private fun FollowsYouBadge() {
  val spacing = CatbirdTheme.spacing

  Surface(
    shape = MaterialTheme.shapes.large,
    color = MaterialTheme.colorScheme.surfaceContainerHighest,
  ) {
    Text(
      text = "Follows you",
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(
        horizontal = spacing.small,
        vertical = spacing.xSmall,
      ),
    )
  }
}

@Composable
private fun ProfileBio(text: String) {
  Surface(
    shape = MaterialTheme.shapes.large,
    color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.65f),
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurface,
      modifier = Modifier.padding(CatbirdTheme.spacing.cardPadding),
    )
  }
}

@Composable
private fun BannerImage(
  bannerUrl: String?,
  modifier: Modifier = Modifier,
) {
  if (bannerUrl.isNullOrBlank()) {
    Box(
      modifier = modifier.background(
        Brush.verticalGradient(
          colors = listOf(
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.surfaceVariant,
          ),
        ),
      ),
    )
  } else {
    SubcomposeAsyncImage(
      model = ImageRequest.Builder(LocalContext.current)
        .data(bannerUrl)
        .crossfade(true)
        .build(),
      contentDescription = "Profile banner",
      modifier = modifier,
      contentScale = ContentScale.Crop,
      loading = {
        Box(
          modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceVariant),
        )
      },
      error = {
        Box(
          modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceVariant),
        )
      },
    )
  }
}

@Composable
private fun StatsRow(
  postsCount: Int,
  followingCount: Int,
  followersCount: Int,
  onFollowersClick: () -> Unit,
  onFollowingClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val spacing = CatbirdTheme.spacing

  Row(
    modifier = modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(spacing.small),
  ) {
    StatChip(
      count = postsCount,
      label = "posts",
      modifier = Modifier.weight(1f),
    )
    StatChip(
      count = followingCount,
      label = "following",
      modifier = Modifier.weight(1f),
      onClick = onFollowingClick,
    )
    StatChip(
      count = followersCount,
      label = "followers",
      modifier = Modifier.weight(1f),
      onClick = onFollowersClick,
    )
  }
}

@Composable
private fun StatChip(
  count: Int,
  label: String,
  modifier: Modifier = Modifier,
  onClick: (() -> Unit)? = null,
) {
  val spacing = CatbirdTheme.spacing
  val clickModifier = if (onClick != null) {
    Modifier.clickable(onClick = onClick)
  } else {
    Modifier
  }

  Column(
    modifier = modifier
      .clip(MaterialTheme.shapes.large)
      .then(clickModifier)
      .background(MaterialTheme.colorScheme.surfaceContainerHighest)
      .padding(
        horizontal = spacing.medium,
        vertical = spacing.medium,
      ),
    verticalArrangement = Arrangement.spacedBy(spacing.xxSmall),
  ) {
    Text(
      text = formatCount(count),
      style = MaterialTheme.typography.titleMedium,
      fontWeight = FontWeight.Bold,
      color = MaterialTheme.colorScheme.onSurface,
    )
    Text(
      text = label,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

private fun formatCount(count: Int): String = when {
  count >= 1_000_000 -> "${count / 1_000_000}.${(count % 1_000_000) / 100_000}M"
  count >= 10_000 -> "${count / 1_000}.${(count % 1_000) / 100}K"
  count >= 1_000 -> "${count / 1_000},${"%03d".format(count % 1_000)}"
  else -> count.toString()
}
