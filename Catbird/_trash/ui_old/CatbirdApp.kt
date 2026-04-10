package blue.catbird.ui

import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldDefaults
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.currentBackStackEntryAsState
import blue.catbird.data.auth.AuthState
import blue.catbird.ui.auth.AuthViewModel
import blue.catbird.ui.components.CatbirdFloatingActionButton
import blue.catbird.ui.navigation.CatbirdNavHost
import blue.catbird.ui.navigation.CatbirdNavigation
import blue.catbird.ui.navigation.TopLevelDestination
import blue.catbird.ui.theme.CatbirdTheme

/**
 * Root composable for the Catbird app.
 *
 * Sets up the Material 3 theme, bottom navigation bar, scaffold with FAB,
 * auth-state routing, and the main navigation host.
 *
 * @param modifier Optional modifier for the root composable
 * @param appState The app state that manages navigation and global state
 */
@Composable
fun CatbirdApp(
    modifier: Modifier = Modifier,
    appState: CatbirdAppState = rememberCatbirdAppState()
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val canNavigateBack = appState.canNavigateBack.collectAsState(initial = false)
    val adaptiveInfo = currentWindowAdaptiveInfo(supportLargeAndXLargeWidth = true)

    val authViewModel: AuthViewModel = hiltViewModel()
    val authState by authViewModel.authState.collectAsStateWithLifecycle()

    // Re-read the current back-stack entry so Compose recomposes when the
    // destination changes (drives bottom-bar / FAB visibility).
    val navBackStackEntry by appState.navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    // Badge counts
    val unreadNotifications by appState.unreadNotificationCount.collectAsStateWithLifecycle()
    val unreadMessages by appState.unreadMessageCount.collectAsStateWithLifecycle()
    val showNavigationSuite = currentRoute in CatbirdNavigation.TAB_ROOT_ROUTES

    // Navigate based on auth state
    LaunchedEffect(authState) {
        when (authState) {
            is AuthState.Unauthenticated, is AuthState.AuthenticationFailed -> {
                appState.navController.navigate(CatbirdNavigation.Authentication.route) {
                    popUpTo(0) { inclusive = true }
                    launchSingleTop = true
                }
            }
            is AuthState.Authenticated -> {
                val cur = appState.navController.currentDestination?.route
                if (cur == CatbirdNavigation.Authentication.route || cur == null) {
                    appState.navController.navigate(CatbirdNavigation.START_DESTINATION) {
                        popUpTo(0) { inclusive = true }
                        launchSingleTop = true
                    }
                }
            }
            else -> {} // Loading, OAuthLoginRequired handled by LoginScreen
        }
    }

    CatbirdTheme {
        ApplySensitiveWindowProtection(currentRoute)
        ConfigureSystemBars()

        BackHandler(enabled = canNavigateBack.value) {
            appState.onBackPressed()
        }

        if (showNavigationSuite) {
            NavigationSuiteScaffold(
                modifier = modifier.fillMaxSize(),
                layoutType = NavigationSuiteScaffoldDefaults.navigationSuiteType(adaptiveInfo),
                navigationSuiteColors = NavigationSuiteDefaults.colors(
                    navigationBarContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    navigationRailContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    navigationDrawerContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
                containerColor = MaterialTheme.colorScheme.background,
                contentColor = MaterialTheme.colorScheme.onBackground,
                navigationSuiteItems = {
                    TopLevelDestination.entries.forEach { destination ->
                        val badgeCount = when (destination) {
                            TopLevelDestination.NOTIFICATIONS -> unreadNotifications
                            TopLevelDestination.CHAT -> unreadMessages
                            else -> 0
                        }

                        item(
                            selected = currentRoute == destination.rootRoute,
                            onClick = { appState.navigateToTopLevelDestination(destination) },
                            icon = {
                                BadgedBox(
                                    badge = {
                                        if (badgeCount > 0) {
                                            Badge { Text(text = "$badgeCount") }
                                        }
                                    }
                                ) {
                                    Icon(
                                        imageVector = if (currentRoute == destination.rootRoute) {
                                            destination.selectedIcon
                                        } else {
                                            destination.unselectedIcon
                                        },
                                        contentDescription = destination.label,
                                    )
                                }
                            },
                            label = { Text(text = destination.label) },
                        )
                    }
                },
            ) {
                CatbirdAppContent(
                    appState = appState,
                    snackbarHostState = snackbarHostState,
                    currentRoute = currentRoute,
                )
            }
        } else {
            CatbirdAppContent(
                modifier = modifier.fillMaxSize(),
                appState = appState,
                snackbarHostState = snackbarHostState,
                currentRoute = currentRoute,
            )
        }
    }
}

@Composable
private fun ApplySensitiveWindowProtection(currentRoute: String?) {
    val view = LocalView.current

    SideEffect {
        val window = (view.context as? androidx.activity.ComponentActivity)?.window ?: return@SideEffect
        if (CatbirdNavigation.requiresSecureWindow(currentRoute)) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}

// ---------------------------------------------------------------------------
// Bottom Navigation Bar
// ---------------------------------------------------------------------------

/**
 * Material 3 bottom navigation bar with 5 tabs and badge support.
 */
@Composable
private fun CatbirdAppContent(
    appState: CatbirdAppState,
    snackbarHostState: SnackbarHostState,
    currentRoute: String?,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.windowInsetsPadding(WindowInsets.systemBars)
            )
        },
        floatingActionButton = {
            if (currentRoute == CatbirdNavigation.HomeFeed.route) {
                CatbirdFloatingActionButton(
                    onClick = { appState.navigateToPostComposer() },
                    icon = Icons.Default.Edit,
                    contentDescription = "New Post",
                )
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) { innerPadding ->
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            color = MaterialTheme.colorScheme.background,
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                CatbirdNavHost(
                    navController = appState.navController,
                    appState = appState,
                    modifier = Modifier.fillMaxSize(),
                    startDestination = CatbirdNavigation.Authentication.route,
                )
            }
        }
    }
}

@Composable
private fun ConfigureSystemBars() {
    val view = LocalView.current
    val darkIcons = !isSystemInDarkTheme()

    SideEffect {
        val window = (view.context as? androidx.activity.ComponentActivity)?.window ?: return@SideEffect
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val insetsController = WindowCompat.getInsetsController(window, view)
        insetsController.isAppearanceLightStatusBars = darkIcons
        insetsController.isAppearanceLightNavigationBars = darkIcons
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
    }
}
