package blue.catbird.ui

import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.Text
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
import blue.catbird.navigation.CatbirdNavHost
import blue.catbird.navigation.Routes
import blue.catbird.navigation.SCROLL_TO_TOP_KEY
import blue.catbird.navigation.TopLevelDestination

@Composable
fun CatbirdScaffold(
    navController: NavHostController = rememberNavController(),
    isAuthenticated: Boolean = false,
    unreadChatCount: Int = 0,
    unreadNotificationCount: Int = 0,
) {
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    // Track the selected root independently so restored tab state remains stable
    // while destinations transition through the shared navigation graph.
    var currentTab by rememberSaveable { mutableStateOf(Routes.HOME) }
    LaunchedEffect(currentRoute) {
        if (TopLevelDestination.entries.any { it.route == currentRoute }) {
            currentTab = currentRoute ?: currentTab
        }
    }

    // The global navigation belongs only to the four tab roots. Detail,
    // composer, settings, and conversation flows reclaim the full footer.
    val showBottomBar = isAuthenticated &&
        TopLevelDestination.entries.any { destination -> destination.route == currentRoute }

    LaunchedEffect(isAuthenticated, currentRoute) {
        if (!isAuthenticated && currentRoute != null && currentRoute != Routes.LOGIN) {
            navController.navigate(Routes.LOGIN) {
                popUpTo(0) { inclusive = true }
                launchSingleTop = true
            }
        }
    }

    Scaffold(
        bottomBar = {
            if (showBottomBar) {
                ShortNavigationBar(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    TopLevelDestination.entries.forEach { destination ->
                        val selected = destination.route == currentTab

                        val badgeCount = when (destination) {
                            TopLevelDestination.Chats -> unreadChatCount
                            TopLevelDestination.Notifications -> unreadNotificationCount
                            else -> 0
                        }

                        ShortNavigationBarItem(
                            selected = selected,
                            onClick = {
                                when {
                                    // Re-tap at a tab root to preserve the
                                    // established scroll-to-top behavior.
                                    destination.route == currentTab -> {
                                        if (destination == TopLevelDestination.Home) {
                                            runCatching {
                                                navController.getBackStackEntry(Routes.HOME)
                                            }.getOrNull()?.savedStateHandle?.let { handle ->
                                                val current = handle.get<Int>(SCROLL_TO_TOP_KEY) ?: 0
                                                handle[SCROLL_TO_TOP_KEY] = current + 1
                                            }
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
                                        if (badgeCount > 0) {
                                            Badge { Text("$badgeCount") }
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
                }
            }
        },
    ) { innerPadding ->
        CatbirdNavHost(
            navController = navController,
            isAuthenticated = isAuthenticated,
            modifier = Modifier
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding),
        )
    }
}
