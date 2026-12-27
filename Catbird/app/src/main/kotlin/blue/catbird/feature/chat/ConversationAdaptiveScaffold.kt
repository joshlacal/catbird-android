package blue.catbird.feature.chat

import android.os.Parcelable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubbleOutline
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
import androidx.compose.material3.adaptive.navigation.NavigableListDetailPaneScaffold
import androidx.compose.material3.adaptive.navigation.rememberListDetailPaneScaffoldNavigator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.feature.chat.bluesky.BskyConversationScreen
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
 * Uses [NavigableListDetailPaneScaffold] with built-in predictive back handling.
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
    val showDetailBackButton = isSinglePane || navigator.canNavigateBack(BackNavigationBehavior.PopUntilContentChange)

    LaunchedEffect(initialConversation) {
        if (initialConversation != null && navigator.currentDestination?.contentKey != initialConversation) {
            navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, initialConversation)
        }
    }

    NavigableListDetailPaneScaffold(
        navigator = navigator,
        defaultBackBehavior = BackNavigationBehavior.PopUntilContentChange,
        modifier = modifier.fillMaxSize(),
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
                    onOpenLabyrinthSettings = onOpenLabyrinthSettings,
                    onOpenDeviceManagement = onOpenDeviceManagement,
                )
            }
        },
        detailPane = {
            AnimatedPane(modifier = Modifier.fillMaxSize()) {
                when (val active = navigator.currentDestination?.contentKey) {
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
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .background(MaterialTheme.colorScheme.surfaceContainerLowest),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(
                                    imageVector = Icons.Default.ChatBubbleOutline,
                                    contentDescription = null,
                                    modifier = Modifier.size(64.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                )
                                Spacer(modifier = Modifier.height(16.dp))
                                Text(
                                    text = stringResource(R.string.chat_select_a_conversation_to_start_chatting),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
    )
}
