package blue.catbird.feature.chat

import androidx.activity.compose.BackHandler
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
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffold
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.navigation.rememberListDetailPaneScaffoldNavigator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import blue.catbird.feature.chat.bluesky.BskyConversationScreen
import kotlinx.coroutines.launch

sealed interface SelectedConversation {
    data class Mls(val conversationId: String) : SelectedConversation
    data class Bluesky(val convoId: String) : SelectedConversation
}

/**
 * Adaptive scaffold for Chats:
 * - Single pane (compact screens / phones): List pane with navigation to detail pane.
 * - Dual pane (expanded screens / tablets & unfolded foldables): Side-by-side list and detail panes.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun ConversationAdaptiveScaffold(
    onConversationClick: (String) -> Unit,
    onNewConversation: () -> Unit,
    onBlueskyConversationClick: (String) -> Unit = {},
    onRequestsClick: () -> Unit = {},
    onRequestDraftClick: (String) -> Unit = {},
    onNavigateToProfile: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val navigator = rememberListDetailPaneScaffoldNavigator<SelectedConversation>()
    val coroutineScope = androidx.compose.runtime.rememberCoroutineScope()
    var selectedConversation by remember { mutableStateOf<SelectedConversation?>(null) }

    BackHandler(navigator.canNavigateBack()) {
        coroutineScope.launch {
            navigator.navigateBack()
        }
    }

    ListDetailPaneScaffold(
        directive = navigator.scaffoldDirective,
        value = navigator.scaffoldValue,
        modifier = modifier.fillMaxSize(),
        listPane = {
            AnimatedPane(modifier = Modifier.fillMaxSize()) {
                ConversationListScreen(
                    onConversationClick = { id ->
                        selectedConversation = SelectedConversation.Mls(id)
                        onConversationClick(id)
                        coroutineScope.launch {
                            navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, SelectedConversation.Mls(id))
                        }
                    },
                    onNewConversation = onNewConversation,
                    onBlueskyConversationClick = { id ->
                        selectedConversation = SelectedConversation.Bluesky(id)
                        onBlueskyConversationClick(id)
                        coroutineScope.launch {
                            navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, SelectedConversation.Bluesky(id))
                        }
                    },
                    onRequestsClick = onRequestsClick,
                    onRequestDraftClick = onRequestDraftClick,
                    onNavigateToProfile = onNavigateToProfile,
                )
            }
        },
        detailPane = {
            AnimatedPane(modifier = Modifier.fillMaxSize()) {
                when (val active = navigator.currentDestination?.contentKey ?: selectedConversation) {
                    is SelectedConversation.Mls -> {
                        ConversationDetailScreen(
                            onOpenGroupInvitation = onConversationClick,
                            onBack = {
                                if (navigator.canNavigateBack()) {
                                    coroutineScope.launch { navigator.navigateBack() }
                                }
                            },
                        )
                    }
                    is SelectedConversation.Bluesky -> {
                        BskyConversationScreen(
                            onBack = {
                                if (navigator.canNavigateBack()) {
                                    coroutineScope.launch { navigator.navigateBack() }
                                }
                            },
                            onNavigateToProfile = onNavigateToProfile,
                        )
                    }
                    null -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.surfaceContainerLowest),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(
                                    imageVector = Icons.Default.ChatBubbleOutline,
                                    contentDescription = null,
                                    modifier = Modifier.size(64.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                                )
                                Spacer(modifier = Modifier.height(16.dp))
                                Text(
                                    text = "Select a conversation to start chatting",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        },
    )
}
