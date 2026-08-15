package blue.catbird.ui.feed.components

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.FeedReason
import blue.catbird.ui.components.ContentLabelOverlay
import blue.catbird.ui.components.PostCard
import blue.catbird.ui.icons.CatbirdIcons
import blue.catbird.ui.theme.CatbirdTextStyles
import blue.catbird.ui.theme.CatbirdTheme

/**
 * Feed-specific wrapper around [PostCard].
 *
 * Adds:
 * - Repost / pin reason header
 * - Reply-to indicator
 * - Content-label overlay for NSFW/sensitive posts
 * - Embed rendering (images, external link, quote post)
 */
@Composable
fun FeedPostCard(
  post: FeedPost,
  onPostClick: () -> Unit,
  onAuthorClick: () -> Unit,
  onReply: () -> Unit,
  onRepost: () -> Unit,
  onLike: () -> Unit,
  onShare: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val hasContentWarning = post.labels.any { it in CONTENT_WARNING_LABELS }
  var isRevealed by remember(post.uri) { mutableStateOf(!hasContentWarning) }
  val spacing = CatbirdTheme.spacing

  Column(
    modifier = modifier
      .fillMaxWidth()
      .animateContentSize(
        animationSpec = tween(durationMillis = CatbirdTheme.motion.medium),
      ),
    verticalArrangement = Arrangement.spacedBy(spacing.small),
  ) {
    post.reason?.let { reason ->
      ReasonHeader(
        reason = reason,
        modifier = Modifier.padding(horizontal = spacing.small),
      )
    }

    post.reply?.parentAuthor?.let { parentAuthor ->
      ReplyIndicator(
        parentDisplayName = parentAuthor.displayName ?: parentAuthor.handle,
        modifier = Modifier.padding(horizontal = spacing.small),
      )
    }

    if (hasContentWarning && !isRevealed) {
      ContentLabelOverlay(
        label = post.labels.firstOrNull { it in CONTENT_WARNING_LABELS }
          ?.replaceFirstChar { it.uppercase() } ?: "Sensitive Content",
        isRevealed = false,
        onToggleReveal = { isRevealed = true },
        modifier = Modifier.fillMaxWidth(),
      ) {
        PostCardContent(post, onPostClick, onAuthorClick, onReply, onRepost, onLike, onShare)
      }
    } else {
      PostCardContent(post, onPostClick, onAuthorClick, onReply, onRepost, onLike, onShare)
    }
  }
}

@Composable
private fun PostCardContent(
  post: FeedPost,
  onPostClick: () -> Unit,
  onAuthorClick: () -> Unit,
  onReply: () -> Unit,
  onRepost: () -> Unit,
  onLike: () -> Unit,
  onShare: () -> Unit,
) {
  PostCard(
    displayName = post.author.displayName ?: post.author.handle,
    handle = "@${post.author.handle}",
    avatarUrl = post.author.avatarUrl,
    text = post.text,
    timestamp = formatRelativeTime(post.indexedAt),
    replyCount = post.replyCount,
    repostCount = post.repostCount,
    likeCount = post.likeCount,
    isLiked = post.isLiked,
    isReposted = post.isReposted,
    onReply = onReply,
    onRepost = onRepost,
    onLike = onLike,
    onShare = onShare,
    onPostClick = onPostClick,
    onAuthorClick = onAuthorClick,
    embed = post.embed?.let { embed ->
      {
        EmbedContent(embed = embed, onPostClick = onPostClick)
      }
    },
  )
}

@Composable
internal fun ReasonHeader(reason: FeedReason, modifier: Modifier = Modifier) {
  val spacing = CatbirdTheme.spacing
  val icon: ImageVector
  val label: String
  val tint: Color
  val containerColor: Color

    when (reason) {
    is FeedReason.Repost -> {
      icon = CatbirdIcons.repeat2
      label = "Reposted by ${reason.by.displayName ?: reason.by.handle}"
      tint = CatbirdTheme.extendedColors.success
      containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
    }

    is FeedReason.Pin -> {
      icon = Icons.Outlined.PushPin
      label = "Pinned post"
      tint = MaterialTheme.colorScheme.primary
      containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
    }
  }

  Surface(
    modifier = modifier,
    shape = MaterialTheme.shapes.large,
    color = containerColor,
    tonalElevation = CatbirdTheme.elevation.level1,
  ) {
    Row(
      modifier = Modifier.padding(
        horizontal = spacing.medium,
        vertical = spacing.small,
      ),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        modifier = Modifier.size(with(spacing) { medium + small }),
        tint = tint,
      )
      Spacer(modifier = Modifier.width(spacing.small))
      Text(
        text = label,
        style = CatbirdTextStyles.Timestamp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
internal fun ReplyIndicator(parentDisplayName: String, modifier: Modifier = Modifier) {
  val spacing = CatbirdTheme.spacing

  Surface(
    modifier = modifier,
    shape = MaterialTheme.shapes.large,
    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f),
  ) {
    Text(
      text = "Replying to $parentDisplayName",
      style = CatbirdTextStyles.Timestamp,
      color = MaterialTheme.colorScheme.primary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.padding(
        horizontal = spacing.medium,
        vertical = spacing.small,
      ),
    )
  }
}

@Composable
internal fun EmbedContent(embed: FeedEmbed, onPostClick: () -> Unit) {
  when (embed) {
    is FeedEmbed.Images -> ImageGrid(images = embed.images)
    is FeedEmbed.External -> ExternalLinkCard(link = embed.link)
    is FeedEmbed.Record -> QuotePostCard(
      quotePost = embed.post,
      onClick = onPostClick,
    )
    is FeedEmbed.RecordWithMedia -> {
      Column {
        EmbedContent(embed = embed.media, onPostClick = onPostClick)
        Spacer(modifier = Modifier.height(CatbirdTheme.spacing.small))
        QuotePostCard(quotePost = embed.post, onClick = onPostClick)
      }
    }
    is FeedEmbed.Video -> {
      embed.thumbnail?.let { thumb ->
        ImageGrid(
          images = listOf(
            blue.catbird.domain.model.FeedImage(
              thumb = thumb,
              fullsize = thumb,
              alt = embed.alt ?: "Video",
              aspectRatio = null,
            ),
          ),
        )
      }
    }
    is FeedEmbed.Unknown -> Unit
  }
}

internal fun formatRelativeTime(isoTimestamp: String): String {
  return try {
    val sdf = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US)
    sdf.timeZone = java.util.TimeZone.getTimeZone("UTC")
    val cleaned = isoTimestamp.replace(Regex("\\.[0-9]+Z?$"), "").removeSuffix("Z")
    val date = sdf.parse(cleaned) ?: return isoTimestamp
    val now = System.currentTimeMillis()
    val diff = now - date.time
    val seconds = diff / 1000
    val minutes = seconds / 60
    val hours = minutes / 60
    val days = hours / 24

    when {
      seconds < 60 -> "now"
      minutes < 60 -> "${minutes}m"
      hours < 24 -> "${hours}h"
      days < 7 -> "${days}d"
      days < 365 -> {
        val cal = java.util.Calendar.getInstance().apply { time = date }
        val month = cal.getDisplayName(java.util.Calendar.MONTH, java.util.Calendar.SHORT, java.util.Locale.US)
        val day = cal.get(java.util.Calendar.DAY_OF_MONTH)
        "$month $day"
      }
      else -> "${days / 365}y"
    }
  } catch (_: Exception) {
    isoTimestamp
  }
}

private val CONTENT_WARNING_LABELS = setOf(
  "porn", "sexual", "nudity", "nsfl", "gore", "graphic-media",
  "!warn", "!hide",
)
