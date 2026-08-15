package blue.catbird.ui

import android.net.Uri
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.navigation.NavDestination
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import blue.catbird.services.deeplink.DeepLinkResolver
import blue.catbird.services.deeplink.DeepLinkResult
import blue.catbird.services.deeplink.NavigationDestination
import blue.catbird.ui.navigation.CatbirdNavigation
import blue.catbird.ui.navigation.TopLevelDestination
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Remembers and creates a [CatbirdAppState] instance.
 *
 * @param navController The navigation controller to use.
 * @param coroutineScope The coroutine scope for launching async operations.
 */
@Composable
fun rememberCatbirdAppState(
    navController: NavHostController = rememberNavController(),
    coroutineScope: CoroutineScope = rememberCoroutineScope()
): CatbirdAppState {
    return remember(navController, coroutineScope) {
        CatbirdAppState(navController, coroutineScope)
    }
}

/**
 * Central state holder for the Catbird app.
 *
 * Manages tab navigation, badge counts, deep-link resolution, and
 * back-stack state.  Wraps [NavHostController] to provide a cleaner API.
 *
 * @property navController The underlying navigation controller
 * @property coroutineScope Coroutine scope for async operations
 */
@Stable
class CatbirdAppState(
    val navController: NavHostController,
    private val coroutineScope: CoroutineScope
) {
    // -----------------------------------------------------------------------
    // Tab & destination tracking
    // -----------------------------------------------------------------------

    /** Current navigation destination. */
    val currentDestination: NavDestination?
        get() = navController.currentDestination

    /** Current route string. */
    val currentRoute: String?
        get() = currentDestination?.route

    /**
     * The currently-selected top-level tab, derived from the current route.
     * Returns `null` when on a screen that isn't a tab root (e.g. detail).
     */
    val currentTopLevelDestination: TopLevelDestination?
        get() {
            val route = currentRoute ?: return null
            return TopLevelDestination.entries.firstOrNull { it.rootRoute == route }
        }

    // -----------------------------------------------------------------------
    // Badge counts
    // -----------------------------------------------------------------------

    private val _unreadNotificationCount = MutableStateFlow(0)
    /** Unread notification count displayed as a badge. */
    val unreadNotificationCount: StateFlow<Int> = _unreadNotificationCount.asStateFlow()

    private val _unreadMessageCount = MutableStateFlow(0)
    /** Unread message count displayed as a badge. */
    val unreadMessageCount: StateFlow<Int> = _unreadMessageCount.asStateFlow()

    /** Update the notification badge count. */
    fun setUnreadNotificationCount(count: Int) {
        _unreadNotificationCount.value = count
    }

    /** Update the message badge count. */
    fun setUnreadMessageCount(count: Int) {
        _unreadMessageCount.value = count
    }

    // -----------------------------------------------------------------------
    // UI visibility helpers
    // -----------------------------------------------------------------------

    /**
     * Whether the bottom navigation bar should be visible.
     * Shown only on tab-root screens when authenticated.
     */
    val shouldShowBottomBar: Boolean
        get() {
            val route = currentRoute ?: return false
            return route in CatbirdNavigation.TAB_ROOT_ROUTES
        }

    /** Whether a back button should appear in the top bar. */
    val shouldShowBackButton: Boolean
        get() {
            val route = currentRoute
            return route != null &&
                route !in CatbirdNavigation.TAB_ROOT_ROUTES &&
                route != CatbirdNavigation.Authentication.route
        }

    /**
     * Whether the FAB should be visible on the current screen.
     * Shown on Home (new post) tab only — Chat tab manages its own FAB.
     */
    val shouldShowFab: Boolean
        get() = currentRoute == CatbirdNavigation.HomeFeed.route

    // -----------------------------------------------------------------------
    // Back-stack tracking
    // -----------------------------------------------------------------------

    private val _canNavigateBack = MutableStateFlow(false)
    val canNavigateBack: StateFlow<Boolean> = _canNavigateBack.asStateFlow()

    init {
        coroutineScope.launch {
            navController.currentBackStackEntryFlow.collect {
                _canNavigateBack.value = navController.previousBackStackEntry != null
            }
        }
    }

    // -----------------------------------------------------------------------
    // Tab navigation
    // -----------------------------------------------------------------------

    /**
     * Navigates to a top-level tab destination, restoring any saved state.
     * Follows the "single-top + save/restore state" pattern recommended by
     * the Navigation component.
     */
    fun navigateToTopLevelDestination(destination: TopLevelDestination) {
        navController.navigate(destination.rootRoute) {
            // Pop up to the start destination to avoid building up a large back stack
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    // -----------------------------------------------------------------------
    // Typed navigation helpers
    // -----------------------------------------------------------------------

    fun navigateToConversationList(clearBackStack: Boolean = false) {
        navController.navigate(CatbirdNavigation.ConversationList.route) {
            if (clearBackStack) {
                popUpTo(navController.graph.findStartDestination().id) {
                    inclusive = true
                }
            }
            launchSingleTop = true
        }
    }

    fun navigateToConversation(conversationId: String) {
        navController.navigate(CatbirdNavigation.ConversationDetail.createRoute(conversationId))
    }

    fun navigateToProfile(did: String? = null) {
        if (did != null) {
            navController.navigate(CatbirdNavigation.ProfileDetail.createRoute(did))
        } else {
            navigateToTopLevelDestination(TopLevelDestination.PROFILE)
        }
    }

    fun navigateToSettings() {
        navController.navigate(CatbirdNavigation.Settings.route)
    }

    fun navigateToNewConversation(recipientDid: String? = null) {
        navController.navigate(CatbirdNavigation.NewConversation.createRoute(recipientDid))
    }

    fun navigateToPostDetail(uri: String) {
        navController.navigate(CatbirdNavigation.PostDetail.createRoute(uri))
    }

    fun navigateToPostComposer() {
        navController.navigate(CatbirdNavigation.PostComposer.createRoute())
    }

    fun navigateToThreadView(uri: String) {
        navController.navigate(CatbirdNavigation.ThreadView.createRoute(uri))
    }

    fun navigateToAuthentication(clearBackStack: Boolean = true) {
        navController.navigate(CatbirdNavigation.Authentication.route) {
            if (clearBackStack) {
                popUpTo(0) { inclusive = true }
            }
            launchSingleTop = true
        }
    }

    fun navigateBack(): Boolean = navController.popBackStack()

    fun navigateBackTo(route: String, inclusive: Boolean = false): Boolean =
        navController.popBackStack(route, inclusive)

    fun resetToHome() {
        navController.navigate(CatbirdNavigation.HomeFeed.route) {
            popUpTo(0) { inclusive = true }
            launchSingleTop = true
        }
    }

    fun resetToAuthentication() {
        navController.navigate(CatbirdNavigation.Authentication.route) {
            popUpTo(0) { inclusive = true }
            launchSingleTop = true
        }
    }

    fun onBackPressed(): Boolean = when {
        currentRoute in CatbirdNavigation.TAB_ROOT_ROUTES ||
            currentRoute == CatbirdNavigation.Authentication.route -> false
        else -> navigateBack()
    }

    // -----------------------------------------------------------------------
    // Deep-link resolution
    // -----------------------------------------------------------------------

    private var _isReady = false
    private val _pendingDeepLinks = mutableListOf<Uri>()

    /**
     * Mark the app as ready to process deep links (auth is resolved,
     * nav graph is set up). Any queued links are replayed.
     */
    fun markReady() {
        _isReady = true
        val queued = _pendingDeepLinks.toList()
        _pendingDeepLinks.clear()
        queued.forEach { handleDeepLink(it) }
    }

    /**
     * Parses an incoming URI via [DeepLinkResolver] and navigates to the
     * appropriate screen.  If the app is still initializing the link is
     * queued and replayed once [markReady] is called.
     *
     * @return the [DeepLinkResult] produced by the resolver
     */
    fun handleDeepLink(uri: Uri): DeepLinkResult {
        val result = DeepLinkResolver.resolve(uri)

        if (!_isReady && result is DeepLinkResult.Navigate) {
            _pendingDeepLinks.add(uri)
            Log.d(TAG, "Queued deep link (app not ready): $uri")
            return result
        }

        when (result) {
            is DeepLinkResult.Navigate -> navigateToDestination(result.destination)
            is DeepLinkResult.OAuthCallback -> {
                // OAuth callbacks are handled by MainActivity directly
                Log.d(TAG, "OAuth callback received in handleDeepLink: $uri")
            }
            is DeepLinkResult.E2ECommand -> {
                Log.d(TAG, "E2E command: ${result.command} params=${result.params}")
            }
            is DeepLinkResult.Unknown -> {
                Log.w(TAG, "Unhandled deep link: $uri")
            }
        }
        return result
    }

    /**
     * Routes a resolved [NavigationDestination] to the appropriate
     * Compose Navigation call.
     */
    private fun navigateToDestination(destination: NavigationDestination) {
        when (destination) {
            is NavigationDestination.PostDetail ->
                navigateToPostDetail(destination.atUri)
            is NavigationDestination.ThreadView ->
                navigateToThreadView(destination.atUri)
            is NavigationDestination.ProfileDetail ->
                navigateToProfile(destination.handleOrDid)
            is NavigationDestination.ListFeed ->
                navController.navigate(CatbirdNavigation.ListFeed.createRoute(destination.atUri))
            is NavigationDestination.ListDetail ->
                navController.navigate(CatbirdNavigation.ListDetail.createRoute(destination.atUri))
            is NavigationDestination.HashtagView ->
                navController.navigate(CatbirdNavigation.HashtagView.createRoute(destination.tag))
            is NavigationDestination.SearchQuery ->
                navigateToTopLevelDestination(TopLevelDestination.SEARCH)
            is NavigationDestination.NotificationsTab ->
                navigateToTopLevelDestination(TopLevelDestination.NOTIFICATIONS)
            is NavigationDestination.ChatTab ->
                navigateToTopLevelDestination(TopLevelDestination.CHAT)
            is NavigationDestination.ConversationDetail ->
                navigateToConversation(destination.conversationId)
        }
    }

    companion object {
        private const val TAG = "CatbirdAppState"
    }
}

// ---------------------------------------------------------------------------
// Extension helpers
// ---------------------------------------------------------------------------

/** Checks whether the app is currently displaying a specific route. */
fun CatbirdAppState.isCurrentRoute(route: String): Boolean =
    navController.currentDestination?.route == route

/** Returns the current conversation ID when on a conversation detail screen. */
fun CatbirdAppState.getCurrentConversationId(): String? {
    val currentEntry = navController.currentBackStackEntry
    return if (currentEntry?.destination?.route == CatbirdNavigation.ConversationDetail.route) {
        currentEntry.arguments?.getString("conversationId")
    } else {
        null
    }
}
