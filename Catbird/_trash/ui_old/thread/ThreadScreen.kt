package blue.catbird.ui.thread

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import blue.catbird.domain.model.ThreadPost
import blue.catbird.domain.model.ThreadState
import blue.catbird.ui.components.CatbirdScreenScaffold
import blue.catbird.ui.components.ErrorStateView
import blue.catbird.ui.components.LoadingView
import blue.catbird.ui.components.PostActionBar
import blue.catbird.ui.components.PostCard
import blue.catbird.ui.components.PullToRefreshContainer
import blue.catbird.ui.components.UserRow
import blue.catbird.ui.theme.CatbirdTextStyles
import blue.catbird.ui.theme.CatbirdTheme
import blue.catbird.ui.thread.components.PostContextMenu
import blue.catbird.ui.thread.components.ThreadConnector
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Full-screen thread view showing ancestors, the main post, and replies.
 *
 * @param onNavigateBack Back navigation callback.
 * @param onNavigateToProfile Navigate to a user profile by DID.
 * @param onNavigateToThread Navigate to another thread by AT-URI.
 * @param viewModel Thread ViewModel (provided by Hilt).
 */
@Composable
fun ThreadScreen(
  onNavigateBack: () -> Unit,
  onNavigateToProfile: (String) -> Unit,
  onNavigateToThread: (String) -> Unit,
  viewModel: ThreadViewModel = hiltViewModel(),
) {
  val state by viewModel.uiState.collectAsState()
  val listState = rememberLazyListState()

  // Scroll to the main post after loading
  LaunchedEffect(state.threadState) {
    if (state.threadState is ThreadState.Success) {
      val thread = (state.threadState as ThreadState.Success).thread
      val mainIndex = thread.ancestors.size + 1 // +1 for the header
      listState.animateScrollToItem(mainIndex)
    }
  }

  CatbirdScreenScaffold(
    title = "Thread",
    onNavigateBack = onNavigateBack,
    centerAlignedTopBar = false,
  ) {
    when (val threadState = state.threadState) {
      is ThreadState.Loading -> {
        LoadingView(
          message = "Loading thread…",
        )
      }

      is ThreadState.NotFound -> {
        ErrorStateView(
          message = "Post not found",
          onRetry = { viewModel.onEvent(ThreadUiEvent.Refresh) },
        )
      }

      is ThreadState.Error -> {
        ErrorStateView(
          message = threadState.message,
          onRetry = { viewModel.onEvent(ThreadUiEvent.Refresh) },
        )
      }

      is ThreadState.Success -> {
        PullToRefreshContainer(
          isRefreshing = state.isRefreshing,
          onRefresh = { viewModel.onEvent(ThreadUiEvent.Refresh) },
          modifier = Modifier.fillMaxSize(),
        ) {
          ThreadContent(
            thread = threadState.thread,
            listState = listState,
            onPostClick = { uri -> onNavigateToThread(uri) },
            onAuthorClick = { did -> onNavigateToProfile(did) },
            onLike = { uri, likeUri ->
              viewModel.onEvent(ThreadUiEvent.ToggleLike(uri, likeUri))
            },
            onRepost = { uri, repostUri ->
              viewModel.onEvent(ThreadUiEvent.ToggleRepost(uri, repostUri))
            },
          )
        }
      }
    }
  }
}

@Composable
private fun ThreadContent(
  thread: blue.catbird.domain.model.ThreadTree,
  listState: androidx.compose.foundation.lazy.LazyListState,
  onPostClick: (String) -> Unit,
  onAuthorClick: (String) -> Unit,
  onLike: (postUri: String, currentLikeUri: String?) -> Unit,
  onRepost: (postUri: String, currentRepostUri: String?) -> Unit,
) {
  val spacing = CatbirdTheme.spacing

  LazyColumn(
    state = listState,
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(
      start = spacing.medium,
      top = spacing.large,
      end = spacing.medium,
      bottom = spacing.large,
    ),
    verticalArrangement = Arrangement.spacedBy(spacing.medium),
  ) {
    item(key = "thread_overview") {
      ThreadOverviewCard(thread = thread)
    }

    // ── Ancestor chain ──────────────────────────────────────────────────
    items(
      items = thread.ancestors,
      key = { "ancestor-${it.post.uri.value}" },
    ) { ancestor ->
      AncestorPostItem(
        threadPost = ancestor,
        onPostClick = { onPostClick(ancestor.post.uri.value) },
        onAuthorClick = { onAuthorClick(ancestor.post.author.did.toString()) },
        onLike = { onLike(ancestor.post.uri.value, ancestor.post.viewer?.like?.value) },
        onRepost = { onRepost(ancestor.post.uri.value, ancestor.post.viewer?.repost?.value) },
      )
    }

    // ── Main (highlighted) post ─────────────────────────────────────────
    item(key = "main-${thread.main.post.uri.value}") {
      MainPostItem(
        threadPost = thread.main,
        onAuthorClick = { onAuthorClick(thread.main.post.author.did.toString()) },
        onLike = { onLike(thread.main.post.uri.value, thread.main.post.viewer?.like?.value) },
        onRepost = { onRepost(thread.main.post.uri.value, thread.main.post.viewer?.repost?.value) },
      )
    }

    // ── Replies ──────────────────────────────────────────────────────────
    if (thread.replies.isNotEmpty()) {
      item(key = "replies-header") {
        Text(
          text = "Replies",
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(start = spacing.small, top = spacing.xSmall, bottom = spacing.xSmall),
        )
      }

      items(
        items = thread.replies,
        key = { "reply-${it.post.uri.value}" },
      ) { reply ->
        ReplyPostItem(
          threadPost = reply,
          onPostClick = { onPostClick(reply.post.uri.value) },
          onAuthorClick = { onAuthorClick(reply.post.author.did.toString()) },
          onLike = { onLike(reply.post.uri.value, reply.post.viewer?.like?.value) },
          onRepost = { onRepost(reply.post.uri.value, reply.post.viewer?.repost?.value) },
        )
      }
    }

    // Bottom spacing
    item { Spacer(modifier = Modifier.height(80.dp)) }
  }
}

@Composable
private fun ThreadOverviewCard(
  thread: blue.catbird.domain.model.ThreadTree,
  modifier: Modifier = Modifier,
) {
  val spacing = CatbirdTheme.spacing
  val authorName = thread.main.post.author.displayName ?: thread.main.post.author.handle.value
  val ancestorLabel = when (thread.ancestors.size) {
    0 -> "No earlier posts"
    1 -> "1 earlier post"
    else -> "${thread.ancestors.size} earlier posts"
  }
  val replyLabel = when (thread.replies.size) {
    0 -> "No replies yet"
    1 -> "1 reply"
    else -> "${thread.replies.size} replies"
  }

  Surface(
    modifier = modifier.fillMaxWidth(),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    tonalElevation = CatbirdTheme.elevation.level2,
    shape = MaterialTheme.shapes.extraLarge,
  ) {
    Column(
      modifier = Modifier.padding(spacing.cardPadding),
      verticalArrangement = Arrangement.spacedBy(spacing.small),
    ) {
      Text(
        text = "Conversation",
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
      )
      Text(
        text = "Started by $authorName",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Row(
        horizontalArrangement = Arrangement.spacedBy(spacing.small),
      ) {
        ThreadSummaryPill(label = ancestorLabel)
        ThreadSummaryPill(label = replyLabel)
      }
    }
  }
}

@Composable
private fun ThreadSummaryPill(label: String) {
  val spacing = CatbirdTheme.spacing

  Surface(
    shape = MaterialTheme.shapes.large,
    color = MaterialTheme.colorScheme.surfaceContainerHighest,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(
        horizontal = spacing.medium,
        vertical = spacing.small,
      ),
    )
  }
}

// ─── Ancestor post (dimmed, with connector) ──────────────────────────────

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AncestorPostItem(
  threadPost: ThreadPost,
  onPostClick: () -> Unit,
  onAuthorClick: () -> Unit,
  onLike: () -> Unit,
  onRepost: () -> Unit,
) {
  var showContextMenu by remember { mutableStateOf(false) }
  val post = threadPost.post
  val postText = extractPostText(post)
  val spacing = CatbirdTheme.spacing

  Box {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .height(IntrinsicSize.Min),
    ) {
      // Thread connector line
      Spacer(modifier = Modifier.width(32.dp))
      ThreadConnector(
        isAncestor = true,
        modifier = Modifier.padding(start = 4.dp),
      )
      Spacer(modifier = Modifier.width(spacing.small))

      // Post content (dimmed)
      Surface(
        modifier = Modifier
          .weight(1f)
          .alpha(0.85f)
          .combinedClickable(
            onClick = onPostClick,
            onLongClick = { showContextMenu = true },
          )
          .padding(end = spacing.small),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        tonalElevation = CatbirdTheme.elevation.level1,
      ) {
        Column(
          modifier = Modifier.padding(vertical = spacing.small),
        ) {
          UserRow(
            displayName = post.author.displayName ?: post.author.handle.value,
            handle = "@${post.author.handle.value}",
            avatarUrl = post.author.avatar?.toString(),
            onClick = onAuthorClick,
            avatarSize = 36.dp,
          )

          if (postText.isNotBlank()) {
            Text(
              text = postText,
              style = CatbirdTextStyles.PostBody,
              color = MaterialTheme.colorScheme.onSurface,
              maxLines = 4,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.padding(start = 48.dp, end = spacing.medium),
            )
          }

          PostActionBar(
            replyCount = post.replyCount ?: 0,
            repostCount = post.repostCount ?: 0,
            likeCount = post.likeCount ?: 0,
            isLiked = post.viewer?.like != null,
            isReposted = post.viewer?.repost != null,
            onReply = onPostClick,
            onRepost = onRepost,
            onLike = onLike,
            onShare = {},
            modifier = Modifier.padding(start = 36.dp, end = spacing.small),
          )
        }
      }
    }

    PostContextMenu(
      expanded = showContextMenu,
      onDismiss = { showContextMenu = false },
      postText = postText,
      postUri = post.uri.value,
      authorHandle = post.author.handle.value,
      isOwnPost = false,
      onReport = {},
      onMuteAuthor = {},
      onBlockAuthor = {},
    )
  }
}

// ─── Main (highlighted) post ─────────────────────────────────────────────

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MainPostItem(
  threadPost: ThreadPost,
  onAuthorClick: () -> Unit,
  onLike: () -> Unit,
  onRepost: () -> Unit,
) {
  var showContextMenu by remember { mutableStateOf(false) }
  val post = threadPost.post
  val postText = extractPostText(post)
  val spacing = CatbirdTheme.spacing

  Box(
    modifier = Modifier
      .combinedClickable(
        onClick = {},
        onLongClick = { showContextMenu = true },
      ),
  ) {
    Surface(
      modifier = Modifier.fillMaxWidth(),
      shape = MaterialTheme.shapes.extraLarge,
      color = MaterialTheme.colorScheme.surfaceContainerLow,
      tonalElevation = CatbirdTheme.elevation.level2,
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(spacing.cardPadding),
      ) {
        UserRow(
          displayName = post.author.displayName ?: post.author.handle.value,
          handle = "@${post.author.handle.value}",
          avatarUrl = post.author.avatar?.toString(),
          onClick = onAuthorClick,
          avatarSize = 48.dp,
        )

        Spacer(modifier = Modifier.height(spacing.small))

        if (postText.isNotBlank()) {
          Text(
            text = postText,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Spacer(modifier = Modifier.height(spacing.medium))
        }

        Row(
          horizontalArrangement = Arrangement.spacedBy(spacing.small),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          ThreadSummaryPill(label = formatThreadTimestamp(post.indexedAt.value))
          ThreadSummaryPill(label = "@${post.author.handle.value}")
        }

        Spacer(modifier = Modifier.height(spacing.medium))

        HorizontalDivider(
          color = CatbirdTheme.extendedColors.divider,
          thickness = 0.5.dp,
        )

        EngagementRow(
          replyCount = post.replyCount ?: 0,
          repostCount = post.repostCount ?: 0,
          likeCount = post.likeCount ?: 0,
          quoteCount = post.quoteCount ?: 0,
        )

        HorizontalDivider(
          color = CatbirdTheme.extendedColors.divider,
          thickness = 0.5.dp,
        )

        PostActionBar(
          replyCount = 0,
          repostCount = 0,
          likeCount = 0,
          isLiked = post.viewer?.like != null,
          isReposted = post.viewer?.repost != null,
          onReply = {},
          onRepost = onRepost,
          onLike = onLike,
          onShare = {},
        )
      }
    }

    PostContextMenu(
      expanded = showContextMenu,
      onDismiss = { showContextMenu = false },
      postText = postText,
      postUri = post.uri.value,
      authorHandle = post.author.handle.value,
      isOwnPost = false,
      onReport = {},
      onMuteAuthor = {},
      onBlockAuthor = {},
    )
  }
}

// ─── Engagement counts row ───────────────────────────────────────────────

@Composable
private fun EngagementRow(
  replyCount: Int,
  repostCount: Int,
  likeCount: Int,
  quoteCount: Int,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(vertical = 12.dp),
  ) {
    if (replyCount > 0) {
      EngagementStat(count = replyCount, label = if (replyCount == 1) "reply" else "replies")
      Spacer(modifier = Modifier.width(16.dp))
    }
    if (repostCount > 0) {
      EngagementStat(count = repostCount, label = if (repostCount == 1) "repost" else "reposts")
      Spacer(modifier = Modifier.width(16.dp))
    }
    if (likeCount > 0) {
      EngagementStat(count = likeCount, label = if (likeCount == 1) "like" else "likes")
      Spacer(modifier = Modifier.width(16.dp))
    }
    if (quoteCount > 0) {
      EngagementStat(count = quoteCount, label = if (quoteCount == 1) "quote" else "quotes")
    }
  }
}

@Composable
private fun EngagementStat(count: Int, label: String) {
  Row {
    Text(
      text = count.toString(),
      style = MaterialTheme.typography.labelLarge,
      color = MaterialTheme.colorScheme.onSurface,
    )
    Spacer(modifier = Modifier.width(4.dp))
    Text(
      text = label,
      style = MaterialTheme.typography.labelLarge,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

// ─── Reply post (indented with connector) ────────────────────────────────

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReplyPostItem(
  threadPost: ThreadPost,
  onPostClick: () -> Unit,
  onAuthorClick: () -> Unit,
  onLike: () -> Unit,
  onRepost: () -> Unit,
) {
  var showContextMenu by remember { mutableStateOf(false) }
  val post = threadPost.post
  val postText = extractPostText(post)
  val indentDp = ((threadPost.depth - 1).coerceAtLeast(0) * 20).dp
  val spacing = CatbirdTheme.spacing

  Box {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .height(IntrinsicSize.Min),
    ) {
      // Indentation for nested replies
      if (indentDp > 0.dp) {
        Spacer(modifier = Modifier.width(indentDp))
      }

      // Thread connector for depth > 0
      if (threadPost.depth > 0) {
        ThreadConnector(
          isAncestor = false,
          modifier = Modifier.padding(start = 16.dp),
        )
      }

      // Post content
      PostCard(
        displayName = post.author.displayName ?: post.author.handle.value,
        handle = "@${post.author.handle.value}",
        avatarUrl = post.author.avatar?.toString(),
        text = postText,
        timestamp = formatRelativeTime(post.indexedAt.value),
        replyCount = post.replyCount ?: 0,
        repostCount = post.repostCount ?: 0,
        likeCount = post.likeCount ?: 0,
        isLiked = post.viewer?.like != null,
        isReposted = post.viewer?.repost != null,
        onReply = onPostClick,
        onRepost = onRepost,
        onLike = onLike,
        onShare = {},
        onPostClick = onPostClick,
        onAuthorClick = onAuthorClick,
        modifier = Modifier
          .weight(1f)
          .padding(end = spacing.small)
          .clip(MaterialTheme.shapes.large),
        showDivider = false,
      )
    }

    PostContextMenu(
      expanded = showContextMenu,
      onDismiss = { showContextMenu = false },
      postText = postText,
      postUri = post.uri.value,
      authorHandle = post.author.handle.value,
      isOwnPost = false,
      onReport = {},
      onMuteAuthor = {},
      onBlockAuthor = {},
    )
  }
}

// ─── Helpers ─────────────────────────────────────────────────────────────

/**
 * Extracts the "text" field from the post's record JSON.
 */
fun extractPostText(post: AppBskyFeedDefsPostView): String {
  return try {
    post.record.jsonObject["text"]?.jsonPrimitive?.content ?: ""
  } catch (_: Exception) {
    ""
  }
}

/**
 * Simple relative-time formatter for post timestamps.
 */
fun formatRelativeTime(isoDate: String): String {
  return try {
    val instant = java.time.Instant.parse(isoDate)
    val now = java.time.Instant.now()
    val duration = java.time.Duration.between(instant, now)
    when {
      duration.toMinutes() < 1 -> "now"
      duration.toMinutes() < 60 -> "${duration.toMinutes()}m"
      duration.toHours() < 24 -> "${duration.toHours()}h"
      duration.toDays() < 7 -> "${duration.toDays()}d"
      duration.toDays() < 365 -> "${duration.toDays() / 7}w"
      else -> "${duration.toDays() / 365}y"
    }
  } catch (_: Exception) {
    isoDate
  }
}

private fun formatThreadTimestamp(isoDate: String): String {
  return try {
    val instant = java.time.Instant.parse(isoDate)
    val formatter = java.time.format.DateTimeFormatter.ofPattern("MMM d • h:mm a")
      .withZone(java.time.ZoneId.systemDefault())
    formatter.format(instant)
  } catch (_: Exception) {
    isoDate
  }
}
