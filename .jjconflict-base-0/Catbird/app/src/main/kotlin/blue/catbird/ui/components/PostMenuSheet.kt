package blue.catbird.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.VolumeMute
import androidx.compose.material.icons.outlined.VolumeOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedPost
import blue.catbird.ui.adaptive.AdaptiveDimensions
import blue.catbird.ui.adaptive.adaptiveSheetWidth

class PostMenuActions(
    val onTranslate: () -> Unit = {},
    val onCopyText: () -> Unit = {},
    val onMuteThread: () -> Unit = {},
    val onMuteWords: () -> Unit = {},
    val onHideForMe: () -> Unit = {},
    val onToggleReplyVisibility: () -> Unit = {},
    val onToggleQuoteDetach: () -> Unit = {},
    val onMuteAuthor: () -> Unit = {},
    val onBlockAuthor: () -> Unit = {},
    val onReport: () -> Unit = {},
    val onPin: () -> Unit = {},
    val onEditInteractionSettings: () -> Unit = {},
    val onDelete: () -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PostMenuSheet(
    post: AppBskyFeedDefsPostView,
    record: AppBskyFeedPost?,
    visibility: PostMenuVisibility,
    actions: PostMenuActions,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showHideForMeDialog by remember { mutableStateOf(false) }
    var showHideReplyDialog by remember { mutableStateOf(false) }
    var showDetachQuoteDialog by remember { mutableStateOf(false) }

    if (showDeleteDialog) {
        DeletePostConfirmDialog(
            onConfirm = {
                actions.onDelete()
                onDismiss()
            },
            onDismiss = { showDeleteDialog = false }
        )
    }

    if (showHideForMeDialog) {
        HidePostConfirmDialog(
            onConfirm = {
                actions.onHideForMe()
                onDismiss()
            },
            onDismiss = { showHideForMeDialog = false }
        )
    }

    if (showHideReplyDialog) {
        HideReplyConfirmDialog(
            isCurrentlyHidden = visibility.isReplyHiddenByThreadgate,
            onConfirm = {
                actions.onToggleReplyVisibility()
                onDismiss()
            },
            onDismiss = { showHideReplyDialog = false }
        )
    }

    if (showDetachQuoteDialog) {
        DetachQuoteConfirmDialog(
            onConfirm = {
                actions.onToggleQuoteDetach()
                onDismiss()
            },
            onDismiss = { showDetachQuoteDialog = false }
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetMaxWidth = AdaptiveDimensions.MaxSheetWidth,
    ) {
        Column(
            modifier = Modifier
                .adaptiveSheetWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState())
        ) {
            // Pin to profile / Unpin
            if (visibility.canPin) {
                MenuItem(
                    icon = Icons.Outlined.PushPin,
                    text = if (visibility.isPinned) "Unpin from profile" else "Pin to your profile",
                    onClick = {
                        actions.onPin()
                        onDismiss()
                    }
                )
            }

            // Translate
            MenuItem(
                icon = Icons.Outlined.Translate,
                text = "Translate",
                onClick = {
                    actions.onTranslate()
                    onDismiss()
                }
            )

            // Copy post text
            MenuItem(
                icon = Icons.Outlined.ContentCopy,
                text = "Copy post text",
                onClick = {
                    actions.onCopyText()
                    onDismiss()
                }
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            // Mute / Unmute thread
            MenuItem(
                icon = if (visibility.isThreadMuted) Icons.Outlined.VolumeOff else Icons.Outlined.VolumeMute,
                text = if (visibility.isThreadMuted) "Unmute thread" else "Mute thread",
                onClick = {
                    actions.onMuteThread()
                    onDismiss()
                }
            )

            // Mute words & tags
            MenuItem(
                icon = Icons.Outlined.VolumeMute,
                text = "Mute words & tags",
                onClick = {
                    actions.onMuteWords()
                    onDismiss()
                }
            )

            // Hide post / reply for me
            if (visibility.canHideForMe) {
                MenuItem(
                    icon = Icons.Outlined.VisibilityOff,
                    text = if (visibility.isReply) "Hide reply for me" else "Hide post for me",
                    onClick = { showHideForMeDialog = true }
                )
            }

            // Hide / Show reply for everyone (root author only)
            if (visibility.canHideReplyForEveryone) {
                MenuItem(
                    icon = Icons.Outlined.VisibilityOff,
                    text = if (visibility.isReplyHiddenByThreadgate) "Show reply for everyone" else "Hide reply for everyone",
                    onClick = { showHideReplyDialog = true }
                )
            }

            // Detach / Re-attach quote
            if (visibility.canDetachQuote) {
                MenuItem(
                    icon = Icons.Outlined.LinkOff,
                    text = if (visibility.quoteDetached) "Re-attach quote" else "Detach quote",
                    onClick = {
                        if (visibility.quoteDetached) {
                            actions.onToggleQuoteDetach()
                            onDismiss()
                        } else {
                            showDetachQuoteDialog = true
                        }
                    }
                )
            }

            // Edit interaction settings
            if (visibility.canEditInteractionSettings) {
                MenuItem(
                    icon = Icons.Outlined.Lock,
                    text = "Edit interaction settings",
                    onClick = {
                        actions.onEditInteractionSettings()
                        onDismiss()
                    }
                )
            }

            // Non-author moderation items
            if (!visibility.isAuthor) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                val handle = post.author.handle.value

                MenuItem(
                    icon = Icons.Outlined.VolumeMute,
                    text = if (visibility.isAuthorMuted) "Unmute @$handle" else "Mute @$handle",
                    onClick = {
                        actions.onMuteAuthor()
                        onDismiss()
                    }
                )

                if (!visibility.isAuthorBlocked) {
                    MenuItem(
                        icon = Icons.Outlined.Block,
                        text = "Block @$handle",
                        onClick = {
                            actions.onBlockAuthor()
                            onDismiss()
                        }
                    )
                }

                MenuItem(
                    icon = Icons.Outlined.Flag,
                    text = "Report post",
                    onClick = {
                        actions.onReport()
                        onDismiss()
                    }
                )
            }

            // Delete post (Author only)
            if (visibility.canDelete) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                MenuItem(
                    icon = Icons.Outlined.Delete,
                    text = "Delete post",
                    textColor = MaterialTheme.colorScheme.error,
                    iconTint = MaterialTheme.colorScheme.error,
                    onClick = { showDeleteDialog = true }
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun MenuItem(
    icon: ImageVector,
    text: String,
    textColor: Color = MaterialTheme.colorScheme.onSurface,
    iconTint: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(16.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            color = textColor
        )
    }
}
