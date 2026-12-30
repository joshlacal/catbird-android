package blue.catbird.feature.chat.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.MessageDeliveryStatus
import blue.catbird.theme.CatbirdGradients
import blue.catbird.theme.LocalAccentColor
import blue.catbird.theme.ReceivedBubbleShape
import blue.catbird.theme.SentBubbleShape

/**
 * Shared slot-based message bubble chrome for both MLS and Bluesky direct messages.
 *
 * Callers supply explicit [bubbleBackgroundColor] and [rowHighlightColor] so protocol-specific
 * styling (MLS row-level highlight + SentBubble vs Bluesky bubble-level tertiary highlight +
 * primaryContainer) is preserved without duplicating bubble layout, quoted replies, retry
 * affordances, or delivery footers.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ChatMessageBubbleShell(
    isOwn: Boolean,
    maxWidth: Dp,
    bubbleBackgroundColor: Color,
    timestampMs: Long,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    bubbleBackgroundBrush: Brush? = null,
    rowHighlightColor: Color = Color.Transparent,
    showSenderName: Boolean = false,
    senderName: String? = null,
    senderColor: Color = MaterialTheme.colorScheme.primary,
    hasReplyRef: Boolean = false,
    replyParentName: String? = null,
    replyParentPreview: String? = null,
    isReplyParentUnavailable: Boolean = false,
    onQuotedParentClick: () -> Unit = {},
    deliveryStatus: MessageDeliveryStatus = MessageDeliveryStatus.DELIVERED,
    onRetrySend: (() -> Unit)? = null,
    overlayMenu: (@Composable BoxScope.() -> Unit)? = null,
    translation: (@Composable ColumnScope.() -> Unit)? = null,
    reactions: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val isFailed = deliveryStatus.isFailed

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .background(rowHighlightColor),
        horizontalAlignment = if (isOwn) Alignment.End else Alignment.Start,
    ) {
        if (showSenderName && !senderName.isNullOrBlank()) {
            Text(
                text = senderName,
                style = MaterialTheme.typography.labelMedium,
                color = senderColor,
                modifier =
                    Modifier.padding(
                        start = if (!isOwn) 12.dp else 0.dp,
                        end = if (isOwn) 12.dp else 0.dp,
                        bottom = 2.dp,
                    ),
            )
        }

        if (hasReplyRef) {
            QuotedParentChip(
                senderName = replyParentName,
                preview = replyParentPreview,
                isUnavailable = isReplyParentUnavailable,
                maxWidth = maxWidth,
                onClick = onQuotedParentClick,
            )
            Spacer(modifier = Modifier.height(2.dp))
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (isOwn) Arrangement.End else Arrangement.Start,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (isOwn && isFailed && onRetrySend != null) {
                FailedMessageRetryButton(onClick = onRetrySend)
                Spacer(modifier = Modifier.width(4.dp))
            }

            Box {
                val bubbleShape = if (isOwn) SentBubbleShape else ReceivedBubbleShape
                Box(
                    modifier =
                        Modifier
                            .widthIn(max = maxWidth)
                            .clip(bubbleShape)
                            .bubbleSurfaceBackground(
                                shape = bubbleShape,
                                color = bubbleBackgroundColor,
                                brush = bubbleBackgroundBrush,
                            ).combinedClickable(
                                onClick = {
                                    if (isFailed) {
                                        onRetrySend?.invoke()
                                    }
                                },
                                onLongClick = onLongClick,
                            ).padding(horizontal = 12.dp, vertical = 8.dp),
                    content = content,
                )

                overlayMenu?.invoke(this)
            }
        }

        translation?.invoke(this)

        reactions?.invoke(this)

        Spacer(modifier = Modifier.height(2.dp))

        MessageDeliveryFooter(
            timestampMs = timestampMs,
            deliveryStatus = deliveryStatus,
            isOwn = isOwn,
            onRetryClick = if (isFailed) onRetrySend else null,
        )
    }
}

private fun Modifier.bubbleSurfaceBackground(
    shape: Shape,
    color: Color,
    brush: Brush?,
): Modifier =
    if (brush != null) {
        background(brush, shape)
    } else {
        background(color, shape)
    }

/**
 * Resolved per-message bubble palette shared by MLS and Bluesky conversation screens.
 */
@Immutable
internal data class ChatBubbleStyle(
    val senderColor: Color,
    val sentGradientBrush: Brush,
    val sentTextColor: Color,
    val normalBackgroundColor: Color,
)

/**
 * Computes deterministic sender color, sent-bubble gradient/content color, and normal bubble
 * background color for a chat message.
 *
 * When [ownFallbackColor] is null, falls back to the leading stop of [CatbirdGradients.sentBubbleColors].
 */
@Composable
internal fun rememberChatBubbleStyle(
    senderDid: String,
    isOwn: Boolean,
    isFailed: Boolean,
    ownFallbackColor: Color? = null,
): ChatBubbleStyle {
    val senderColor =
        remember(senderDid) {
            senderColorForDid(senderDid)
        }
    val accent = LocalAccentColor.current
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val sentGradientBrush =
        remember(accent, isDark) {
            CatbirdGradients.sentBubbleBrush(accentColor = accent, darkTheme = isDark)
        }
    val sentTextColor =
        remember(accent, isDark) {
            CatbirdGradients.sentBubbleContentColor(accentColor = accent, darkTheme = isDark)
        }
    val resolvedOwnFallbackColor =
        ownFallbackColor
            ?: remember(accent, isDark) {
                CatbirdGradients.sentBubbleColors(accentColor = accent, darkTheme = isDark).first()
            }
    val normalBackgroundColor =
        when {
            isFailed -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.8f)
            isOwn -> resolvedOwnFallbackColor
            else -> MaterialTheme.colorScheme.surfaceContainerHigh
        }
    return ChatBubbleStyle(
        senderColor = senderColor,
        sentGradientBrush = sentGradientBrush,
        sentTextColor = sentTextColor,
        normalBackgroundColor = normalBackgroundColor,
    )
}
