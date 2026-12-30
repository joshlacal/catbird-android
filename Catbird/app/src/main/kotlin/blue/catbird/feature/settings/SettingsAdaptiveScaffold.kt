package blue.catbird.feature.settings

import android.os.Parcelable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.layout.PaneAdaptedValue
import androidx.compose.material3.adaptive.layout.ThreePaneScaffoldDestinationItem
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth
import androidx.compose.material3.adaptive.navigation.rememberListDetailPaneScaffoldNavigator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.feature.composer.interactionsettings.PostInteractionDefaultsScreen
import blue.catbird.feature.moderation.ModerationListsScreen
import blue.catbird.feature.moderation.VerificationSettingsScreen
import blue.catbird.feature.moderation.inbox.ModerationInboxScreen
import blue.catbird.feature.settings.prefs.FollowingFeedPrefsScreen
import blue.catbird.feature.settings.prefs.InterestsSettingsScreen
import blue.catbird.feature.settings.prefs.ThreadPrefsScreen
import blue.catbird.feature.settings.privacy.ActivityPrivacyScreen
import blue.catbird.feature.settings.privacy.PrivacySecurityScreen
import blue.catbird.feature.settings.repobrowser.RepositoryBrowserScreen
import blue.catbird.feature.smartfilters.SmartFiltersScreen
import blue.catbird.navigation.Routes
import blue.catbird.ui.adaptive.CatbirdListDetailScaffold
import blue.catbird.ui.components.CatbirdEmptyState
import blue.catbird.ui.delight.BirdMood
import blue.catbird.ui.delight.BirdRole
import blue.catbird.ui.delight.CatbirdBirdCompanion
import kotlinx.coroutines.launch
import kotlinx.parcelize.IgnoredOnParcel
import kotlinx.parcelize.Parcelize

/**
 * Parcelable destination keys for all settings panes.
 */
@Parcelize
sealed interface SettingsDestination : Parcelable {
    val route: String

    /**
     * True for sub-routes opened from inside another settings detail screen (e.g., Moderation -> Muted Accounts).
     * Used by [SettingsAdaptiveScaffold] to keep the detail back button visible when stacked in dual-pane mode.
     */
    val isNested: Boolean
        get() = false

    @Parcelize
    data object Account : SettingsDestination {
        @IgnoredOnParcel
        override val route: String = Routes.SETTINGS_ACCOUNT
    }

    @Parcelize
    data object RepositoryBrowser : SettingsDestination {
        @IgnoredOnParcel
        override val route: String = Routes.REPOSITORY_BROWSER

        @IgnoredOnParcel
        override val isNested: Boolean = true
    }

    @Parcelize
    data object Privacy : SettingsDestination {
        @IgnoredOnParcel
        override val route: String = Routes.SETTINGS_PRIVACY
    }

    @Parcelize
    data object PrivacyActivity : SettingsDestination {
        @IgnoredOnParcel
        override val route: String = Routes.SETTINGS_PRIVACY_ACTIVITY

        @IgnoredOnParcel
        override val isNested: Boolean = true
    }

    @Parcelize
    data object Moderation : SettingsDestination {
        @IgnoredOnParcel
        override val route: String = Routes.SETTINGS_MODERATION
    }

    @Parcelize
    data object ModerationInbox : SettingsDestination {
        @IgnoredOnParcel
        override val route: String = Routes.MODERATION_INBOX

        @IgnoredOnParcel
        override val isNested: Boolean = true
    }

    @Parcelize
    data object ModerationMuted : SettingsDestination {
        @IgnoredOnParcel
        override val route: String = Routes.MODERATION_MUTED

        @IgnoredOnParcel
        override val isNested: Boolean = true
    }

    @Parcelize
    data object ModerationBlocked : SettingsDestination {
        @IgnoredOnParcel
        override val route: String = Routes.MODERATION_BLOCKED

        @IgnoredOnParcel
        override val isNested: Boolean = true
    }

    @Parcelize
    data object ModerationLists : SettingsDestination {
        @IgnoredOnParcel
        override val route: String = Routes.MODERATION_LISTS

        @IgnoredOnParcel
        override val isNested: Boolean = true
    }

    @Parcelize
    data object ModerationInteraction : SettingsDestination {
        @IgnoredOnParcel
        override val route: String = Routes.MODERATION_INTERACTION_SETTINGS

        @IgnoredOnParcel
        override val isNested: Boolean = true
    }

    @Parcelize
    data object ModerationVerification : SettingsDestination {
        @IgnoredOnParcel
        override val route: String = Routes.MODERATION_VERIFICATION_SETTINGS

        @IgnoredOnParcel
        override val isNested: Boolean = true
    }

    @Parcelize
    data object Notifications : SettingsDestination {
        @IgnoredOnParcel
        override val route: String = Routes.SETTINGS_NOTIFICATIONS
    }

    @Parcelize
    data object NotificationsActivity : SettingsDestination {
        @IgnoredOnParcel
        override val route: String = Routes.SETTINGS_NOTIFICATIONS_ACTIVITY

        @IgnoredOnParcel
        override val isNested: Boolean = true
    }

    @Parcelize
    data object SmartFilters : SettingsDestination {
        @IgnoredOnParcel
        override val route: String = Routes.SMART_FILTERS

        @IgnoredOnParcel
        override val isNested: Boolean = true
    }

    @Parcelize
    data object ContentMedia : SettingsDestination {
        @IgnoredOnParcel
        override val route: String = Routes.SETTINGS_CONTENT
    }

    @Parcelize
    data object ExternalMedia : SettingsDestination {
        @IgnoredOnParcel
        override val route: String = Routes.SETTINGS_EXTERNAL_MEDIA

        @IgnoredOnParcel
        override val isNested: Boolean = true
    }

    @Parcelize
    data object FollowingFeedPrefs : SettingsDestination {
        @IgnoredOnParcel
        override val route: String = Routes.SETTINGS_FOLLOWING_FEED_PREFS

        @IgnoredOnParcel
        override val isNested: Boolean = true
    }

    @Parcelize
    data object ThreadPrefs : SettingsDestination {
        @IgnoredOnParcel
        override val route: String = Routes.SETTINGS_THREAD_PREFS

        @IgnoredOnParcel
        override val isNested: Boolean = true
    }

    @Parcelize
    data object Interests : SettingsDestination {
        @IgnoredOnParcel
        override val route: String = Routes.SETTINGS_INTERESTS

        @IgnoredOnParcel
        override val isNested: Boolean = true
    }

    @Parcelize
    data object Appearance : SettingsDestination {
        @IgnoredOnParcel
        override val route: String = Routes.SETTINGS_APPEARANCE
    }

    @Parcelize
    data object Accessibility : SettingsDestination {
        @IgnoredOnParcel
        override val route: String = Routes.SETTINGS_ACCESSIBILITY
    }

    @Parcelize
    data object Languages : SettingsDestination {
        @IgnoredOnParcel
        override val route: String = Routes.SETTINGS_LANGUAGES
    }

    @Parcelize
    data object AppIcon : SettingsDestination {
        @IgnoredOnParcel
        override val route: String = Routes.SETTINGS_APP_ICON
    }

    @Parcelize
    data object AutomationLabel : SettingsDestination {
        @IgnoredOnParcel
        override val route: String = Routes.SETTINGS_AUTOMATION_LABEL
    }

    @Parcelize
    data object BetaFeatures : SettingsDestination {
        @IgnoredOnParcel
        override val route: String = Routes.SETTINGS_BETA_FEATURES
    }

    @Parcelize
    data object Chat : SettingsDestination {
        @IgnoredOnParcel
        override val route: String = Routes.SETTINGS_CHAT
    }

    @Parcelize
    data object Labyrinth : SettingsDestination {
        @IgnoredOnParcel
        override val route: String = Routes.SETTINGS_LABYRINTH

        @IgnoredOnParcel
        override val isNested: Boolean = true
    }

    @Parcelize
    data object Devices : SettingsDestination {
        @IgnoredOnParcel
        override val route: String = Routes.DEVICE_MANAGEMENT
    }

    @Parcelize
    data object About : SettingsDestination {
        @IgnoredOnParcel
        override val route: String = Routes.SETTINGS_ABOUT
    }

    companion object {
        internal val byRoute: Map<String, SettingsDestination> by lazy {
            val destinations =
                listOf(
                    Account,
                    RepositoryBrowser,
                    Privacy,
                    PrivacyActivity,
                    Moderation,
                    ModerationInbox,
                    ModerationMuted,
                    ModerationBlocked,
                    ModerationLists,
                    ModerationInteraction,
                    ModerationVerification,
                    Notifications,
                    NotificationsActivity,
                    ContentMedia,
                    SmartFilters,
                    ExternalMedia,
                    Interests,
                    FollowingFeedPrefs,
                    ThreadPrefs,
                    Appearance,
                    Accessibility,
                    Languages,
                    AppIcon,
                    AutomationLabel,
                    BetaFeatures,
                    Chat,
                    Labyrinth,
                    Devices,
                    About,
                )
            destinations.associateBy { it.route } + (Routes.MODERATION to Moderation)
        }

        fun fromRoute(route: String): SettingsDestination? = byRoute[route]
    }
}

/**
 * Resolves the active settings destination for [SettingsAdaptiveScaffold].
 * When neither navigator destination nor initial destination is present, returns null
 * to show the empty placeholder.
 */
fun calculateSettingsActiveDestination(
    navigatorDestination: SettingsDestination?,
    initialDestination: SettingsDestination?,
): SettingsDestination? = navigatorDestination ?: initialDestination

/**
 * Adaptive Master-Detail Scaffold for Settings.
 *
 * - Compact screens (phones): List pane displays settings sections. Tapping a section navigates to the Detail pane.
 * - Medium / Expanded screens (tablets & foldables): List and Detail panes display side-by-side.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun SettingsAdaptiveScaffold(
    onBack: () -> Unit,
    onNavigateToProfile: (String) -> Unit = {},
    onNavigateToList: (String) -> Unit = {},
    onNavigateToThread: (String) -> Unit = {},
    onAddAccount: () -> Unit = {},
    onSignedOut: () -> Unit = {},
    initialDestination: SettingsDestination? = null,
    modifier: Modifier = Modifier,
) {
    val coroutineScope = rememberCoroutineScope()
    val initialHistory =
        remember(initialDestination) {
            if (initialDestination != null) {
                listOf(
                    ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.List),
                    ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.Detail, initialDestination),
                )
            } else {
                listOf(ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.List))
            }
        }
    val adaptiveInfo = currentWindowAdaptiveInfo()
    val directive = calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(adaptiveInfo)
    val navigator =
        rememberListDetailPaneScaffoldNavigator<SettingsDestination>(
            scaffoldDirective = directive,
            initialDestinationHistory = initialHistory,
        )

    LaunchedEffect(initialDestination) {
        if (initialDestination != null && navigator.currentDestination?.contentKey != initialDestination) {
            navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, initialDestination)
        }
    }

    val isDetailExpanded = navigator.scaffoldValue[ListDetailPaneScaffoldRole.Detail] == PaneAdaptedValue.Expanded
    val isListExpanded = navigator.scaffoldValue[ListDetailPaneScaffoldRole.List] == PaneAdaptedValue.Expanded
    val isDualPane = isDetailExpanded && isListExpanded
    val isSinglePane = !isDualPane

    // Detail back navigation handler
    val onDetailBack: () -> Unit = {
        if (navigator.canNavigateBack()) {
            coroutineScope.launch { navigator.navigateBack() }
        } else if (isSinglePane) {
            onBack()
        }
    }

    val currentActiveDestination =
        calculateSettingsActiveDestination(
            navigatorDestination = navigator.currentDestination?.contentKey,
            initialDestination = initialDestination,
        )

    val isNestedDetail = currentActiveDestination?.isNested == true && navigator.canNavigateBack()

    CatbirdListDetailScaffold(
        navigator = navigator,
        isNestedDetail = isNestedDetail,
        modifier =
            modifier
                .fillMaxSize()
                .testTag("settings_adaptive_scaffold"),
        listPane = {
            AnimatedPane(modifier = Modifier.fillMaxSize()) {
                SettingsHomeScreen(
                    onBack = onBack,
                    onNavigate = { route ->
                        val destination = SettingsDestination.fromRoute(route)
                        if (destination != null) {
                            coroutineScope.launch {
                                navigator.navigateTo(
                                    pane = ListDetailPaneScaffoldRole.Detail,
                                    contentKey = destination,
                                )
                            }
                        }
                    },
                    onAddAccount = onAddAccount,
                    onSignedOut = onSignedOut,
                    selectedRoute = currentActiveDestination?.route,
                )
            }
        },
        detailPane = { showDetailBackButton ->
            AnimatedPane(modifier = Modifier.fillMaxSize()) {
                when (currentActiveDestination) {
                    SettingsDestination.Account -> {
                        AccountSettingsScreen(
                            onBack = onDetailBack,
                            onSignedOut = onSignedOut,
                            onBrowseRepository = {
                                coroutineScope.launch {
                                    navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, SettingsDestination.RepositoryBrowser)
                                }
                            },
                            showBackButton = showDetailBackButton,
                        )
                    }
                    SettingsDestination.RepositoryBrowser ->
                        RepositoryBrowserScreen(
                            onBack = onDetailBack,
                            showBackButton = showDetailBackButton,
                        )
                    SettingsDestination.Privacy -> {
                        PrivacySecurityScreen(
                            onBack = onDetailBack,
                            onNavigateToActivityPrivacy = {
                                coroutineScope.launch {
                                    navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, SettingsDestination.PrivacyActivity)
                                }
                            },
                            showBackButton = showDetailBackButton,
                        )
                    }
                    SettingsDestination.PrivacyActivity -> {
                        ActivityPrivacyScreen(
                            onBack = onDetailBack,
                            showBackButton = showDetailBackButton,
                        )
                    }
                    SettingsDestination.Moderation -> {
                        ModerationHomeScreen(
                            onNavigateBack = onDetailBack,
                            onNavigateToModerationInbox = {
                                coroutineScope.launch {
                                    navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, SettingsDestination.ModerationInbox)
                                }
                            },
                            onNavigateToInteractionSettings = {
                                coroutineScope.launch {
                                    navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, SettingsDestination.ModerationInteraction)
                                }
                            },
                            onNavigateToModLists = {
                                coroutineScope.launch {
                                    navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, SettingsDestination.ModerationLists)
                                }
                            },
                            onNavigateToMutedAccounts = {
                                coroutineScope.launch {
                                    navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, SettingsDestination.ModerationMuted)
                                }
                            },
                            onNavigateToBlockedAccounts = {
                                coroutineScope.launch {
                                    navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, SettingsDestination.ModerationBlocked)
                                }
                            },
                            onNavigateToVerificationSettings = {
                                coroutineScope.launch {
                                    navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, SettingsDestination.ModerationVerification)
                                }
                            },
                            onNavigateToLabeler = onNavigateToProfile,
                            showBackButton = showDetailBackButton,
                        )
                    }
                    SettingsDestination.ModerationInbox -> {
                        ModerationInboxScreen(
                            onNavigateBack = onDetailBack,
                            onNavigateToProfile = onNavigateToProfile,
                            onNavigateToThread = onNavigateToThread,
                            showBackButton = showDetailBackButton,
                        )
                    }
                    SettingsDestination.ModerationMuted -> {
                        MutedAccountsScreen(
                            onBack = onDetailBack,
                            onNavigateToProfile = onNavigateToProfile,
                            showBackButton = showDetailBackButton,
                        )
                    }
                    SettingsDestination.ModerationBlocked -> {
                        BlockedAccountsScreen(
                            onBack = onDetailBack,
                            onNavigateToProfile = onNavigateToProfile,
                            showBackButton = showDetailBackButton,
                        )
                    }
                    SettingsDestination.ModerationLists -> {
                        ModerationListsScreen(
                            onBack = onDetailBack,
                            onNavigateToList = onNavigateToList,
                            showBackButton = showDetailBackButton,
                        )
                    }
                    SettingsDestination.ModerationInteraction -> {
                        PostInteractionDefaultsScreen(
                            onNavigateBack = onDetailBack,
                            showBackButton = showDetailBackButton,
                        )
                    }
                    SettingsDestination.ModerationVerification -> {
                        VerificationSettingsScreen(
                            onBack = onDetailBack,
                            showBackButton = showDetailBackButton,
                        )
                    }
                    SettingsDestination.Notifications -> {
                        NotificationSettingsScreen(
                            onBack = onDetailBack,
                            onNavigateToActivitySettings = {
                                coroutineScope.launch {
                                    navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, SettingsDestination.NotificationsActivity)
                                }
                            },
                            showBackButton = showDetailBackButton,
                        )
                    }
                    SettingsDestination.NotificationsActivity -> {
                        ActivityNotificationSettingsScreen(
                            onBack = onDetailBack,
                            onProfileClick = onNavigateToProfile,
                            showBackButton = showDetailBackButton,
                        )
                    }
                    SettingsDestination.SmartFilters ->
                        SmartFiltersScreen(
                            onBack = onDetailBack,
                            showBackButton = showDetailBackButton,
                        )
                    SettingsDestination.ContentMedia -> {
                        ContentMediaSettingsScreen(
                            onBack = onDetailBack,
                            onExternalMediaClick = {
                                coroutineScope.launch {
                                    navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, SettingsDestination.ExternalMedia)
                                }
                            },
                            onInterestsClick = {
                                coroutineScope.launch {
                                    navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, SettingsDestination.Interests)
                                }
                            },
                            onSmartFiltersClick = {
                                coroutineScope.launch {
                                    navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, SettingsDestination.SmartFilters)
                                }
                            },
                            onFollowingFeedPrefsClick = {
                                coroutineScope.launch {
                                    navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, SettingsDestination.FollowingFeedPrefs)
                                }
                            },
                            onThreadPrefsClick = {
                                coroutineScope.launch {
                                    navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, SettingsDestination.ThreadPrefs)
                                }
                            },
                            showBackButton = showDetailBackButton,
                        )
                    }
                    SettingsDestination.ExternalMedia -> {
                        ExternalMediaSettingsScreen(
                            onBack = onDetailBack,
                            showBackButton = showDetailBackButton,
                        )
                    }
                    SettingsDestination.FollowingFeedPrefs -> {
                        FollowingFeedPrefsScreen(
                            onBack = onDetailBack,
                            showBackButton = showDetailBackButton,
                        )
                    }
                    SettingsDestination.ThreadPrefs -> {
                        ThreadPrefsScreen(
                            onBack = onDetailBack,
                            showBackButton = showDetailBackButton,
                        )
                    }
                    SettingsDestination.Interests -> {
                        InterestsSettingsScreen(
                            onBack = onDetailBack,
                            showBackButton = showDetailBackButton,
                        )
                    }
                    SettingsDestination.Appearance -> {
                        AppearanceSettingsScreen(
                            onBack = onDetailBack,
                            showBackButton = showDetailBackButton,
                        )
                    }
                    SettingsDestination.Accessibility -> {
                        AccessibilitySettingsScreen(
                            onBack = onDetailBack,
                            showBackButton = showDetailBackButton,
                        )
                    }
                    SettingsDestination.Languages -> {
                        LanguageSettingsScreen(
                            onBack = onDetailBack,
                            showBackButton = showDetailBackButton,
                        )
                    }
                    SettingsDestination.AppIcon -> {
                        AppIconSettingsScreen(
                            onBack = onDetailBack,
                            showBackButton = showDetailBackButton,
                        )
                    }
                    SettingsDestination.AutomationLabel -> {
                        AutomationLabelScreen(
                            onBack = onDetailBack,
                            showBackButton = showDetailBackButton,
                        )
                    }
                    SettingsDestination.BetaFeatures -> {
                        BetaFeaturesScreen(
                            onBack = onDetailBack,
                            showBackButton = showDetailBackButton,
                        )
                    }
                    SettingsDestination.Chat -> {
                        ChatSettingsScreen(
                            onBack = onDetailBack,
                            onOpenLabyrinthSettings = {
                                coroutineScope.launch {
                                    navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, SettingsDestination.Labyrinth)
                                }
                            },
                            showBackButton = showDetailBackButton,
                        )
                    }
                    SettingsDestination.Labyrinth -> {
                        blue.catbird.mls.LabyrinthBackupScreen(
                            onBack = onDetailBack,
                            showBackButton = showDetailBackButton,
                        )
                    }
                    SettingsDestination.Devices -> {
                        DeviceManagementScreen(
                            onBack = onDetailBack,
                            showBackButton = showDetailBackButton,
                        )
                    }
                    SettingsDestination.About -> {
                        AboutScreen(
                            onBack = onDetailBack,
                            showBackButton = showDetailBackButton,
                        )
                    }
                    null -> {
                        SettingsDetailEmptyPlaceholder()
                    }
                }
            }
        },
    )
}

@Composable
fun SettingsDetailEmptyPlaceholder(modifier: Modifier = Modifier) {
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                .testTag("settings_detail_placeholder"),
        contentAlignment = Alignment.Center,
    ) {
        CatbirdEmptyState(
            title = stringResource(R.string.settings_detail_placeholder_title),
            message = stringResource(R.string.settings_detail_placeholder_message),
            companionSlot = {
                CatbirdBirdCompanion(size = 64.dp, role = BirdRole.COMPANION, mood = BirdMood.NEUTRAL)
            },
        )
    }
}
