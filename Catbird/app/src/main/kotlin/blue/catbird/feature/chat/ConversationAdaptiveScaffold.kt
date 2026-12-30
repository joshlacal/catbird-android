package blue.catbird.feature.chat

import android.os.Parcelable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.feature.chat.bluesky.BskyConversationScreen
import blue.catbird.ui.adaptive.CatbirdListDetailScaffold
import blue.catbird.ui.components.CatbirdEmptyState
import blue.catbird.ui.delight.BirdMood
import blue.catbird.ui.delight.BirdRole
import blue.catbird.ui.delight.CatbirdBirdCompanion
import kotlinx.coroutines.launch
import kotlinx.parcelize.Parcelize

@Parcelize
sealed interface SelectedConversation : Parcelable {
    @Parcelize
    data class Mls(
        val conversationId: String,
    ) : SelectedConversation

    @Parcelize
    data class Bluesky(
        val convoId: String,
    ) : SelectedConversation
}

/**
 * Responsive chat bubble max-width calculation:
 * Clamps chat bubbles to at most 80% of the containing detail pane width.
 */
fun calculateChatBubbleMaxWidth(paneWidth: Dp): Dp = paneWidth * 0.80f

/**
 * Adaptive scaffold for Chats:
 * - Single pane (compact screens / phones): List pane with navigation to detail pane.
 * - Dual pane (expanded screens / tablets & unfolded foldables): Side-by-side list and detail panes.
 * Uses [CatbirdListDetailScaffold] with draggable divider, snap anchors, and built-in predictive back handling.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun ConversationAdaptiveScaffold(
    onNavigateBack: () -> Unit = {},
    onNewConversation: () -> Unit = {},
    onRequestsClick: () -> Unit = {},
    onNavigateToProfile: ((String) -> Unit)? = null,
    onNavigateToThread: ((String) -> Unit)? = null,
    onNavigateToFeed: ((String) -> Unit)? = null,
    onNavigateToList: ((String) -> Unit)? = null,
    onNavigateToStarterPack: ((String) -> Unit)? = null,
    onGroupDetailClick: ((String) -> Unit)? = null,
    onOpenChatSettings: () -> Unit = {},
    onOpenLabyrinthSettings: () -> Unit = {},
    onOpenDeviceManagement: () -> Unit = onOpenLabyrinthSettings,
    modifier: Modifier = Modifier,
    initialConversation: SelectedConversation? = null,
) {
    val initialHistory =
        remember(initialConversation) {
            if (initialConversation != null) {
                listOf(
                    ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.List),
                    ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.Detail, initialConversation),
                )
            } else {
                listOf(ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.List))
            }
        }

    val adaptiveInfo = currentWindowAdaptiveInfo()
    val directive = calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(adaptiveInfo)
    val navigator =
        rememberListDetailPaneScaffoldNavigator<SelectedConversation>(
            scaffoldDirective = directive,
            initialDestinationHistory = initialHistory,
        )
    val coroutineScope = rememberCoroutineScope()
    val isSinglePane = navigator.scaffoldDirective.maxHorizontalPartitions == 1
    val selectedConversation = navigator.currentDestination?.contentKey

    LaunchedEffect(initialConversation) {
        if (initialConversation != null && navigator.currentDestination?.contentKey != initialConversation) {
            navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, initialConversation)
        }
    }

    CatbirdListDetailScaffold(
        navigator = navigator,
        defaultBackBehavior = BackNavigationBehavior.PopUntilContentChange,
        modifier = modifier,
        listPane = {
            AnimatedPane(modifier = Modifier.fillMaxSize()) {
                ConversationListScreen(
                    onConversationClick = { id ->
                        coroutineScope.launch {
                            navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, SelectedConversation.Mls(id))
                        }
                    },
                    onNewConversation = onNewConversation,
                    onBlueskyConversationClick = { id ->
                        coroutineScope.launch {
                            navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, SelectedConversation.Bluesky(id))
                        }
                    },
                    onRequestsClick = onRequestsClick,
                    onNavigateToProfile = onNavigateToProfile,
                    onOpenChatSettings = onOpenChatSettings,
                    onOpenLabyrinthSettings = onOpenLabyrinthSettings,
                    onOpenDeviceManagement = onOpenDeviceManagement,
                    selectedConversation = selectedConversation,
                )
            }
        },
        detailPane = { showDetailBackButton ->
            AnimatedPane(modifier = Modifier.fillMaxSize()) {
                when (val active = selectedConversation) {
                    is SelectedConversation.Mls -> {
                        ConversationDetailScreen(
                            conversationId = active.conversationId,
                            showBackButton = showDetailBackButton,
                            onBack = {
                                coroutineScope.launch {
                                    if (navigator.canNavigateBack(BackNavigationBehavior.PopUntilContentChange)) {
                                        navigator.navigateBack(BackNavigationBehavior.PopUntilContentChange)
                                    } else if (isSinglePane) {
                                        onNavigateBack()
                                    }
                                }
                            },
                            onGroupDetailClick = { id -> onGroupDetailClick?.invoke(id) },
                            onOpenDeviceManagement = onOpenDeviceManagement,
                        )
                    }
                    is SelectedConversation.Bluesky -> {
                        BskyConversationScreen(
                            convoId = active.convoId,
                            showBackButton = showDetailBackButton,
                            onBack = {
                                coroutineScope.launch {
                                    if (navigator.canNavigateBack(BackNavigationBehavior.PopUntilContentChange)) {
                                        navigator.navigateBack(BackNavigationBehavior.PopUntilContentChange)
                                    } else if (isSinglePane) {
                                        onNavigateBack()
                                    }
                                }
                            },
                            onNavigateToProfile = onNavigateToProfile,
                            onNavigateToThread = onNavigateToThread,
                            onNavigateToFeed = onNavigateToFeed,
                            onNavigateToList = onNavigateToList,
                            onNavigateToStarterPack = onNavigateToStarterPack,
                        )
                    }
                    null -> {
                        ConversationDetailPlaceholder()
                    }
                }
            }
        },
    )
}

@Composable
fun ConversationDetailPlaceholder(modifier: Modifier = Modifier) {
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                .testTag("conversation_detail_placeholder"),
        contentAlignment = Alignment.Center,
    ) {
        CatbirdEmptyState(
            title = stringResource(R.string.chat_detail_placeholder_title),
            message = stringResource(R.string.chat_detail_placeholder_message),
            companionSlot = {
                CatbirdBirdCompanion(size = 64.dp, role = BirdRole.COMPANION, mood = BirdMood.NEUTRAL)
            },
        )
    }
}
