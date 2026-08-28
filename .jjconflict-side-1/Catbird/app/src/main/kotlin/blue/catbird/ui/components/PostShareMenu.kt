package blue.catbird.ui.components

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Chat
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.UnifiedChatRepository
import blue.catbird.domain.model.UnifiedConversation
import blue.catbird.services.interactions.PostShareService
import kotlinx.coroutines.flow.flowOf

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PostShareMenu(
    postUri: String,
    authorHandleOrDid: String,
    labels: List<String> = emptyList(),
    postShareService: PostShareService,
    sessionManager: SessionManager? = null,
    unifiedChatRepository: UnifiedChatRepository? = null,
    onDismiss: () -> Unit,
    onSendInChat: (conversationId: String, isMls: Boolean, url: String) -> Unit = { _, _, _ -> },
    onOpenChatPicker: (url: String) -> Unit = {},
    onShared: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val url = remember(authorHandleOrDid, postUri) {
        postShareService.postShareUrl(authorHandleOrDid, postUri)
    }

    val currentDid = sessionManager?.getSession()?.did
    val conversationsFlow = remember(currentDid, unifiedChatRepository) {
        if (currentDid != null && unifiedChatRepository != null) {
            unifiedChatRepository.conversations(currentDid)
        } else {
            flowOf(emptyList())
        }
    }
    val conversations by conversationsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val recentChats = remember(conversations) { conversations.take(5) }
    val isNoUnauthenticated = labels.contains("!no-unauthenticated")

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Text(
                text = "Share Post",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 12.dp)
            )

            if (isNoUnauthenticated) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "This post is only visible to logged-in users.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Send via chat section
            if (currentDid != null) {
                Text(
                    text = "Send via chat",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 4.dp)
                )

                if (recentChats.isNotEmpty()) {
                    LazyRow(
                        contentPadding = PaddingValues(vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(recentChats) { convo ->
                            val isMls = convo is UnifiedConversation.Mls
                            val convoId = when (convo) {
                                is UnifiedConversation.Mls -> convo.id
                                is UnifiedConversation.Bluesky -> convo.id
                            }
                            val title = when (convo) {
                                is UnifiedConversation.Mls -> convo.title
                                is UnifiedConversation.Bluesky -> convo.title
                            }
                            val avatarUrl = when (convo) {
                                is UnifiedConversation.Mls -> null
                                is UnifiedConversation.Bluesky -> convo.avatarUrl
                            }

                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .width(68.dp)
                                    .clickable {
                                        onSendInChat(convoId, isMls, url)
                                        onShared?.invoke()
                                        onDismiss()
                                    }
                            ) {
                                AvatarImage(
                                    avatarUrl = avatarUrl,
                                    contentDescription = title,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            onOpenChatPicker(url)
                            onShared?.invoke()
                            onDismiss()
                        }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Chat,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.width(16.dp))
                    Text(
                        text = "Choose a conversation...",
                        style = MaterialTheme.typography.bodyLarge
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
            }

            // Share via system sheet
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        postShareService.shareViaSheet(url)
                        onShared?.invoke()
                        onDismiss()
                    }
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.Share,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.width(16.dp))
                Text(
                    text = "Share via...",
                    style = MaterialTheme.typography.bodyLarge
                )
            }

            // Copy link to post
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        postShareService.copyToClipboard("Post Link", url)
                        Toast.makeText(context, "Copied link to clipboard", Toast.LENGTH_SHORT).show()
                        onShared?.invoke()
                        onDismiss()
                    }
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.ContentCopy,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.width(16.dp))
                Text(
                    text = "Copy link to post",
                    style = MaterialTheme.typography.bodyLarge
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}
