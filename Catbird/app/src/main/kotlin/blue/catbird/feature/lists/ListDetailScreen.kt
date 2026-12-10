package blue.catbird.feature.lists

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.domain.model.AppList
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ListMember
import blue.catbird.domain.model.ListPurpose
import blue.catbird.domain.model.ReportSubject
import blue.catbird.domain.model.TypeaheadProfile
import blue.catbird.feature.moderation.ReportSheet
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.adaptive.adaptiveDialogWidth
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.PostCard
import blue.catbird.ui.components.rememberHighlightedPostText
import coil3.compose.AsyncImage

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListDetailScreen(
    listUri: String,
    onBack: () -> Unit,
    onNavigateToProfile: (String) -> Unit = {},
    onNavigateToComposer: () -> Unit = {},
    onPostClick: (FeedPost) -> Unit = {},
    onPostUriClick: (String) -> Unit = {},
    onReplyToPost: (String) -> Unit = {},
    onQuotePost: (String) -> Unit = {},
    viewModel: ListDetailViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var showDeleteDialog by remember { mutableStateOf(false) }
    var showEditSheet by remember { mutableStateOf(false) }
    var showAddMemberDialog by remember { mutableStateOf(false) }
    var showReportSheet by remember { mutableStateOf(false) }
    var showMuteConfirmDialog by remember { mutableStateOf(false) }
    var showBlockConfirmDialog by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showSubscribeMenu by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is ListDetailEvent.Toast -> snackbarHostState.showSnackbar(event.message)
                is ListDetailEvent.Deleted -> onBack()
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = (uiState as? ListDetailUiState.Success)?.list?.name ?: "List",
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
                    val state = uiState as? ListDetailUiState.Success
                    if (state != null) {
                        // Pin button for curate list
                        if (state.list.purpose == ListPurpose.CURATE_LIST) {
                            IconButton(onClick = { viewModel.togglePin() }) {
                                Icon(
                                    imageVector = if (state.isPinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                                    contentDescription = if (state.isPinned) "Unpin" else "Pin to home",
                                    tint = if (state.isPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }

                        // Subscribe button for non-owned mod list
                        if (!state.isOwner && state.list.purpose == ListPurpose.MOD_LIST) {
                            if (!state.isMuted && state.blockedUri == null) {
                                Box {
                                    OutlinedButton(
                                        onClick = { showSubscribeMenu = true },
                                        shape = CircleShape,
                                        modifier = Modifier.padding(end = 4.dp),
                                    ) {
                                        Text("Subscribe")
                                    }
                                    DropdownMenu(
                                        expanded = showSubscribeMenu,
                                        onDismissRequest = { showSubscribeMenu = false },
                                        shape = RoundedCornerShape(18.dp),
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("Mute accounts") },
                                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.VolumeOff, contentDescription = null) },
                                            onClick = {
                                                showSubscribeMenu = false
                                                showMuteConfirmDialog = true
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Block accounts") },
                                            leadingIcon = { Icon(Icons.Default.Block, contentDescription = null) },
                                            onClick = {
                                                showSubscribeMenu = false
                                                showBlockConfirmDialog = true
                                            },
                                        )
                                    }
                                }
                            } else {
                                if (state.isMuted) {
                                    OutlinedButton(
                                        onClick = { viewModel.toggleMute() },
                                        shape = CircleShape,
                                        modifier = Modifier.padding(end = 4.dp),
                                    ) {
                                        Text("Unmute")
                                    }
                                }
                                if (state.blockedUri != null) {
                                    OutlinedButton(
                                        onClick = { viewModel.toggleBlock() },
                                        shape = CircleShape,
                                        modifier = Modifier.padding(end = 4.dp),
                                    ) {
                                        Text("Unblock")
                                    }
                                }
                            }
                        }

                        // Overflow menu
                        Box {
                            IconButton(onClick = { showOverflowMenu = true }) {
                                Icon(Icons.Default.MoreVert, contentDescription = "More options")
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
                                        val rkey = state.list.uri.substringAfterLast("/")
                                        val shareUrl = "https://bsky.app/profile/${state.list.creator.did}/lists/$rkey"
                                        val intent =
                                            Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, shareUrl)
                                            }
                                        context.startActivity(Intent.createChooser(intent, "Share List"))
                                    },
                                )

                                if (state.savedFeedId != null) {
                                    DropdownMenuItem(
                                        text = { Text("Remove from my feeds") },
                                        onClick = {
                                            showOverflowMenu = false
                                            viewModel.removeFromSavedFeeds()
                                        },
                                    )
                                }

                                if (state.isOwner) {
                                    DropdownMenuItem(
                                        text = { Text("Edit list") },
                                        leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                                        onClick = {
                                            showOverflowMenu = false
                                            showEditSheet = true
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Delete list", color = MaterialTheme.colorScheme.error) },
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
                                        text = { Text("Report list") },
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
        floatingActionButton = {
            val state = uiState as? ListDetailUiState.Success
            if (state?.list?.purpose == ListPurpose.CURATE_LIST && (state.hidden == null || state.overrideHidden)) {
                FloatingActionButton(
                    onClick = onNavigateToComposer,
                    modifier = Modifier.displayCutoutPadding(),
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Create Post")
                }
            }
        },
    ) { padding ->
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding),
        ) {
            when (val state = uiState) {
                is ListDetailUiState.Loading -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
                is ListDetailUiState.Error -> {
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
                        TextButton(onClick = { viewModel.loadList() }) {
                            Text("Retry")
                        }
                    }
                }
                is ListDetailUiState.Success -> {
                    if (state.hidden != null && !state.overrideHidden) {
                        ListHiddenContent(
                            reason = state.hidden,
                            isOwner = state.isOwner,
                            canOverride = state.canOverride,
                            isSaved = state.savedFeedId != null,
                            isSubscribed = state.isMuted || state.blockedUri != null,
                            onShowAnyway = { viewModel.showAnyway() },
                            onRemoveFromSavedFeeds = { viewModel.removeFromSavedFeeds() },
                            onUnsubscribe = { viewModel.unsubscribe() },
                            onBack = onBack,
                        )
                    } else if (state.list.purpose == ListPurpose.CURATE_LIST) {
                        // Curate list: Tabs for Posts and People
                        CurateListContent(
                            state = state,
                            onRefresh = { viewModel.refresh() },
                            onSelectTab = { viewModel.selectTab(it) },
                            onPostClick = onPostClick,
                            onPostUriClick = onPostUriClick,
                            onLikePost = { viewModel.toggleLike(it) },
                            onRepostPost = { viewModel.toggleRepost(it) },
                            onBookmarkPost = { viewModel.toggleBookmark(it) },
                            onReplyToPost = onReplyToPost,
                            onQuotePost = onQuotePost,
                            onLoadMoreFeed = { viewModel.loadMoreFeed() },
                            onLoadMoreMembers = { viewModel.loadMoreMembers() },
                            onRemoveMember = { viewModel.removeMember(it) },
                            onOpenAddMember = { showAddMemberDialog = true },
                            onNavigateToProfile = onNavigateToProfile,
                        )
                    } else {
                        // Moderation / Reference list: About layout
                        ModListAboutContent(
                            state = state,
                            onRefresh = { viewModel.refresh() },
                            onLoadMoreMembers = { viewModel.loadMoreMembers() },
                            onRemoveMember = { viewModel.removeMember(it) },
                            onOpenAddMember = { showAddMemberDialog = true },
                            onNavigateToProfile = onNavigateToProfile,
                        )
                    }
                }
            }
        }
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("Delete this list?") },
            text = { Text("If you delete this list, you won't be able to recover it.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        viewModel.deleteList(onSuccess = onBack)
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

    if (showMuteConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showMuteConfirmDialog = false },
            title = { Text("Mute accounts on this list?") },
            text = { Text("Muting is private. You won't see posts or notifications from accounts on this list.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showMuteConfirmDialog = false
                        viewModel.toggleMute()
                    },
                ) {
                    Text("Mute")
                }
            },
            dismissButton = {
                TextButton(onClick = { showMuteConfirmDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    if (showBlockConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showBlockConfirmDialog = false },
            modifier = Modifier.adaptiveDialogWidth(),
            title = { Text("Block accounts on this list?") },
            text = {
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                ) {
                    Text("Blocking is public. Accounts on this list won't be able to view your posts or interact with you.")
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showBlockConfirmDialog = false
                        viewModel.toggleBlock()
                    },
                ) {
                    Text("Block", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBlockConfirmDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    if (showAddMemberDialog) {
        val state = uiState as? ListDetailUiState.Success
        if (state != null) {
            ListAddRemoveMemberDialog(
                searchQuery = state.searchQuery,
                searchResults = state.searchResults,
                isSearching = state.isSearching,
                existingMemberDids = state.members.map { it.did }.toSet(),
                errorMessage = state.addMemberError,
                onQueryChange = { viewModel.updateSearchQuery(it) },
                onAddMember = { did -> viewModel.addMember(did) },
                onDismiss = {
                    showAddMemberDialog = false
                    viewModel.updateSearchQuery("")
                },
            )
        }
    }

    if (showReportSheet) {
        val state = uiState as? ListDetailUiState.Success
        if (state != null) {
            ReportSheet(
                subject = ReportSubject.Record(uri = state.list.uri, cid = state.list.cid),
                onDismiss = { showReportSheet = false },
            )
        }
    }

    if (showEditSheet) {
        val state = uiState as? ListDetailUiState.Success
        if (state != null) {
            CreateEditListSheet(
                initialList = state.list,
                fixedPurpose = state.list.purpose,
                onDismiss = { showEditSheet = false },
                onSubmit = { name, _, description, avatarBytes, clearAvatar ->
                    viewModel.updateList(
                        listUri = state.list.uri,
                        name = name,
                        description = description,
                        avatar = avatarBytes,
                        clearAvatar = clearAvatar,
                        onSuccess = { showEditSheet = false },
                        onFailure = { showEditSheet = false },
                    )
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CurateListContent(
    state: ListDetailUiState.Success,
    onRefresh: () -> Unit,
    onSelectTab: (ListDetailTab) -> Unit,
    onPostClick: (FeedPost) -> Unit,
    onPostUriClick: (String) -> Unit,
    onLikePost: (FeedPost) -> Unit,
    onRepostPost: (FeedPost) -> Unit,
    onBookmarkPost: (FeedPost) -> Unit,
    onReplyToPost: (String) -> Unit,
    onQuotePost: (String) -> Unit,
    onLoadMoreFeed: () -> Unit,
    onLoadMoreMembers: () -> Unit,
    onRemoveMember: (String) -> Unit,
    onOpenAddMember: () -> Unit,
    onNavigateToProfile: (String) -> Unit,
) {
    val feedListState = rememberLazyListState()
    val membersListState = rememberLazyListState()

    val shouldLoadMoreFeed by remember {
        derivedStateOf {
            val totalItems = feedListState.layoutInfo.totalItemsCount
            val lastVisible =
                feedListState.layoutInfo.visibleItemsInfo
                    .lastOrNull()
                    ?.index ?: 0
            totalItems > 0 && lastVisible >= totalItems - 5
        }
    }
    LaunchedEffect(shouldLoadMoreFeed) {
        if (shouldLoadMoreFeed) onLoadMoreFeed()
    }

    val shouldLoadMoreMembers by remember {
        derivedStateOf {
            val totalItems = membersListState.layoutInfo.totalItemsCount
            val lastVisible =
                membersListState.layoutInfo.visibleItemsInfo
                    .lastOrNull()
                    ?.index ?: 0
            totalItems > 0 && lastVisible >= totalItems - 5
        }
    }
    LaunchedEffect(shouldLoadMoreMembers) {
        if (shouldLoadMoreMembers) onLoadMoreMembers()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        ListHeader(list = state.list, onCreatorClick = { onNavigateToProfile(state.list.creator.did) })

        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(
                ListDetailTab.POSTS to "Posts",
                ListDetailTab.PEOPLE to "People (${state.list.memberCount})",
            ).forEach { (tab, label) ->
                val isSelected = state.selectedTab == tab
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
                        modifier = Modifier.padding(vertical = 10.dp, horizontal = 12.dp),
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
                        )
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
                ListDetailTab.POSTS -> {
                    if (state.feedPosts.isEmpty() && !state.isFeedLoading) {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .padding(24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Surface(
                                shape = RoundedCornerShape(24.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                    modifier = Modifier.padding(32.dp),
                                ) {
                                    Text(
                                        text = "No posts yet",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = if (state.isOwner) "Add people to your list to see posts in this feed." else "This list has no posts yet.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    if (state.isOwner) {
                                        Spacer(modifier = Modifier.height(16.dp))
                                        Button(
                                            onClick = onOpenAddMember,
                                            shape = CircleShape,
                                        ) {
                                            Text("Add people")
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        LazyColumn(
                            state = feedListState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 80.dp),
                        ) {
                            items(state.feedPosts, key = { it.uri }) { post ->
                                PostCard(
                                    post = post,
                                    onPostClick = { onPostClick(post) },
                                    onAuthorClick = { onNavigateToProfile(post.author.did) },
                                    onLike = { onLikePost(post) },
                                    onRepost = { onRepostPost(post) },
                                    onBookmark = { onBookmarkPost(post) },
                                    onReply = { onReplyToPost(post.uri) },
                                    onQuote = { onQuotePost(post.uri) },
                                    onQuotePostClick = onPostUriClick,
                                )
                            }
                        }
                    }
                }
                ListDetailTab.PEOPLE -> {
                    LazyColumn(
                        state = membersListState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (state.isOwner) {
                            item(key = "add_people_button") {
                                OutlinedButton(
                                    onClick = onOpenAddMember,
                                    shape = CircleShape,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Icon(Icons.Default.PersonAdd, contentDescription = null)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Add people")
                                }
                            }
                        }

                        items(state.members, key = { it.itemUri }) { member ->
                            MemberCard(
                                member = member,
                                isOwner = state.isOwner,
                                onMemberClick = { onNavigateToProfile(member.did) },
                                onRemoveClick = { onRemoveMember(member.itemUri) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModListAboutContent(
    state: ListDetailUiState.Success,
    onRefresh: () -> Unit,
    onLoadMoreMembers: () -> Unit,
    onRemoveMember: (String) -> Unit,
    onOpenAddMember: () -> Unit,
    onNavigateToProfile: (String) -> Unit,
) {
    val membersListState = rememberLazyListState()

    val shouldLoadMoreMembers by remember {
        derivedStateOf {
            val totalItems = membersListState.layoutInfo.totalItemsCount
            val lastVisible =
                membersListState.layoutInfo.visibleItemsInfo
                    .lastOrNull()
                    ?.index ?: 0
            totalItems > 0 && lastVisible >= totalItems - 5
        }
    }
    LaunchedEffect(shouldLoadMoreMembers) {
        if (shouldLoadMoreMembers) onLoadMoreMembers()
    }

    PullToRefreshBox(
        isRefreshing = state.isRefreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyColumn(
            state = membersListState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "list_header") {
                ListHeader(list = state.list, onCreatorClick = { onNavigateToProfile(state.list.creator.did) })
            }

            if (state.isOwner) {
                item(key = "add_people_button") {
                    OutlinedButton(
                        onClick = onOpenAddMember,
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Default.PersonAdd, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Add accounts")
                    }
                }
            }

            item(key = "members_header") {
                Text(
                    text = "Accounts on this list (${state.list.memberCount})",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                )
            }

            items(state.members, key = { it.itemUri }) { member ->
                MemberCard(
                    member = member,
                    isOwner = state.isOwner,
                    onMemberClick = { onNavigateToProfile(member.did) },
                    onRemoveClick = { onRemoveMember(member.itemUri) },
                )
            }
        }
    }
}

@Composable
private fun ListHeader(
    list: AppList,
    onCreatorClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            verticalAlignment = Alignment.Top,
        ) {
            if (list.avatarUrl != null) {
                AsyncImage(
                    model = list.avatarUrl,
                    contentDescription = list.name,
                    modifier =
                        Modifier
                            .size(64.dp)
                            .clip(RoundedCornerShape(16.dp)),
                    contentScale = ContentScale.Crop,
                )
            } else {
                Surface(
                    modifier = Modifier.size(64.dp),
                    shape = RoundedCornerShape(16.dp),
                    color =
                        if (list.purpose ==
                            ListPurpose.MOD_LIST
                        ) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            MaterialTheme.colorScheme.primaryContainer
                        },
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.List,
                        contentDescription = null,
                        modifier = Modifier.padding(16.dp),
                        tint =
                            if (list.purpose ==
                                ListPurpose.MOD_LIST
                            ) {
                                MaterialTheme.colorScheme.onErrorContainer
                            } else {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            },
                    )
                }
            }

            Spacer(modifier = Modifier.width(16.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = list.name,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "by @${list.creator.handle}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable(onClick = onCreatorClick),
                )
                if (!list.description.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = rememberHighlightedPostText(list.description),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun MemberCard(
    member: ListMember,
    isOwner: Boolean,
    onMemberClick: () -> Unit,
    onRemoveClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .clickable(onClick = onMemberClick),
        shape = RoundedCornerShape(20.dp),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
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

            if (isOwner) {
                IconButton(onClick = onRemoveClick) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Remove from list",
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

@Composable
private fun ListAddRemoveMemberDialog(
    searchQuery: String,
    searchResults: List<TypeaheadProfile>,
    isSearching: Boolean,
    existingMemberDids: Set<String>,
    errorMessage: String?,
    onQueryChange: (String) -> Unit,
    onAddMember: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.adaptiveDialogWidth(),
        title = { Text("Add People to List") },
        text = {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .imePadding(),
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = onQueryChange,
                    label = { Text("Search users") },
                    placeholder = { Text("Username or handle") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (errorMessage != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                if (isSearching) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp))
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(searchResults, key = { it.did }) { profile ->
                            val isAlreadyMember = profile.did in existingMemberDids
                            Row(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AvatarImage(
                                    avatarUrl = profile.avatarUrl,
                                    contentDescription = profile.displayName ?: profile.handle,
                                    size = 36.dp,
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = profile.displayName ?: profile.handle,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "@${profile.handle}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (isAlreadyMember) {
                                    Text(
                                        text = "Added",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(end = 8.dp),
                                    )
                                } else {
                                    Button(
                                        onClick = { onAddMember(profile.did) },
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    ) {
                                        Text("Add")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done")
            }
        },
    )
}
