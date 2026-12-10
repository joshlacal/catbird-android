package blue.catbird.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.feature.auth.LoginScreen
import blue.catbird.feature.bookmarks.BookmarksScreen
import blue.catbird.feature.chat.AddMemberScreen
import blue.catbird.feature.chat.ConversationAdaptiveScaffold
import blue.catbird.feature.chat.ConversationDetailScreen
import blue.catbird.feature.chat.GroupDetailScreen
import blue.catbird.feature.chat.MemberHistoryScreen
import blue.catbird.feature.chat.NewConversationScreen
import blue.catbird.feature.chat.bluesky.BskyConversationScreen
import blue.catbird.feature.chat.requests.ChatRequestsScreen
import blue.catbird.feature.composer.PostComposerScreen
import blue.catbird.feature.feeds.FeedDetailScreen
import blue.catbird.feature.feeds.FeedDiscoveryScreen
import blue.catbird.feature.feeds.FeedLikedByScreen
import blue.catbird.feature.feeds.SavedFeedsEditorScreen
import blue.catbird.feature.home.FeedScreen
import blue.catbird.feature.lists.ListDetailScreen
import blue.catbird.feature.lists.ListsScreen
import blue.catbird.feature.notifications.NotificationsAdaptiveScaffold
import blue.catbird.feature.onboarding.OnboardingScreen
import blue.catbird.feature.profile.EditProfileScreen
import blue.catbird.feature.profile.FollowListKind
import blue.catbird.feature.profile.FollowListScreen
import blue.catbird.feature.profile.LabelerLikedByScreen
import blue.catbird.feature.profile.ProfileScreen
import blue.catbird.feature.search.SearchScreen
import blue.catbird.feature.search.tag.TagFeedScreen
import blue.catbird.feature.settings.SettingsAdaptiveScaffold
import blue.catbird.feature.settings.SettingsDestination
import blue.catbird.feature.starterpacks.StarterPackLandingScreen
import blue.catbird.feature.starterpacks.StarterPackScreen
import blue.catbird.feature.starterpacks.StarterPackShortResolverScreen
import blue.catbird.feature.starterpacks.WizardScreen
import blue.catbird.feature.thread.PostLikedByScreen
import blue.catbird.feature.thread.PostQuotesScreen
import blue.catbird.feature.thread.PostRepostedByScreen
import blue.catbird.feature.thread.ThreadScreen
import blue.catbird.feature.video.VideoFeedScreen
import blue.catbird.theme.CatbirdDurations
import blue.catbird.ui.components.PostActionControllerHost
import blue.catbird.ui.lightbox.LightboxController
import blue.catbird.ui.lightbox.LightboxHost
import blue.catbird.ui.lightbox.LocalLightboxController
import blue.catbird.ui.video.FeedPlaybackCoordinator
import blue.catbird.ui.video.LocalFeedPlaybackCoordinator
import blue.catbird.ui.video.LocalVideoFeedLauncher
import blue.catbird.ui.video.VideoFeedEntry
import blue.catbird.ui.video.VideoFeedLauncher
import blue.catbird.util.InAppBrowser

/**
 * SavedStateHandle key on the [Routes.HOME] back-stack entry. CatbirdScaffold
 * bumps the Int value when the Home tab is re-tapped at the feed root;
 * FeedScreen reacts by scrolling to the top.
 */
const val SCROLL_TO_TOP_KEY = "scrollToTop"

private val TopLevelTabRoutes =
    setOf(
        Routes.HOME,
        Routes.SEARCH,
        Routes.CHATS,
        Routes.NOTIFICATIONS,
        Routes.MY_PROFILE,
    )

private fun isTopLevelTabSwitch(
    initial: String?,
    target: String?,
): Boolean {
    val initBase = initial?.substringBefore('?') ?: ""
    val targBase = target?.substringBefore('?') ?: ""
    return initBase in TopLevelTabRoutes && targBase in TopLevelTabRoutes
}

private fun isModalRoute(route: String?): Boolean {
    val base = route?.substringBefore('?') ?: ""
    return base == Routes.POST_COMPOSER.substringBefore('?') ||
        base == Routes.STARTER_PACK_WIZARD.substringBefore('?')
}

@Composable
fun CatbirdNavHost(
    navController: NavHostController,
    isAuthenticated: Boolean = false,
    startDestination: String = if (isAuthenticated) Routes.HOME else Routes.LOGIN,
    modifier: Modifier = Modifier,
    lightboxController: LightboxController? = null,
) {
    val context = LocalContext.current
    val settings = remember(context) { SettingsRepository(context) }
    // The scaffold passes its shared controller; standalone navigation owns a local one.
    val effectiveLightboxController = lightboxController ?: remember { LightboxController() }
    val playbackCoordinator = remember(context, settings) { FeedPlaybackCoordinator(context, settings) }

    DisposableEffect(navController) {
        val listener =
            NavController.OnDestinationChangedListener { _, _, _ ->
                playbackCoordinator.pauseAll()
            }
        navController.addOnDestinationChangedListener(listener)
        onDispose {
            navController.removeOnDestinationChangedListener(listener)
        }
    }
    // The coordinator owns one ExoPlayer; free it when this NavHost (one account shell) goes away.
    DisposableEffect(playbackCoordinator) {
        onDispose { playbackCoordinator.release() }
    }

    CompositionLocalProvider(
        LocalLightboxController provides effectiveLightboxController,
        LocalFeedPlaybackCoordinator provides playbackCoordinator,
        LocalVideoFeedLauncher provides
            VideoFeedLauncher { postUri ->
                VideoFeedEntry.routeFor(postUri)?.let { navController.navigate(it) }
            },
    ) {
        PostActionControllerHost(navController = navController) {
            Box(modifier = modifier.fillMaxSize()) {
                NavHost(
                    navController = navController,
                    startDestination = startDestination,
                    modifier = Modifier.fillMaxSize(),
                    enterTransition = {
                        val targetRoute = targetState.destination.route
                        val initialRoute = initialState.destination.route
                        when {
                            isTopLevelTabSwitch(initialRoute, targetRoute) -> {
                                fadeIn(animationSpec = tween(CatbirdDurations.SHORT))
                            }
                            isModalRoute(targetRoute) -> {
                                slideIntoContainer(
                                    towards = AnimatedContentTransitionScope.SlideDirection.Up,
                                    animationSpec = spring(dampingRatio = 0.82f, stiffness = 400f),
                                ) + fadeIn(animationSpec = tween(CatbirdDurations.SHORT))
                            }
                            else -> {
                                slideIntoContainer(
                                    towards = AnimatedContentTransitionScope.SlideDirection.Start,
                                    animationSpec = spring(dampingRatio = 0.82f, stiffness = 450f),
                                ) + fadeIn(animationSpec = tween(CatbirdDurations.SHORT))
                            }
                        }
                    },
                    exitTransition = {
                        val targetRoute = targetState.destination.route
                        val initialRoute = initialState.destination.route
                        when {
                            isTopLevelTabSwitch(initialRoute, targetRoute) -> {
                                fadeOut(animationSpec = tween(CatbirdDurations.SHORT))
                            }
                            isModalRoute(initialRoute) -> {
                                slideOutOfContainer(
                                    towards = AnimatedContentTransitionScope.SlideDirection.Down,
                                    animationSpec = spring(dampingRatio = 0.82f, stiffness = 400f),
                                ) + fadeOut(animationSpec = tween(CatbirdDurations.SHORT))
                            }
                            else -> {
                                slideOutOfContainer(
                                    towards = AnimatedContentTransitionScope.SlideDirection.Start,
                                    targetOffset = { fullWidth -> (fullWidth * 0.20f).toInt() },
                                    animationSpec = spring(dampingRatio = 0.82f, stiffness = 450f),
                                ) + fadeOut(animationSpec = tween(CatbirdDurations.SHORT))
                            }
                        }
                    },
                    popEnterTransition = {
                        val initialRoute = initialState.destination.route
                        when {
                            isModalRoute(initialRoute) -> {
                                fadeIn(animationSpec = tween(CatbirdDurations.SHORT))
                            }
                            else -> {
                                slideIntoContainer(
                                    towards = AnimatedContentTransitionScope.SlideDirection.End,
                                    initialOffset = { fullWidth -> -(fullWidth * 0.20f).toInt() },
                                    animationSpec = spring(dampingRatio = 0.82f, stiffness = 450f),
                                ) + fadeIn(animationSpec = tween(CatbirdDurations.SHORT))
                            }
                        }
                    },
                    popExitTransition = {
                        val initialRoute = initialState.destination.route
                        when {
                            isModalRoute(initialRoute) -> {
                                slideOutOfContainer(
                                    towards = AnimatedContentTransitionScope.SlideDirection.Down,
                                    animationSpec = spring(dampingRatio = 0.82f, stiffness = 400f),
                                ) + fadeOut(animationSpec = tween(CatbirdDurations.SHORT))
                            }
                            else -> {
                                slideOutOfContainer(
                                    towards = AnimatedContentTransitionScope.SlideDirection.End,
                                    animationSpec = spring(dampingRatio = 0.82f, stiffness = 450f),
                                ) + fadeOut(animationSpec = tween(CatbirdDurations.SHORT))
                            }
                        }
                    },
                ) {
                    // Tab roots
                    composable(Routes.HOME) { entry ->
                        // Bumped by CatbirdScaffold when Home is re-tapped at the feed root.
                        val scrollToTopSignal by entry.savedStateHandle
                            .getStateFlow(SCROLL_TO_TOP_KEY, 0)
                            .collectAsStateWithLifecycle()
                        FeedScreen(
                            scrollToTopSignal = scrollToTopSignal,
                            onNewPost = {
                                navController.navigate(Routes.composer())
                            },
                            onPostClick = { uri ->
                                navController.navigate(Routes.thread(uri))
                            },
                            onAuthorClick = { did ->
                                navController.navigate(Routes.profile(did))
                            },
                            onReplyToPost = { uri ->
                                navController.navigate(Routes.composer(replyToUri = uri))
                            },
                            onQuotePost = { uri ->
                                navController.navigate(Routes.composer(quoteUri = uri))
                            },
                            onOpenDeviceManagement = {
                                navController.navigate(Routes.DEVICE_MANAGEMENT)
                            },
                            onNavigateToRoute = navController::navigate,
                            onDiscoverFeeds = {
                                navController.navigate(Routes.FEED_DISCOVERY)
                            },
                        )
                    }
                    composable(
                        route = Routes.SEARCH_ROUTE,
                        arguments =
                            listOf(
                                navArgument("q") {
                                    type = NavType.StringType
                                    nullable = true
                                    defaultValue = null
                                },
                                navArgument("tab") {
                                    type = NavType.StringType
                                    nullable = true
                                    defaultValue = null
                                },
                            ),
                    ) {
                        SearchScreen(
                            onPostClick = { uri -> navController.navigate(Routes.thread(uri)) },
                            onAuthorClick = { did -> navController.navigate(Routes.profile(did)) },
                            onFeedClick = { feedUri -> navController.navigate(Routes.feedDetail(feedUri)) },
                            onStarterPackClick = { uri -> navController.navigate(Routes.starterPack(uri)) },
                            onHashtagClick = { tag -> navController.navigate(Routes.hashtag(tag)) },
                            onTopicClick = { topic -> navController.navigate(Routes.topic(topic)) },
                            onReplyToPost = { uri -> navController.navigate(Routes.composer(replyToUri = uri)) },
                            onQuotePost = { uri -> navController.navigate(Routes.composer(quoteUri = uri)) },
                        )
                    }
                    composable(Routes.SEARCH) {
                        SearchScreen(
                            onPostClick = { uri -> navController.navigate(Routes.thread(uri)) },
                            onAuthorClick = { did -> navController.navigate(Routes.profile(did)) },
                            onFeedClick = { feedUri -> navController.navigate(Routes.feedDetail(feedUri)) },
                            onStarterPackClick = { uri -> navController.navigate(Routes.starterPack(uri)) },
                            onHashtagClick = { tag -> navController.navigate(Routes.hashtag(tag)) },
                            onTopicClick = { topic -> navController.navigate(Routes.topic(topic)) },
                            onReplyToPost = { uri -> navController.navigate(Routes.composer(replyToUri = uri)) },
                            onQuotePost = { uri -> navController.navigate(Routes.composer(quoteUri = uri)) },
                        )
                    }
                    composable(Routes.NOTIFICATIONS) {
                        NotificationsAdaptiveScaffold(
                            onNotificationClick = { uri -> navController.navigate(Routes.thread(uri)) },
                            onAuthorClick = { did -> navController.navigate(Routes.profile(did)) },
                            onFeedClick = { feedUri -> navController.navigate(Routes.feedDetail(feedUri)) },
                            onActivityClick = { uris -> navController.navigate(Routes.notificationsActivity(uris)) },
                            onSettingsClick = { navController.navigate(Routes.SETTINGS_NOTIFICATIONS) },
                            onComposeClick = { navController.navigate(Routes.composer()) },
                            onReplyToPost = { uri -> navController.navigate(Routes.composer(replyToUri = uri)) },
                            onQuotePost = { uri -> navController.navigate(Routes.composer(quoteUri = uri)) },
                            onLikedByClick = { uri -> navController.navigate(Routes.postLikedBy(uri)) },
                            onRepostedByClick = { uri -> navController.navigate(Routes.postRepostedBy(uri)) },
                            onQuotesClick = { uri -> navController.navigate(Routes.postQuotes(uri)) },
                        )
                    }
                    composable(Routes.NOTIFICATIONS_ACTIVITY) {
                        blue.catbird.feature.notifications.ActivityPostsScreen(
                            onBack = { navController.popBackStack() },
                            onPostClick = { uri -> navController.navigate(Routes.thread(uri)) },
                            onAuthorClick = { did -> navController.navigate(Routes.profile(did)) },
                            onReplyClick = { uri -> navController.navigate(Routes.composer(replyToUri = uri)) },
                            onQuoteClick = { uri -> navController.navigate(Routes.composer(quoteUri = uri)) },
                        )
                    }
                    composable(Routes.CHATS) {
                        ConversationAdaptiveScaffold(
                            onNavigateBack = { navController.popBackStack() },
                            onNewConversation = { navController.navigate(Routes.NEW_CONVERSATION) },
                            onRequestsClick = { navController.navigate(Routes.CHAT_REQUESTS) },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToThread = { uri -> navController.navigate(Routes.thread(uri)) },
                            onNavigateToFeed = { uri -> navController.navigate(Routes.feedDetail(uri)) },
                            onNavigateToList = { uri -> navController.navigate(Routes.listDetail(uri)) },
                            onNavigateToStarterPack = { uri -> navController.navigate(Routes.starterPack(uri)) },
                            onGroupDetailClick = { id -> navController.navigate(Routes.groupDetail(id)) },
                            onOpenLabyrinthSettings = { navController.navigate(Routes.SETTINGS_LABYRINTH) },
                        )
                    }
                    composable(Routes.CHAT_REQUESTS) {
                        ChatRequestsScreen(
                            onBack = { navController.popBackStack() },
                            onConvoClick = { id ->
                                navController.navigate(Routes.bskyConversation(id))
                            },
                        )
                    }

                    // Detail screens
                    composable(Routes.LOGIN) {
                        val ctx = LocalContext.current
                        val settingsRepo = remember(ctx) { SettingsRepository(ctx) }
                        LoginScreen(
                            onLoginSuccess = {
                                val target = if (!settingsRepo.onboardingCompleted) Routes.ONBOARDING else Routes.HOME
                                navController.navigate(target) {
                                    popUpTo(0) { inclusive = true }
                                    launchSingleTop = true
                                }
                                if (target == Routes.HOME) {
                                    val pendingPack = settingsRepo.pendingStarterPack
                                    if (pendingPack != null) {
                                        settingsRepo.pendingStarterPack = null
                                        val packRoute =
                                            when {
                                                !pendingPack.uri.isNullOrBlank() -> Routes.starterPack(pendingPack.uri)
                                                !pendingPack.shortCode.isNullOrBlank() -> Routes.starterPackShort(pendingPack.shortCode)
                                                else -> null
                                            }
                                        packRoute?.let { navController.navigate(it) }
                                    }
                                }
                            },
                            onOpenAuthUrl = { url ->
                                InAppBrowser.openUrl(ctx, url, useInApp = true)
                            },
                        )
                    }

                    composable(
                        route = Routes.ADD_ACCOUNT,
                        arguments =
                            listOf(
                                navArgument(blue.catbird.feature.auth.LoginViewModel.ARG_ADD_ACCOUNT) {
                                    type = NavType.BoolType
                                    defaultValue = true
                                },
                            ),
                    ) {
                        val ctx = LocalContext.current
                        LoginScreen(
                            onLoginSuccess = {
                                navController.navigate(Routes.HOME) {
                                    popUpTo(0) { inclusive = true }
                                    launchSingleTop = true
                                }
                            },
                            onOpenAuthUrl = { url ->
                                InAppBrowser.openUrl(ctx, url, useInApp = true)
                            },
                            onCancel = {
                                navController.popBackStack()
                            },
                        )
                    }

                    composable(Routes.ONBOARDING) {
                        val ctx = LocalContext.current
                        val settingsRepo = remember(ctx) { SettingsRepository(ctx) }
                        OnboardingScreen(
                            onFinished = {
                                navController.navigate(Routes.HOME) {
                                    popUpTo(Routes.ONBOARDING) { inclusive = true }
                                }
                                val pendingPack = settingsRepo.pendingStarterPack
                                if (pendingPack != null) {
                                    settingsRepo.pendingStarterPack = null
                                    val packRoute =
                                        when {
                                            !pendingPack.uri.isNullOrBlank() -> Routes.starterPack(pendingPack.uri)
                                            !pendingPack.shortCode.isNullOrBlank() -> Routes.starterPackShort(pendingPack.shortCode)
                                            else -> null
                                        }
                                    packRoute?.let { navController.navigate(it) }
                                }
                            },
                        )
                    }

                    composable(
                        route = Routes.THREAD,
                        arguments = listOf(navArgument("postUri") { type = NavType.StringType }),
                    ) {
                        ThreadScreen(
                            onBack = { navController.popBackStack() },
                            onPostClick = { uri -> navController.navigate(Routes.thread(uri)) },
                            onAuthorClick = { did -> navController.navigate(Routes.profile(did)) },
                            onReplyToPost = { uri ->
                                navController.navigate(Routes.composer(replyToUri = uri))
                            },
                            onQuotePost = { uri ->
                                navController.navigate(Routes.composer(quoteUri = uri))
                            },
                            onLikedByClick = { uri -> navController.navigate(Routes.postLikedBy(uri)) },
                            onRepostedByClick = { uri -> navController.navigate(Routes.postRepostedBy(uri)) },
                            onQuotesClick = { uri -> navController.navigate(Routes.postQuotes(uri)) },
                        )
                    }

                    composable(
                        route = Routes.POST_LIKED_BY,
                        arguments = listOf(navArgument("postUri") { type = NavType.StringType }),
                    ) {
                        PostLikedByScreen(
                            onBack = { navController.popBackStack() },
                            onUserClick = { did -> navController.navigate(Routes.profile(did)) },
                        )
                    }

                    composable(
                        route = Routes.POST_REPOSTED_BY,
                        arguments = listOf(navArgument("postUri") { type = NavType.StringType }),
                    ) {
                        PostRepostedByScreen(
                            onBack = { navController.popBackStack() },
                            onUserClick = { did -> navController.navigate(Routes.profile(did)) },
                        )
                    }

                    composable(
                        route = Routes.POST_QUOTES,
                        arguments = listOf(navArgument("postUri") { type = NavType.StringType }),
                    ) {
                        PostQuotesScreen(
                            onBack = { navController.popBackStack() },
                            onPostClick = { uri -> navController.navigate(Routes.thread(uri)) },
                            onAuthorClick = { did -> navController.navigate(Routes.profile(did)) },
                            onReplyToPost = { uri -> navController.navigate(Routes.composer(replyToUri = uri)) },
                            onQuotePost = { uri -> navController.navigate(Routes.composer(quoteUri = uri)) },
                        )
                    }
                    composable(
                        route = Routes.PROFILE,
                        arguments = listOf(navArgument("did") { type = NavType.StringType }),
                    ) {
                        ProfileScreen(
                            onBack = { navController.popBackStack() },
                            onPostClick = { uri -> navController.navigate(Routes.thread(uri)) },
                            onAuthorClick = { did -> navController.navigate(Routes.profile(did)) },
                            onFollowersClick = { did -> navController.navigate(Routes.profileFollowers(did)) },
                            onFollowingClick = { did -> navController.navigate(Routes.profileFollowing(did)) },
                            onKnownFollowersClick = { did -> navController.navigate(Routes.profileKnownFollowers(did)) },
                            onEditProfile = { navController.navigate(Routes.EDIT_PROFILE) },
                            onFeedClick = { feedUri -> navController.navigate(Routes.feedDetail(feedUri)) },
                            onListClick = { listUri -> navController.navigate(Routes.listDetail(listUri)) },
                            onStarterPackClick = { uri -> navController.navigate(Routes.starterPack(uri)) },
                            onStarterPackCreate = { navController.navigate(Routes.starterPackWizard()) },
                            onComposerClick = { mention ->
                                navController.navigate(Routes.composer(mention = mention))
                            },
                            onNavigateToChat = { navController.navigate(Routes.NEW_CONVERSATION) },
                            onInviteFriends = { navController.navigate(Routes.SETTINGS) },
                            onReplyToPost = { uri ->
                                navController.navigate(Routes.composer(replyToUri = uri))
                            },
                            onQuotePost = { uri ->
                                navController.navigate(Routes.composer(quoteUri = uri))
                            },
                            onSearchPosts = { did -> navController.navigate(Routes.profileSearch(did)) },
                            onHashtagClick = { tag -> navController.navigate(Routes.hashtag(tag)) },
                        )
                    }
                    composable(
                        route = Routes.PROFILE_FOLLOWERS,
                        arguments = listOf(navArgument("did") { type = NavType.StringType }),
                    ) {
                        FollowListScreen(
                            kind = FollowListKind.FOLLOWERS,
                            onBack = { navController.popBackStack() },
                            onProfileClick = { did -> navController.navigate(Routes.profile(did)) },
                        )
                    }

                    composable(
                        route = Routes.PROFILE_FOLLOWING,
                        arguments = listOf(navArgument("did") { type = NavType.StringType }),
                    ) {
                        FollowListScreen(
                            kind = FollowListKind.FOLLOWING,
                            onBack = { navController.popBackStack() },
                            onProfileClick = { did -> navController.navigate(Routes.profile(did)) },
                        )
                    }

                    composable(
                        route = Routes.PROFILE_KNOWN_FOLLOWERS,
                        arguments = listOf(navArgument("did") { type = NavType.StringType }),
                    ) {
                        FollowListScreen(
                            kind = FollowListKind.KNOWN_FOLLOWERS,
                            onBack = { navController.popBackStack() },
                            onProfileClick = { did -> navController.navigate(Routes.profile(did)) },
                        )
                    }

                    composable(
                        route = Routes.PROFILE_SEARCH,
                        arguments = listOf(navArgument("did") { type = NavType.StringType }),
                    ) {
                        blue.catbird.feature.profile.ProfileSearchScreen(
                            onBack = { navController.popBackStack() },
                            onPostClick = { uri -> navController.navigate(Routes.thread(uri)) },
                            onAuthorClick = { did -> navController.navigate(Routes.profile(did)) },
                            onReplyToPost = { uri -> navController.navigate(Routes.composer(replyToUri = uri)) },
                            onQuotePost = { uri -> navController.navigate(Routes.composer(quoteUri = uri)) },
                        )
                    }

                    composable(
                        route = Routes.CONVERSATION_DETAIL,
                        arguments = listOf(navArgument("conversationId") { type = NavType.StringType }),
                    ) { backStackEntry ->
                        val conversationId = backStackEntry.arguments?.getString("conversationId") ?: ""
                        ConversationDetailScreen(
                            conversationId = conversationId,
                            onBack = { navController.popBackStack() },
                            onGroupDetailClick = { id ->
                                navController.navigate(Routes.groupDetail(id))
                            },
                        )
                    }

                    composable(
                        route = Routes.BSKY_CONVERSATION,
                        arguments =
                            listOf(
                                navArgument("convoId") { type = NavType.StringType },
                                navArgument("pendingEmbedUri") {
                                    type = NavType.StringType
                                    nullable = true
                                    defaultValue = null
                                },
                            ),
                    ) { backStackEntry ->
                        val convoId = backStackEntry.arguments?.getString("convoId") ?: ""
                        val pendingEmbedUri = backStackEntry.arguments?.getString("pendingEmbedUri")
                        BskyConversationScreen(
                            convoId = convoId,
                            pendingEmbedUri = pendingEmbedUri,
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToThread = { uri -> navController.navigate(Routes.thread(uri)) },
                            onNavigateToFeed = { uri -> navController.navigate(Routes.feedDetail(uri)) },
                            onNavigateToList = { uri -> navController.navigate(Routes.listDetail(uri)) },
                            onNavigateToStarterPack = { uri -> navController.navigate(Routes.starterPack(uri)) },
                        )
                    }

                    composable(Routes.NEW_CONVERSATION) {
                        NewConversationScreen(
                            onBack = { navController.popBackStack() },
                            onConversationCreated = { id ->
                                navController.navigate(Routes.conversationDetail(id)) {
                                    popUpTo(Routes.CHATS)
                                }
                            },
                            onBlueskyConversationCreated = { id ->
                                navController.navigate(Routes.bskyConversation(id)) {
                                    popUpTo(Routes.CHATS)
                                }
                            },
                        )
                    }

                    composable(
                        route = Routes.GROUP_DETAIL,
                        arguments = listOf(navArgument("conversationId") { type = NavType.StringType }),
                    ) { backStackEntry ->
                        val conversationId = backStackEntry.arguments?.getString("conversationId").orEmpty()
                        GroupDetailScreen(
                            onBack = { navController.popBackStack() },
                            onLeft = {
                                navController.popBackStack(Routes.CHATS, inclusive = false)
                            },
                            onAddMember = {
                                navController.navigate(Routes.addMember(conversationId))
                            },
                            onViewHistory = {
                                navController.navigate(Routes.memberHistory(conversationId))
                            },
                        )
                    }

                    composable(
                        route = Routes.ADD_MEMBER,
                        arguments = listOf(navArgument("conversationId") { type = NavType.StringType }),
                    ) {
                        AddMemberScreen(
                            onBack = { navController.popBackStack() },
                            onAdded = { navController.popBackStack() },
                        )
                    }

                    composable(
                        route = Routes.MEMBER_HISTORY,
                        arguments = listOf(navArgument("conversationId") { type = NavType.StringType }),
                    ) {
                        MemberHistoryScreen(
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(
                        route = Routes.POST_COMPOSER,
                        arguments =
                            listOf(
                                navArgument("replyToUri") {
                                    type = NavType.StringType
                                    nullable = true
                                    defaultValue = null
                                },
                                navArgument("quoteUri") {
                                    type = NavType.StringType
                                    nullable = true
                                    defaultValue = null
                                },
                                navArgument("mention") {
                                    type = NavType.StringType
                                    nullable = true
                                    defaultValue = null
                                },
                                navArgument("initialText") {
                                    type = NavType.StringType
                                    nullable = true
                                    defaultValue = null
                                },
                                navArgument("openGallery") {
                                    type = NavType.BoolType
                                    defaultValue = false
                                },
                                navArgument("sharedImageUris") {
                                    type = NavType.StringType
                                    nullable = true
                                    defaultValue = null
                                },
                                navArgument("sharedVideoUri") {
                                    type = NavType.StringType
                                    nullable = true
                                    defaultValue = null
                                },
                            ),
                    ) { backStackEntry ->
                        val replyToUri =
                            backStackEntry.arguments?.getString("replyToUri")?.let {
                                if (it == "{replyToUri}") null else runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it)
                            }
                        val quoteUri =
                            backStackEntry.arguments?.getString("quoteUri")?.let {
                                if (it == "{quoteUri}") null else runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it)
                            }
                        val mention =
                            backStackEntry.arguments?.getString("mention")?.let {
                                if (it == "{mention}") null else runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it)
                            }
                        val initialText =
                            backStackEntry.arguments?.getString("initialText")?.let {
                                if (it ==
                                    "{initialText}"
                                ) {
                                    null
                                } else {
                                    runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it)
                                }
                            }
                        val sharedImageUris =
                            backStackEntry.arguments?.getString("sharedImageUris")?.takeUnless {
                                it == "{sharedImageUris}" || it.isBlank()
                            }
                        val sharedVideoUri =
                            backStackEntry.arguments?.getString("sharedVideoUri")?.takeUnless {
                                it == "{sharedVideoUri}" || it.isBlank()
                            }

                        backStackEntry.arguments?.putString("replyToUri", replyToUri)
                        backStackEntry.arguments?.putString("quoteUri", quoteUri)
                        backStackEntry.arguments?.putString("mention", mention)
                        backStackEntry.arguments?.putString("initialText", initialText)
                        backStackEntry.arguments?.putString("sharedImageUris", sharedImageUris)
                        backStackEntry.arguments?.putString("sharedVideoUri", sharedVideoUri)

                        PostComposerScreen(
                            onClose = { navController.popBackStack() },
                            onPosted = { _ ->
                                navController.popBackStack()
                            },
                            replyToUri = replyToUri,
                            quoteUri = quoteUri,
                        )
                    }

                    composable(Routes.DEVICE_MANAGEMENT) {
                        SettingsAdaptiveScaffold(
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToList = { listUri -> navController.navigate(Routes.listDetail(listUri)) },
                            onAddAccount = {
                                navController.navigate(Routes.ADD_ACCOUNT) {
                                    launchSingleTop = true
                                }
                            },
                            onSignedOut = {
                                navController.navigate(Routes.LOGIN) {
                                    popUpTo(0) { inclusive = true }
                                }
                            },
                            initialDestination = SettingsDestination.Devices,
                        )
                    }

                    composable(Routes.MODERATION_INTERACTION_SETTINGS) {
                        SettingsAdaptiveScaffold(
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToList = { listUri -> navController.navigate(Routes.listDetail(listUri)) },
                            onAddAccount = {
                                navController.navigate(Routes.ADD_ACCOUNT) {
                                    launchSingleTop = true
                                }
                            },
                            onSignedOut = {
                                navController.navigate(Routes.LOGIN) {
                                    popUpTo(0) { inclusive = true }
                                }
                            },
                            initialDestination = SettingsDestination.ModerationInteraction,
                        )
                    }

                    composable(Routes.MODERATION_VERIFICATION_SETTINGS) {
                        SettingsAdaptiveScaffold(
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToList = { listUri -> navController.navigate(Routes.listDetail(listUri)) },
                            onAddAccount = {
                                navController.navigate(Routes.ADD_ACCOUNT) {
                                    launchSingleTop = true
                                }
                            },
                            onSignedOut = {
                                navController.navigate(Routes.LOGIN) {
                                    popUpTo(0) { inclusive = true }
                                }
                            },
                            initialDestination = SettingsDestination.ModerationVerification,
                        )
                    }

                    composable(Routes.SETTINGS) {
                        SettingsAdaptiveScaffold(
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToList = { listUri -> navController.navigate(Routes.listDetail(listUri)) },
                            onAddAccount = {
                                navController.navigate(Routes.ADD_ACCOUNT) {
                                    launchSingleTop = true
                                }
                            },
                            onSignedOut = {
                                navController.navigate(Routes.LOGIN) {
                                    popUpTo(0) { inclusive = true }
                                }
                            },
                        )
                    }

                    composable(Routes.SETTINGS_APPEARANCE) {
                        SettingsAdaptiveScaffold(
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToList = { listUri -> navController.navigate(Routes.listDetail(listUri)) },
                            onAddAccount = {
                                navController.navigate(Routes.ADD_ACCOUNT) {
                                    launchSingleTop = true
                                }
                            },
                            onSignedOut = {
                                navController.navigate(Routes.LOGIN) {
                                    popUpTo(0) { inclusive = true }
                                }
                            },
                            initialDestination = SettingsDestination.Appearance,
                        )
                    }

                    composable(Routes.SETTINGS_CONTENT) {
                        SettingsAdaptiveScaffold(
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToList = { listUri -> navController.navigate(Routes.listDetail(listUri)) },
                            onAddAccount = {
                                navController.navigate(Routes.ADD_ACCOUNT) {
                                    launchSingleTop = true
                                }
                            },
                            onSignedOut = {
                                navController.navigate(Routes.LOGIN) {
                                    popUpTo(0) { inclusive = true }
                                }
                            },
                            initialDestination = SettingsDestination.ContentMedia,
                        )
                    }

                    composable(Routes.SETTINGS_PRIVACY) {
                        SettingsAdaptiveScaffold(
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToList = { listUri -> navController.navigate(Routes.listDetail(listUri)) },
                            onAddAccount = {
                                navController.navigate(Routes.ADD_ACCOUNT) {
                                    launchSingleTop = true
                                }
                            },
                            onSignedOut = {
                                navController.navigate(Routes.LOGIN) {
                                    popUpTo(0) { inclusive = true }
                                }
                            },
                            initialDestination = SettingsDestination.Privacy,
                        )
                    }

                    composable(Routes.SETTINGS_PRIVACY_ACTIVITY) {
                        SettingsAdaptiveScaffold(
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToList = { listUri -> navController.navigate(Routes.listDetail(listUri)) },
                            onAddAccount = {
                                navController.navigate(Routes.ADD_ACCOUNT) {
                                    launchSingleTop = true
                                }
                            },
                            onSignedOut = {
                                navController.navigate(Routes.LOGIN) {
                                    popUpTo(0) { inclusive = true }
                                }
                            },
                            initialDestination = SettingsDestination.PrivacyActivity,
                        )
                    }

                    composable(Routes.SETTINGS_ACCESSIBILITY) {
                        SettingsAdaptiveScaffold(
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToList = { listUri -> navController.navigate(Routes.listDetail(listUri)) },
                            onAddAccount = {
                                navController.navigate(Routes.ADD_ACCOUNT) {
                                    launchSingleTop = true
                                }
                            },
                            onSignedOut = {
                                navController.navigate(Routes.LOGIN) {
                                    popUpTo(0) { inclusive = true }
                                }
                            },
                            initialDestination = SettingsDestination.Accessibility,
                        )
                    }

                    composable(Routes.SETTINGS_LANGUAGES) {
                        SettingsAdaptiveScaffold(
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToList = { listUri -> navController.navigate(Routes.listDetail(listUri)) },
                            onAddAccount = {
                                navController.navigate(Routes.ADD_ACCOUNT) {
                                    launchSingleTop = true
                                }
                            },
                            onSignedOut = {
                                navController.navigate(Routes.LOGIN) {
                                    popUpTo(0) { inclusive = true }
                                }
                            },
                            initialDestination = SettingsDestination.Languages,
                        )
                    }

                    composable(Routes.SETTINGS_FOLLOWING_FEED_PREFS) {
                        SettingsAdaptiveScaffold(
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToList = { listUri -> navController.navigate(Routes.listDetail(listUri)) },
                            onAddAccount = {
                                navController.navigate(Routes.ADD_ACCOUNT) {
                                    launchSingleTop = true
                                }
                            },
                            onSignedOut = {
                                navController.navigate(Routes.LOGIN) {
                                    popUpTo(0) { inclusive = true }
                                }
                            },
                            initialDestination = SettingsDestination.FollowingFeedPrefs,
                        )
                    }

                    composable(Routes.SETTINGS_THREAD_PREFS) {
                        SettingsAdaptiveScaffold(
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToList = { listUri -> navController.navigate(Routes.listDetail(listUri)) },
                            onAddAccount = {
                                navController.navigate(Routes.ADD_ACCOUNT) {
                                    launchSingleTop = true
                                }
                            },
                            onSignedOut = {
                                navController.navigate(Routes.LOGIN) {
                                    popUpTo(0) { inclusive = true }
                                }
                            },
                            initialDestination = SettingsDestination.ThreadPrefs,
                        )
                    }

                    composable(Routes.SETTINGS_AUTOMATION_LABEL) {
                        SettingsAdaptiveScaffold(
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToList = { listUri -> navController.navigate(Routes.listDetail(listUri)) },
                            onAddAccount = {
                                navController.navigate(Routes.ADD_ACCOUNT) {
                                    launchSingleTop = true
                                }
                            },
                            onSignedOut = {
                                navController.navigate(Routes.LOGIN) {
                                    popUpTo(0) { inclusive = true }
                                }
                            },
                            initialDestination = SettingsDestination.AutomationLabel,
                        )
                    }

                    composable(Routes.SETTINGS_APP_ICON) {
                        SettingsAdaptiveScaffold(
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToList = { listUri -> navController.navigate(Routes.listDetail(listUri)) },
                            onAddAccount = {
                                navController.navigate(Routes.ADD_ACCOUNT) {
                                    launchSingleTop = true
                                }
                            },
                            onSignedOut = {
                                navController.navigate(Routes.LOGIN) {
                                    popUpTo(0) { inclusive = true }
                                }
                            },
                            initialDestination = SettingsDestination.AppIcon,
                        )
                    }

                    composable(Routes.SETTINGS_BETA_FEATURES) {
                        SettingsAdaptiveScaffold(
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToList = { listUri -> navController.navigate(Routes.listDetail(listUri)) },
                            onAddAccount = {
                                navController.navigate(Routes.ADD_ACCOUNT) {
                                    launchSingleTop = true
                                }
                            },
                            onSignedOut = {
                                navController.navigate(Routes.LOGIN) {
                                    popUpTo(0) { inclusive = true }
                                }
                            },
                            initialDestination = SettingsDestination.BetaFeatures,
                        )
                    }

                    composable(Routes.SETTINGS_EXTERNAL_MEDIA) {
                        SettingsAdaptiveScaffold(
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToList = { listUri -> navController.navigate(Routes.listDetail(listUri)) },
                            onAddAccount = {
                                navController.navigate(Routes.ADD_ACCOUNT) {
                                    launchSingleTop = true
                                }
                            },
                            onSignedOut = {
                                navController.navigate(Routes.LOGIN) {
                                    popUpTo(0) { inclusive = true }
                                }
                            },
                            initialDestination = SettingsDestination.ExternalMedia,
                        )
                    }

                    composable(Routes.MODERATION) {
                        SettingsAdaptiveScaffold(
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToList = { listUri -> navController.navigate(Routes.listDetail(listUri)) },
                            onAddAccount = {
                                navController.navigate(Routes.ADD_ACCOUNT) {
                                    launchSingleTop = true
                                }
                            },
                            onSignedOut = {
                                navController.navigate(Routes.LOGIN) {
                                    popUpTo(0) { inclusive = true }
                                }
                            },
                            initialDestination = SettingsDestination.Moderation,
                        )
                    }

                    composable(Routes.SETTINGS_MODERATION) {
                        SettingsAdaptiveScaffold(
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToList = { listUri -> navController.navigate(Routes.listDetail(listUri)) },
                            onAddAccount = {
                                navController.navigate(Routes.ADD_ACCOUNT) {
                                    launchSingleTop = true
                                }
                            },
                            onSignedOut = {
                                navController.navigate(Routes.LOGIN) {
                                    popUpTo(0) { inclusive = true }
                                }
                            },
                            initialDestination = SettingsDestination.Moderation,
                        )
                    }

                    composable(Routes.MODERATION_MUTED) {
                        SettingsAdaptiveScaffold(
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToList = { listUri -> navController.navigate(Routes.listDetail(listUri)) },
                            onAddAccount = {
                                navController.navigate(Routes.ADD_ACCOUNT) {
                                    launchSingleTop = true
                                }
                            },
                            onSignedOut = {
                                navController.navigate(Routes.LOGIN) {
                                    popUpTo(0) { inclusive = true }
                                }
                            },
                            initialDestination = SettingsDestination.ModerationMuted,
                        )
                    }

                    composable(Routes.MODERATION_BLOCKED) {
                        SettingsAdaptiveScaffold(
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToList = { listUri -> navController.navigate(Routes.listDetail(listUri)) },
                            onAddAccount = {
                                navController.navigate(Routes.ADD_ACCOUNT) {
                                    launchSingleTop = true
                                }
                            },
                            onSignedOut = {
                                navController.navigate(Routes.LOGIN) {
                                    popUpTo(0) { inclusive = true }
                                }
                            },
                            initialDestination = SettingsDestination.ModerationBlocked,
                        )
                    }

                    composable(Routes.MODERATION_LISTS) {
                        SettingsAdaptiveScaffold(
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToList = { listUri -> navController.navigate(Routes.listDetail(listUri)) },
                            onAddAccount = {
                                navController.navigate(Routes.ADD_ACCOUNT) {
                                    launchSingleTop = true
                                }
                            },
                            onSignedOut = {
                                navController.navigate(Routes.LOGIN) {
                                    popUpTo(0) { inclusive = true }
                                }
                            },
                            initialDestination = SettingsDestination.ModerationLists,
                        )
                    }

                    composable(Routes.PROFILE_LABELER_LIKED_BY) {
                        LabelerLikedByScreen(
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                        )
                    }

                    composable(Routes.SETTINGS_NOTIFICATIONS) {
                        SettingsAdaptiveScaffold(
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToList = { listUri -> navController.navigate(Routes.listDetail(listUri)) },
                            onAddAccount = {
                                navController.navigate(Routes.ADD_ACCOUNT) {
                                    launchSingleTop = true
                                }
                            },
                            onSignedOut = {
                                navController.navigate(Routes.LOGIN) {
                                    popUpTo(0) { inclusive = true }
                                }
                            },
                            initialDestination = SettingsDestination.Notifications,
                        )
                    }

                    composable(Routes.SETTINGS_NOTIFICATIONS_ACTIVITY) {
                        SettingsAdaptiveScaffold(
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToList = { listUri -> navController.navigate(Routes.listDetail(listUri)) },
                            onAddAccount = {
                                navController.navigate(Routes.ADD_ACCOUNT) {
                                    launchSingleTop = true
                                }
                            },
                            onSignedOut = {
                                navController.navigate(Routes.LOGIN) {
                                    popUpTo(0) { inclusive = true }
                                }
                            },
                            initialDestination = SettingsDestination.NotificationsActivity,
                        )
                    }

                    composable(Routes.SETTINGS_CHAT) {
                        SettingsAdaptiveScaffold(
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToList = { listUri -> navController.navigate(Routes.listDetail(listUri)) },
                            onAddAccount = {
                                navController.navigate(Routes.ADD_ACCOUNT) {
                                    launchSingleTop = true
                                }
                            },
                            onSignedOut = {
                                navController.navigate(Routes.LOGIN) {
                                    popUpTo(0) { inclusive = true }
                                }
                            },
                            initialDestination = SettingsDestination.Chat,
                        )
                    }

                    composable(Routes.SETTINGS_LABYRINTH) {
                        SettingsAdaptiveScaffold(
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToList = { listUri -> navController.navigate(Routes.listDetail(listUri)) },
                            onAddAccount = {
                                navController.navigate(Routes.ADD_ACCOUNT) {
                                    launchSingleTop = true
                                }
                            },
                            onSignedOut = {
                                navController.navigate(Routes.LOGIN) {
                                    popUpTo(0) { inclusive = true }
                                }
                            },
                            initialDestination = SettingsDestination.Labyrinth,
                        )
                    }

                    composable(Routes.SETTINGS_ACCOUNT) {
                        SettingsAdaptiveScaffold(
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToList = { listUri -> navController.navigate(Routes.listDetail(listUri)) },
                            onAddAccount = {
                                navController.navigate(Routes.ADD_ACCOUNT) {
                                    launchSingleTop = true
                                }
                            },
                            onSignedOut = {
                                navController.navigate(Routes.LOGIN) {
                                    popUpTo(0) { inclusive = true }
                                }
                            },
                            initialDestination = SettingsDestination.Account,
                        )
                    }

                    composable(Routes.SETTINGS_ABOUT) {
                        SettingsAdaptiveScaffold(
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToList = { listUri -> navController.navigate(Routes.listDetail(listUri)) },
                            onAddAccount = {
                                navController.navigate(Routes.ADD_ACCOUNT) {
                                    launchSingleTop = true
                                }
                            },
                            onSignedOut = {
                                navController.navigate(Routes.LOGIN) {
                                    popUpTo(0) { inclusive = true }
                                }
                            },
                            initialDestination = SettingsDestination.About,
                        )
                    }

                    composable(
                        route = Routes.FEED_DETAIL,
                        arguments = listOf(navArgument("feedUri") { type = NavType.StringType }),
                    ) { backStackEntry ->
                        val encodedFeedUri = backStackEntry.arguments?.getString("feedUri").orEmpty()
                        val decodedFeedUri = runCatching { Routes.decodeFeedUri(encodedFeedUri) }.getOrDefault(encodedFeedUri)
                        FeedDetailScreen(
                            feedUri = decodedFeedUri,
                            onBack = { navController.popBackStack() },
                            onPostClick = { uri -> navController.navigate(Routes.thread(uri)) },
                            onAuthorClick = { did -> navController.navigate(Routes.profile(did)) },
                            onLikedByClick = { uri -> navController.navigate(Routes.feedLikedBy(uri)) },
                            onReplyToPost = { uri -> navController.navigate(Routes.composer(replyToUri = uri)) },
                            onQuotePost = { uri -> navController.navigate(Routes.composer(quoteUri = uri)) },
                        )
                    }

                    composable(
                        route = Routes.FEED_LIKED_BY,
                        arguments = listOf(navArgument("feedUri") { type = NavType.StringType }),
                    ) { backStackEntry ->
                        val encodedFeedUri = backStackEntry.arguments?.getString("feedUri").orEmpty()
                        val decodedFeedUri = runCatching { Routes.decodeFeedUri(encodedFeedUri) }.getOrDefault(encodedFeedUri)
                        FeedLikedByScreen(
                            feedUri = decodedFeedUri,
                            onBack = { navController.popBackStack() },
                            onProfileClick = { did -> navController.navigate(Routes.profile(did)) },
                        )
                    }

                    composable(Routes.FEED_DISCOVERY) {
                        FeedDiscoveryScreen(
                            onBack = { navController.popBackStack() },
                            onFeedClick = { feedUri ->
                                navController.navigate(Routes.feedDetail(feedUri))
                            },
                            onEditFeedsClick = {
                                navController.navigate(Routes.SAVED_FEEDS_EDITOR)
                            },
                        )
                    }

                    composable(Routes.SAVED_FEEDS_EDITOR) {
                        SavedFeedsEditorScreen(
                            onNavigateBack = { navController.popBackStack() },
                        )
                    }

                    composable(
                        route = Routes.VIDEO_FEED,
                        arguments =
                            listOf(
                                navArgument("feedUri") {
                                    type = NavType.StringType
                                    nullable = true
                                    defaultValue = null
                                },
                                navArgument("authorDid") {
                                    type = NavType.StringType
                                    nullable = true
                                    defaultValue = null
                                },
                                navArgument("filter") {
                                    type = NavType.StringType
                                    nullable = true
                                    defaultValue = null
                                },
                                navArgument("startPostUri") {
                                    type = NavType.StringType
                                    nullable = true
                                    defaultValue = null
                                },
                            ),
                    ) {
                        VideoFeedScreen(
                            onBack = { navController.popBackStack() },
                            onAuthorClick = { did -> navController.navigate(Routes.profile(did)) },
                            onPostClick = { uri -> navController.navigate(Routes.thread(uri)) },
                            onReplyClick = { uri -> navController.navigate(Routes.composer(replyToUri = uri)) },
                        )
                    }
                    composable(Routes.EDIT_PROFILE) {
                        EditProfileScreen(
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(Routes.LISTS) {
                        ListsScreen(
                            onBack = { navController.popBackStack() },
                            onListClick = { listUri ->
                                navController.navigate(Routes.listDetail(listUri))
                            },
                        )
                    }

                    composable(
                        route = Routes.LIST_DETAIL,
                        arguments = listOf(navArgument("listUri") { type = NavType.StringType }),
                    ) { backStackEntry ->
                        val encodedListUri = backStackEntry.arguments?.getString("listUri").orEmpty()
                        val decodedListUri = runCatching { Routes.decodeListUri(encodedListUri) }.getOrDefault(encodedListUri)
                        ListDetailScreen(
                            listUri = decodedListUri,
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToComposer = { navController.navigate(Routes.composer()) },
                            onPostClick = { post -> navController.navigate(Routes.thread(post.uri)) },
                            onPostUriClick = { uri -> navController.navigate(Routes.thread(uri)) },
                            onReplyToPost = { uri -> navController.navigate(Routes.composer(replyToUri = uri)) },
                            onQuotePost = { uri -> navController.navigate(Routes.composer(quoteUri = uri)) },
                        )
                    }

                    composable(Routes.BOOKMARKS) {
                        BookmarksScreen(
                            onBack = { navController.popBackStack() },
                            onPostClick = { postUri ->
                                navController.navigate(Routes.thread(postUri))
                            },
                            onAuthorClick = { did ->
                                navController.navigate(Routes.profile(did))
                            },
                            onReplyToPost = { uri ->
                                navController.navigate(Routes.composer(replyToUri = uri))
                            },
                            onQuotePost = { uri ->
                                navController.navigate(Routes.composer(quoteUri = uri))
                            },
                        )
                    }

                    composable(
                        route = Routes.HASHTAG,
                        arguments =
                            listOf(
                                navArgument("tag") { type = NavType.StringType },
                                navArgument("author") {
                                    type = NavType.StringType
                                    nullable = true
                                    defaultValue = null
                                },
                            ),
                    ) {
                        TagFeedScreen(
                            onBack = { navController.popBackStack() },
                            onPostClick = { uri -> navController.navigate(Routes.thread(uri)) },
                            onAuthorClick = { did -> navController.navigate(Routes.profile(did)) },
                            onHashtagClick = { tag -> navController.navigate(Routes.hashtag(tag)) },
                            onReplyToPost = { uri -> navController.navigate(Routes.composer(replyToUri = uri)) },
                            onQuotePost = { uri -> navController.navigate(Routes.composer(quoteUri = uri)) },
                        )
                    }

                    composable(
                        route = Routes.TOPIC,
                        arguments =
                            listOf(
                                navArgument("topic") { type = NavType.StringType },
                            ),
                    ) {
                        TagFeedScreen(
                            onBack = { navController.popBackStack() },
                            onPostClick = { uri -> navController.navigate(Routes.thread(uri)) },
                            onAuthorClick = { did -> navController.navigate(Routes.profile(did)) },
                            onHashtagClick = { tag -> navController.navigate(Routes.hashtag(tag)) },
                            onReplyToPost = { uri -> navController.navigate(Routes.composer(replyToUri = uri)) },
                            onQuotePost = { uri -> navController.navigate(Routes.composer(quoteUri = uri)) },
                        )
                    }

                    composable(
                        route = Routes.STARTER_PACK_LANDING,
                        arguments =
                            listOf(
                                navArgument("uri") {
                                    type = NavType.StringType
                                    nullable = true
                                    defaultValue = null
                                },
                                navArgument("shortCode") {
                                    type = NavType.StringType
                                    nullable = true
                                    defaultValue = null
                                },
                            ),
                    ) {
                        StarterPackLandingScreen(
                            onJoinStarterPack = {
                                navController.navigate(Routes.LOGIN) {
                                    launchSingleTop = true
                                }
                            },
                            onSignIn = {
                                navController.navigate(Routes.LOGIN) {
                                    launchSingleTop = true
                                }
                            },
                        )
                    }

                    composable(
                        route = Routes.STARTER_PACK_SHORT,
                        arguments =
                            listOf(
                                navArgument("code") {
                                    type = NavType.StringType
                                    defaultValue = ""
                                },
                            ),
                    ) {
                        StarterPackShortResolverScreen(
                            onResolved = { resolvedAtUri ->
                                navController.navigate(Routes.starterPack(resolvedAtUri)) {
                                    popUpTo(Routes.STARTER_PACK_SHORT) { inclusive = true }
                                }
                            },
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(
                        route = Routes.STARTER_PACK,
                        arguments =
                            listOf(
                                navArgument("did") {
                                    type = NavType.StringType
                                    defaultValue = ""
                                },
                                navArgument("rkey") {
                                    type = NavType.StringType
                                    defaultValue = ""
                                },
                                navArgument("new") {
                                    type = NavType.BoolType
                                    defaultValue = false
                                },
                            ),
                    ) {
                        StarterPackScreen(
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToEditWizard = { rkey -> navController.navigate(Routes.starterPackWizard(editRkey = rkey)) },
                            onNavigateToList = { listUri -> navController.navigate(Routes.listDetail(listUri)) },
                            onPostClick = { post -> navController.navigate(Routes.thread(post.uri)) },
                            onQuotePostClick = { uri -> navController.navigate(Routes.thread(uri)) },
                            onReplyToPost = { uri -> navController.navigate(Routes.composer(replyToUri = uri)) },
                            onQuotePost = { uri -> navController.navigate(Routes.composer(quoteUri = uri)) },
                            onFeedClick = { uri -> navController.navigate(Routes.feedDetail(uri)) },
                        )
                    }

                    composable(
                        route = Routes.STARTER_PACK_WIZARD,
                        arguments =
                            listOf(
                                navArgument("editRkey") {
                                    type = NavType.StringType
                                    nullable = true
                                    defaultValue = null
                                },
                                navArgument("targetDid") {
                                    type = NavType.StringType
                                    nullable = true
                                    defaultValue = null
                                },
                            ),
                    ) {
                        WizardScreen(
                            onBack = { navController.popBackStack() },
                            onFinish = { packUri ->
                                navController.navigate(Routes.starterPack(packUri)) {
                                    popUpTo(Routes.STARTER_PACK_WIZARD) { inclusive = true }
                                }
                            },
                        )
                    }
                }
                LightboxHost(controller = effectiveLightboxController)
            }
        }
    }
}
