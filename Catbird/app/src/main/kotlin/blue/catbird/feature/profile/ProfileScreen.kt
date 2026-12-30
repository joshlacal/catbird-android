package blue.catbird.feature.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.domain.model.ReportSubject
import blue.catbird.feature.lists.AddToListsSheet
import blue.catbird.feature.moderation.ReportSheet
import blue.catbird.feature.profile.live.ProfileLiveSheet
import blue.catbird.feature.profile.live.ProfileLiveSurface
import blue.catbird.feature.profile.sections.ProfileFeedsSection
import blue.catbird.feature.profile.sections.ProfileLabelsSection
import blue.catbird.feature.profile.sections.ProfileListsSection
import blue.catbird.feature.profile.sections.ProfileStarterPacksSection
import blue.catbird.feature.starterpacks.AddToStarterPacksSheet
import blue.catbird.services.moderation.ModerationContext
import blue.catbird.theme.PostSpacing
import blue.catbird.ui.adaptive.adaptiveContentWidth
import blue.catbird.ui.components.CatbirdEmptyState
import blue.catbird.ui.components.CatbirdErrorState
import blue.catbird.ui.components.CatbirdPullToRefreshBox
import blue.catbird.ui.components.PostCard
import blue.catbird.ui.components.SectionTabs
import blue.catbird.ui.delight.FeedbackMoment
import blue.catbird.ui.delight.rememberCatbirdFeedback
import blue.catbird.ui.insets.CatbirdWindowInsets
import blue.catbird.ui.moderation.ModerationDetailsSheet
import blue.catbird.ui.moderation.ScreenHider

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    onBack: () -> Unit,
    onPostClick: (String) -> Unit,
    onAuthorClick: (String) -> Unit,
    onFollowersClick: (String) -> Unit,
    onFollowingClick: (String) -> Unit,
    onKnownFollowersClick: (String) -> Unit,
    onReplyToPost: (String) -> Unit,
    onQuotePost: (String) -> Unit,
    onSearchPosts: (String) -> Unit = {},
    onHashtagClick: (String) -> Unit = {},
    onEditProfile: () -> Unit = {},
    onInviteFriends: () -> Unit = {},
    onNavigateToChat: ((String) -> Unit)? = null,
    onFeedClick: (String) -> Unit = {},
    onListClick: (String) -> Unit = {},
    onStarterPackClick: (String) -> Unit = {},
    onStarterPackCreate: () -> Unit = {},
    onComposerClick: (String?) -> Unit = {},
    viewModel: ProfileViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    val listState = rememberSaveable(uiState.profile?.did, saver = LazyListState.Saver) { LazyListState() }

    var showAddToListsSheet by rememberSaveable { mutableStateOf(false) }
    var showModerationDetailsSheet by rememberSaveable { mutableStateOf(false) }
    var showReportSheet by rememberSaveable { mutableStateOf(false) }
    var showActivitySubscriptionSheet by rememberSaveable { mutableStateOf(false) }
    var showAddToStarterPacksSheet by rememberSaveable { mutableStateOf(false) }

    val currentOnNavigateToChat by rememberUpdatedState(onNavigateToChat)

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is ProfileEvent.Toast -> snackbarHostState.showSnackbar(event.message)
                is ProfileEvent.Error -> snackbarHostState.showSnackbar(event.message)
                is ProfileEvent.NavigateToChat -> currentOnNavigateToChat?.invoke(event.convoId)
            }
        }
    }

    if (uiState.isLoading && uiState.profile == null) {
        ProfileLoadingSkeleton(onBack = onBack)
        return
    }

    val profile = uiState.profile
    if (profile == null && uiState.error != null) {
        ProfileErrorScreen(
            title = uiState.errorTitle ?: if (uiState.isResolveError) "Account not found" else "Couldn't load profile",
            error = uiState.error ?: "We couldn't load this profile right now. Please try again.",
            isResolveError = uiState.isResolveError,
            onRetry = { viewModel.loadProfile() },
            onBack = onBack,
        )
        return
    }

    if (profile == null) {
        ProfileLoadingSkeleton(onBack = onBack)
        return
    }

    val modUi = uiState.moderation.ui(ModerationContext.PROFILE_VIEW)
    val mayViewRecordings =
        profile.viewer.blocking == null &&
            !profile.viewer.blockedBy &&
            !profile.viewer.blockingByList &&
            (uiState.hasSession || "!no-unauthenticated" !in profile.labels)
    var liveSheet by rememberSaveable(profile.did) { mutableStateOf<ProfileLiveSheet?>(null) }
    val openRecordings = { liveSheet = ProfileLiveSheet.Videos }
    val feedback = rememberCatbirdFeedback()
    val view = LocalView.current

    ScreenHider(
        modui = modUi,
        onBack = onBack,
    ) {
        liveSheet
            ?.takeIf {
                when (it) {
                    ProfileLiveSheet.Editor -> uiState.isOwnProfile && uiState.hasSession
                    ProfileLiveSheet.Videos -> mayViewRecordings
                }
            }?.let { sheet ->
                ProfileLiveSurface(
                    did = profile.did,
                    sheet = sheet,
                    onDismiss = { liveSheet = null },
                    onUpdated = viewModel::loadProfile,
                )
            }
        Scaffold(
            contentWindowInsets =
                WindowInsets.safeDrawing.only(
                    WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
                ),
            snackbarHost = { SnackbarHost(snackbarHostState) },
            floatingActionButton = {
                FloatingActionButton(
                    onClick = {
                        val mention =
                            if (!uiState.isOwnProfile && profile.handle != "handle.invalid") {
                                profile.handle
                            } else {
                                null
                            }
                        onComposerClick(mention)
                    },
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    shape = MaterialTheme.shapes.large,
                ) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = "Compose",
                    )
                }
            },
        ) { padding ->
            val shouldLoadMore by remember {
                derivedStateOf {
                    val total = listState.layoutInfo.totalItemsCount
                    val last =
                        listState.layoutInfo.visibleItemsInfo
                            .lastOrNull()
                            ?.index ?: 0
                    total > 0 && last >= total - 5
                }
            }

            LaunchedEffect(shouldLoadMore) {
                if (shouldLoadMore && uiState.tabHasMore[uiState.selectedTab] == true && !uiState.isLoadingMore) {
                    viewModel.loadMore()
                }
            }

            CatbirdPullToRefreshBox(
                isRefreshing = uiState.isRefreshing,
                onRefresh = viewModel::refresh,
                contentAlignment = Alignment.TopCenter,
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .consumeWindowInsets(padding),
            ) {
                LazyColumn(
                    state = listState,
                    contentPadding = PostSpacing.ComposeClearance,
                    modifier = Modifier.adaptiveContentWidth(),
                ) {
                    // Header item
                    item(key = "header") {
                        ProfileHeader(
                            profile = profile,
                            isMe = uiState.isOwnProfile,
                            hasSession = uiState.hasSession,
                            moderation = uiState.moderation,
                            resolvedLiveStatus = uiState.liveStatus,
                            suggestedFollows = uiState.suggestedFollows,
                            showSuggestedFollows = uiState.showSuggestedFollows,
                            hideBadgesPref = uiState.hideBadgesPref,
                            showAutomatedFunnelCallout = uiState.showAutomatedFunnelCallout,
                            labelerLikedByViewer = uiState.labelerLikedByViewer,
                            labelerLikeCount = uiState.labelerLikeCount,
                            isLabelerSubscribed = uiState.isLabelerSubscribed,
                            isStartingChat = uiState.isStartingChat,
                            canSubscribeToActivity = uiState.canSubscribeToActivity,
                            onFollow = {
                                feedback.play(FeedbackMoment.FOLLOW, view = view)
                                viewModel.toggleFollow()
                            },
                            onUnfollow = { viewModel.toggleFollow() },
                            onUnblock = { viewModel.toggleBlock() },
                            onEditProfile = onEditProfile,
                            onInviteFriends = onInviteFriends,
                            onMessage = {
                                viewModel.openDirectMessage()
                            },
                            onActivitySubscription = { showActivitySubscriptionSheet = true },
                            onFollowersClick = { onFollowersClick(profile.did) },
                            onFollowingClick = { onFollowingClick(profile.did) },
                            onKnownFollowersClick = { onKnownFollowersClick(profile.did) },
                            onToggleLabelerSubscribe = { viewModel.toggleLabelerSubscribe() },
                            onToggleLabelerLike = { viewModel.toggleLabelerLike() },
                            onShowModerationDetails = { showModerationDetailsSheet = true },
                            onDismissSuggestedFollows = { viewModel.dismissSuggestedFollows() },
                            onSuggestedProfileClick = { onAuthorClick(it) },
                            onMentionClick = { handle -> onAuthorClick(handle) },
                            onHashtagClick = onHashtagClick,
                            onSuggestedProfileToggleFollow = { suggested ->
                                if (!suggested.isFollowing) {
                                    feedback.play(FeedbackMoment.FOLLOW, view = view)
                                }
                                viewModel.toggleSuggestedFollow(suggested)
                            },
                            onBack = onBack,
                            menu = {
                                ProfileMenu(
                                    profile = profile,
                                    isMe = uiState.isOwnProfile,
                                    hasSession = uiState.hasSession,
                                    onSearchPosts = { onSearchPosts(profile.did) },
                                    onAddToLists = { showAddToListsSheet = true },
                                    onAddToStarterPacks = { showAddToStarterPacksSheet = true },
                                    onToggleFollow = {
                                        if (!profile.isFollowing) {
                                            feedback.play(FeedbackMoment.FOLLOW, view = view)
                                        }
                                        viewModel.toggleFollow()
                                    },
                                    onMuteReposts = { viewModel.muteReposts(it) },
                                    onToggleMute = { viewModel.toggleMute() },
                                    onBlock = { viewModel.toggleBlock() },
                                    onReport = { showReportSheet = true },
                                    canSubscribeToActivity = uiState.canSubscribeToActivity,
                                    onActivitySubscription = { showActivitySubscriptionSheet = true },
                                    onEditLiveStatus = { liveSheet = ProfileLiveSheet.Editor },
                                    onStreamplaceVideos = openRecordings.takeIf { mayViewRecordings },
                                )
                            },
                        )
                    }

                    // Expressive tonal pill tab row
                    item(key = "tab_row") {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            SectionTabs(
                                tabs = uiState.visibleTabs,
                                selected = uiState.selectedTab,
                                label = { it.label },
                                onSelect = viewModel::selectTab,
                            )
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                            )
                        }
                    }

                    // Tab contents
                    val tabError = uiState.currentTabError
                    when (uiState.selectedTab) {
                        ProfileTab.POSTS, ProfileTab.REPLIES, ProfileTab.MEDIA, ProfileTab.VIDEOS, ProfileTab.LIKES -> {
                            val posts = uiState.currentPosts
                            if (posts.isEmpty() && !uiState.isLoadingMore && tabError != null) {
                                item(key = "tab_error_${uiState.selectedTab.name}") {
                                    CatbirdErrorState(
                                        title = tabError.title,
                                        message = tabError.message,
                                        onRetry =
                                            if (tabError.isRetryable) {
                                                { viewModel.retryTab(uiState.selectedTab) }
                                            } else {
                                                null
                                            },
                                        modifier = Modifier.padding(top = 16.dp),
                                    )
                                }
                            } else if (posts.isEmpty() && !uiState.isLoadingMore) {
                                item(key = "empty_posts") {
                                    val (msg, cta) =
                                        when (uiState.selectedTab) {
                                            ProfileTab.POSTS -> "No posts yet" to if (uiState.isOwnProfile) "Write a post" else null
                                            ProfileTab.REPLIES -> "No replies yet" to null
                                            ProfileTab.MEDIA -> "No media yet" to if (uiState.isOwnProfile) "Post a photo" else null
                                            ProfileTab.VIDEOS -> "No video posts yet" to if (uiState.isOwnProfile) "Post a video" else null
                                            ProfileTab.LIKES -> "No likes yet" to null
                                            else -> "No content" to null
                                        }
                                    CatbirdEmptyState(
                                        title = msg,
                                        actionLabel = cta,
                                        onAction =
                                            if (cta != null) {
                                                { onComposerClick(null) }
                                            } else {
                                                null
                                            },
                                        modifier = Modifier.padding(top = 16.dp),
                                    )
                                }
                            } else if (posts.isNotEmpty()) {
                                items(posts, key = { it.uri }) { post ->
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        val pinned = post.isPinned && uiState.selectedTab == ProfileTab.POSTS
                                        if (pinned) {
                                            Row(
                                                modifier =
                                                    Modifier
                                                        .fillMaxWidth()
                                                        .padding(
                                                            start = PostSpacing.ContextStart,
                                                            top = PostSpacing.Top,
                                                            end = PostSpacing.Margin,
                                                        ),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.PushPin,
                                                    contentDescription = "Pinned post",
                                                    modifier = Modifier.size(PostSpacing.ContextIcon),
                                                    tint = MaterialTheme.colorScheme.primary,
                                                )
                                                Spacer(modifier = Modifier.width(PostSpacing.ContextGap))
                                                Text(
                                                    text = stringResource(R.string.profile_pinned),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.primary,
                                                )
                                            }
                                        }

                                        PostCard(
                                            post = post,
                                            hasContext = pinned,
                                            onClick = { onPostClick(post.uri) },
                                            onAuthorClick = { onAuthorClick(post.author.did) },
                                            onLike = { viewModel.onLike(post) },
                                            onRepost = { viewModel.onRepost(post) },
                                            onBookmark = { viewModel.onBookmark(post) },
                                            onReply = { onReplyToPost(post.uri) },
                                            onQuote = { onQuotePost(post.uri) },
                                            onQuotePostClick = onPostClick,
                                        )
                                    }
                                }
                            }
                        }

                        ProfileTab.FEEDS -> {
                            item(key = "feeds_section") {
                                if (uiState.feeds.isEmpty() && !uiState.isLoadingMore && tabError != null) {
                                    CatbirdErrorState(
                                        title = tabError.title,
                                        message = tabError.message,
                                        onRetry =
                                            if (tabError.isRetryable) {
                                                { viewModel.retryTab(ProfileTab.FEEDS) }
                                            } else {
                                                null
                                            },
                                    )
                                } else {
                                    ProfileFeedsSection(
                                        feeds = uiState.feeds,
                                        isLoading = uiState.isLoadingMore,
                                        isOwnProfile = uiState.isOwnProfile,
                                        onFeedClick = onFeedClick,
                                    )
                                }
                            }
                        }

                        ProfileTab.LISTS -> {
                            item(key = "lists_section") {
                                if (uiState.lists.isEmpty() && !uiState.isLoadingMore && tabError != null) {
                                    CatbirdErrorState(
                                        title = tabError.title,
                                        message = tabError.message,
                                        onRetry =
                                            if (tabError.isRetryable) {
                                                { viewModel.retryTab(ProfileTab.LISTS) }
                                            } else {
                                                null
                                            },
                                    )
                                } else {
                                    ProfileListsSection(
                                        lists = uiState.lists,
                                        isLoading = uiState.isLoadingMore,
                                        isOwnProfile = uiState.isOwnProfile,
                                        onListClick = onListClick,
                                    )
                                }
                            }
                        }

                        ProfileTab.STARTER_PACKS -> {
                            item(key = "starter_packs_section") {
                                if (uiState.starterPacks.isEmpty() && !uiState.isLoadingMore && tabError != null) {
                                    CatbirdErrorState(
                                        title = tabError.title,
                                        message = tabError.message,
                                        onRetry =
                                            if (tabError.isRetryable) {
                                                { viewModel.retryTab(ProfileTab.STARTER_PACKS) }
                                            } else {
                                                null
                                            },
                                    )
                                } else {
                                    ProfileStarterPacksSection(
                                        starterPacks = uiState.starterPacks,
                                        isLoading = uiState.isLoadingMore,
                                        isOwnProfile = uiState.isOwnProfile,
                                        onStarterPackClick = { pack -> onStarterPackClick(pack.uri) },
                                        onCreateStarterPackClick = onStarterPackCreate,
                                    )
                                }
                            }
                        }

                        ProfileTab.LABELS -> {
                            item(key = "labels_section") {
                                ProfileLabelsSection(
                                    labelerHandle = profile.handle,
                                    labelerDetails = uiState.labelerDetails,
                                    isSubscribed = uiState.isLabelerSubscribed,
                                    labelPrefs = uiState.labelPrefs,
                                    isLoading = uiState.isLoadingMore,
                                    error = uiState.labelerError,
                                    onRetryClick = { viewModel.retryLoadLabeler() },
                                    onSubscribeClick = { viewModel.toggleLabelerSubscribe() },
                                    onLabelPrefChange = { label, pref -> viewModel.setLabelPreference(label, pref) },
                                )
                            }
                        }
                    }

                    if (uiState.isLoadingMore) {
                        item(key = "loading_more") {
                            Box(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator()
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddToListsSheet && profile != null) {
        AddToListsSheet(
            targetDid = profile.did,
            onDismiss = { showAddToListsSheet = false },
        )
    }

    if (showAddToStarterPacksSheet && profile != null) {
        AddToStarterPacksSheet(
            targetDid = profile.did,
            onDismiss = { showAddToStarterPacksSheet = false },
            onCreateNewPack = {
                showAddToStarterPacksSheet = false
                onStarterPackCreate()
            },
        )
    }
    if (showModerationDetailsSheet) {
        ModerationDetailsSheet(
            causes = uiState.moderation.allCauses,
            onDismiss = { showModerationDetailsSheet = false },
        )
    }

    if (showActivitySubscriptionSheet && profile != null) {
        SubscribeActivitySheet(
            handle = profile.handle,
            currentSubscription = profile.viewer.activitySubscription,
            onDismiss = { showActivitySubscriptionSheet = false },
            onSave = { sub ->
                viewModel.setActivitySubscription(sub)
                showActivitySubscriptionSheet = false
            },
        )
    }

    if (showReportSheet && profile != null) {
        ReportSheet(
            subject = ReportSubject.Account(profile.did),
            onDismiss = { showReportSheet = false },
        )
    }
}

@Composable
private fun ProfileLoadingSkeleton(onBack: () -> Unit) {
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Column(
        modifier =
            Modifier
                .adaptiveContentWidth()
                .background(MaterialTheme.colorScheme.surface),
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(190.dp + statusBarTop),
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(150.dp + statusBarTop)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            )
            Box(
                modifier =
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 16.dp)
                        .size(80.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            )
        }
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(32.dp),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProfileErrorScreen(
    title: String,
    error: String,
    isResolveError: Boolean,
    onRetry: () -> Unit,
    onBack: () -> Unit,
) {
    Scaffold(
        contentWindowInsets = CatbirdWindowInsets.scaffoldContentWindowInsets(),
        topBar = {
            TopAppBar(
                windowInsets = CatbirdWindowInsets.topAppBarWindowInsets(),
                title = {
                    Text(
                        text = if (isResolveError) stringResource(R.string.profile_oops) else stringResource(R.string.profile_not_found),
                        style = blue.catbird.theme.expressiveTopAppBarTitleStyle(),
                        fontWeight = FontWeight.Bold,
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
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding),
            contentAlignment = Alignment.Center,
        ) {
            CatbirdErrorState(
                title = title,
                message = error,
                onRetry = onRetry,
            )
        }
    }
}
