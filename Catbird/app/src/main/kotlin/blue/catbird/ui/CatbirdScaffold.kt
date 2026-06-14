package blue.catbird.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import blue.catbird.navigation.CatbirdNavHost
import blue.catbird.navigation.Routes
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

    // Hide bottom bar on login screen
    val showBottomBar = currentRoute != Routes.LOGIN && isAuthenticated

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
            NavigationBar {
                TopLevelDestination.entries.forEach { destination ->
                    val selected = navBackStackEntry?.destination?.hierarchy
                        ?.any { it.route == destination.route } == true

                    val badgeCount = when (destination) {
                        TopLevelDestination.Chats -> unreadChatCount
                        TopLevelDestination.Notifications -> unreadNotificationCount
                        else -> 0
                    }

                    NavigationBarItem(
                        selected = selected,
                        onClick = {
                            if (currentRoute != destination.route) {
                                navController.navigate(destination.route) {
                                    popUpTo(navController.graph.startDestinationId) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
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
                                    contentDescription = destination.label,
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
            modifier = Modifier.padding(innerPadding),
        )
    }
}
