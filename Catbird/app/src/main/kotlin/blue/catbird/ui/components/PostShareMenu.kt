package blue.catbird.ui.components

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.UnifiedChatRepository
import blue.catbird.domain.model.UnifiedConversation
import blue.catbird.services.interactions.PostShareService
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet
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
    val url =
        remember(authorHandleOrDid, postUri) {
            postShareService.postShareUrl(authorHandleOrDid, postUri)
        }

    val currentDid = sessionManager?.getSession()?.did
    val conversationsFlow =
        remember(currentDid, unifiedChatRepository) {
            if (currentDid != null && unifiedChatRepository != null) {
                unifiedChatRepository.conversations(currentDid)
            } else {
                flowOf(emptyList())
            }
        }
    val conversations by conversationsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val recentChats = remember(conversations) { conversations.take(5) }
    val isNoUnauthenticated = labels.contains("!no-unauthenticated")

    CatbirdModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.feed_share_post),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )

            if (isNoUnauthenticated) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.feed_this_post_is_only_visible_to),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
            }

            // Send via chat section
            if (currentDid != null) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(vertical = 8.dp)) {
                        Text(
                            text = stringResource(R.string.feed_send_via_chat),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                        )

                        if (recentChats.isNotEmpty()) {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                items(recentChats) { convo ->
                                    val isMls = convo is UnifiedConversation.Mls
                                    val convoId =
                                        when (convo) {
                                            is UnifiedConversation.Mls -> convo.id
                                            is UnifiedConversation.Bluesky -> convo.id
                                        }
                                    val title =
                                        when (convo) {
                                            is UnifiedConversation.Mls -> convo.title
                                            is UnifiedConversation.Bluesky -> convo.title
                                        }
                                    val avatarUrl =
                                        when (convo) {
                                            is UnifiedConversation.Mls -> null
                                            is UnifiedConversation.Bluesky -> convo.avatarUrl
                                        }

                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier =
                                            Modifier
                                                .width(68.dp)
                                                .clip(RoundedCornerShape(14.dp))
                                                .clickable {
                                                    onSendInChat(convoId, isMls, url)
                                                    onShared?.invoke()
                                                    onDismiss()
                                                }.padding(vertical = 4.dp),
                                    ) {
                                        AvatarImage(
                                            avatarUrl = avatarUrl,
                                            displayName = title,
                                            contentDescription = title,
                                            size = 48.dp,
                                        )
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Text(
                                            text = title,
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                    }
                                }
                            }
                        }

                        ShareActionRow(
                            icon = Icons.AutoMirrored.Outlined.Chat,
                            text = "Choose a conversation...",
                            onClick = {
                                onOpenChatPicker(url)
                                onShared?.invoke()
                                onDismiss()
                            },
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column {
                    ShareActionRow(
                        icon = Icons.Outlined.Share,
                        text = "Share via...",
                        onClick = {
                            postShareService.shareViaSheet(url)
                            onShared?.invoke()
                            onDismiss()
                        },
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                    ShareActionRow(
                        icon = Icons.Outlined.ContentCopy,
                        text = "Copy link to post",
                        onClick = {
                            postShareService.copyToClipboard("Post Link", url)
                            Toast.makeText(context, "Copied link to clipboard", Toast.LENGTH_SHORT).show()
                            onShared?.invoke()
                            onDismiss()
                        },
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun ShareActionRow(
    icon: ImageVector,
    text: String,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(modifier = Modifier.width(14.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
