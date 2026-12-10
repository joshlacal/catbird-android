package blue.catbird.feature.starterpacks

import android.content.Intent
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ListMember
import blue.catbird.domain.model.ReportSubject
import blue.catbird.domain.model.StarterPack
import blue.catbird.domain.model.StarterPackFeed
import blue.catbird.feature.moderation.ReportSheet
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.PostCard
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
                        text = (uiState as? StarterPackUiState.Success)?.pack?.name ?: "Starter Pack",
                        style = expressiveTopAppBarTitleStyle(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    val state = uiState as? StarterPackUiState.Success
                    if (state != null) {
                        IconButton(onClick = { viewModel.openShareDialog() }) {
                            Icon(Icons.Default.Share, contentDescription = "Share")
                        }

                        Box {
                            IconButton(onClick = { showOverflowMenu = true }) {
                                Icon(Icons.Default.MoreVert, contentDescription = "More")
                            }

                            DropdownMenu(
                                expanded = showOverflowMenu,
                                onDismissRequest = { showOverflowMenu = false },
                                shape = RoundedCornerShape(18.dp),
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Share via...") },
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
                                        context.startActivity(Intent.createChooser(intent, "Share Starter Pack"))
                                    },
                                )

                                if (state.isOwner) {
                                    DropdownMenuItem(
                                        text = { Text("Edit starter pack") },
                                        leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                                        onClick = {
                                            showOverflowMenu = false
                                            val rkey = state.pack.uri.substringAfterLast("/")
                                            onNavigateToEditWizard(rkey)
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Create list from members") },
                                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null) },
                                        onClick = {
                                            showOverflowMenu = false
                                            viewModel.createListFromMembers()
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Delete starter pack", color = MaterialTheme.colorScheme.error) },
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
                                        text = { Text("Report starter pack") },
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
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
                is StarterPackUiState.Error -> {
                    Column(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .padding(16.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = state.message,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        TextButton(onClick = { viewModel.loadPack() }) {
                            Text("Retry")
                        }
                    }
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
            title = { Text("Delete Starter Pack?") },
            text = { Text("Are you sure you want to delete this starter pack? This action cannot be undone.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        viewModel.deleteStarterPack(onSuccess = onBack)
                    },
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text("Cancel")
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

    val shouldLoadMoreMembers by remember {
        derivedStateOf {
            val total = membersListState.layoutInfo.totalItemsCount
            val last =
                membersListState.layoutInfo.visibleItemsInfo
                    .lastOrNull()
                    ?.index ?: 0
            total > 0 && last >= total - 5
        }
    }
    LaunchedEffect(shouldLoadMoreMembers) {
        if (shouldLoadMoreMembers) onLoadMoreMembers()
    }

    val shouldLoadMorePosts by remember {
        derivedStateOf {
            val total = postsListState.layoutInfo.totalItemsCount
            val last =
                postsListState.layoutInfo.visibleItemsInfo
                    .lastOrNull()
                    ?.index ?: 0
            total > 0 && last >= total - 5
        }
    }
    LaunchedEffect(shouldLoadMorePosts) {
        if (shouldLoadMorePosts) onLoadMorePosts()
    }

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
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                state.tabs.forEach { tab ->
                    val isSelected = state.selectedTab == tab
                    val label =
                        when (tab) {
                            StarterPackTab.PEOPLE -> "People (${state.pack.listItemCount})"
                            StarterPackTab.FEEDS -> "Feeds (${state.pack.feeds.size})"
                            StarterPackTab.POSTS -> "Posts"
                        }
                    Surface(
                        shape = CircleShape,
                        color =
                            if (isSelected) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerLow
                            },
                        modifier =
                            Modifier
                                .weight(1f)
                                .clip(CircleShape)
                                .clickable { onSelectTab(tab) },
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 10.dp, horizontal = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color =
                                    if (isSelected) {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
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
                            MemberRow(
                                member = member,
                                onClick = { onNavigateToProfile(member.did) },
                                // No follow control for yourself or accounts you block / are blocked by.
                                onToggleFollow =
                                    if (member.did != state.viewerDid && !member.isBlocked) {
                                        { onToggleFollowMember(member) }
                                    } else {
                                        null
                                    },
                                followPending = member.did in state.pendingFollowDids,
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
                                text = "No posts found from members yet.",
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
private fun StarterPackHeader(
    pack: StarterPack,
    isOwner: Boolean,
    isFollowingAll: Boolean,
    onFollowAll: () -> Unit,
    onOpenShare: () -> Unit,
    onCreatorClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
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

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = pack.name,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "by @${pack.creator.handle}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable(onClick = onCreatorClick),
                    )
                }
            }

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
                            text = "${pack.joinedAllTimeCount} people have joined Bluesky via this starter pack!",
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
                    Text("Share Starter Pack", fontWeight = FontWeight.SemiBold)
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
                    Text("Follow All", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun MemberRow(
    member: ListMember,
    onClick: () -> Unit,
    onToggleFollow: (() -> Unit)?,
    followPending: Boolean,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .clickable(onClick = onClick),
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
            AvatarImage(
                avatarUrl = member.avatarUrl,
                displayName = member.displayName ?: member.handle,
                contentDescription = member.displayName ?: member.handle,
                size = 44.dp,
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = member.displayName ?: member.handle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "@${member.handle}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (onToggleFollow != null) {
                Spacer(modifier = Modifier.width(8.dp))
                val name = member.displayName ?: member.handle
                if (member.isFollowing) {
                    FilledTonalButton(
                        onClick = onToggleFollow,
                        enabled = !followPending,
                        modifier = Modifier.semantics { contentDescription = "Unfollow $name" },
                    ) {
                        Text("Following", style = MaterialTheme.typography.labelLarge)
                    }
                } else {
                    Button(
                        onClick = onToggleFollow,
                        enabled = !followPending,
                        modifier = Modifier.semantics { contentDescription = "Follow $name" },
                    ) {
                        Text("Follow", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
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
                    text = "by @${feed.creatorHandle}",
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
                text = "Starter pack is invalid",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Text(
                text = "This starter pack is missing its backing member list. You can delete it to clean up your profile.",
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
                Text("Delete Starter Pack", color = MaterialTheme.colorScheme.onError)
            }
            OutlinedButton(
                onClick = onBack,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Go Back")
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
