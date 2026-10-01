package blue.catbird.ui

import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.window.core.layout.WindowHeightSizeClass
import androidx.window.core.layout.WindowSizeClass
import androidx.window.core.layout.WindowWidthSizeClass
import blue.catbird.navigation.CatbirdNavHost
import blue.catbird.navigation.Routes
import blue.catbird.navigation.SCROLL_TO_TOP_KEY
import blue.catbird.navigation.TopLevelDestination

/**
 * Calculates the adaptive navigation suite layout type based on window size class and device posture.
 *
 * - Compact width (< 600dp): [NavigationSuiteType.NavigationBar] (bottom navigation bar for phones in portrait)
 * - Medium width (600dp..839dp) OR tabletop posture OR landscape phone: [NavigationSuiteType.NavigationRail] (side rail)
 * - Expanded width (>= 840dp) on tablets (non-tabletop, non-landscape phone): [NavigationSuiteType.NavigationDrawer] (persistent navigation drawer)
 */
@Suppress("DEPRECATION")
fun calculateAdaptiveNavigationSuiteType(adaptiveInfo: WindowAdaptiveInfo): NavigationSuiteType {
    val windowSizeClass = adaptiveInfo.windowSizeClass
    val windowPosture = adaptiveInfo.windowPosture
    val isLandscapePhone = windowSizeClass.windowHeightSizeClass == WindowHeightSizeClass.COMPACT

    return when {
        windowSizeClass.windowWidthSizeClass == WindowWidthSizeClass.EXPANDED &&
            !windowPosture.isTabletop &&
            !isLandscapePhone -> NavigationSuiteType.NavigationDrawer
        windowSizeClass.windowWidthSizeClass == WindowWidthSizeClass.MEDIUM ||
            windowPosture.isTabletop ||
            isLandscapePhone -> NavigationSuiteType.NavigationRail
        else -> NavigationSuiteType.NavigationBar
    }
}

@Composable
fun CatbirdScaffold(
    navController: NavHostController = rememberNavController(),
    isAuthenticated: Boolean = false,
    unreadChatCount: Int = 0,
    unreadNotificationCount: Int = 0,
    notificationBadgeLabel: String = if (unreadNotificationCount > 0) unreadNotificationCount.toString() else "",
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

    val isFullScreenRoute = currentRoute == Routes.LOGIN ||
        currentRoute == Routes.ONBOARDING ||
        currentRoute == Routes.POST_COMPOSER ||
        currentRoute?.startsWith("post_composer") == true
    val showNavigationSuite = isAuthenticated && !isFullScreenRoute
    val adaptiveInfo = currentWindowAdaptiveInfo()
    val defaultLayoutType = calculateAdaptiveNavigationSuiteType(adaptiveInfo)
    val layoutType = if (showNavigationSuite) defaultLayoutType else NavigationSuiteType.None

    LaunchedEffect(isAuthenticated, currentRoute) {
        if (!isAuthenticated && currentRoute != null && currentRoute != Routes.LOGIN) {
            navController.navigate(Routes.LOGIN) {
                popUpTo(0) { inclusive = true }
                launchSingleTop = true
            }
        }
    }

    NavigationSuiteScaffold(
        layoutType = layoutType,
        navigationSuiteItems = {
            TopLevelDestination.entries.forEach { destination ->
                val selected = destination.route == currentTab

                item(
                    selected = selected,
                    onClick = {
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
                    icon = {
                        BadgedBox(
                            badge = {
                                when (destination) {
                                    TopLevelDestination.Chats -> {
                                        if (unreadChatCount > 0) {
                                            Badge { Text(if (unreadChatCount >= 100) "99+" else "$unreadChatCount") }
                                        }
                                    }
                                    TopLevelDestination.Notifications -> {
                                        if (notificationBadgeLabel.isNotBlank()) {
                                            Badge { Text(notificationBadgeLabel) }
                                        }
                                    }
                                    else -> {}
                                }
                            },
                        ) {
                            Icon(
                                imageVector = if (selected) destination.selectedIcon
                                else destination.unselectedIcon,
                                contentDescription = null,
                            )
                        }
                    },
                    label = {
                        Text(
                            text = destination.label,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    },
                )
            }
        },
    ) {
        val contentModifier = if (layoutType == NavigationSuiteType.NavigationBar) {
            Modifier.consumeWindowInsets(WindowInsets.navigationBars)
        } else {
            Modifier
        }
        CatbirdNavHost(
            navController = navController,
            isAuthenticated = isAuthenticated,
            modifier = contentModifier,
        )
    }
}
