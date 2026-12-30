package blue.catbird.feature.thread

import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.ui.components.PostCard

@Composable
fun PostQuotesScreen(
    onBack: () -> Unit,
    onPostClick: (String) -> Unit = {},
    onAuthorClick: (String) -> Unit = {},
    onReplyToPost: (String) -> Unit = {},
    onQuotePost: (String) -> Unit = {},
    viewModel: PostEngagementViewModel = hiltViewModel(),
) {
    val uiState by viewModel.quotes.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(viewModel) { viewModel.quoteActionErrors.collect { snackbar.showSnackbar(it) } }

    EngagementList(
        kind = EngagementKind.QUOTES,
        state = uiState,
        viewModel = viewModel,
        onBack = onBack,
        key = { it.uri },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { post ->
        PostCard(
            post = post,
            onPostClick = { onPostClick(post.uri) },
            onAuthorClick = { onAuthorClick(post.author.did) },
            onReplyClick = { onReplyToPost(post.uri) },
            onQuoteClick = { onQuotePost(post.uri) },
            onLike = { viewModel.toggleLike(post) },
            onRepost = { viewModel.toggleRepost(post) },
            onBookmark = { viewModel.toggleBookmark(post) },
            onQuotePostClick = onPostClick,
        )
    }
}
