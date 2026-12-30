package blue.catbird.ui.components

import android.widget.Toast
import androidx.annotation.StringRes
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
import blue.catbird.domain.model.ShareSubject
import blue.catbird.domain.model.UnifiedConversation
import blue.catbird.services.interactions.PostShareService
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet
import kotlinx.coroutines.flow.flowOf

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EntityShareSheet(
    subject: ShareSubject,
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
    val url = remember(subject, postShareService) { postShareService.shareUrl(subject) }
    val copiedToastMessage = stringResource(R.string.share_copied_link_toast)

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
    val visibilityNoticeResId = noUnauthenticatedNoticeResId(subject)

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
                text = stringResource(sheetTitleResId(subject)),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )

            if (visibilityNoticeResId != null) {
                NoUnauthenticatedNoticeBanner(messageResId = visibilityNoticeResId)
            }

            if (currentDid != null) {
                SendViaChatCard(
                    recentChats = recentChats,
                    onSelectConversation = { convoId, isMls ->
                        onSendInChat(convoId, isMls, url)
                        onShared?.invoke()
                        onDismiss()
                    },
                    onOpenChatPicker = {
                        onOpenChatPicker(url)
                        onShared?.invoke()
                        onDismiss()
                    },
                )
            }

            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column {
                    ShareActionRow(
                        icon = Icons.Outlined.Share,
                        text = stringResource(R.string.common_share_via),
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
                        text = stringResource(copyLinkLabelResId(subject)),
                        onClick = {
                            postShareService.copyToClipboard(clipboardLabel(subject), url)
                            Toast.makeText(context, copiedToastMessage, Toast.LENGTH_SHORT).show()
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

@StringRes
private fun sheetTitleResId(subject: ShareSubject): Int =
    when (subject) {
        is ShareSubject.Post -> R.string.feed_share_post
        is ShareSubject.Profile -> R.string.share_sheet_title_profile
        is ShareSubject.Feed -> R.string.share_sheet_title_feed
        is ShareSubject.List -> R.string.lists_share_chooser
    }

@StringRes
private fun copyLinkLabelResId(subject: ShareSubject): Int =
    when (subject) {
        is ShareSubject.Post -> R.string.share_copy_link_post
        is ShareSubject.Profile -> R.string.share_copy_link_profile
        is ShareSubject.Feed -> R.string.share_copy_link_feed
        is ShareSubject.List -> R.string.share_copy_link_list
    }

private fun clipboardLabel(subject: ShareSubject): String =
    when (subject) {
        is ShareSubject.Post -> "Post Link"
        is ShareSubject.Profile -> "Profile Link"
        is ShareSubject.Feed -> "Feed Link"
        is ShareSubject.List -> "List Link"
    }

@StringRes
private fun noUnauthenticatedNoticeResId(subject: ShareSubject): Int? =
    when (subject) {
        is ShareSubject.Post ->
            if (subject.labels.contains("!no-unauthenticated")) {
                R.string.feed_this_post_is_only_visible_to
            } else {
                null
            }
        is ShareSubject.Profile ->
            if (subject.labels.contains("!no-unauthenticated")) {
                R.string.profile_this_profile_is_only_visible_to
            } else {
                null
            }
        is ShareSubject.Feed, is ShareSubject.List -> null
    }

@Composable
private fun NoUnauthenticatedNoticeBanner(
    @StringRes messageResId: Int,
) {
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
                text = stringResource(messageResId),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

@Composable
private fun SendViaChatCard(
    recentChats: List<UnifiedConversation>,
    onSelectConversation: (conversationId: String, isMls: Boolean) -> Unit,
    onOpenChatPicker: () -> Unit,
) {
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
                        RecentChatItem(
                            conversation = convo,
                            onClick = {
                                onSelectConversation(convo.id, convo is UnifiedConversation.Mls)
                            },
                        )
                    }
                }
            }

            ShareActionRow(
                icon = Icons.AutoMirrored.Outlined.Chat,
                text = stringResource(R.string.share_choose_conversation),
                onClick = onOpenChatPicker,
            )
        }
    }
}

@Composable
private fun RecentChatItem(
    conversation: UnifiedConversation,
    onClick: () -> Unit,
) {
    val avatarUrl =
        when (conversation) {
            is UnifiedConversation.Mls -> null
            is UnifiedConversation.Bluesky -> conversation.avatarUrl
        }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier =
            Modifier
                .width(68.dp)
                .clip(RoundedCornerShape(14.dp))
                .clickable(onClick = onClick)
                .padding(vertical = 4.dp),
    ) {
        AvatarImage(
            avatarUrl = avatarUrl,
            displayName = conversation.title,
            contentDescription = conversation.title,
            size = 48.dp,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = conversation.title,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurface,
        )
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
