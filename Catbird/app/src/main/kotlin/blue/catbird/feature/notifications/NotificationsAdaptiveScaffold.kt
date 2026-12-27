package blue.catbird.feature.notifications

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.layout.ThreePaneScaffoldDestinationItem
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth
import androidx.compose.material3.adaptive.navigation.BackNavigationBehavior
import androidx.compose.material3.adaptive.navigation.rememberListDetailPaneScaffoldNavigator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import blue.catbird.feature.thread.ThreadScreen
import blue.catbird.ui.adaptive.CatbirdListDetailScaffold
import kotlinx.coroutines.launch

/**
 * Computes the initial destination history for [NotificationsAdaptiveScaffold].
 * When [initialPostUri] is provided, seeds the history with both List and Detail destinations.
 * When null, seeds with only the List destination.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
fun calculateNotificationsInitialHistory(initialPostUri: String?): List<ThreePaneScaffoldDestinationItem<String>> =
    if (initialPostUri != null) {
        listOf(
            ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.List),
            ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.Detail, initialPostUri),
        )
    } else {
        listOf(ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.List))
    }

/**
 * Adaptive Multi-Pane Scaffold for Notifications:
 * - Single-pane (compact phones): Tapping a notification navigates to the target thread via [onNotificationClick].
 * - Dual-pane (medium/expanded tablets & foldables): Tapping a notification opens [ThreadScreen]
 *   in the detail pane while keeping [NotificationsScreen] active on the left.
 * - Predictive back gestures, draggable pane divider, and detail back button visibility are managed via [CatbirdListDetailScaffold].
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun NotificationsAdaptiveScaffold(
    onNotificationClick: (String) -> Unit,
    onAuthorClick: (String) -> Unit,
    onFeedClick: (String) -> Unit = {},
    onActivityClick: (List<String>) -> Unit = {},
    onSettingsClick: () -> Unit = {},
    onComposeClick: () -> Unit = {},
    onReplyToPost: (String) -> Unit = {},
    onQuotePost: (String) -> Unit = {},
    onLikedByClick: (String) -> Unit = {},
    onRepostedByClick: (String) -> Unit = {},
    onQuotesClick: (String) -> Unit = {},
    modifier: Modifier = Modifier,
    initialPostUri: String? = null,
) {
    val adaptiveInfo = currentWindowAdaptiveInfo()
    val directive = calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(adaptiveInfo)
    val navigator =
        rememberListDetailPaneScaffoldNavigator<String>(
            scaffoldDirective = directive,
            initialDestinationHistory = calculateNotificationsInitialHistory(initialPostUri),
        )
    val coroutineScope = rememberCoroutineScope()
    var rootPostUri by rememberSaveable(initialPostUri) { mutableStateOf(initialPostUri) }
    val activePostUri = navigator.currentDestination?.contentKey
    val isNestedDetail = activePostUri != null && rootPostUri != null && activePostUri != rootPostUri

    LaunchedEffect(initialPostUri) {
        if (initialPostUri != null && navigator.currentDestination?.contentKey != initialPostUri) {
            rootPostUri = initialPostUri
            navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, initialPostUri)
        }
    }

    CatbirdListDetailScaffold(
        navigator = navigator,
        defaultBackBehavior = BackNavigationBehavior.PopUntilContentChange,
        isNestedDetail = isNestedDetail,
        modifier =
            modifier
                .testTag("notifications_adaptive_scaffold"),
        listPane = {
            AnimatedPane(modifier = Modifier.fillMaxSize()) {
                NotificationsScreen(
                    onNotificationClick = { uri ->
                        rootPostUri = uri
                        coroutineScope.launch {
                            navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, uri)
                        }
                    },
                    onAuthorClick = onAuthorClick,
                    onFeedClick = onFeedClick,
                    onActivityClick = onActivityClick,
                    onSettingsClick = onSettingsClick,
                    onComposeClick = onComposeClick,
                    onReplyToPost = onReplyToPost,
                    onQuotePost = onQuotePost,
                    selectedPostUri = activePostUri,
                )
            }
        },
        detailPane = { showDetailBackButton ->
            AnimatedPane(modifier = Modifier.fillMaxSize()) {
                if (activePostUri != null) {
                    ThreadScreen(
                        postUri = activePostUri,
                        showBackButton = showDetailBackButton,
                        onBack = {
                            coroutineScope.launch {
                                if (navigator.canNavigateBack(BackNavigationBehavior.PopUntilContentChange)) {
                                    navigator.navigateBack(BackNavigationBehavior.PopUntilContentChange)
                                } else {
                                    navigator.navigateTo(ListDetailPaneScaffoldRole.List)
                                }
                            }
                        },
                        onPostClick = { nextUri ->
                            coroutineScope.launch {
                                navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, nextUri)
                            }
                        },
                        onAuthorClick = onAuthorClick,
                        onReplyToPost = onReplyToPost,
                        onQuotePost = onQuotePost,
                        onLikedByClick = onLikedByClick,
                        onRepostedByClick = onRepostedByClick,
                        onQuotesClick = onQuotesClick,
                    )
                } else {
                    NotificationsDetailPlaceholder()
                }
            }
        },
    )
}

/**
 * Placeholder displayed in the detail pane on wide screens when no notification item has been selected.
 */
@Composable
fun NotificationsDetailPlaceholder(modifier: Modifier = Modifier) {
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                .testTag("notifications_detail_placeholder"),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.material3.Surface(
            shape =
                androidx.compose.foundation.shape
                    .RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.padding(32.dp),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.padding(32.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Notifications,
                    contentDescription = null,
                    modifier = Modifier.size(64.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "Select a notification",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Choose a notification from the list to view its conversation thread here.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.widthIn(max = 320.dp),
                )
            }
        }
    }
}
