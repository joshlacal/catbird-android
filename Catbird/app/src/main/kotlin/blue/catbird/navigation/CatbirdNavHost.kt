package blue.catbird.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.feed.FeedConstants
import blue.catbird.data.repository.FollowProgressGuideRepository
import blue.catbird.data.repository.ProfileRepository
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
import blue.catbird.feature.circles.ui.CirclesScreen
import blue.catbird.feature.composer.PostComposerScreen
import blue.catbird.feature.feeds.FeedDetailScreen
import blue.catbird.feature.feeds.FeedDiscoveryScreen
import blue.catbird.feature.feeds.FeedLikedByScreen
import blue.catbird.feature.feeds.SavedFeedsEditorScreen
import blue.catbird.feature.feeds.communities.CommunityDiscoveryScreen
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
import blue.catbird.feature.profile.invite.InviteFriendsScreen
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
import blue.catbird.feature.video.TrendingVideosViewModel
import blue.catbird.feature.video.VideoFeedScreen
import blue.catbird.feature.video.VideoFeedViewModel
import blue.catbird.mls.MlsSdkManager
import blue.catbird.theme.CatbirdMotion
import blue.catbird.theme.LocalAccessibilityPreferences
import blue.catbird.ui.components.LocalPostActionController
import blue.catbird.ui.components.PostActionControllerHost
import blue.catbird.ui.lightbox.LightboxController
import blue.catbird.ui.lightbox.LightboxHost
import blue.catbird.ui.lightbox.LocalLightboxController
import blue.catbird.ui.richtext.HashtagUtils
import blue.catbird.ui.video.FeedPlaybackCoordinator
import blue.catbird.ui.video.LocalFeedPlaybackCoordinator
import blue.catbird.ui.video.LocalVideoFeedLauncher
import blue.catbird.ui.video.VideoFeedEntry
import blue.catbird.ui.video.VideoFeedLauncher
import blue.catbird.util.InAppBrowser
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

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

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface CatbirdNavHostAuthEntryPoint {
    fun settingsRepository(): SettingsRepository

    fun accountManager(): AccountManager

    fun sessionManager(): SessionManager

    fun profileRepository(): ProfileRepository

    fun followProgressGuideRepository(): FollowProgressGuideRepository
}

private const val POST_LOGIN_PROFILE_HYDRATION_TIMEOUT_MS = 3_000L

private fun isSameActiveAccount(
    expectedDid: String?,
    currentDid: String?,
): Boolean {
    val normalizedExpected = expectedDid?.trim()?.takeIf { it.isNotEmpty() }
    val normalizedCurrent = currentDid?.trim()?.takeIf { it.isNotEmpty() }
    return when {
        normalizedExpected == null && normalizedCurrent == null -> true
        normalizedExpected == null || normalizedCurrent == null -> false
        else -> MlsSdkManager.canonicalDidEquals(normalizedExpected, normalizedCurrent)
    }
}

internal suspend fun resolvePostLoginDestination(
    activeDid: String?,
    settingsRepo: SettingsRepository,
    followProgressGuideRepository: FollowProgressGuideRepository?,
    profileRepository: ProfileRepository?,
    currentActiveDid: () -> String? = { activeDid },
    timeoutMs: Long = POST_LOGIN_PROFILE_HYDRATION_TIMEOUT_MS,
): String? {
    val did = activeDid?.trim()?.takeIf { it.isNotEmpty() }?.let(MlsSdkManager::stripDidFragment)
    val skipOnboarding =
        when {
            settingsRepo.isOnboardingCompleted(did ?: activeDid) -> true
            did == null -> false
            followProgressGuideRepository?.currentState(did)?.let { it.isHydrated && it.isComplete } == true -> {
                settingsRepo.setOnboardingCompleted(did, true)
                true
            }
            else -> {
                val profile =
                    profileRepository?.let { repo ->
                        withTimeoutOrNull(timeoutMs) {
                            repo.getProfile(did).getOrNull()
                        }
                    }
                if (profile != null && MlsSdkManager.canonicalDidEquals(did, profile.did)) {
                    followProgressGuideRepository?.syncFollowCount(did, profile.followsCount)
                    val established = profile.followsCount >= FollowProgressGuideRepository.TARGET_FOLLOWS
                    if (established) {
                        settingsRepo.setOnboardingCompleted(did, true)
                    }
                    established
                } else {
                    false
                }
            }
        }
    if (!isSameActiveAccount(expectedDid = did, currentDid = currentActiveDid())) {
        return null
    }
    return if (skipOnboarding) Routes.HOME else Routes.ONBOARDING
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

    val spatial = CatbirdMotion.spatialDefault<IntOffset>()
    val effects = CatbirdMotion.effectsFast<Float>()
    val reduceMotion = LocalAccessibilityPreferences.current.reduceMotion

    DisposableEffect(navController, playbackCoordinator) {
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
            val postActionController = LocalPostActionController.current
            val openHashtagMenu: (String) -> Unit = { tag ->
                postActionController?.openHashtag(tag) ?: navController.navigate(Routes.hashtag(HashtagUtils.routeTag(tag)))
            }
            Box(modifier = modifier.fillMaxSize()) {
                NavHost(
                    navController = navController,
                    startDestination = startDestination,
                    modifier = Modifier.fillMaxSize(),
                    enterTransition = {
                        val targetRoute = targetState.destination.route
                        val initialRoute = initialState.destination.route
                        when {
                            reduceMotion -> EnterTransition.None
                            isTopLevelTabSwitch(initialRoute, targetRoute) -> {
                                fadeIn(animationSpec = effects)
                            }
                            isModalRoute(targetRoute) -> {
                                slideIntoContainer(
                                    towards = AnimatedContentTransitionScope.SlideDirection.Up,
                                    animationSpec = spatial,
                                ) + fadeIn(animationSpec = effects)
                            }
                            else -> {
                                slideIntoContainer(
                                    towards = AnimatedContentTransitionScope.SlideDirection.Start,
                                    animationSpec = spatial,
                                ) + fadeIn(animationSpec = effects)
                            }
                        }
                    },
                    exitTransition = {
                        val targetRoute = targetState.destination.route
                        val initialRoute = initialState.destination.route
                        when {
                            reduceMotion -> ExitTransition.None
                            isTopLevelTabSwitch(initialRoute, targetRoute) -> {
                                fadeOut(animationSpec = effects)
                            }
                            isModalRoute(initialRoute) -> {
                                slideOutOfContainer(
                                    towards = AnimatedContentTransitionScope.SlideDirection.Down,
                                    animationSpec = spatial,
                                ) + fadeOut(animationSpec = effects)
                            }
                            else -> {
                                slideOutOfContainer(
                                    towards = AnimatedContentTransitionScope.SlideDirection.Start,
                                    targetOffset = { fullWidth -> (fullWidth * 0.20f).toInt() },
                                    animationSpec = spatial,
                                ) + fadeOut(animationSpec = effects)
                            }
                        }
                    },
                    popEnterTransition = {
                        val initialRoute = initialState.destination.route
                        when {
                            reduceMotion -> EnterTransition.None
                            isModalRoute(initialRoute) -> {
                                fadeIn(animationSpec = effects)
                            }
                            else -> {
                                slideIntoContainer(
                                    towards = AnimatedContentTransitionScope.SlideDirection.End,
                                    initialOffset = { fullWidth -> -(fullWidth * 0.20f).toInt() },
                                    animationSpec = spatial,
                                ) + fadeIn(animationSpec = effects)
                            }
                        }
                    },
                    popExitTransition = {
                        val initialRoute = initialState.destination.route
                        when {
                            reduceMotion -> ExitTransition.None
                            isModalRoute(initialRoute) -> {
                                slideOutOfContainer(
                                    towards = AnimatedContentTransitionScope.SlideDirection.Down,
                                    animationSpec = spatial,
                                ) + fadeOut(animationSpec = effects)
                            }
                            else -> {
                                slideOutOfContainer(
                                    towards = AnimatedContentTransitionScope.SlideDirection.End,
                                    animationSpec = spatial,
                                ) + fadeOut(animationSpec = effects)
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
                            onVideoClick = { uri ->
                                navController.navigate(Routes.videoFeed(FeedConstants.THE_VIDS_FEED_URI, startPostUri = uri))
                            },
                            onPostClick = { uri -> navController.navigate(Routes.thread(uri)) },
                            onAuthorClick = { did -> navController.navigate(Routes.profile(did)) },
                            onFeedClick = { feedUri -> navController.navigate(Routes.feedDetail(feedUri)) },
                            onStarterPackClick = { uri -> navController.navigate(Routes.starterPack(uri)) },
                            onHashtagClick = openHashtagMenu,
                            onTopicClick = { topic -> navController.navigate(Routes.topic(topic)) },
                            onReplyToPost = { uri -> navController.navigate(Routes.composer(replyToUri = uri)) },
                            onQuotePost = { uri -> navController.navigate(Routes.composer(quoteUri = uri)) },
                        )
                    }
                    composable(Routes.SEARCH) {
                        SearchScreen(
                            onVideoClick = { uri ->
                                navController.navigate(Routes.videoFeed(FeedConstants.THE_VIDS_FEED_URI, startPostUri = uri))
                            },
                            onPostClick = { uri -> navController.navigate(Routes.thread(uri)) },
                            onAuthorClick = { did -> navController.navigate(Routes.profile(did)) },
                            onFeedClick = { feedUri -> navController.navigate(Routes.feedDetail(feedUri)) },
                            onStarterPackClick = { uri -> navController.navigate(Routes.starterPack(uri)) },
                            onHashtagClick = openHashtagMenu,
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
                            onOpenChatSettings = { navController.navigate(Routes.SETTINGS_CHAT) },
                            onOpenLabyrinthSettings = { navController.navigate(Routes.SETTINGS_LABYRINTH) },
                            onOpenDeviceManagement = { navController.navigate(Routes.DEVICE_MANAGEMENT) },
                            onSignInApprovingMember = { navController.navigate(Routes.ADD_ACCOUNT) },
                        )
                    }
                    composable(Routes.CHAT_REQUESTS) {
                        ChatRequestsScreen(
                            onBack = { navController.popBackStack() },
                            onConvoClick = { id ->
                                navController.navigate(Routes.bskyConversation(id))
                            },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToThread = { uri -> navController.navigate(Routes.thread(uri)) },
                            onNavigateToFeed = { uri -> navController.navigate(Routes.feedDetail(uri)) },
                            onNavigateToList = { uri -> navController.navigate(Routes.listDetail(uri)) },
                            onNavigateToStarterPack = { uri -> navController.navigate(Routes.starterPack(uri)) },
                        )
                    }

                    // Detail screens
                    composable(Routes.LOGIN) {
                        val ctx = LocalContext.current
                        val authEntryPoint =
                            remember(ctx) {
                                runCatching {
                                    EntryPointAccessors.fromApplication(
                                        ctx.applicationContext,
                                        CatbirdNavHostAuthEntryPoint::class.java,
                                    )
                                }.getOrNull()
                            }
                        val settingsRepo = remember(ctx, authEntryPoint) { authEntryPoint?.settingsRepository() ?: SettingsRepository(ctx) }
                        val coroutineScope = rememberCoroutineScope()
                        var resolvingLogin by remember { mutableStateOf(false) }
                        LoginScreen(
                            onLoginSuccess = {
                                if (resolvingLogin) return@LoginScreen
                                resolvingLogin = true
                                val resolveCurrentDid: () -> String? = {
                                    authEntryPoint?.accountManager()?.currentDid?.value
                                        ?: authEntryPoint?.sessionManager()?.getSession()?.did
                                }
                                val activeDid = resolveCurrentDid()
                                coroutineScope.launch {
                                    try {
                                        val target =
                                            resolvePostLoginDestination(
                                                activeDid = activeDid,
                                                settingsRepo = settingsRepo,
                                                followProgressGuideRepository = authEntryPoint?.followProgressGuideRepository(),
                                                profileRepository = authEntryPoint?.profileRepository(),
                                                currentActiveDid = resolveCurrentDid,
                                            ) ?: return@launch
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
                                                        !pendingPack.uri.isNullOrBlank() ->
                                                            Routes.starterPack(pendingPack.uri)
                                                        !pendingPack.shortCode.isNullOrBlank() ->
                                                            Routes.starterPackShort(pendingPack.shortCode)
                                                        else -> null
                                                    }
                                                packRoute?.let { navController.navigate(it) }
                                            }
                                        }
                                    } finally {
                                        resolvingLogin = false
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
                        val authEntryPoint =
                            remember(ctx) {
                                runCatching {
                                    EntryPointAccessors.fromApplication(
                                        ctx.applicationContext,
                                        CatbirdNavHostAuthEntryPoint::class.java,
                                    )
                                }.getOrNull()
                            }
                        val settingsRepo = remember(ctx, authEntryPoint) { authEntryPoint?.settingsRepository() ?: SettingsRepository(ctx) }
                        val coroutineScope = rememberCoroutineScope()
                        var resolvingAddAccount by remember { mutableStateOf(false) }
                        LoginScreen(
                            onLoginSuccess = {
                                if (resolvingAddAccount) return@LoginScreen
                                resolvingAddAccount = true
                                val resolveCurrentDid: () -> String? = {
                                    authEntryPoint?.accountManager()?.currentDid?.value
                                        ?: authEntryPoint?.sessionManager()?.getSession()?.did
                                }
                                val activeDid = resolveCurrentDid()
                                coroutineScope.launch {
                                    try {
                                        val target =
                                            resolvePostLoginDestination(
                                                activeDid = activeDid,
                                                settingsRepo = settingsRepo,
                                                followProgressGuideRepository = authEntryPoint?.followProgressGuideRepository(),
                                                profileRepository = authEntryPoint?.profileRepository(),
                                                currentActiveDid = resolveCurrentDid,
                                            ) ?: return@launch
                                        navController.navigate(target) {
                                            popUpTo(0) { inclusive = true }
                                            launchSingleTop = true
                                        }
                                    } finally {
                                        resolvingAddAccount = false
                                    }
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

                    val navigateBackToHome: () -> Unit = {
                        if (!navController.popBackStack(Routes.HOME, inclusive = false)) {
                            navController.navigate(Routes.HOME) {
                                popUpTo(navController.graph.startDestinationId) { inclusive = false }
                                launchSingleTop = true
                            }
                        }
                    }

                    composable(Routes.CIRCLES) {
                        CirclesScreen(
                            onBack = { navController.popBackStack() },
                            onBackToHome = navigateBackToHome,
                            onOpenCircle = { space -> navController.navigate(Routes.circleFeed(space)) },
                            onOpenEncryptedSetup = { navController.navigate(Routes.SETTINGS_LABYRINTH) },
                        )
                    }
                    composable(Routes.CIRCLE_FEED, arguments = listOf(navArgument("space") { type = NavType.StringType })) { entry ->
                        val space = requireNotNull(entry.arguments?.getString("space"))
                        CirclesScreen(
                            onBack = { navController.popBackStack() },
                            onBackToHome = navigateBackToHome,
                            onOpenThread = { uri -> navController.navigate(Routes.circleThread(space, uri)) },
                            onOpenEncryptedSetup = { navController.navigate(Routes.SETTINGS_LABYRINTH) },
                        )
                    }
                    composable(
                        Routes.CIRCLE_THREAD,
                        arguments =
                            listOf(
                                navArgument("space") { type = NavType.StringType },
                                navArgument("postUri") {
                                    type =
                                        NavType.StringType
                                },
                            ),
                    ) {
                        CirclesScreen(
                            onBack = { navController.popBackStack() },
                            onBackToHome = navigateBackToHome,
                            onOpenEncryptedSetup = { navController.navigate(Routes.SETTINGS_LABYRINTH) },
                        )
                    }

                    composable(Routes.INVITE_FRIENDS) {
                        InviteFriendsScreen(
                            onBack = { navController.popBackStack() },
                            onOpenProfile = { actor ->
                                navController.navigate(Routes.profile(actor)) {
                                    popUpTo(Routes.INVITE_FRIENDS) { inclusive = true }
                                }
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
                            onOpenBskyConversation = { convoId, pendingEmbedUri ->
                                navController.navigate(
                                    Routes.bskyConversation(convoId = convoId, pendingEmbedUri = pendingEmbedUri),
                                )
                            },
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
                            onNavigateToChat = { convoId -> navController.navigate(Routes.bskyConversation(convoId)) },
                            onInviteFriends = { navController.navigate(Routes.INVITE_FRIENDS) },
                            onReplyToPost = { uri ->
                                navController.navigate(Routes.composer(replyToUri = uri))
                            },
                            onQuotePost = { uri ->
                                navController.navigate(Routes.composer(quoteUri = uri))
                            },
                            onSearchPosts = { did -> navController.navigate(Routes.profileSearch(did)) },
                            onHashtagClick = openHashtagMenu,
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
                            onOpenDeviceManagement = {
                                navController.navigate(Routes.DEVICE_MANAGEMENT)
                            },
                            onNavigateToThread = { uri ->
                                navController.navigate(Routes.thread(uri))
                            },
                            onNavigateToProfile = { did ->
                                navController.navigate(Routes.profile(did))
                            },
                            onNavigateToConversation = { targetId ->
                                navController.navigate(Routes.conversationDetail(targetId))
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
                                navArgument("pendingText") {
                                    type = NavType.StringType
                                    nullable = true
                                    defaultValue = null
                                },
                            ),
                    ) { backStackEntry ->
                        val convoId = backStackEntry.arguments?.getString("convoId") ?: ""
                        val pendingEmbedUri = backStackEntry.arguments?.getString("pendingEmbedUri")
                        val pendingText = backStackEntry.arguments?.getString("pendingText")
                        BskyConversationScreen(
                            convoId = convoId,
                            pendingEmbedUri = pendingEmbedUri,
                            pendingText = pendingText,
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onNavigateToThread = { uri -> navController.navigate(Routes.thread(uri)) },
                            onNavigateToFeed = { uri -> navController.navigate(Routes.feedDetail(uri)) },
                            onNavigateToList = { uri -> navController.navigate(Routes.listDetail(uri)) },
                            onNavigateToStarterPack = { uri -> navController.navigate(Routes.starterPack(uri)) },
                        )
                    }

                    composable(
                        route = Routes.NEW_CONVERSATION_ROUTE,
                        arguments =
                            listOf(
                                navArgument("recipientDid") {
                                    type = NavType.StringType
                                    nullable = true
                                    defaultValue = null
                                },
                            ),
                    ) { entry ->
                        NewConversationScreen(
                            recipientDid = entry.arguments?.getString("recipientDid"),
                            onBack = { navController.popBackStack() },
                            onConversationCreated = { id ->
                                navController.navigate(Routes.conversationDetail(id)) {
                                    popUpTo(Routes.NEW_CONVERSATION_ROUTE) { inclusive = true }
                                }
                            },
                            onBlueskyConversationCreated = { id ->
                                navController.navigate(Routes.bskyConversation(id)) {
                                    popUpTo(Routes.NEW_CONVERSATION_ROUTE) { inclusive = true }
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
                                navArgument("outboxId") {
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
                        val outboxId =
                            backStackEntry.arguments?.getString("outboxId")?.let {
                                if (it == "{outboxId}" || it.isBlank()) {
                                    null
                                } else {
                                    runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it)
                                }
                            }

                        backStackEntry.arguments?.putString("replyToUri", replyToUri)
                        backStackEntry.arguments?.putString("quoteUri", quoteUri)
                        backStackEntry.arguments?.putString("mention", mention)
                        backStackEntry.arguments?.putString("initialText", initialText)
                        backStackEntry.arguments?.putString("sharedImageUris", sharedImageUris)
                        backStackEntry.arguments?.putString("sharedVideoUri", sharedVideoUri)
                        backStackEntry.arguments?.putString("outboxId", outboxId)

                        PostComposerScreen(
                            onClose = { navController.popBackStack() },
                            onPosted = { _ ->
                                navController.popBackStack()
                            },
                            replyToUri = replyToUri,
                            quoteUri = quoteUri,
                        )
                    }

                    (SettingsDestination.byRoute.keys + Routes.SETTINGS).forEach { route ->
                        composable(route) {
                            SettingsAdaptiveScaffold(
                                onBack = { navController.popBackStack() },
                                onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
                                onNavigateToList = { uri -> navController.navigate(Routes.listDetail(uri)) },
                                onNavigateToThread = { uri -> navController.navigate(Routes.thread(uri)) },
                                onAddAccount = { navController.navigate(Routes.ADD_ACCOUNT) { launchSingleTop = true } },
                                onSignedOut = {
                                    navController.navigate(Routes.LOGIN) { popUpTo(0) { inclusive = true } }
                                },
                                initialDestination = SettingsDestination.fromRoute(route),
                            )
                        }
                    }

                    composable(Routes.PROFILE_LABELER_LIKED_BY) {
                        LabelerLikedByScreen(
                            onBack = { navController.popBackStack() },
                            onNavigateToProfile = { did -> navController.navigate(Routes.profile(did)) },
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
                            onNewPost = { navController.navigate(Routes.composer()) },
                            onNavigateToRoute = navController::navigate,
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
                            onOpenCommunities = { navController.navigate(Routes.COMMUNITIES) },
                            onBack = { navController.popBackStack() },
                            onFeedClick = { feedUri ->
                                navController.navigate(Routes.feedDetail(feedUri))
                            },
                            onEditFeedsClick = {
                                navController.navigate(Routes.SAVED_FEEDS_EDITOR)
                            },
                        )
                    }

                    composable(Routes.COMMUNITIES) {
                        CommunityDiscoveryScreen(
                            onBack = { navController.popBackStack() },
                            onOpenProfile = { did -> navController.navigate(Routes.profile(did)) },
                            onOpenPost = { uri -> navController.navigate(Routes.thread(uri)) },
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
                    ) { entry ->
                        // Reuse Search's live list. A new request may already have a different ranking.
                        val searchEntry =
                            remember(entry) {
                                navController.previousBackStackEntry?.takeIf {
                                    entry.arguments?.getString("feedUri") == FeedConstants.THE_VIDS_FEED_URI &&
                                        it.destination.route in setOf(Routes.SEARCH, Routes.SEARCH_ROUTE)
                                }
                            }
                        VideoFeedScreen(
                            viewModel =
                                if (searchEntry != null) {
                                    hiltViewModel<TrendingVideosViewModel>(searchEntry)
                                } else {
                                    hiltViewModel<VideoFeedViewModel>()
                                },
                            onBack = { navController.popBackStack() },
                            onAuthorClick = { did -> navController.navigate(Routes.profile(did)) },
                            onPostClick = { uri -> navController.navigate(Routes.thread(uri)) },
                            onReplyClick = { uri -> navController.navigate(Routes.composer(replyToUri = uri)) },
                            onQuoteClick = { uri -> navController.navigate(Routes.composer(quoteUri = uri)) },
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
                            onHashtagClick = openHashtagMenu,
                            onComposeWithTag = { displayTag ->
                                navController.navigate(Routes.composer(initialText = HashtagUtils.composerInitialText(displayTag)))
                            },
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
                            onHashtagClick = openHashtagMenu,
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
