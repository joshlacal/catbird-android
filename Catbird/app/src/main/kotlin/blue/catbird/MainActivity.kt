package blue.catbird

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.Density
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.settings.PendingStarterPackContext
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.data.settings.ThemeMode
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.e2e.DebugE2eCommandHandler
import blue.catbird.feature.chat.InviteLinkJoinDialog
import blue.catbird.mls.MLSInitializer
import blue.catbird.mls.MlsSdkManager
import blue.catbird.navigation.DeepLinkHandler
import blue.catbird.navigation.Routes
import blue.catbird.security.AppLockErrorUi
import blue.catbird.security.BiometricAuthManager
import blue.catbird.security.BiometricPromptHelper
import blue.catbird.security.isMissingCredentialErrorCode
import blue.catbird.security.mapBiometricAuthError
import blue.catbird.security.openDeviceSecuritySettings
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.AccountScopedShell
import blue.catbird.ui.CatbirdScaffold
import blue.catbird.ui.components.LocalHideVerificationBadges
import blue.catbird.ui.components.LocalRequestReauthentication
import blue.catbird.ui.components.SessionExpiredModalSheet
import blue.catbird.ui.security.AppLockMode
import blue.catbird.ui.security.AppLockOverlay
import blue.catbird.ui.video.pip.LocalVideoPipManager
import blue.catbird.ui.video.pip.PipVideoSurface
import blue.catbird.ui.video.pip.VideoPipManager
import blue.catbird.util.InAppBrowser
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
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
 * - Picture-in-Picture (PiP) lifecycle & remote control coordination
 * - Biometric App Lock & Process lifecycle management
 */
@AndroidEntryPoint
class MainActivity : AppCompatActivity() {
    @Inject lateinit var authRepository: AuthRepository

    @Inject lateinit var mlsInitializer: MLSInitializer

    @Inject lateinit var settingsRepository: SettingsRepository

    @Inject lateinit var preferencesRepository: PreferencesRepository

    @Inject lateinit var biometricAuthManager: BiometricAuthManager

    @Inject lateinit var unreadNotificationsManager: blue.catbird.data.notifications.UnreadNotificationsManager

    @Inject lateinit var unreadCountsHolder: blue.catbird.data.chat.UnreadCountsHolder

    @Inject lateinit var accountManager: blue.catbird.data.auth.AccountManager

    @Inject lateinit var videoPipManager: VideoPipManager

    @Inject lateinit var mlsSdkManager: MlsSdkManager

    @Inject lateinit var debugE2eCommandHandler: DebugE2eCommandHandler

    private var navController: NavHostController? = null
    private var pendingDeepLink by mutableStateOf<DeepLinkHandler.DeepLinkResult?>(null)
    private var pendingInviteLinkUrl by mutableStateOf<String?>(null)
    private var isActivityResumed by mutableStateOf(false)
    private var appLockError by mutableStateOf<AppLockErrorUi?>(null)
    private var isAuthenticatingAppLock by mutableStateOf(false)

    private val pipActionReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context?,
                intent: Intent?,
            ) {
                when (intent?.action) {
                    VideoPipManager.ACTION_PIP_PLAY_PAUSE -> {
                        videoPipManager.togglePlayPause()
                        updatePipParams()
                    }
                    VideoPipManager.ACTION_PIP_REWIND -> videoPipManager.seekBy(-10_000L)
                    VideoPipManager.ACTION_PIP_FORWARD -> videoPipManager.seekBy(10_000L)
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        // P0-5: install splash screen BEFORE super.onCreate so the system shows the
        // branded splash during cold start instead of a blank window.
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)

        if (BuildConfig.DEBUG && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }

        // Process lifecycle observer for app lock
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    biometricAuthManager.onAppForegrounded()
                    if (biometricAuthManager.isAppLocked.value) {
                        triggerBiometricPrompt()
                    }
                }

                override fun onStop(owner: LifecycleOwner) {
                    biometricAuthManager.onAppBackgrounded()
                }
            },
        )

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

        // Feature 11: Configure display cutout mode to shortEdges on API 28+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes =
                window.attributes.apply {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
        }

        val initialDark =
            when (settingsRepository.themeMode) {
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
                ThemeMode.SYSTEM -> (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            }
        enableEdgeToEdge(
            statusBarStyle =
                SystemBarStyle.auto(
                    Color.TRANSPARENT,
                    Color.TRANSPARENT,
                ) { initialDark },
            navigationBarStyle =
                SystemBarStyle.auto(
                    Color.TRANSPARENT,
                    Color.TRANSPARENT,
                ) { initialDark },
        )
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val permissionLauncher =
            registerForActivityResult(
                androidx.activity.result.contract.ActivityResultContracts
                    .RequestPermission(),
            ) { isGranted ->
                if (isGranted) {
                    blue.catbird.workers.BskyPushTokenSyncWorker
                        .enqueueSync(this)
                }
            }
        lifecycleScope.launch {
            authRepository.authState.collect { authState ->
                if (authState is AuthState.Authenticated) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !askedThisSession) {
                        if (ContextCompat.checkSelfPermission(
                                this@MainActivity,
                                android.Manifest.permission.POST_NOTIFICATIONS,
                            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
                        ) {
                            askedThisSession = true
                            permissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                }
            }
        }

        // Register PiP action broadcast receiver
        val filter =
            IntentFilter().apply {
                addAction(VideoPipManager.ACTION_PIP_PLAY_PAUSE)
                addAction(VideoPipManager.ACTION_PIP_REWIND)
                addAction(VideoPipManager.ACTION_PIP_FORWARD)
            }
        ContextCompat.registerReceiver(
            this,
            pipActionReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        // Observe active playback to update auto-enter and PiP controls
        lifecycleScope.launch {
            videoPipManager.isPlaying.collect {
                updatePipParams()
            }
        }

        lifecycle.addObserver(mlsInitializer)

        // Handle initial intent (deferred until onResume evaluates app-lock and auth state)
        if (savedInstanceState == null) {
            handleIntent(intent)
        }

        setContent {
            val themeMode by settingsRepository
                .observeTheme()
                .collectAsStateWithLifecycle(initialValue = settingsRepository.themeMode)
            val textSize by settingsRepository
                .observeTextSize()
                .collectAsStateWithLifecycle(initialValue = settingsRepository.textSize)
            val darkThemeStyle by settingsRepository
                .observeDarkThemeStyle()
                .collectAsStateWithLifecycle(initialValue = settingsRepository.darkThemeStyle)
            val accentChoice by settingsRepository
                .observeAccentColor()
                .collectAsStateWithLifecycle(initialValue = settingsRepository.accentColor)
            val fontFamily by settingsRepository
                .observeFontFamily()
                .collectAsStateWithLifecycle(initialValue = settingsRepository.fontFamily)

            val darkTheme =
                when (themeMode) {
                    ThemeMode.LIGHT -> false
                    ThemeMode.DARK -> true
                    ThemeMode.SYSTEM -> isSystemInDarkTheme()
                }
            val darkModeVariant =
                when (darkThemeStyle) {
                    blue.catbird.data.settings.DarkThemeStyle.DIM -> blue.catbird.theme.DarkThemeMode.Dim
                    blue.catbird.data.settings.DarkThemeStyle.DARK -> blue.catbird.theme.DarkThemeMode.TrueBlack
                }
            val isDynamicColor = accentChoice is blue.catbird.data.settings.AccentChoice.Dynamic
            val accentColor =
                when (val choice = accentChoice) {
                    is blue.catbird.data.settings.AccentChoice.Dynamic -> blue.catbird.theme.AccentColor.Catbird
                    is blue.catbird.data.settings.AccentChoice.Brand ->
                        blue.catbird.theme.AccentColor
                            .fromTokenKey(choice.tokenKey)
                }

            // Feature 11: Dynamically synchronize system bar styles with theme changes
            DisposableEffect(darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle =
                        SystemBarStyle.auto(
                            Color.TRANSPARENT,
                            Color.TRANSPARENT,
                        ) { darkTheme },
                    navigationBarStyle =
                        SystemBarStyle.auto(
                            Color.TRANSPARENT,
                            Color.TRANSPARENT,
                        ) { darkTheme },
                )
                onDispose {}
            }

            val isAppLocked by biometricAuthManager.isAppLocked.collectAsStateWithLifecycle()
            val appLockPausedNotice by biometricAuthManager.appLockPausedNotice.collectAsStateWithLifecycle()

            LaunchedEffect(appLockPausedNotice) {
                if (appLockPausedNotice) {
                    Toast
                        .makeText(
                            this@MainActivity,
                            getString(R.string.misc_app_lock_paused_screen_lock_removed),
                            Toast.LENGTH_LONG,
                        ).show()
                    biometricAuthManager.consumeAppLockPausedNotice()
                }
            }

            CatbirdTheme(
                darkTheme = darkTheme,
                darkThemeMode = darkModeVariant,
                accentColor = accentColor,
                dynamicColor = isDynamicColor,
                useEditorialTypography = fontFamily == blue.catbird.data.settings.AppFontFamily.THEME,
            ) {
                val baseDensity = LocalDensity.current
                val hideVerificationBadges by
                    remember(preferencesRepository) {
                        preferencesRepository.preferences
                            .map { it.verificationHideBadges }
                            .distinctUntilChanged()
                    }.collectAsStateWithLifecycle(initialValue = false)
                CompositionLocalProvider(
                    LocalDensity provides
                        Density(
                            density = baseDensity.density,
                            fontScale = baseDensity.fontScale * textSize.scale,
                        ),
                    LocalVideoPipManager provides videoPipManager,
                    LocalRequestReauthentication provides { authRepository.requestReauthentication() },
                    LocalHideVerificationBadges provides hideVerificationBadges,
                ) {
                    val authState by authRepository.authState.collectAsStateWithLifecycle()
                    val sessionExpired by authRepository.sessionExpired.collectAsStateWithLifecycle()
                    val isAuthenticated = authState is AuthState.Authenticated
                    val activeDid = (authState as? AuthState.Authenticated)?.did
                    val notificationBadgeLabel by unreadNotificationsManager.badgeLabel
                        .collectAsStateWithLifecycle(initialValue = "")
                    val unreadChatCounts by unreadCountsHolder.counts
                        .collectAsStateWithLifecycle()
                    val unreadChatCount = unreadChatCounts.accepted + unreadChatCounts.requests

                    // Switching accounts rebuilds this whole subtree: a new NavHostController
                    // (fresh tab back stacks, landing on Home) and fresh screen ViewModels,
                    // so nothing from the previous account stays on screen.
                    AccountScopedShell(activeDid = activeDid) {
                        val controller = rememberNavController()

                        DisposableEffect(controller) {
                            navController = controller
                            onDispose { if (navController === controller) navController = null }
                        }

                        Box(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .semantics { testTagsAsResourceId = true },
                        ) {
                            CatbirdScaffold(
                                navController = controller,
                                isAuthenticated = isAuthenticated,
                                unreadChatCount = unreadChatCount,
                                notificationBadgeLabel = notificationBadgeLabel,
                            )

                            PipVideoSurface(videoPipManager)

                            if (isAppLocked) {
                                AppLockOverlay(
                                    onUnlockClick = { triggerBiometricPrompt() },
                                    mode = AppLockMode.FULL_APP,
                                    errorMessage = appLockError?.message,
                                    showDeviceSettingsAction = appLockError?.showDeviceSettingsAction == true,
                                    onOpenDeviceSettings = { openDeviceSecuritySettings(this@MainActivity) },
                                    isAuthenticating = isAuthenticatingAppLock,
                                )
                            } else if (isAuthenticated && sessionExpired != null) {
                                val reauthScope = rememberCoroutineScope()
                                var isLaunchingReauth by remember(sessionExpired) { mutableStateOf(false) }
                                var reauthErrorMessage by remember(sessionExpired) { mutableStateOf<String?>(null) }
                                SessionExpiredModalSheet(
                                    isSubmitting = isLaunchingReauth,
                                    errorMessage = reauthErrorMessage,
                                    onSignInAgain = {
                                        if (isLaunchingReauth) return@SessionExpiredModalSheet
                                        isLaunchingReauth = true
                                        reauthErrorMessage = null
                                        reauthScope.launch {
                                            try {
                                                val authUrl = authRepository.beginReauthGatewayLogin()
                                                InAppBrowser.openUrl(this@MainActivity, authUrl, useInApp = true)
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (e: Exception) {
                                                Timber.w(e, "Failed to start in-app re-authentication")
                                                reauthErrorMessage =
                                                    UiErrorMapper
                                                        .map(
                                                            throwable = e,
                                                            fallbackMessage = "Couldn't open sign-in right now. Please try again.",
                                                        ).message
                                            } finally {
                                                isLaunchingReauth = false
                                            }
                                        }
                                    },
                                    onSwitchAccount = {
                                        authRepository.dismissSessionExpiredPrompt()
                                        controller.navigate(Routes.ADD_ACCOUNT)
                                    },
                                    onDismiss = {
                                        authRepository.dismissSessionExpiredPrompt()
                                    },
                                )
                            } else if (isAuthenticated && pendingInviteLinkUrl != null) {
                                InviteLinkJoinDialog(
                                    rawInviteUrl = requireNotNull(pendingInviteLinkUrl),
                                    mlsSdkManager = mlsSdkManager,
                                    onDismiss = { pendingInviteLinkUrl = null },
                                    onOpenConversation = { convoId ->
                                        pendingInviteLinkUrl = null
                                        DeepLinkHandler.navigate(controller, Routes.conversationDetail(convoId))
                                    },
                                    onOpenEncryptedSetup = {
                                        pendingInviteLinkUrl = null
                                        DeepLinkHandler.navigate(controller, Routes.SETTINGS_LABYRINTH)
                                    },
                                )
                            }
                        }

                        // An account switch tears this shell down. Declared after the scaffold so it is
                        // disposed before the NavHost releases its feed player: stop the borrowed PiP player and close PiP.
                        DisposableEffect(Unit) {
                            onDispose {
                                if (!isChangingConfigurations) videoPipManager.onAccountShellDisposed(this@MainActivity)
                            }
                        }

                        // Process pending deep link once navController is ready, auth resolves, resumed, and unlocked
                        LaunchedEffect(controller, authState, isAppLocked, isActivityResumed, pendingDeepLink) {
                            tryExecutePendingDeepLink()
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        biometricAuthManager.onAppForegrounded()
        isActivityResumed = true
        videoPipManager.onActivityResumed()
        if (biometricAuthManager.isAppLocked.value) {
            triggerBiometricPrompt()
        } else {
            tryExecutePendingDeepLink()
        }
    }

    override fun onPause() {
        isActivityResumed = false
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        videoPipManager.onActivityStopped()
        biometricAuthManager.onAppBackgrounded()
    }

    private fun triggerBiometricPrompt() {
        if (isAuthenticatingAppLock) return
        if (biometricAuthManager.recoverIfCredentialsUnavailable()) {
            appLockError = null
            tryExecutePendingDeepLink()
            return
        }
        isAuthenticatingAppLock = true
        appLockError = null
        lifecycleScope.launch {
            try {
                val result =
                    BiometricPromptHelper.authenticate(
                        activity = this@MainActivity,
                        title = getString(R.string.misc_catbird_is_locked),
                        subtitle = getString(R.string.misc_unlock_using_your_biometric_or_device),
                    )
                when (result) {
                    BiometricPromptHelper.AuthResult.Success -> {
                        appLockError = null
                        biometricAuthManager.unlockApp()
                        tryExecutePendingDeepLink()
                    }

                    BiometricPromptHelper.AuthResult.Cancelled -> Unit

                    BiometricPromptHelper.AuthResult.Failed -> {
                        appLockError =
                            AppLockErrorUi(
                                message = getString(R.string.misc_biometric_auth_failed),
                                showDeviceSettingsAction = false,
                            )
                    }

                    is BiometricPromptHelper.AuthResult.Error -> {
                        val recovered =
                            isMissingCredentialErrorCode(result.errorCode) &&
                                biometricAuthManager.recoverIfCredentialsUnavailable()
                        if (recovered) {
                            appLockError = null
                            tryExecutePendingDeepLink()
                        } else {
                            appLockError = mapBiometricAuthError(this@MainActivity, result.errorCode, result.errString)
                        }
                    }
                }
            } finally {
                isAuthenticatingAppLock = false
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
        when {
            BuildConfig.DEBUG && result.debugE2eUri != null ->
                debugE2eCommandHandler.handle(result.debugE2eUri)

            result.oauthPermissionCallbackUrl != null -> {
                lifecycleScope.launch {
                    authRepository
                        .completeGatewayScopeUpgrade(result.oauthPermissionCallbackUrl)
                        .onFailure { e -> Timber.e(e, "Gateway permission upgrade callback failed") }
                }
            }

            result.circleAppViewCallbackUri != null ->
                authRepository.completeCircleAppViewCallback(result.circleAppViewCallbackUri)

            result.oauthCallbackUrl != null -> {
                lifecycleScope.launch {
                    try {
                        authRepository.completeGatewayLogin(result.oauthCallbackUrl)
                    } catch (e: Exception) {
                        Timber.e(e, "OAuth callback failed")
                    }
                }
            }

            result.inviteLinkUrl != null ->
                pendingInviteLinkUrl = result.inviteLinkUrl

            result.route != null -> {
                // Navigation deep link — always stage in pendingDeepLink and only execute
                // immediately if the activity is already resumed (on warm start, onNewIntent
                // arrives before onResume evaluates the app-lock grace period).
                pendingDeepLink = result
                if (isActivityResumed) {
                    tryExecutePendingDeepLink()
                }
            }
        }
    }

    private fun tryExecutePendingDeepLink() {
        val result = pendingDeepLink ?: return
        val route =
            result.route ?: run {
                pendingDeepLink = null
                return
            }
        val controller = navController ?: return
        val currentAuthState = authRepository.authState.value
        if (!canExecuteDeepLinkNavigation(
                authState = currentAuthState,
                isAppLocked = biometricAuthManager.isAppLocked.value,
                isResumed = isActivityResumed,
                route = route,
                requiredDid = result.requiredDid,
            )
        ) {
            return
        }
        pendingDeepLink = null

        if (currentAuthState !is AuthState.Authenticated) {
            val resolved = resolveUnauthenticatedStarterPackRoute(route) ?: return
            resolved.pendingContext?.let { context ->
                settingsRepository.pendingStarterPack = context
            }
            DeepLinkHandler.navigate(controller, resolved.landingRoute)
            return
        }

        val requiredDid = result.requiredDid
        val currentDid = accountManager.currentDid.value
        if (requiredDid != null && requiredDid != currentDid) {
            lifecycleScope.launch {
                if (!canExecuteDeepLinkNavigation(
                        authState = authRepository.authState.value,
                        isAppLocked = biometricAuthManager.isAppLocked.value,
                        isResumed = isActivityResumed,
                    )
                ) {
                    pendingDeepLink = result
                    return@launch
                }
                val switched =
                    try {
                        authRepository.switchAccount(requiredDid).isSuccess
                    } catch (e: Exception) {
                        Timber.e(e, "Failed to switch account for notification deep link")
                        false
                    }
                if (!switched) {
                    Timber.w("Skipping notification navigation because account switch to %s failed", requiredDid)
                    return@launch
                }
                if (!canExecuteDeepLinkNavigation(
                        authState = authRepository.authState.value,
                        isAppLocked = biometricAuthManager.isAppLocked.value,
                        isResumed = isActivityResumed,
                    )
                ) {
                    pendingDeepLink = result.copy(requiredDid = null)
                    return@launch
                }
                val activeController = navController
                if (activeController != null) {
                    DeepLinkHandler.navigate(activeController, route)
                } else {
                    pendingDeepLink = result.copy(requiredDid = null)
                }
            }
        } else {
            DeepLinkHandler.navigate(controller, route)
        }
    }

    private fun updatePipParams() {
        if (videoPipManager.isPipSupported && videoPipManager.activePlayer != null) {
            try {
                val params = videoPipManager.buildPipParams(this)
                setPictureInPictureParams(params)
            } catch (e: Exception) {
                Timber.e(e, "Failed to update PictureInPictureParams")
            }
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // For Android 8.0 - 11 (API 26-30) fallback auto-enter
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            if (videoPipManager.isPlaying.value && videoPipManager.activePlayer != null) {
                videoPipManager.enterPip(this)
            }
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        videoPipManager.onPipModeChanged(isInPictureInPictureMode)
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            unregisterReceiver(pipActionReceiver)
        } catch (_: Exception) {
        }
    }

    companion object {
        var askedThisSession = false
        private const val TAG = "MainActivity"

        internal data class UnauthenticatedStarterPackTarget(
            val landingRoute: String,
            val pendingContext: PendingStarterPackContext? = null,
        )

        internal fun canExecuteDeepLinkNavigation(
            authState: AuthState,
            isAppLocked: Boolean,
            isResumed: Boolean = true,
            route: String? = null,
            requiredDid: String? = null,
        ): Boolean {
            if (isAppLocked || !isResumed) return false
            if (authState is AuthState.Authenticated) return true
            if (authState is AuthState.Unauthenticated && requiredDid == null && route != null) {
                return resolveUnauthenticatedStarterPackRoute(route) != null
            }
            return false
        }

        internal fun resolveUnauthenticatedStarterPackRoute(rawRoute: String): UnauthenticatedStarterPackTarget? {
            val trimmed = rawRoute.trim()
            if (trimmed.isEmpty() || trimmed.contains('#') || trimmed.contains('\\')) return null

            val base = trimmed.substringBefore('?')
            val query = trimmed.substringAfter('?', "")
            val landingBase = Routes.STARTER_PACK_LANDING.substringBefore('?')

            if (base == landingBase) {
                return UnauthenticatedStarterPackTarget(landingRoute = trimmed)
            }

            val parts = base.split('/')
            if (parts.size != 3 || parts[0] != "starterpack") return null

            if (parts[1] == "short") {
                if (query.isNotEmpty()) return null
                val rawCode = parts[2]
                if (rawCode.isBlank() || rawCode == "." || rawCode == "..") return null
                val code = Routes.decodeRouteParam(rawCode).trim()
                if (code.isEmpty() || code == "." || code == ".." || code.contains('/')) return null
                return UnauthenticatedStarterPackTarget(
                    landingRoute = Routes.starterPackLanding(shortCode = code),
                    pendingContext = PendingStarterPackContext(shortCode = code),
                )
            }

            if (parts[1] == "wizard") return null
            if (query.isNotEmpty() && query != "new=true" && query != "new=false") return null

            val rawDid = parts[1]
            val rawRkey = parts[2]
            if (rawDid.isBlank() || rawRkey.isBlank() || rawDid == "." || rawDid == ".." || rawRkey == "." || rawRkey == "..") {
                return null
            }
            val did = Routes.decodeRouteParam(rawDid).trim()
            val rkey = Routes.decodeRouteParam(rawRkey).trim()
            if (did.isEmpty() ||
                rkey.isEmpty() ||
                did == "." ||
                did == ".." ||
                rkey == "." ||
                rkey == ".." ||
                did.contains('/') ||
                rkey.contains('/')
            ) {
                return null
            }
            val atUri = "at://$did/app.bsky.graph.starterpack/$rkey"
            return UnauthenticatedStarterPackTarget(
                landingRoute = Routes.starterPackLanding(uri = atUri),
                pendingContext = PendingStarterPackContext(uri = atUri),
            )
        }
    }
}
