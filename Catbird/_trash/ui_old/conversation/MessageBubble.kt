package blue.catbird.ui.conversation

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.graphics.Bitmap
import blue.catbird.services.mls.LinkPreview
import blue.catbird.services.mls.MLSImageCache
import blue.catbird.services.mls.ReactionSummary
import blue.catbird.ui.conversation.components.FullscreenImageView
import blue.catbird.ui.conversation.components.ImageMessageView
import blue.catbird.ui.conversation.components.LinkCardShimmer
import blue.catbird.ui.conversation.components.LinkCardView
import blue.catbird.ui.conversation.components.PostEmbedView
import blue.catbird.ui.conversation.components.ReactionBar
import blue.catbird.ui.conversation.components.SensitiveContentOverlay
import blue.catbird.ui.theme.CatbirdCustomShapes
import blue.catbird.ui.theme.CatbirdTextStyles
import blue.catbird.ui.theme.CatbirdTheme

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MessageBubble(
    message: MessageUiModel,
    isGroupConversation: Boolean,
    onRetry: (String) -> Unit,
    onDelete: (String) -> Unit,
    onToggleReaction: (String, String) -> Unit = { _, _ -> },
    onShowReactionDetails: (String) -> Unit = {},
    onRetryOptimistic: (String) -> Unit = {},
    onDismissOptimistic: (String) -> Unit = {},
    imageCache: MLSImageCache? = null,
    linkPreview: LinkPreview? = null,
    modifier: Modifier = Modifier
) {
    var showMenu by remember { mutableStateOf(false) }
    var showReactionPicker by remember { mutableStateOf(false) }
    var fullscreenBitmap by remember { mutableStateOf<Bitmap?>(null) }
    val clipboardManager = LocalClipboardManager.current
    val spacing = CatbirdTheme.spacing
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val maxBubbleWidth = when {
        screenWidthDp >= 840 -> 460.dp
        screenWidthDp >= 600 -> 400.dp
        else -> 320.dp
    }

    // Determine alignment based on sender
    val alignment = if (message.isFromCurrentUser) {
        Alignment.CenterEnd
    } else {
        Alignment.CenterStart
    }

    // Optimistic SENDING messages get reduced alpha
    val bubbleAlpha = if (message.isOptimistic && message.status == MessageStatus.Sending) 0.7f else 1f

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = spacing.large, vertical = spacing.xSmall),
        contentAlignment = alignment
    ) {
        Column(
            horizontalAlignment = if (message.isFromCurrentUser) {
                Alignment.End
            } else {
                Alignment.Start
            }
        ) {
            // Sender name (for received messages in group conversations)
            if (message.shouldShowSender(isGroupConversation)) {
                Text(
                    text = message.senderName,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = spacing.large, bottom = spacing.xSmall)
                )
            }

            // Message bubble
            Surface(
                shape = if (message.isFromCurrentUser) {
                    CatbirdCustomShapes.MessageBubbleSent
                } else {
                    CatbirdCustomShapes.MessageBubbleReceived
                },
                color = if (message.isFromCurrentUser) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                modifier = Modifier
                    .widthIn(max = maxBubbleWidth)
                    .alpha(bubbleAlpha)
                    .combinedClickable(
                        onClick = {
                            // Tap-to-retry for failed optimistic messages
                            if (message.isOptimistic && message.status == MessageStatus.Failed && message.optimisticLocalId != null) {
                                onRetryOptimistic(message.optimisticLocalId)
                            }
                        },
                        onLongClick = { showMenu = true }
                    )
            ) {
                Column(
                    modifier = Modifier.padding(spacing.large)
                ) {
                    // Sensitive content overlay (wraps media + text when CW present)
                    val contentBlock: @Composable () -> Unit = {
                        Column {
                            // Image embed (if present)
                            if (message.imageEmbed != null && imageCache != null) {
                                ImageMessageView(
                                    embed = message.imageEmbed,
                                    imageCache = imageCache,
                                    onTap = { bmp -> fullscreenBitmap = bmp },
                                    modifier = Modifier.padding(
                                        bottom = if (message.text.isNotBlank() && message.text != "[image]") {
                                            spacing.small
                                        } else {
                                            0.dp
                                        }
                                    )
                                )
                            }

                            // Post embed (if present)
                            if (message.postEmbed != null) {
                                PostEmbedView(
                                    post = message.postEmbed,
                                    modifier = Modifier.padding(
                                        bottom = if (message.text.isNotBlank()) spacing.small else 0.dp
                                    )
                                )
                            }

                            // Message text (skip if it's just the "[image]" placeholder)
                            if (message.text != "[image]" || message.imageEmbed == null) {
                                MessageText(
                                    message = message,
                                    color = if (message.isFromCurrentUser) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                            }

                            // Link card preview (for first URL in message)
                            if (linkPreview != null) {
                                LinkCardView(
                                    preview = linkPreview,
                                    modifier = Modifier.padding(top = spacing.small)
                                )
                            }
                        }
                    }

                    if (message.contentWarning != null) {
                        SensitiveContentOverlay(
                            contentWarning = message.contentWarning,
                            content = contentBlock
                        )
                    } else {
                        contentBlock()
                    }

                    // Timestamp and status
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.End,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = spacing.xSmall)
                    ) {
                        Text(
                            text = message.formattedTime,
                            style = CatbirdTextStyles.Timestamp,
                            color = if (message.isFromCurrentUser) {
                                MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f)
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                            }
                        )

                        // Status indicator (for sent messages only)
                        if (message.isFromCurrentUser) {
                            Spacer(modifier = Modifier.width(spacing.xSmall))
                            MessageStatusIndicator(
                                status = message.status,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f)
                            )
                        }
                    }

                    // Error message with retry button
                    if (message.isErrored && message.canRetry) {
                        ErrorRetryButton(
                            errorMessage = message.errorMessage ?: "Failed to send",
                            onRetry = { onRetry(message.messageId) },
                            modifier = Modifier.padding(top = spacing.small)
                        )
                    }
                }
            }

            // Reaction bar
            if (message.reactions.isNotEmpty() || showReactionPicker) {
                ReactionBar(
                    reactions = message.reactions,
                    onToggleReaction = { emoji ->
                        onToggleReaction(message.messageId, emoji)
                    },
                    onLongPressReaction = {
                        onShowReactionDetails(message.messageId)
                    }
                )
            }

            // Context menu
            DropdownMenu(
                expanded = showMenu,
                onDismissRequest = { showMenu = false }
            ) {
                // Copy
                DropdownMenuItem(
                    text = { Text("Copy") },
                    onClick = {
                        clipboardManager.setText(AnnotatedString(message.text))
                        showMenu = false
                    }
                )

                // React
                DropdownMenuItem(
                    text = { Text("React") },
                    onClick = {
                        showReactionPicker = true
                        showMenu = false
                    }
                )

                // Delete (only for own messages)
                if (message.isFromCurrentUser) {
                    DropdownMenuItem(
                        text = { Text("Delete") },
                        onClick = {
                            onDelete(message.messageId)
                            showMenu = false
                        }
                    )
                }
            }
        }
    }

    // Fullscreen image overlay
    fullscreenBitmap?.let { bmp ->
        FullscreenImageView(
            bitmap = bmp,
            altText = message.imageEmbed?.altText,
            onDismiss = { fullscreenBitmap = null }
        )
    }
}

/**
 * Message text with special handling for encrypted/expired messages
 */
@Composable
private fun MessageText(
    message: MessageUiModel,
    color: Color
) {
    when {
        message.needsDecryption -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(CatbirdTheme.spacing.small)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = color
                )
                Text(
                    text = "Decrypting...",
                    style = MaterialTheme.typography.bodyMedium,
                    fontStyle = FontStyle.Italic,
                    color = color.copy(alpha = 0.7f)
                )
            }
        }
        message.text.startsWith("[") && message.text.endsWith("]") -> {
            // System message style (e.g., "[Message expired]", "[Encrypted]")
            Text(
                text = message.text,
                style = MaterialTheme.typography.bodyMedium,
                fontStyle = FontStyle.Italic,
                color = color.copy(alpha = 0.7f)
            )
        }
        else -> {
            Text(
                text = message.text,
                style = CatbirdTextStyles.MessageText,
                color = color
            )
        }
    }
}

/**
 * Status indicator icon for message delivery state
 */
@Composable
private fun MessageStatusIndicator(
    status: MessageStatus,
    tint: Color,
    modifier: Modifier = Modifier
) {
    when (status) {
        MessageStatus.Sending -> {
            Icon(
                imageVector = Icons.Default.Schedule,
                contentDescription = "Sending",
                modifier = modifier.size(14.dp),
                tint = tint
            )
        }
        MessageStatus.Sent -> {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = "Sent",
                modifier = modifier.size(14.dp),
                tint = tint
            )
        }
        MessageStatus.Delivered -> {
            // Double check mark for delivered
            Row(
                horizontalArrangement = Arrangement.spacedBy((-6).dp),
                modifier = modifier
            ) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = "Delivered",
                    modifier = Modifier.size(14.dp),
                    tint = tint
                )
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = tint
                )
            }
        }
        MessageStatus.Read -> {
            // Blue double check mark for read
            Row(
                horizontalArrangement = Arrangement.spacedBy((-6).dp),
                modifier = modifier
            ) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = "Read",
                    modifier = Modifier.size(14.dp),
                    tint = Color(0xFF4FC3F7)
                )
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = Color(0xFF4FC3F7)
                )
            }
        }
        MessageStatus.Failed -> {
            Icon(
                imageVector = Icons.Default.ErrorOutline,
                contentDescription = "Failed - Tap to retry",
                modifier = modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.error
            )
        }
    }
}

/**
 * Error message with retry button
 */
@Composable
private fun ErrorRetryButton(
    errorMessage: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onRetry,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(CatbirdTheme.spacing.small),
            modifier = Modifier.padding(
                horizontal = CatbirdTheme.spacing.medium,
                vertical = CatbirdTheme.spacing.small,
            )
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Error",
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(16.dp)
            )
            Column {
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Tap to retry",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.7f)
                )
            }
        }
    }
}

/**
 * Date separator for message groups
 */
@Composable
fun DateSeparator(
    dateText: String,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = CatbirdTheme.spacing.large),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(CatbirdTheme.spacing.medium),
            color = MaterialTheme.colorScheme.surfaceContainerHigh
        ) {
            Text(
                text = dateText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(
                    horizontal = CatbirdTheme.spacing.medium,
                    vertical = CatbirdTheme.spacing.xSmall,
                )
            )
        }
    }
}

/**
 * Typing indicator bubble
 */
@Composable
fun TypingIndicatorBubble(
    typingState: TypingIndicatorState,
    modifier: Modifier = Modifier
) {
    if (typingState is TypingIndicatorState.None) {
        return
    }

    val displayText = when (typingState) {
        is TypingIndicatorState.SingleUser -> typingState.displayText
        is TypingIndicatorState.MultipleUsers -> typingState.displayText
        else -> return
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = CatbirdTheme.spacing.large, vertical = CatbirdTheme.spacing.small),
        contentAlignment = Alignment.CenterStart
    ) {
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerHigh
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(CatbirdTheme.spacing.small),
                modifier = Modifier.padding(
                    horizontal = CatbirdTheme.spacing.medium,
                    vertical = CatbirdTheme.spacing.small,
                )
            ) {
                // Animated typing dots
                TypingDots(
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = displayText,
                    style = MaterialTheme.typography.bodySmall,
                    fontStyle = FontStyle.Italic,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                )
            }
        }
    }
}

/**
 * Animated typing dots indicator
 */
@Composable
private fun TypingDots(
    color: Color,
    modifier: Modifier = Modifier
) {
    // Simple static version - can be animated with animateFloatAsState
    Row(
        horizontalArrangement = Arrangement.spacedBy(CatbirdTheme.spacing.xSmall),
        modifier = modifier
    ) {
        repeat(3) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(color.copy(alpha = 0.7f), shape = RoundedCornerShape(50))
            )
        }
    }
}
