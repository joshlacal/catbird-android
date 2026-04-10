package blue.catbird.ui.feed.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.FeedPost
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.ContentLabelOverlay
import blue.catbird.ui.components.PostActionBar
import blue.catbird.ui.theme.CatbirdTextStyles
import blue.catbird.ui.theme.CatbirdTheme

/**
 * Thread-aware post card with iOS-style avatar column layout.
 *
 * Uses a fixed-width avatar column on the left with an optional thread
 * connector line running below the avatar for parent posts. Content
 * (author info, text, embeds, actions) renders in a column to the right.
 */
@Composable
fun ThreadPostCard(
  post: FeedPost,
  isParentPost: Boolean,
  onPostClick: () -> Unit,
  onAuthorClick: () -> Unit,
  onReply: () -> Unit,
  onRepost: () -> Unit,
  onLike: () -> Unit,
  onShare: () -> Unit,
  modifier: Modifier = Modifier,
  showDivider: Boolean = !isParentPost,
  hasVisibleThreadContext: Boolean = false,
) {
  val hasContentWarning = post.labels.any { it in THREAD_CONTENT_WARNING_LABELS }
  var isRevealed by remember(post.uri) { mutableStateOf(!hasContentWarning) }

  Surface(
    modifier = modifier.fillMaxWidth(),
    color = MaterialTheme.colorScheme.surface,
  ) {
    Column {
      // Reason header (repost/pin) — aligned with content column
      post.reason?.let { reason ->
        ReasonHeader(
          reason = reason,
          modifier = Modifier.padding(start = 70.dp, top = 4.dp, bottom = 2.dp),
        )
      }

      // Reply indicator when not in visible thread context
      if (!hasVisibleThreadContext) {
        post.reply?.parentAuthor?.let { parentAuthor ->
          ReplyIndicator(
            parentDisplayName = parentAuthor.displayName ?: parentAuthor.handle,
            modifier = Modifier.padding(start = 70.dp, bottom = 2.dp),
          )
        }
      }

      // Main content: avatar column + content column
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .height(IntrinsicSize.Min)
          .clickable(onClick = onPostClick)
          .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = if (isParentPost) 0.dp else 12.dp),
      ) {
        // Avatar column — fixed width, thread line runs full height behind avatar
        Box(
          modifier = Modifier
            .width(48.dp)
            .fillMaxHeight(),
        ) {
          // Thread connector line — runs from avatar center down to bottom
          if (isParentPost) {
            Box(
              modifier = Modifier
                .align(Alignment.TopCenter)
                .width(2.dp)
                .fillMaxHeight()
                .padding(top = 48.dp)
                .background(MaterialTheme.colorScheme.outlineVariant),
            )
          }
          // Avatar — sits on top of the line
          AvatarImage(
            avatarUrl = post.author.avatarUrl,
            displayName = post.author.displayName ?: post.author.handle,
            size = 48.dp,
            modifier = Modifier
              .align(Alignment.TopCenter)
              .clickable(onClick = onAuthorClick),
          )
        }

        Spacer(modifier = Modifier.width(10.dp))

        // Content column
        Column(
          modifier = Modifier
            .weight(1f)
            .padding(top = 3.dp),
        ) {
          // Author row: name + handle + timestamp
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              text = post.author.displayName ?: post.author.handle,
              style = CatbirdTextStyles.DisplayName,
              color = MaterialTheme.colorScheme.onSurface,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
              text = "@${post.author.handle}",
              style = CatbirdTextStyles.Handle,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
              text = formatRelativeTime(post.indexedAt),
              style = CatbirdTextStyles.Timestamp,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }

          Spacer(modifier = Modifier.height(4.dp))

          // Post body
          if (hasContentWarning && !isRevealed) {
            ContentLabelOverlay(
              label = post.labels.firstOrNull { it in THREAD_CONTENT_WARNING_LABELS }
                ?.replaceFirstChar { it.uppercase() } ?: "Sensitive Content",
              isRevealed = false,
              onToggleReveal = { isRevealed = true },
              modifier = Modifier.fillMaxWidth(),
            ) {
              PostBodyContent(post, onPostClick, onReply, onRepost, onLike, onShare)
            }
          } else {
            PostBodyContent(post, onPostClick, onReply, onRepost, onLike, onShare)
          }
        }
      }

      if (showDivider) {
        HorizontalDivider(
          color = CatbirdTheme.extendedColors.divider,
          thickness = 0.5.dp,
        )
      }
    }
  }
}

@Composable
private fun PostBodyContent(
  post: FeedPost,
  onPostClick: () -> Unit,
  onReply: () -> Unit,
  onRepost: () -> Unit,
  onLike: () -> Unit,
  onShare: () -> Unit,
) {
  if (post.text.isNotEmpty()) {
    Text(
      text = post.text,
      style = CatbirdTextStyles.PostBody,
      color = MaterialTheme.colorScheme.onSurface,
      maxLines = 12,
      overflow = TextOverflow.Ellipsis,
    )
  }

  // Embed
  post.embed?.let { embed ->
    Spacer(modifier = Modifier.height(8.dp))
    EmbedContent(embed = embed, onPostClick = onPostClick)
  }

  Spacer(modifier = Modifier.height(4.dp))

  // Action bar
  PostActionBar(
    replyCount = post.replyCount,
    repostCount = post.repostCount,
    likeCount = post.likeCount,
    isLiked = post.isLiked,
    isReposted = post.isReposted,
    onReply = onReply,
    onRepost = onRepost,
    onLike = onLike,
    onShare = onShare,
  )
}

private val THREAD_CONTENT_WARNING_LABELS = setOf(
  "porn", "sexual", "nudity", "nsfl", "gore", "graphic-media",
  "!warn", "!hide",
)
