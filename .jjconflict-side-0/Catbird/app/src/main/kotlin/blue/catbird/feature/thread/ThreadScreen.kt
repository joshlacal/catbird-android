package blue.catbird.feature.thread

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.ui.icons.CatbirdIcons
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import blue.catbird.data.repository.toDomainModel
import blue.catbird.domain.model.ReportSubject
import blue.catbird.domain.model.ThreadItemV2
import blue.catbird.feature.moderation.ReportSheet
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.PostEmbed
import blue.catbird.theme.accentTextColor
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val AVATAR_SIZE_NORMAL = 40.dp
private val AVATAR_SIZE_ROOT = 48.dp
private val CONNECTING_LINE_WIDTH = 2.dp
private val AVATAR_COLUMN_WIDTH = 52.dp
private val THREAD_ITEM_HORIZONTAL_PADDING = 16.dp
private val ROOT_ITEM_VERTICAL_PADDING = 16.dp

private val rootTimestampFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("h:mm a · MMM d, yyyy", Locale.getDefault())

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThreadScreen(
    onBack: () -> Unit,
    onPostClick: (String) -> Unit,
    onAuthorClick: (String) -> Unit,
    onReplyToPost: (String) -> Unit,
    onQuotePost: (String) -> Unit,
    viewModel: ThreadViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val snackbarHostState = remember { SnackbarHostState() }
    var reportingPost by remember { mutableStateOf<Pair<String, String>?>(null) }

    // Surface action failures (like/repost) as a transient snackbar once the
    // thread is loaded, so an interaction error doesn't replace the whole thread.
    // A genuine load failure (root == null) still renders full-screen below.
    LaunchedEffect(uiState.error) {
        val error = uiState.error
        if (error != null && uiState.root != null) {
            snackbarHostState.showSnackbar(
                message = error,
                duration = SnackbarDuration.Short,
            )
        }
    }

    // Scroll to root post on load
    LaunchedEffect(uiState.root, uiState.isLoading) {
        if (!uiState.isLoading && uiState.root != null) {
            val rootIndex = uiState.parents.size // parents come first, then root
            if (rootIndex > 0) listState.scrollToItem(rootIndex)
        }
    }

    Scaffold(
        // CatbirdScaffold already insets the nav host above the bottom tab bar via its
        // innerPadding (Modifier.padding does not consume window insets), so this nested
        // Scaffold must not re-apply the system-bar bottom inset — that stacked padding
        // left a gap between the list content and the tab bar.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "Thread",
                        style = MaterialTheme.typography.titleLarge,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        when {
            uiState.isLoading -> {
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            // Only a genuine load failure (no thread content) takes over the screen.
            // Action errors on an already-loaded thread go to the snackbar above.
            uiState.error != null && uiState.root == null && uiState.parents.isEmpty() -> {
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    Text(
                        uiState.error!!,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
            else -> {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().padding(padding),
                ) {
                    // === Parent chain ===
                    val parents = uiState.parents
                    items(
                        parents.size,
                        key = { parents[it].uri },
                        contentType = { "parent" },
                    ) { index ->
                        val item = parents[index]
                        val showLineBelow = true // always connect to next parent or root
                        val showLineAbove = index > 0

                        if (item.post != null) {
                            val handlePostClick = remember(item.uri) { { onPostClick(item.uri) } }
                            val handleAuthorClick = remember(item.post.author.did) { { onAuthorClick(item.post.author.did.toString()) } }
                            val handleReplyClick = remember(item.uri) { { onReplyToPost(item.uri) } }
                            val handleLikeClick = remember(item.post.uri) { { viewModel.toggleLike(item.post) } }
                            val handleRepostClick = remember(item.post.uri) { { viewModel.toggleRepost(item.post) } }
                            val handleQuoteClick = remember(item.uri) { { onQuotePost(item.uri) } }
                            val handleBookmarkClick = remember(item.post.uri) { { viewModel.toggleBookmark(item.post) } }
                            val handleReportClick = remember(item.post.uri, item.post.cid) { { reportingPost = item.post.uri.value to item.post.cid.value } }
                            val handleMuteAuthorClick = remember(item.post.author.did) { { viewModel.muteAuthor(item.post.author.did.toString()) } }
                            val handleBlockAuthorClick = remember(item.post.author.did) { { viewModel.blockAuthor(item.post.author.did.toString()) } }
                            ParentPostItem(
                                post = item.post,
                                showLineAbove = showLineAbove,
                                showLineBelow = showLineBelow,
                                onPostClick = handlePostClick,
                                onAuthorClick = handleAuthorClick,
                                onReplyClick = handleReplyClick,
                                onLikeClick = handleLikeClick,
                                onRepostClick = handleRepostClick,
                                onQuoteClick = handleQuoteClick,
                                onBookmarkClick = handleBookmarkClick,
                                onReportClick = handleReportClick,
                                onMuteAuthorClick = handleMuteAuthorClick,
                                onBlockAuthorClick = handleBlockAuthorClick,
                            )
                        } else {
                            UnavailablePostItem(item)
                        }
                    }

                    // === Root post ===
                    uiState.root?.let { root ->
                        item(key = root.uri, contentType = "root") {
                            val hasParents = parents.isNotEmpty()
                            if (root.post != null) {
                                val handleAuthorClick = remember(root.post.author.did) { { onAuthorClick(root.post.author.did.toString()) } }
                                val handleReplyClick = remember(root.uri) { { onReplyToPost(root.uri) } }
                                val handleLikeClick = remember(root.post.uri) { { viewModel.toggleLike(root.post) } }
                                val handleRepostClick = remember(root.post.uri) { { viewModel.toggleRepost(root.post) } }
                                val handleQuoteClick = remember(root.uri) { { onQuotePost(root.uri) } }
                                val handleBookmarkClick = remember(root.post.uri) { { viewModel.toggleBookmark(root.post) } }
                                val handleReportClick = remember(root.post.uri, root.post.cid) { { reportingPost = root.post.uri.value to root.post.cid.value } }
                                val handleMuteAuthorClick = remember(root.post.author.did) { { viewModel.muteAuthor(root.post.author.did.toString()) } }
                                val handleBlockAuthorClick = remember(root.post.author.did) { { viewModel.blockAuthor(root.post.author.did.toString()) } }
                                RootPostItem(
                                    post = root.post,
                                    showLineAbove = hasParents,
                                    onAuthorClick = handleAuthorClick,
                                    onReplyClick = handleReplyClick,
                                    onLikeClick = handleLikeClick,
                                    onRepostClick = handleRepostClick,
                                    onQuoteClick = handleQuoteClick,
                                    onBookmarkClick = handleBookmarkClick,
                                    onReportClick = handleReportClick,
                                    onMuteAuthorClick = handleMuteAuthorClick,
                                    onBlockAuthorClick = handleBlockAuthorClick,
                                )
                            } else {
                                UnavailablePostItem(root)
                            }
                            HorizontalDivider()
                        }
                    }

                    // === Reply slices ===
                    val slices = uiState.replySlices
                    items(
                        slices.size,
                        key = { threadSliceKey(slices[it], it) },
                        contentType = { "reply" },
                    ) { sliceIndex ->
                        val slice = slices[sliceIndex]
                        val handleLikeClick = remember { { post: AppBskyFeedDefsPostView -> viewModel.toggleLike(post) } }
                        val handleRepostClick = remember { { post: AppBskyFeedDefsPostView -> viewModel.toggleRepost(post) } }
                        val handleBookmarkClick = remember { { post: AppBskyFeedDefsPostView -> viewModel.toggleBookmark(post) } }
                        val handleReportClick = remember { { post: AppBskyFeedDefsPostView -> reportingPost = post.uri.value to post.cid.value } }
                        val handleMuteAuthorClick = remember { { did: String -> viewModel.muteAuthor(did) } }
                        val handleBlockAuthorClick = remember { { did: String -> viewModel.blockAuthor(did) } }
                        ReplySliceItem(
                            slice = slice,
                            onPostClick = onPostClick,
                            onAuthorClick = onAuthorClick,
                            onReplyClick = onReplyToPost,
                            onLikeClick = handleLikeClick,
                            onRepostClick = handleRepostClick,
                            onQuoteClick = onQuotePost,
                            onBookmarkClick = handleBookmarkClick,
                            onReportClick = handleReportClick,
                            onMuteAuthorClick = handleMuteAuthorClick,
                            onBlockAuthorClick = handleBlockAuthorClick,
                        )
                        HorizontalDivider()
                    }

                    // "Show more replies" button
                    if (uiState.hasOtherReplies) {
                        item(key = "show_more_replies", contentType = "action") {
                            TextButton(
                                onClick = viewModel::loadOtherReplies,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                            ) {
                                Text("Show more replies")
                            }
                        }
                    }
                }
            }
        }
    }

    reportingPost?.let { (uri, cid) ->
        ReportSheet(
            subject = ReportSubject.Post(uri, cid),
            onDismiss = { reportingPost = null }
        )
    }
}

// =============================================================================
// Parent chain item — compact post with connecting vertical line
// =============================================================================

@Composable
private fun ParentPostItem(
    post: AppBskyFeedDefsPostView,
    showLineAbove: Boolean,
    showLineBelow: Boolean,
    onPostClick: () -> Unit,
    onAuthorClick: () -> Unit,
    onReplyClick: () -> Unit = {},
    onLikeClick: () -> Unit = {},
    onRepostClick: () -> Unit = {},
    onQuoteClick: () -> Unit = {},
    onBookmarkClick: (() -> Unit)? = null,
    onReportClick: (() -> Unit)? = null,
    onMuteAuthorClick: (() -> Unit)? = null,
    onBlockAuthorClick: (() -> Unit)? = null,
) {
    val text = extractText(post)
    val authorName = post.author.displayName ?: post.author.handle.value
    val authorHandle = post.author.handle.value
    val avatarUrl = post.author.avatar?.toString()
    val lineColor = MaterialTheme.colorScheme.outlineVariant
    val lineWidthPx = with(LocalDensity.current) { CONNECTING_LINE_WIDTH.toPx() }
    val avatarSizePx = with(LocalDensity.current) { AVATAR_SIZE_NORMAL.toPx() }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clickable(onClick = onPostClick)
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Avatar column with connecting line
        Box(
            modifier = Modifier
                .width(AVATAR_COLUMN_WIDTH)
                .fillMaxHeight(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val centerX = size.width / 2
                val avatarTop = 0f
                val avatarBottom = avatarSizePx

                if (showLineAbove) {
                    drawLine(
                        color = lineColor,
                        start = Offset(centerX, 0f),
                        end = Offset(centerX, avatarTop),
                        strokeWidth = lineWidthPx,
                    )
                }
                if (showLineBelow) {
                    drawLine(
                        color = lineColor,
                        start = Offset(centerX, avatarBottom),
                        end = Offset(centerX, size.height),
                        strokeWidth = lineWidthPx,
                    )
                }
            }
            AvatarImage(
                avatarUrl = avatarUrl,
                displayName = authorName,
                size = AVATAR_SIZE_NORMAL,
                onClick = onAuthorClick,
            )
        }

        // Content
        Column(modifier = Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    authorName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                )
                Text(
                    "@$authorHandle",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 4.dp),
            )
            ThreadPostEmbed(
                post = post,
                modifier = Modifier.padding(top = 8.dp),
            )
            ThreadActionRow(
                replyCount = post.replyCount ?: 0,
                repostCount = post.repostCount ?: 0,
                likeCount = post.likeCount ?: 0,
                isLiked = post.viewer?.like != null,
                isReposted = post.viewer?.repost != null,
                isBookmarked = post.viewer?.bookmarked == true,
                onReplyClick = onReplyClick,
                onLikeClick = onLikeClick,
                onRepostClick = onRepostClick,
                onQuoteClick = onQuoteClick,
                onBookmarkClick = onBookmarkClick,
                onReportClick = onReportClick,
                onMuteAuthorClick = onMuteAuthorClick,
                onBlockAuthorClick = onBlockAuthorClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
            )
        }
    }
}

// =============================================================================
// Root post — the focal post with enlarged treatment
// =============================================================================

@Composable
private fun RootPostItem(
    post: AppBskyFeedDefsPostView,
    showLineAbove: Boolean,
    onAuthorClick: () -> Unit,
    onReplyClick: () -> Unit = {},
    onLikeClick: () -> Unit = {},
    onRepostClick: () -> Unit = {},
    onQuoteClick: () -> Unit = {},
    onBookmarkClick: (() -> Unit)? = null,
    onReportClick: (() -> Unit)? = null,
    onMuteAuthorClick: (() -> Unit)? = null,
    onBlockAuthorClick: (() -> Unit)? = null,
) {
    val text = extractText(post)
    val authorName = post.author.displayName ?: post.author.handle.value
    val authorHandle = post.author.handle.value
    val avatarUrl = post.author.avatar?.toString()
    val lineColor = MaterialTheme.colorScheme.outlineVariant
    val lineWidthPx = with(LocalDensity.current) { CONNECTING_LINE_WIDTH.toPx() }

    Box(
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (showLineAbove) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val centerX = THREAD_ITEM_HORIZONTAL_PADDING.toPx() + AVATAR_COLUMN_WIDTH.toPx() / 2
                val avatarCenterY = ROOT_ITEM_VERTICAL_PADDING.toPx() + AVATAR_SIZE_ROOT.toPx() / 2
                drawLine(
                    color = lineColor,
                    start = Offset(centerX, 0f),
                    end = Offset(centerX, avatarCenterY),
                    strokeWidth = lineWidthPx,
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = THREAD_ITEM_HORIZONTAL_PADDING, vertical = ROOT_ITEM_VERTICAL_PADDING),
        ) {
            // Author row
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.width(AVATAR_COLUMN_WIDTH),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    AvatarImage(
                        avatarUrl = avatarUrl,
                        displayName = authorName,
                        size = AVATAR_SIZE_ROOT,
                        onClick = onAuthorClick,
                    )
                }

                Column {
                    Text(
                        authorName,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                    Text(
                        "@$authorHandle",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }

            // Post body
            if (text.isNotEmpty()) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }

            ThreadPostEmbed(
                post = post,
                modifier = Modifier.padding(top = 12.dp),
            )

            // Full timestamp
            val timestamp = remember(post.record) { formatRootTimestamp(post) }
            if (timestamp != null) {
                Text(
                    text = timestamp,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }

            // Engagement stats bar
            val hasStats = (post.replyCount ?: 0) > 0 ||
                (post.repostCount ?: 0) > 0 ||
                (post.likeCount ?: 0) > 0
            if (hasStats) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    post.replyCount?.takeIf { it > 0 }?.let { count ->
                        EngagementStat(count = count, label = if (count == 1) "Reply" else "Replies")
                    }
                    post.repostCount?.takeIf { it > 0 }?.let { count ->
                        EngagementStat(count = count, label = if (count == 1) "Repost" else "Reposts")
                    }
                    post.likeCount?.takeIf { it > 0 }?.let { count ->
                        EngagementStat(count = count, label = if (count == 1) "Like" else "Likes")
                    }
                }
            }

            ThreadActionRow(
                replyCount = post.replyCount ?: 0,
                repostCount = post.repostCount ?: 0,
                likeCount = post.likeCount ?: 0,
                isLiked = post.viewer?.like != null,
                isReposted = post.viewer?.repost != null,
                isBookmarked = post.viewer?.bookmarked == true,
                onReplyClick = onReplyClick,
                onLikeClick = onLikeClick,
                onRepostClick = onRepostClick,
                onQuoteClick = onQuoteClick,
                onBookmarkClick = onBookmarkClick,
                onReportClick = onReportClick,
                onMuteAuthorClick = onMuteAuthorClick,
                onBlockAuthorClick = onBlockAuthorClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
            )
        }
    }
}

@Composable
private fun EngagementStat(count: Int, label: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            "$count",
            style = MaterialTheme.typography.labelLarge,
        )
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Normal,
        )
    }
}

// =============================================================================
// Reply slice — flat replies with optional connecting lines for sub-threads
// =============================================================================

@Composable
private fun ReplySliceItem(
    slice: ReplySlice,
    onPostClick: (String) -> Unit,
    onAuthorClick: (String) -> Unit,
    onReplyClick: (String) -> Unit = {},
    onLikeClick: (AppBskyFeedDefsPostView) -> Unit = {},
    onRepostClick: (AppBskyFeedDefsPostView) -> Unit = {},
    onQuoteClick: (String) -> Unit = {},
    onBookmarkClick: (AppBskyFeedDefsPostView) -> Unit = {},
    onReportClick: (AppBskyFeedDefsPostView) -> Unit = {},
    onMuteAuthorClick: (String) -> Unit = {},
    onBlockAuthorClick: (String) -> Unit = {},
) {
    Column {
        slice.replies.forEachIndexed { index, item ->
            val isConnected = index > 0
            val connectsToNext = index < slice.replies.lastIndex

            if (item.post != null) {
                ReplyPostItem(
                    post = item.post,
                    showLineAbove = isConnected,
                    showLineBelow = connectsToNext,
                    onPostClick = { onPostClick(item.uri) },
                    onAuthorClick = { onAuthorClick(item.post.author.did.toString()) },
                    onReplyClick = { onReplyClick(item.uri) },
                    onLikeClick = { onLikeClick(item.post) },
                    onRepostClick = { onRepostClick(item.post) },
                    onQuoteClick = { onQuoteClick(item.uri) },
                    onBookmarkClick = { onBookmarkClick(item.post) },
                    onReportClick = { onReportClick(item.post) },
                    onMuteAuthorClick = { onMuteAuthorClick(item.post.author.did.toString()) },
                    onBlockAuthorClick = { onBlockAuthorClick(item.post.author.did.toString()) },
                )
            } else {
                UnavailablePostItem(item)
            }
        }

        if (slice.hasMoreReplies && slice.continueThreadUri != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .semantics { role = Role.Button }
                    .clickable { onPostClick(slice.continueThreadUri) }
                    .padding(start = 16.dp + AVATAR_COLUMN_WIDTH + 12.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
            ) {
                Text(
                    "Continue thread \u203A",
                    style = MaterialTheme.typography.labelLarge,
                    color = accentTextColor(),
                )
            }
        }
    }
}

@Composable
private fun ReplyPostItem(
    post: AppBskyFeedDefsPostView,
    showLineAbove: Boolean,
    showLineBelow: Boolean,
    onPostClick: () -> Unit,
    onAuthorClick: () -> Unit,
    onReplyClick: () -> Unit = {},
    onLikeClick: () -> Unit = {},
    onRepostClick: () -> Unit = {},
    onQuoteClick: () -> Unit = {},
    onBookmarkClick: (() -> Unit)? = null,
    onReportClick: (() -> Unit)? = null,
    onMuteAuthorClick: (() -> Unit)? = null,
    onBlockAuthorClick: (() -> Unit)? = null,
) {
    val text = extractText(post)
    val authorName = post.author.displayName ?: post.author.handle.value
    val authorHandle = post.author.handle.value
    val avatarUrl = post.author.avatar?.toString()
    val lineColor = MaterialTheme.colorScheme.outlineVariant
    val lineWidthPx = with(LocalDensity.current) { CONNECTING_LINE_WIDTH.toPx() }
    val avatarSizePx = with(LocalDensity.current) { AVATAR_SIZE_NORMAL.toPx() }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clickable(onClick = onPostClick)
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Avatar column with connecting line for sub-thread replies
        Box(
            modifier = Modifier
                .width(AVATAR_COLUMN_WIDTH)
                .fillMaxHeight(),
            contentAlignment = Alignment.TopCenter,
        ) {
            if (showLineAbove || showLineBelow) {
                Canvas(modifier = Modifier.matchParentSize()) {
                    val centerX = size.width / 2
                    if (showLineAbove) {
                        drawLine(
                            color = lineColor,
                            start = androidx.compose.ui.geometry.Offset(centerX, 0f),
                            end = androidx.compose.ui.geometry.Offset(centerX, avatarSizePx / 2),
                            strokeWidth = lineWidthPx,
                        )
                    }
                    if (showLineBelow) {
                        drawLine(
                            color = lineColor,
                            start = androidx.compose.ui.geometry.Offset(centerX, avatarSizePx),
                            end = androidx.compose.ui.geometry.Offset(centerX, size.height),
                            strokeWidth = lineWidthPx,
                        )
                    }
                }
            }
            AvatarImage(
                avatarUrl = avatarUrl,
                displayName = authorName,
                size = AVATAR_SIZE_NORMAL,
                onClick = onAuthorClick,
            )
        }

        // Content — NO indentation, flat
        Column(modifier = Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    authorName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                )
                Text(
                    "@$authorHandle",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 4.dp),
            )
            ThreadPostEmbed(
                post = post,
                modifier = Modifier.padding(top = 8.dp),
            )
            ThreadActionRow(
                replyCount = post.replyCount ?: 0,
                repostCount = post.repostCount ?: 0,
                likeCount = post.likeCount ?: 0,
                isLiked = post.viewer?.like != null,
                isReposted = post.viewer?.repost != null,
                isBookmarked = post.viewer?.bookmarked == true,
                onReplyClick = onReplyClick,
                onLikeClick = onLikeClick,
                onRepostClick = onRepostClick,
                onQuoteClick = onQuoteClick,
                onBookmarkClick = onBookmarkClick,
                onReportClick = onReportClick,
                onMuteAuthorClick = onMuteAuthorClick,
                onBlockAuthorClick = onBlockAuthorClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
            )
        }
    }
}

// =============================================================================
// Shared helpers
// =============================================================================

@Composable
private fun ThreadPostEmbed(
    post: AppBskyFeedDefsPostView,
    modifier: Modifier = Modifier,
) {
    val embed = remember(post.embed) { post.embed?.toDomainModel() }
    PostEmbed(embed = embed, modifier = modifier)
}

@Composable
private fun ThreadActionRow(
    replyCount: Int,
    repostCount: Int,
    likeCount: Int,
    isLiked: Boolean,
    isReposted: Boolean,
    isBookmarked: Boolean = false,
    onReplyClick: () -> Unit = {},
    onRepostClick: () -> Unit = {},
    onQuoteClick: () -> Unit = {},
    onLikeClick: () -> Unit = {},
    onBookmarkClick: (() -> Unit)? = null,
    onReportClick: (() -> Unit)? = null,
    onMuteAuthorClick: (() -> Unit)? = null,
    onBlockAuthorClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThreadActionButton(
            icon = CatbirdIcons.messageSquare,
            count = replyCount,
            contentDescription = "Reply",
            onClick = onReplyClick,
        )
        val repostColor = if (isReposted) Color(0xFF30A46C) else MaterialTheme.colorScheme.onSurfaceVariant
        var showRepostMenu by remember { mutableStateOf(false) }
        Box {
            ThreadActionButton(
                icon = CatbirdIcons.repeat2,
                count = repostCount,
                contentDescription = "Repost",
                tint = repostColor,
                onClick = { showRepostMenu = true },
            )
            DropdownMenu(
                expanded = showRepostMenu,
                onDismissRequest = { showRepostMenu = false },
            ) {
                DropdownMenuItem(
                    text = { Text("Repost") },
                    onClick = {
                        showRepostMenu = false
                        onRepostClick()
                    }
                )
                DropdownMenuItem(
                    text = { Text("Quote") },
                    onClick = {
                        showRepostMenu = false
                        onQuoteClick()
                    }
                )
            }
        }
        val (likeIcon, likeColor) = if (isLiked) {
            Icons.Filled.Favorite to Color(0xFFE5484D)
        } else {
            CatbirdIcons.heart to MaterialTheme.colorScheme.onSurfaceVariant
        }
        ThreadActionButton(
            icon = likeIcon,
            count = likeCount,
            contentDescription = "Like",
            tint = likeColor,
            onClick = onLikeClick,
        )
        val bookmarkIcon = if (isBookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder
        val bookmarkColor = if (isBookmarked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        ThreadActionButton(
            icon = bookmarkIcon,
            count = 0,
            contentDescription = if (isBookmarked) "Remove bookmark" else "Bookmark",
            tint = bookmarkColor,
            onClick = { onBookmarkClick?.invoke() },
        )
        var showOverflowMenu by remember { mutableStateOf(false) }
        Box {
            IconButton(
                onClick = { showOverflowMenu = true },
            ) {
                Icon(
                    imageVector = Icons.Filled.MoreVert,
                    contentDescription = "More options",
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            DropdownMenu(
                expanded = showOverflowMenu,
                onDismissRequest = { showOverflowMenu = false },
            ) {
                DropdownMenuItem(
                    text = { Text(if (isBookmarked) "Remove bookmark" else "Bookmark") },
                    onClick = {
                        showOverflowMenu = false
                        onBookmarkClick?.invoke()
                    }
                )
                DropdownMenuItem(
                    text = { Text("Report post") },
                    onClick = {
                        showOverflowMenu = false
                        onReportClick?.invoke()
                    }
                )
                DropdownMenuItem(
                    text = { Text("Mute author") },
                    onClick = {
                        showOverflowMenu = false
                        onMuteAuthorClick?.invoke()
                    }
                )
                DropdownMenuItem(
                    text = { Text("Block author") },
                    onClick = {
                        showOverflowMenu = false
                        onBlockAuthorClick?.invoke()
                    }
                )
            }
        }
    }
}

@Composable
private fun ThreadActionButton(
    icon: ImageVector,
    count: Int,
    contentDescription: String,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    onClick: () -> Unit = {},
) {
    val fullDescription = if (count > 0) "$contentDescription, ${formatCount(count)}" else contentDescription
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(8.dp))
            .semantics(mergeDescendants = true) {
                role = Role.Button
                this.contentDescription = fullDescription
            }
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = tint,
        )
        if (count > 0) {
            Text(
                text = formatCount(count),
                style = MaterialTheme.typography.labelMedium,
                color = tint,
            )
        }
    }
}

@Composable
private fun UnavailablePostItem(item: ThreadItemV2) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(16.dp),
    ) {
        Text(
            when {
                item.isBlocked -> "Blocked post"
                item.isNotFound -> "Post not found"
                else -> "Unavailable post"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun extractText(post: AppBskyFeedDefsPostView): String =
    post.record.jsonObject["text"]?.jsonPrimitive?.contentOrNull ?: ""

private fun formatCount(count: Int): String = when {
    count >= 1_000_000 -> String.format(Locale.getDefault(), "%.1fM", count / 1_000_000.0)
    count >= 1_000 -> String.format(Locale.getDefault(), "%.1fK", count / 1_000.0)
    else -> count.toString()
}

private fun formatRootTimestamp(post: AppBskyFeedDefsPostView): String? {
    val createdAt = post.record.jsonObject["createdAt"]?.jsonPrimitive?.contentOrNull
        ?: return null
    return try {
        val dt = OffsetDateTime.parse(createdAt)
        rootTimestampFormatter.format(dt)
    } catch (_: Exception) {
        createdAt
    }
}

internal fun threadSliceKey(slice: ReplySlice, index: Int): String {
    return slice.replies.firstOrNull()?.uri ?: "slice-$index"
}
