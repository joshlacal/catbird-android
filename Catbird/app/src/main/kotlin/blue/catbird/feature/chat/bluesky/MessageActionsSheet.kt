package blue.catbird.feature.chat.bluesky

import androidx.compose.runtime.Composable
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.MessageDeliveryStatus
import blue.catbird.feature.chat.components.ChatMessageActionsSheet

/**
 * Bottom sheet shown on long-pressing a Bluesky DM message.
 * Delegates to the shared [ChatMessageActionsSheet].
 */
@Composable
fun MessageActionsSheet(
    message: BlueskyMessage,
    isRequest: Boolean,
    onDismiss: () -> Unit,
    onReact: (String) -> Unit,
    onReply: () -> Unit,
    onDeleteForSelf: () -> Unit,
    onReport: () -> Unit,
    onTranslate: ((String) -> Unit)? = null,
) {
    val isUnsettled = message.isPending || message.deliveryStatus != MessageDeliveryStatus.DELIVERED
    ChatMessageActionsSheet(
        copyableText = message.text.takeIf { it.isNotBlank() },
        canReact = !isRequest && !message.isDeleted && !isUnsettled,
        canReply = !message.isDeleted && !isUnsettled,
        onDismiss = onDismiss,
        onReact = onReact,
        onReply = onReply,
        onDeleteForSelf = if (!isUnsettled) onDeleteForSelf else null,
        onReport = if (!isUnsettled && !message.isFromMe) onReport else null,
        onTranslate = if (!message.isDeleted) onTranslate else null,
    )
}
