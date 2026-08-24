package blue.catbird.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowWidthSizeClass

sealed interface SelectedConversation {
    data class Mls(val conversationId: String) : SelectedConversation
    data class Bluesky(val convoId: String) : SelectedConversation
}

/**
 * Adaptive scaffold for Chats:
 * - Compact screens (<600dp width): Single pane conversation list.
 * - Expanded screens (>=840dp / tablets): Responsive two-pane layout with list on the left and selected chat on the right.
 */
@Suppress("DEPRECATION")
@Composable
fun ConversationAdaptiveScaffold(
    onConversationClick: (String) -> Unit,
    onNewConversation: () -> Unit,
    onBlueskyConversationClick: (String) -> Unit = {},
    onRequestsClick: () -> Unit = {},
    onNavigateToProfile: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val adaptiveInfo = currentWindowAdaptiveInfo()
    val isExpanded = adaptiveInfo.windowSizeClass.windowWidthSizeClass == WindowWidthSizeClass.EXPANDED

    if (!isExpanded) {
        ConversationListScreen(
            onConversationClick = onConversationClick,
            onNewConversation = onNewConversation,
            onBlueskyConversationClick = onBlueskyConversationClick,
            onRequestsClick = onRequestsClick,
            onNavigateToProfile = onNavigateToProfile,
        )
    } else {
        var selectedMlsId by remember { mutableStateOf<String?>(null) }
        var selectedBskyId by remember { mutableStateOf<String?>(null) }

        Row(modifier = modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .width(380.dp)
                    .fillMaxHeight()
            ) {
                ConversationListScreen(
                    onConversationClick = { id ->
                        selectedMlsId = id
                        selectedBskyId = null
                        onConversationClick(id)
                    },
                    onNewConversation = onNewConversation,
                    onBlueskyConversationClick = { id ->
                        selectedBskyId = id
                        selectedMlsId = null
                        onBlueskyConversationClick(id)
                    },
                    onRequestsClick = onRequestsClick,
                    onNavigateToProfile = onNavigateToProfile,
                )
            }

            VerticalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                contentAlignment = Alignment.Center
            ) {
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
}
