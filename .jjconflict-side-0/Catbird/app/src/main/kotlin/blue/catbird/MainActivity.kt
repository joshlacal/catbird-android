package blue.catbird

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.data.settings.ThemeMode
import blue.catbird.mls.MLSInitializer
import blue.catbird.navigation.DeepLinkHandler
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.CatbirdScaffold
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

/**
 * Main entry point for the Catbird Android application.
 *
 * Responsibilities:
 * - Edge-to-edge display and system bar configuration
 * - Deep link handling for `at://`, `https://bsky.app/`, and `blue.catbird://` URIs
 * - Share intent handling (ACTION_SEND / ACTION_SEND_MULTIPLE)
 * - OAuth callback handling (gateway authentication)
 * - Background MLS service initialization
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var authRepository: AuthRepository
    @Inject lateinit var mlsInitializer: MLSInitializer
    @Inject lateinit var settingsRepository: SettingsRepository
    @Inject lateinit var unreadNotificationsManager: blue.catbird.data.notifications.UnreadNotificationsManager
    @Inject lateinit var unreadCountsHolder: blue.catbird.data.chat.UnreadCountsHolder
    @Inject lateinit var accountManager: blue.catbird.data.auth.AccountManager

    private var navController: NavHostController? = null
    private var pendingDeepLink: DeepLinkHandler.DeepLinkResult? = null
    override fun onCreate(savedInstanceState: Bundle?) {
        // P0-5: install splash screen BEFORE super.onCreate so the system shows the
        // branded splash during cold start instead of a blank window.
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)

        // Hold the splash until the auth state resolves (anything other than Loading).
        // This avoids a flash of "logged-out" UI while AuthRepository hydrates.
        var keepSplash = true
        splashScreen.setKeepOnScreenCondition { keepSplash }
        lifecycleScope.launch {
            authRepository.authState
                .filter { it !is AuthState.Loading }
                .first()
            keepSplash = false
        }

        enableEdgeToEdge()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        // Notification channels and permission check
        blue.catbird.services.notifications.NotificationHelper.createNotificationChannels(this)
        val permissionLauncher = registerForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
        ) { isGranted ->
            if (isGranted) {
                blue.catbird.workers.BskyPushTokenSyncWorker.enqueueSync(this)
            }
        }
        lifecycleScope.launch {
            authRepository.authState.collect { authState ->
                if (authState is AuthState.Authenticated) {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU && !askedThisSession) {
                        if (androidx.core.content.ContextCompat.checkSelfPermission(
                                this@MainActivity,
                                android.Manifest.permission.POST_NOTIFICATIONS
                            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
                        ) {
                            askedThisSession = true
                            permissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                }
            }
        }


        lifecycle.addObserver(mlsInitializer)

        // Handle initial intent
        if (savedInstanceState == null) {
            handleIntent(intent)
        }

        setContent {
            val themeMode by settingsRepository.observeTheme()
                .collectAsStateWithLifecycle(initialValue = settingsRepository.themeMode)
            val textSize by settingsRepository.observeTextSize()
                .collectAsStateWithLifecycle(initialValue = settingsRepository.textSize)
            val darkTheme = when (themeMode) {
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
            }
            CatbirdTheme(darkTheme = darkTheme) {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(
                        density = baseDensity.density,
                        fontScale = baseDensity.fontScale * textSize.scale,
                    )
                ) {
                val controller = rememberNavController()
                val authState by authRepository.authState.collectAsStateWithLifecycle()
                val isAuthenticated = authState is AuthState.Authenticated
                val notificationBadgeLabel by unreadNotificationsManager.badgeLabel
                    .collectAsStateWithLifecycle(initialValue = "")
                val unreadChatCounts by unreadCountsHolder.counts
                    .collectAsStateWithLifecycle()
                val unreadChatCount = unreadChatCounts.accepted + unreadChatCounts.requests

                DisposableEffect(controller) {
                    navController = controller
                    onDispose { navController = null }
                }

                CatbirdScaffold(
                    navController = controller,
                    isAuthenticated = isAuthenticated,
                    unreadChatCount = unreadChatCount,
                    notificationBadgeLabel = notificationBadgeLabel,
                )
                // Process pending deep link once navController is ready
                pendingDeepLink?.let { result ->
                    result.route?.let { route ->
                        DeepLinkHandler.navigate(controller, route)
                    }
                    pendingDeepLink = null
                }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val result = DeepLinkHandler.parse(intent)

        // OAuth callback — handle immediately
        result.oauthCallbackUrl?.let { callbackUrl ->
            lifecycleScope.launch {
                try {
                    authRepository.completeGatewayLogin(callbackUrl)
                } catch (e: Exception) {
                    Timber.e(e, "OAuth callback failed")
                }
            }
            return
        }

        // Navigation deep link — route via navController
        if (result.route != null) {
            val controller = navController
            val requiredDid = result.requiredDid
            val currentDid = accountManager.currentDid.value

            if (requiredDid != null && requiredDid != currentDid) {
                lifecycleScope.launch {
                    try {
                        authRepository.switchAccount(requiredDid)
                    } catch (e: Exception) {
                        Timber.e(e, "Failed to switch account for notification deep link")
                    }
                    if (controller != null) {
                        DeepLinkHandler.navigate(controller, result.route)
                    } else {
                        pendingDeepLink = result
                    }
                }
            } else {
                if (controller != null) {
                    DeepLinkHandler.navigate(controller, result.route)
                } else {
                    // NavController not yet ready — defer
                    pendingDeepLink = result
                }
            }
        }
    }

    companion object {
        var askedThisSession = false
        private const val TAG = "MainActivity"
    }
}
