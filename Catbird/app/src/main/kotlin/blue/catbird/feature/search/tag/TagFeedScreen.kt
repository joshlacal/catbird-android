package blue.catbird.feature.search.tag

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.domain.model.FeedPost
import blue.catbird.feature.search.PostResultsList
import blue.catbird.ui.adaptive.adaptiveContentWidth
import blue.catbird.ui.components.SectionTabs
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TagFeedScreen(
    onBack: () -> Unit,
    onPostClick: (String) -> Unit,
    onAuthorClick: (String) -> Unit,
    onHashtagClick: (String) -> Unit,
    onReplyToPost: (String) -> Unit = onPostClick,
    onQuotePost: (String) -> Unit = onPostClick,
    viewModel: TagFeedViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clipLabel = stringResource(R.string.tag_feed_link)
    val copied = stringResource(R.string.tag_feed_copied)

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TagFeedTopBar(
                uiState = uiState,
                onBack = onBack,
                onCopyLink = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText(clipLabel, viewModel.buildShareUrl()))
                    scope.launch { snackbarHostState.showSnackbar(copied) }
                },
            )
        },
    ) { padding ->
        TagFeedResults(
            uiState = uiState,
            onSelectSort = viewModel::selectSort,
            onPostClick = onPostClick,
            onAuthorClick = onAuthorClick,
            onHashtagClick = onHashtagClick,
            onLoadMore = viewModel::loadMore,
            onRefresh = viewModel::refresh,
            onLikePost = viewModel::toggleLike,
            onRepostPost = viewModel::toggleRepost,
            onBookmarkPost = viewModel::toggleBookmark,
            onReplyToPost = onReplyToPost,
            onQuotePost = onQuotePost,
            modifier = Modifier.padding(padding).adaptiveContentWidth(),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TagFeedTopBar(
    uiState: TagFeedUiState,
    onBack: () -> Unit,
    onCopyLink: () -> Unit,
) {
    TopAppBar(
        title = {
            Column {
                Text(
                    text = uiState.title,
                    style = blue.catbird.theme.expressiveTopAppBarTitleStyle(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                uiState.authorHandle?.let { handle ->
                    Text(
                        text = stringResource(R.string.tag_feed_author, handle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        navigationIcon = {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.tag_feed_back))
            }
        },
        actions = {
            IconButton(onClick = onCopyLink, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Default.ContentCopy, contentDescription = stringResource(R.string.tag_feed_copy_link))
            }
        },
    )
}

@Composable
internal fun TagFeedResults(
    uiState: TagFeedUiState,
    onSelectSort: (TagSort) -> Unit,
    onPostClick: (String) -> Unit,
    onAuthorClick: (String) -> Unit,
    onHashtagClick: (String) -> Unit,
    onLoadMore: () -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    onLikePost: (FeedPost) -> Unit = {},
    onRepostPost: (FeedPost) -> Unit = {},
    onBookmarkPost: (FeedPost) -> Unit = {},
    onReplyToPost: (String) -> Unit = onPostClick,
    onQuotePost: (String) -> Unit = onPostClick,
) {
    val topListState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    val latestListState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    val listState = if (uiState.sort == TagSort.TOP) topListState else latestListState

    val topLabel = stringResource(R.string.tag_feed_top)
    val latestLabel = stringResource(R.string.tag_feed_latest)
    Column(modifier) {
        SectionTabs(
            tabs = TagSort.entries,
            selected = uiState.sort,
            label = { if (it == TagSort.TOP) topLabel else latestLabel },
            onSelect = onSelectSort,
            tabSpacing = 8.dp,
        )
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
        )
        key(uiState.sort) {
            PostResultsList(
                page = uiState.page,
                query = uiState.title,
                hasFilters = false,
                onPostClick = onPostClick,
                onAuthorClick = onAuthorClick,
                onHashtagClick = onHashtagClick,
                onLoadMore = onLoadMore,
                onRefresh = onRefresh,
                isRefreshing = uiState.page.isRefreshing,
                onLikePost = onLikePost,
                onRepostPost = onRepostPost,
                onBookmarkPost = onBookmarkPost,
                onReplyToPost = onReplyToPost,
                onQuotePost = onQuotePost,
                listState = listState,
                notice = if (uiState.showingKeywordMatches) stringResource(R.string.topic_keyword_matches) else null,
            )
        }
    }
}
