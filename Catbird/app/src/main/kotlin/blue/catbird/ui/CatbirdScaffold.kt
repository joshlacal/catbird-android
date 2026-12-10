package blue.catbird.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.window.core.layout.WindowSizeClass
import blue.catbird.R
import blue.catbird.data.settings.PendingStarterPackContext
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.feature.home.FeedPickerDrawerContent
import blue.catbird.feature.home.HomeViewModel
import blue.catbird.feature.shell.nux.NuxItem
import blue.catbird.feature.shell.nux.NuxManager
import blue.catbird.navigation.CatbirdNavHost
import blue.catbird.navigation.Routes
import blue.catbird.navigation.SCROLL_TO_TOP_KEY
import blue.catbird.navigation.TopLevelDestination
import blue.catbird.ui.components.NuxDialog
import blue.catbird.ui.lightbox.LightboxController
import blue.catbird.ui.lightbox.LocalLightboxController
import blue.catbird.ui.outbox.OutboxQueueSheet
import blue.catbird.ui.outbox.OutboxStatusBar
import blue.catbird.ui.outbox.OutboxStatusViewModel
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.launch

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface CatbirdScaffoldShellEntryPoint {
    fun settingsRepository(): SettingsRepository

    fun nuxManager(): NuxManager
}

/**
 * CompositionLocal providing access to the hoisted [DrawerState] for the feeds drawer.
 * Can be consumed by screens such as [blue.catbird.feature.home.FeedScreen] to open/close
 * the navigation drawer while ensuring the drawer and its scrim render over the
 * [NavigationSuiteScaffold]'s bottom navigation bar.
 */
val LocalFeedDrawerState = compositionLocalOf<DrawerState?> { null }

/**
 * CompositionLocal providing access to [HomeViewModel] if shared across the shell.
 */
val LocalHomeViewModel = compositionLocalOf<HomeViewModel?> { null }

/**
 * Calculates the adaptive navigation suite layout type based on window size class and device posture.
 *
 * - Compact width (< 600dp): [NavigationSuiteType.NavigationBar] (bottom navigation bar for phones in portrait)
 * - Medium width (600dp..839dp) OR tabletop posture OR landscape phone: [NavigationSuiteType.NavigationRail] (side rail)
 * - Expanded width (>= 840dp) on tablets (non-tabletop, non-landscape phone): [NavigationSuiteType.NavigationDrawer] (persistent navigation drawer)
 */
fun calculateAdaptiveNavigationSuiteType(adaptiveInfo: WindowAdaptiveInfo): NavigationSuiteType {
    val windowSizeClass = adaptiveInfo.windowSizeClass
    val windowPosture = adaptiveInfo.windowPosture
    val isLandscapePhone = !windowSizeClass.isHeightAtLeastBreakpoint(WindowSizeClass.HEIGHT_DP_MEDIUM_LOWER_BOUND)
    val isExpandedWidth = windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND)
    val isMediumWidth =
        !isExpandedWidth &&
            windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND)

    return when {
        isExpandedWidth &&
            !windowPosture.isTabletop &&
            !isLandscapePhone -> NavigationSuiteType.NavigationDrawer
        isMediumWidth ||
            windowPosture.isTabletop ||
            isLandscapePhone -> NavigationSuiteType.NavigationRail
        else -> NavigationSuiteType.NavigationBar
    }
}

/**
 * Determines whether a destination route or active overlay is full-screen,
 * requiring suppression of the navigation suite (bottom bar / rail).
 */
fun isFullScreenDestination(
    route: String?,
    isLightboxActive: Boolean = false,
): Boolean {
    if (isLightboxActive) return true
    val base = route?.substringBefore('?') ?: return false
    return base == Routes.LOGIN ||
        base == Routes.ADD_ACCOUNT ||
        base == Routes.ONBOARDING ||
        base == Routes.STARTER_PACK_LANDING.substringBefore('?') ||
        base.startsWith("starterpack/short/") ||
        base == Routes.POST_COMPOSER.substringBefore('?') ||
        base == Routes.VIDEO_FEED.substringBefore('?') ||
        base == Routes.STARTER_PACK_WIZARD.substringBefore('?') ||
        base == "image_viewer" ||
        base == "media_viewer"
}

/**
 * Calculates the effective [NavigationSuiteType], suppressing navigation items
 * when unauthenticated or in full-screen destinations (video feed, composer, lightbox).
 */
fun calculateEffectiveNavigationSuiteType(
    adaptiveInfo: WindowAdaptiveInfo,
    isAuthenticated: Boolean = true,
    route: String? = null,
    isLightboxActive: Boolean = false,
): NavigationSuiteType {
    if (!isAuthenticated || isFullScreenDestination(route, isLightboxActive)) {
        return NavigationSuiteType.None
    }
    return calculateAdaptiveNavigationSuiteType(adaptiveInfo)
}

/**
 * Overload for directly specifying whether the destination is full-screen.
 */
fun calculateEffectiveNavigationSuiteType(
    adaptiveInfo: WindowAdaptiveInfo,
    isFullScreenDestination: Boolean,
): NavigationSuiteType {
    if (isFullScreenDestination) {
        return NavigationSuiteType.None
    }
    return calculateAdaptiveNavigationSuiteType(adaptiveInfo)
}

@Composable
fun CatbirdScaffold(
    navController: NavHostController = rememberNavController(),
    isAuthenticated: Boolean = false,
    unreadChatCount: Int = 0,
    unreadNotificationCount: Int = 0,
    notificationBadgeLabel: String = if (unreadNotificationCount > 0) unreadNotificationCount.toString() else "",
    homeViewModel: HomeViewModel = hiltViewModel(),
    lightboxController: LightboxController = remember { LightboxController() },
    outboxStatusViewModel: OutboxStatusViewModel = hiltViewModel(),
) {
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    // Track the selected root independently so restored tab state remains stable
    // while destinations transition through the shared navigation graph.
    var currentTab by rememberSaveable { mutableStateOf(Routes.HOME) }
    LaunchedEffect(currentRoute) {
        when {
            currentRoute == Routes.HOME -> currentTab = Routes.HOME
            currentRoute == Routes.SEARCH || currentRoute?.startsWith("search") == true -> currentTab = Routes.SEARCH
            currentRoute == Routes.CHATS || currentRoute?.startsWith("chats") == true -> currentTab = Routes.CHATS
            currentRoute == Routes.NOTIFICATIONS || currentRoute?.startsWith("notifications") == true -> currentTab = Routes.NOTIFICATIONS
            currentRoute == Routes.MY_PROFILE || currentRoute == Routes.PROFILE -> currentTab = Routes.MY_PROFILE
            TopLevelDestination.entries.any { it.route == currentRoute } -> {
                currentTab = currentRoute ?: currentTab
            }
        }
    }

    val currentLightboxRequest by lightboxController.current.collectAsStateWithLifecycle()
    val isLightboxActive = currentLightboxRequest != null

    val adaptiveInfo = currentWindowAdaptiveInfo()
    val layoutType =
        calculateEffectiveNavigationSuiteType(
            adaptiveInfo = adaptiveInfo,
            isAuthenticated = isAuthenticated,
            route = currentRoute,
            isLightboxActive = isLightboxActive,
        )

    val appContext = LocalContext.current.applicationContext
    val shellEntryPoint =
        remember(appContext) {
            runCatching {
                EntryPointAccessors.fromApplication(
                    appContext,
                    CatbirdScaffoldShellEntryPoint::class.java,
                )
            }.getOrNull()
        }

    LaunchedEffect(isAuthenticated, currentRoute, navBackStackEntry) {
        val routeBase = currentRoute?.substringBefore('?')
        val isUnauthenticatedAllowed =
            routeBase == Routes.LOGIN ||
                routeBase == Routes.ADD_ACCOUNT ||
                routeBase == Routes.STARTER_PACK_LANDING.substringBefore('?')
        if (!isAuthenticated && currentRoute != null && !isUnauthenticatedAllowed) {
            if (currentRoute == Routes.STARTER_PACK) {
                val did = navBackStackEntry?.arguments?.getString("did").orEmpty()
                val rkey = navBackStackEntry?.arguments?.getString("rkey").orEmpty()
                val atUri =
                    when {
                        did.startsWith("at://") -> did
                        did.isNotBlank() && rkey.isNotBlank() -> "at://$did/app.bsky.graph.starterpack/$rkey"
                        else -> null
                    }
                if (atUri != null) {
                    shellEntryPoint?.settingsRepository()?.pendingStarterPack =
                        PendingStarterPackContext(uri = atUri)
                    navController.navigate(Routes.starterPackLanding(uri = atUri)) {
                        popUpTo(0) { inclusive = true }
                        launchSingleTop = true
                    }
                    return@LaunchedEffect
                }
            } else if (currentRoute == Routes.STARTER_PACK_SHORT) {
                val code = navBackStackEntry?.arguments?.getString("code").orEmpty()
                if (code.isNotBlank()) {
                    shellEntryPoint?.settingsRepository()?.pendingStarterPack =
                        PendingStarterPackContext(shortCode = code)
                    navController.navigate(Routes.starterPackLanding(shortCode = code)) {
                        popUpTo(0) { inclusive = true }
                        launchSingleTop = true
                    }
                    return@LaunchedEffect
                }
            }
            navController.navigate(Routes.LOGIN) {
                popUpTo(0) { inclusive = true }
                launchSingleTop = true
            }
        }
    }

    var nuxCheckedThisSession by rememberSaveable { mutableStateOf(false) }
    var activeNuxItem by remember { mutableStateOf<NuxItem?>(null) }
    LaunchedEffect(isAuthenticated, currentRoute) {
        if (isAuthenticated && currentRoute == Routes.HOME && !nuxCheckedThisSession) {
            val settingsRepo = shellEntryPoint?.settingsRepository()
            val nuxManager = shellEntryPoint?.nuxManager()
            if (settingsRepo != null && nuxManager != null && settingsRepo.onboardingCompleted) {
                nuxCheckedThisSession = true
                activeNuxItem = nuxManager.getNextEligibleNux()
            }
        }
    }

    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val gesturesEnabled = isAuthenticated && (currentRoute == Routes.HOME || drawerState.isOpen)

    val homeUiState by homeViewModel.uiState.collectAsStateWithLifecycle()
    val pinnedFeeds = homeUiState.pinnedFeeds
    val outboxUiState by outboxStatusViewModel.uiState.collectAsStateWithLifecycle()
    var showOutboxSheet by rememberSaveable { mutableStateOf(false) }

    CompositionLocalProvider(
        LocalFeedDrawerState provides drawerState,
        LocalHomeViewModel provides homeViewModel,
        LocalLightboxController provides lightboxController,
    ) {
        ModalNavigationDrawer(
            drawerState = drawerState,
            gesturesEnabled = gesturesEnabled,
            drawerContent = {
                if (isAuthenticated) {
                    ModalDrawerSheet(
                        drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        FeedPickerDrawerContent(
                            savedFeeds =
                                remember(pinnedFeeds, homeUiState.savedFeeds) {
                                    (pinnedFeeds + homeUiState.savedFeeds).mapNotNull { it.savedFeed }
                                },
                            currentFeedUri = pinnedFeeds.getOrNull(homeUiState.selectedIndex)?.uri,
                            pinnedFeedInfos = pinnedFeeds,
                            unpinnedFeedInfos = homeUiState.savedFeeds,
                            selectedPinnedIndex = homeUiState.selectedIndex,
                            onPinnedFeedInfoSelected = { index, _ ->
                                scope.launch { drawerState.close() }
                                homeViewModel.onPageSelected(index)
                                if (currentRoute != Routes.HOME) {
                                    navController.navigate(Routes.HOME) {
                                        popUpTo(navController.graph.startDestinationId) {
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                }
                            },
                            onUnpinnedFeedInfoSelected = { info ->
                                scope.launch { drawerState.close() }
                                when (info.descriptor) {
                                    is blue.catbird.domain.feed.FeedDescriptor.ListFeed -> {
                                        navController.navigate(Routes.listDetail(info.uri))
                                    }
                                    is blue.catbird.domain.feed.FeedDescriptor.Feedgen -> {
                                        navController.navigate(Routes.feedDetail(info.uri))
                                    }
                                    else -> {}
                                }
                            },
                            onTogglePin = { savedFeed ->
                                homeViewModel.togglePinFeed(savedFeed)
                            },
                            onManageFeeds = {
                                scope.launch { drawerState.close() }
                                navController.navigate(Routes.SAVED_FEEDS_EDITOR)
                            },
                            onDiscoverFeeds = {
                                scope.launch { drawerState.close() }
                                navController.navigate(Routes.FEED_DISCOVERY)
                            },
                            onNavigateToBookmarks = {
                                scope.launch { drawerState.close() }
                                navController.navigate(Routes.BOOKMARKS)
                            },
                            onNavigateToLists = {
                                scope.launch { drawerState.close() }
                                navController.navigate(Routes.LISTS)
                            },
                            onNavigateToProfile = {
                                scope.launch { drawerState.close() }
                                currentTab = Routes.MY_PROFILE
                                navController.navigate(Routes.MY_PROFILE) {
                                    popUpTo(navController.graph.startDestinationId) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            onNavigateToSettings = {
                                scope.launch { drawerState.close() }
                                navController.navigate(Routes.SETTINGS)
                            },
                        )
                    }
                }
            },
        ) {
            CatbirdDestinationScaffold(
                layoutType = layoutType,
                currentTab = currentTab,
                unreadChatCount = unreadChatCount,
                notificationBadgeLabel = notificationBadgeLabel,
                onSelect = { destination ->
                    when {
                        destination.route == currentTab ||
                            (destination == TopLevelDestination.Profile && currentRoute?.startsWith("profile") == true) -> {
                            val entryRoute = if (destination == TopLevelDestination.Profile) Routes.PROFILE else destination.route
                            runCatching {
                                navController.getBackStackEntry(entryRoute)
                            }.getOrNull()?.savedStateHandle?.let { handle ->
                                val current = handle.get<Int>(SCROLL_TO_TOP_KEY) ?: 0
                                handle[SCROLL_TO_TOP_KEY] = current + 1
                            } ?: runCatching {
                                navController.getBackStackEntry(destination.route)
                            }.getOrNull()?.savedStateHandle?.let { handle ->
                                val current = handle.get<Int>(SCROLL_TO_TOP_KEY) ?: 0
                                handle[SCROLL_TO_TOP_KEY] = current + 1
                            }
                        }
                        currentRoute != destination.route -> {
                            currentTab = destination.route
                            navController.navigate(destination.route) {
                                popUpTo(navController.graph.startDestinationId) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                    }
                },
            ) {
                val contentModifier =
                    if (layoutType == NavigationSuiteType.NavigationBar) {
                        Modifier.consumeWindowInsets(WindowInsets.navigationBars)
                    } else {
                        Modifier
                    }
                val showOutboxBar =
                    isAuthenticated &&
                        !isFullScreenDestination(currentRoute, isLightboxActive) &&
                        outboxUiState.shouldShowBar
                val navHostModifier =
                    if (showOutboxBar) {
                        contentModifier.consumeWindowInsets(WindowInsets.statusBars)
                    } else {
                        contentModifier
                    }
                Column(modifier = Modifier.fillMaxSize()) {
                    if (showOutboxBar) {
                        OutboxStatusBar(
                            uiState = outboxUiState,
                            onClick = { showOutboxSheet = true },
                        )
                    }
                    CatbirdNavHost(
                        navController = navController,
                        isAuthenticated = isAuthenticated,
                        modifier = navHostModifier.weight(1f),
                        lightboxController = lightboxController,
                    )
                }

                if (showOutboxSheet) {
                    OutboxQueueSheet(
                        uiState = outboxUiState,
                        onRetryAction = outboxStatusViewModel::retryAction,
                        onRemoveAction = outboxStatusViewModel::removeAction,
                        onRetryAll = outboxStatusViewModel::retryAllFailed,
                        onDismiss = { showOutboxSheet = false },
                    )
                }
            }
        }

        activeNuxItem?.let { nuxItem ->
            NuxDialog(
                item = nuxItem,
                onTryIt = {
                    shellEntryPoint?.nuxManager()?.markNuxCompleted(nuxItem)
                    activeNuxItem = null
                    when (nuxItem) {
                        NuxItem.BOOKMARKS -> navController.navigate(Routes.BOOKMARKS)
                        NuxItem.INVITE_FRIENDS -> navController.navigate(Routes.INVITE_FRIENDS)
                        NuxItem.GROUP_CHATS -> {
                            currentTab = Routes.CHATS
                            navController.navigate(Routes.CHATS) {
                                popUpTo(navController.graph.startDestinationId) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                    }
                },
                onDismiss = {
                    shellEntryPoint?.nuxManager()?.dismissNux(nuxItem)
                    activeNuxItem = null
                },
            )
        }
    }
}

@Composable
internal fun CatbirdDestinationScaffold(
    layoutType: NavigationSuiteType,
    currentTab: String,
    unreadChatCount: Int,
    notificationBadgeLabel: String,
    onSelect: (TopLevelDestination) -> Unit,
    content: @Composable () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val items =
        NavigationSuiteDefaults.itemColors(
            navigationBarItemColors =
                NavigationBarItemDefaults.colors(
                    indicatorColor = scheme.primary,
                    selectedIconColor = scheme.onPrimary,
                    selectedTextColor = scheme.onSurface,
                ),
            navigationRailItemColors =
                NavigationRailItemDefaults.colors(
                    indicatorColor = scheme.primary,
                    selectedIconColor = scheme.onPrimary,
                    selectedTextColor = scheme.onSurface,
                ),
            navigationDrawerItemColors =
                NavigationDrawerItemDefaults.colors(
                    selectedContainerColor = scheme.primary,
                    selectedIconColor = scheme.onPrimary,
                    selectedTextColor = scheme.onPrimary,
                ),
        )
    NavigationSuiteScaffold(
        layoutType = layoutType,
        navigationSuiteColors =
            NavigationSuiteDefaults.colors(
                navigationBarContainerColor = scheme.surfaceContainerLow,
                navigationRailContainerColor = scheme.surfaceContainerLow,
                navigationDrawerContainerColor = scheme.surfaceContainerLow,
            ),
        navigationSuiteItems = {
            TopLevelDestination.entries.forEach { destination ->
                val selected = destination.route == currentTab
                val count =
                    when (destination) {
                        TopLevelDestination.Chats ->
                            when {
                                unreadChatCount >= 100 -> "99+"
                                unreadChatCount > 0 -> unreadChatCount.toString()
                                else -> ""
                            }
                        TopLevelDestination.Notifications -> notificationBadgeLabel
                        else -> ""
                    }
                item(
                    selected = selected,
                    onClick = { onSelect(destination) },
                    colors = items,
                    icon = {
                        BadgedBox(badge = {
                            if (count.isNotBlank()) Badge { Text(count) }
                        }) {
                            Icon(
                                imageVector = if (selected) destination.selectedIcon else destination.unselectedIcon,
                                contentDescription = null,
                            )
                        }
                    },
                    label = {
                        val compactNotifications =
                            layoutType == NavigationSuiteType.NavigationBar &&
                                destination == TopLevelDestination.Notifications
                        val useShortLabel =
                            compactNotifications &&
                                (
                                    isNarrowWindow(LocalWindowInfo.current.containerSize.width, LocalDensity.current) ||
                                        LocalDensity.current.fontScale > 1.1f
                                )
                        val resolvedLabel = stringResource(destination.labelRes)
                        val shortAlertsLabel = stringResource(R.string.nav_alerts_short)
                        Text(
                            text = if (useShortLabel) shortAlertsLabel else resolvedLabel,
                            modifier =
                                if (useShortLabel) {
                                    Modifier.clearAndSetSemantics {
                                        text = AnnotatedString(resolvedLabel)
                                    }
                                } else {
                                    Modifier
                                },
                            style =
                                if (compactNotifications && !useShortLabel) {
                                    MaterialTheme.typography.labelSmall
                                } else {
                                    MaterialTheme.typography.labelMedium
                                },
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            }
        },
        content = content,
    )
}

/**
 * True when the app window (not the whole screen) is narrower than 360dp, e.g. a phone in
 * split-screen. An unmeasured (0) container counts as wide until the first layout.
 */
private fun isNarrowWindow(
    containerWidthPx: Int,
    density: Density,
): Boolean = containerWidthPx > 0 && with(density) { containerWidthPx.toDp() } < 360.dp
