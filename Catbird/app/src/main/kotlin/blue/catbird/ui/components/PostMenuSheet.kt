package blue.catbird.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeMute
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedPost
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet
import blue.catbird.ui.adaptive.adaptiveSheetWidth

class PostMenuActions(
    val onShowMore: (() -> Unit)? = null,
    val onShowLess: (() -> Unit)? = null,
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
    PostMenuSheet(
        target = post.toPostMenuTarget(record = record),
        visibility = visibility,
        actions = actions,
        onDismiss = onDismiss,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PostMenuSheet(
    target: PostMenuTarget,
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
            onDismiss = { showDeleteDialog = false },
        )
    }

    if (showHideForMeDialog) {
        HidePostConfirmDialog(
            onConfirm = {
                actions.onHideForMe()
                onDismiss()
            },
            onDismiss = { showHideForMeDialog = false },
        )
    }

    if (showHideReplyDialog) {
        HideReplyConfirmDialog(
            isCurrentlyHidden = visibility.isReplyHiddenByThreadgate,
            onConfirm = {
                actions.onToggleReplyVisibility()
                onDismiss()
            },
            onDismiss = { showHideReplyDialog = false },
        )
    }

    if (showDetachQuoteDialog) {
        DetachQuoteConfirmDialog(
            onConfirm = {
                actions.onToggleQuoteDetach()
                onDismiss()
            },
            onDismiss = { showDetachQuoteDialog = false },
        )
    }

    CatbirdModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier =
                Modifier
                    .adaptiveSheetWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Optional Group 0: Feed feedback controls (when opened from a feed card)
            if (actions.onShowMore != null || actions.onShowLess != null) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column {
                        actions.onShowMore?.let { onShowMore ->
                            MenuItem(
                                icon = Icons.Outlined.ThumbUp,
                                text = "Show more like this",
                                onClick = {
                                    onShowMore()
                                    onDismiss()
                                },
                            )
                            if (actions.onShowLess != null) {
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                )
                            }
                        }
                        actions.onShowLess?.let { onShowLess ->
                            MenuItem(
                                icon = Icons.Outlined.ThumbDown,
                                text = "Show less like this",
                                onClick = {
                                    onShowLess()
                                    onDismiss()
                                },
                            )
                        }
                    }
                }
            }

            // Group 1: Content & utilities
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column {
                    if (visibility.canPin) {
                        MenuItem(
                            icon = Icons.Outlined.PushPin,
                            text = if (visibility.isPinned) "Unpin from profile" else "Pin to your profile",
                            onClick = {
                                actions.onPin()
                                onDismiss()
                            },
                        )
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }

                    MenuItem(
                        icon = Icons.Outlined.Translate,
                        text = "Translate",
                        onClick = {
                            actions.onTranslate()
                            onDismiss()
                        },
                    )

                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )

                    MenuItem(
                        icon = Icons.Outlined.ContentCopy,
                        text = "Copy post text",
                        onClick = {
                            actions.onCopyText()
                            onDismiss()
                        },
                    )
                }
            }

            // Group 2: Thread & visibility controls
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column {
                    MenuItem(
                        icon =
                            if (visibility.isThreadMuted) {
                                Icons.AutoMirrored.Outlined.VolumeOff
                            } else {
                                Icons.AutoMirrored.Outlined.VolumeMute
                            },
                        text = if (visibility.isThreadMuted) "Unmute thread" else "Mute thread",
                        onClick = {
                            actions.onMuteThread()
                            onDismiss()
                        },
                    )

                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )

                    MenuItem(
                        icon = Icons.AutoMirrored.Outlined.VolumeMute,
                        text = "Mute words & tags",
                        onClick = {
                            actions.onMuteWords()
                            onDismiss()
                        },
                    )

                    if (visibility.canHideForMe) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                        MenuItem(
                            icon = Icons.Outlined.VisibilityOff,
                            text = if (visibility.isReply) "Hide reply for me" else "Hide post for me",
                            onClick = { showHideForMeDialog = true },
                        )
                    }

                    if (visibility.canHideReplyForEveryone) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                        MenuItem(
                            icon = Icons.Outlined.VisibilityOff,
                            text = if (visibility.isReplyHiddenByThreadgate) "Show reply for everyone" else "Hide reply for everyone",
                            onClick = { showHideReplyDialog = true },
                        )
                    }

                    if (visibility.canDetachQuote) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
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
                            },
                        )
                    }

                    if (visibility.canEditInteractionSettings) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                        MenuItem(
                            icon = Icons.Outlined.Lock,
                            text = "Edit interaction settings",
                            onClick = {
                                actions.onEditInteractionSettings()
                                onDismiss()
                            },
                        )
                    }
                }
            }

            // Group 3: Non-author moderation items
            if (!visibility.isAuthor) {
                val handle = target.authorHandle.ifBlank { target.authorDid }
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column {
                        MenuItem(
                            icon = Icons.AutoMirrored.Outlined.VolumeMute,
                            text = if (visibility.isAuthorMuted) "Unmute @$handle" else "Mute @$handle",
                            onClick = {
                                actions.onMuteAuthor()
                                onDismiss()
                            },
                        )

                        if (!visibility.isAuthorBlocked) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                                modifier = Modifier.padding(horizontal = 16.dp),
                            )
                            MenuItem(
                                icon = Icons.Outlined.Block,
                                text = "Block @$handle",
                                onClick = {
                                    actions.onBlockAuthor()
                                    onDismiss()
                                },
                            )
                        }

                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )

                        MenuItem(
                            icon = Icons.Outlined.Flag,
                            text = "Report post",
                            textColor = MaterialTheme.colorScheme.error,
                            iconTint = MaterialTheme.colorScheme.error,
                            badgeColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                            onClick = {
                                actions.onReport()
                                onDismiss()
                            },
                        )
                    }
                }
            }

            // Group 4: Delete post (Author only)
            if (visibility.canDelete) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    MenuItem(
                        icon = Icons.Outlined.Delete,
                        text = "Delete post",
                        textColor = MaterialTheme.colorScheme.error,
                        iconTint = MaterialTheme.colorScheme.error,
                        badgeColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                        onClick = { showDeleteDialog = true },
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun MenuItem(
    icon: ImageVector,
    text: String,
    textColor: Color = MaterialTheme.colorScheme.onSurface,
    iconTint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    badgeColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(vertical = 12.dp, horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(badgeColor),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(modifier = Modifier.width(14.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = textColor,
        )
    }
}
