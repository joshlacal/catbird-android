package blue.catbird.feature.starterpacks

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.RssFeed
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ListMember
import blue.catbird.domain.model.ReportSubject
import blue.catbird.domain.model.StarterPack
import blue.catbird.domain.model.StarterPackFeed
import blue.catbird.feature.moderation.ReportSheet
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.components.CollectionDetailHeaderCard
import blue.catbird.ui.components.CollectionMemberCard
import blue.catbird.ui.components.DetailErrorState
import blue.catbird.ui.components.DetailLoadingState
import blue.catbird.ui.components.LazyListLoadMoreEffect
import blue.catbird.ui.components.PostCard
import blue.catbird.ui.components.SectionTabs
import blue.catbird.ui.components.rememberHighlightedPostText
import blue.catbird.util.starterPackShareUrl

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StarterPackScreen(
    onBack: () -> Unit,
    onNavigateToProfile: (String) -> Unit = {},
    onNavigateToEditWizard: (rkey: String) -> Unit = {},
    onNavigateToList: (listUri: String) -> Unit = {},
    onPostClick: (FeedPost) -> Unit = {},
    onQuotePostClick: (String) -> Unit = {},
    onReplyToPost: (String) -> Unit = {},
    onQuotePost: (String) -> Unit = {},
    onFeedClick: (String) -> Unit = {},
    viewModel: StarterPackViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val sharePackTitle = stringResource(R.string.starter_packs_share_title)
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var showDeleteDialog by remember { mutableStateOf(false) }
    var showReportSheet by remember { mutableStateOf(false) }
    var reportingPost by remember { mutableStateOf<ReportSubject.Post?>(null) }
    var showOverflowMenu by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is StarterPackEvent.Toast -> snackbarHostState.showSnackbar(event.message)
                is StarterPackEvent.CreatedList -> onNavigateToList(event.listUri)
                is StarterPackEvent.Deleted -> onBack()
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = (uiState as? StarterPackUiState.Success)?.pack?.name ?: stringResource(R.string.starter_packs_title),
                        style = expressiveTopAppBarTitleStyle(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                },
                actions = {
                    val state = uiState as? StarterPackUiState.Success
                    if (state != null) {
                        IconButton(onClick = { viewModel.openShareDialog() }) {
                            Icon(Icons.Default.Share, contentDescription = stringResource(R.string.common_share))
                        }

                        Box {
                            IconButton(onClick = { showOverflowMenu = true }) {
                                Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.common_more))
                            }

                            DropdownMenu(
                                expanded = showOverflowMenu,
                                onDismissRequest = { showOverflowMenu = false },
                                shape = RoundedCornerShape(18.dp),
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.common_share_via)) },
                                    leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        val rkey = state.pack.uri.substringAfterLast("/")
                                        val shareUrl =
                                            starterPackShareUrl(
                                                state.pack.creator.handle
                                                    .ifBlank { state.pack.creator.did },
                                                rkey,
                                            )
                                        val intent =
                                            Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, shareUrl)
                                            }
                                        context.startActivity(
                                            Intent.createChooser(intent, sharePackTitle),
                                        )
                                    },
                                )

                                if (state.isOwner) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.starter_packs_edit_action)) },
                                        leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                                        onClick = {
                                            showOverflowMenu = false
                                            val rkey = state.pack.uri.substringAfterLast("/")
                                            onNavigateToEditWizard(rkey)
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.starter_packs_create_list_from_members)) },
                                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null) },
                                        onClick = {
                                            showOverflowMenu = false
                                            viewModel.createListFromMembers()
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                stringResource(R.string.starter_packs_delete_action),
                                                color = MaterialTheme.colorScheme.error,
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Default.Delete,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.error,
                                            )
                                        },
                                        onClick = {
                                            showOverflowMenu = false
                                            showDeleteDialog = true
                                        },
                                    )
                                } else {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.starter_packs_report_action)) },
                                        leadingIcon = { Icon(Icons.Default.Flag, contentDescription = null) },
                                        onClick = {
                                            showOverflowMenu = false
                                            showReportSheet = true
                                        },
                                    )
                                }
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding),
        ) {
            when (val state = uiState) {
                is StarterPackUiState.Loading -> {
                    DetailLoadingState()
                }
                is StarterPackUiState.Error -> {
                    DetailErrorState(
                        message = state.message,
                        onRetry = { viewModel.loadPack() },
                    )
                }
                is StarterPackUiState.InvalidOwnPack -> {
                    InvalidOwnPackContent(
                        onDelete = { viewModel.deleteInvalidPack(onSuccess = onBack) },
                        onBack = onBack,
                    )
                }
                is StarterPackUiState.Success -> {
                    StarterPackContent(
                        state = state,
                        onRefresh = { viewModel.refresh() },
                        onSelectTab = { viewModel.selectTab(it) },
                        onFollowAll = { viewModel.followAll() },
                        onOpenShare = { viewModel.openShareDialog() },
                        onPostClick = onPostClick,
                        onLoadMorePosts = { viewModel.loadMorePosts() },
                        onLoadMoreMembers = { viewModel.loadMoreMembers() },
                        onNavigateToProfile = onNavigateToProfile,
                        postActions =
                            StarterPackPostActions(
                                onLike = viewModel::toggleLike,
                                onRepost = viewModel::toggleRepost,
                                onBookmark = viewModel::toggleBookmark,
                                onReply = { onReplyToPost(it.uri) },
                                onQuote = { onQuotePost(it.uri) },
                                onReport = { reportingPost = ReportSubject.Post(uri = it.uri, cid = it.cid) },
                                onQuotePostClick = onQuotePostClick,
                            ),
                        onFeedClick = onFeedClick,
                        onToggleFollowMember = viewModel::toggleFollowMember,
                    )

                    reportingPost?.let { subject ->
                        ReportSheet(
                            subject = subject,
                            onDismiss = { reportingPost = null },
                        )
                    }

                    if (state.showShareDialog) {
                        ShareStarterPackSheet(
                            pack = state.pack,
                            onDismiss = { viewModel.dismissShareDialog() },
                        )
                    }
                }
            }
        }
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text(stringResource(R.string.starter_packs_delete_title)) },
            text = { Text(stringResource(R.string.starter_packs_delete_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        viewModel.deleteStarterPack(onSuccess = onBack)
                    },
                ) {
                    Text(stringResource(R.string.common_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    if (showReportSheet) {
        val state = uiState as? StarterPackUiState.Success
        if (state != null) {
            ReportSheet(
                subject = ReportSubject.Record(uri = state.pack.uri, cid = state.pack.cid),
                onDismiss = { showReportSheet = false },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StarterPackContent(
    state: StarterPackUiState.Success,
    onRefresh: () -> Unit,
    onSelectTab: (StarterPackTab) -> Unit,
    onFollowAll: () -> Unit,
    onOpenShare: () -> Unit,
    onPostClick: (FeedPost) -> Unit,
    onLoadMorePosts: () -> Unit,
    onLoadMoreMembers: () -> Unit,
    onNavigateToProfile: (String) -> Unit,
    postActions: StarterPackPostActions,
    onFeedClick: (String) -> Unit,
    onToggleFollowMember: (ListMember) -> Unit,
) {
    val membersListState = rememberLazyListState()
    val postsListState = rememberLazyListState()

    LazyListLoadMoreEffect(listState = membersListState, onLoadMore = onLoadMoreMembers)
    LazyListLoadMoreEffect(listState = postsListState, onLoadMore = onLoadMorePosts)

    Column(modifier = Modifier.fillMaxSize()) {
        // Header
        StarterPackHeader(
            pack = state.pack,
            isOwner = state.isOwner,
            isFollowingAll = state.isFollowingAll,
            onFollowAll = onFollowAll,
            onOpenShare = onOpenShare,
            onCreatorClick = { onNavigateToProfile(state.pack.creator.did) },
        )

        // M3 Expressive Pill Tabs
        if (state.tabs.size > 1) {
            val peopleLabel = stringResource(R.string.starter_packs_tab_people_count, state.pack.listItemCount)
            val feedsLabel = stringResource(R.string.starter_packs_tab_feeds_count, state.pack.feeds.size)
            val postsLabel = stringResource(R.string.starter_packs_tab_posts)
            SectionTabs(
                tabs = state.tabs,
                selected = state.selectedTab,
                label = { tab ->
                    when (tab) {
                        StarterPackTab.PEOPLE -> peopleLabel
                        StarterPackTab.FEEDS -> feedsLabel
                        StarterPackTab.POSTS -> postsLabel
                    }
                },
                onSelect = onSelectTab,
            )
        }

        PullToRefreshBox(
            isRefreshing = state.isRefreshing,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            when (state.selectedTab) {
                StarterPackTab.PEOPLE -> {
                    LazyColumn(
                        state = membersListState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(state.members, key = { it.did }) { member ->
                            // No follow control for yourself or accounts you block / are blocked by.
                            val canToggleFollow = member.did != state.viewerDid && !member.isBlocked
                            val followPending = member.did in state.pendingFollowDids
                            CollectionMemberCard(
                                member = member,
                                onClick = { onNavigateToProfile(member.did) },
                                contentPadding = 14.dp,
                                trailingContent =
                                    if (canToggleFollow) {
                                        {
                                            Spacer(modifier = Modifier.width(8.dp))
                                            val name = member.displayName ?: member.handle
                                            val unfollowDesc = stringResource(R.string.starter_packs_unfollow_user, name)
                                            val followDesc = stringResource(R.string.starter_packs_follow_user, name)
                                            if (member.isFollowing) {
                                                FilledTonalButton(
                                                    onClick = { onToggleFollowMember(member) },
                                                    enabled = !followPending,
                                                    modifier = Modifier.semantics { contentDescription = unfollowDesc },
                                                ) {
                                                    Text(
                                                        stringResource(R.string.common_following),
                                                        style = MaterialTheme.typography.labelLarge,
                                                    )
                                                }
                                            } else {
                                                Button(
                                                    onClick = { onToggleFollowMember(member) },
                                                    enabled = !followPending,
                                                    modifier = Modifier.semantics { contentDescription = followDesc },
                                                ) {
                                                    Text(
                                                        stringResource(R.string.common_follow),
                                                        style = MaterialTheme.typography.labelLarge,
                                                    )
                                                }
                                            }
                                        }
                                    } else {
                                        null
                                    },
                            )
                        }
                    }
                }
                StarterPackTab.FEEDS -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(state.pack.feeds, key = { it.uri }) { feed ->
                            FeedRow(feed = feed, onClick = { onFeedClick(feed.uri) })
                        }
                    }
                }
                StarterPackTab.POSTS -> {
                    if (state.posts.isEmpty() && !state.isPostsLoading) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.starter_packs_no_posts),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        LazyColumn(
                            state = postsListState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 16.dp),
                        ) {
                            items(state.posts, key = { it.uri }) { post ->
                                PostCard(
                                    post = post,
                                    onPostClick = { onPostClick(post) },
                                    onAuthorClick = { onNavigateToProfile(post.author.did) },
                                    onReplyClick = { postActions.onReply(post) },
                                    onRepostClick = { postActions.onRepost(post) },
                                    onQuoteClick = { postActions.onQuote(post) },
                                    onLikeClick = { postActions.onLike(post) },
                                    onBookmark = { postActions.onBookmark(post) },
                                    onReport = { postActions.onReport(post) },
                                    onQuotePostClick = postActions.onQuotePostClick,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun StarterPackHeader(
    pack: StarterPack,
    isOwner: Boolean,
    isFollowingAll: Boolean,
    onFollowAll: () -> Unit,
    onOpenShare: () -> Unit,
    onCreatorClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    CollectionDetailHeaderCard(
        title = pack.name,
        creatorHandle = pack.creator.handle,
        onCreatorClick = onCreatorClick,
        leadingBadge = {
            Surface(
                modifier = Modifier.size(56.dp),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = null,
                    modifier = Modifier.padding(14.dp),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        },
        modifier = modifier,
        cornerRadius = 24.dp,
        headerRowVerticalAlignment = Alignment.CenterVertically,
        badgeSpacing = 12.dp,
        titleMaxLines = 2,
        titleOverflow = TextOverflow.Ellipsis,
        footerContent = {
            if (!pack.description.isNullOrBlank()) {
                Text(
                    text = rememberHighlightedPostText(pack.description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // Trending / joined count row when >= 25
            if (pack.joinedAllTimeCount >= 25) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.TrendingUp,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text =
                                pluralStringResource(
                                    R.plurals.starter_packs_joined_count,
                                    pack.joinedAllTimeCount,
                                    pack.joinedAllTimeCount,
                                ),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            // Primary action button
            if (isOwner) {
                Button(
                    onClick = onOpenShare,
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.starter_packs_share_title), fontWeight = FontWeight.SemiBold)
                }
            } else {
                Button(
                    onClick = onFollowAll,
                    enabled = !isFollowingAll,
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (isFollowingAll) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    } else {
                        Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(stringResource(R.string.starter_packs_follow_all), fontWeight = FontWeight.SemiBold)
                }
            }
        },
    )
}

@Composable
private fun FeedRow(
    feed: StarterPackFeed,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                modifier = Modifier.size(44.dp),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Icon(
                    imageVector = Icons.Default.RssFeed,
                    contentDescription = null,
                    modifier = Modifier.padding(11.dp),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = feed.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(R.string.common_by_handle, feed.creatorHandle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun InvalidOwnPackContent(
    onDelete: () -> Unit,
    onBack: () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                modifier = Modifier.size(64.dp),
                tint = MaterialTheme.colorScheme.error,
            )
            Text(
                text = stringResource(R.string.starter_packs_invalid_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(R.string.starter_packs_invalid_message),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = onDelete,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.starter_packs_delete_button), color = MaterialTheme.colorScheme.onError)
            }
            OutlinedButton(
                onClick = onBack,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.common_go_back))
            }
        }
    }
}

/** Post-card callbacks for the starter pack Posts tab. */
private class StarterPackPostActions(
    val onLike: (FeedPost) -> Unit,
    val onRepost: (FeedPost) -> Unit,
    val onBookmark: (FeedPost) -> Unit,
    val onReply: (FeedPost) -> Unit,
    val onQuote: (FeedPost) -> Unit,
    val onReport: (FeedPost) -> Unit,
    val onQuotePostClick: (String) -> Unit,
)
