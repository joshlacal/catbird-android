package blue.catbird.ui.conversation

import android.net.Uri
import blue.catbird.domain.model.Member
import blue.catbird.services.mls.DeliveryStatus
import blue.catbird.services.mls.MLSImageEmbed
import blue.catbird.services.mls.OptimisticMessage
import blue.catbird.services.mls.PostEmbed
import blue.catbird.services.mls.ReactionSummary
import blue.catbird.services.mls.SystemMessageType
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * UI state for the conversation detail screen
 *
 * Represents the complete UI state including messages, members, loading states,
 * and user input. This is designed to be consumed by ConversationDetailScreen.
 */
data class ConversationDetailUiState(
    val conversationId: String = "",
    val conversationTitle: String = "",
    val currentUserDid: String? = null,
    val members: List<Member> = emptyList(),
    val messageGroups: List<MessageGroup> = emptyList(),
    val typingIndicator: TypingIndicatorState = TypingIndicatorState.None,
    val messageInput: String = "",
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val isSending: Boolean = false,
    val isAddingMember: Boolean = false,
    val error: ErrorState? = null,
    val hasMoreMessages: Boolean = true,
    val connectionState: ConnectionState = ConnectionState.Disconnected,
    val isRefreshing: Boolean = false,
    val reactionsMap: Map<String, List<ReactionSummary>> = emptyMap(),
    val selectedImageUri: Uri? = null,
    val isUploadingImage: Boolean = false,
    val optimisticMessages: List<OptimisticMessage> = emptyList(),
    val selectedPostEmbed: PostEmbed? = null
) {
    /**
     * Check if the conversation is ready for messaging
     */
    val isReady: Boolean
        get() = !isLoading && error == null && conversationId.isNotEmpty()

    /**
     * Check if there are any messages
     */
    val hasMessages: Boolean
        get() = messageGroups.isNotEmpty()

    /**
     * Whether the composer should allow editing/attachments.
     */
    val isMessageComposerEnabled: Boolean
        get() = isReady && !isSending && !isUploadingImage

    /**
     * Check if the send button should be enabled
     */
    val canSendMessage: Boolean
        get() = isMessageComposerEnabled &&
            (messageInput.isNotBlank() || selectedImageUri != null || selectedPostEmbed != null)

    /**
     * Get display title (fallback to member names if no title)
     */
    val displayTitle: String
        get() = conversationTitle.ifEmpty {
            members.takeIf { it.isNotEmpty() }
                ?.joinToString(", ") { it.effectiveDisplayName }
                ?: "Conversation"
        }
}

/**
 * Represents a group of messages by date
 * Used to show date separators in the message list
 */
data class MessageGroup(
    val date: Date,
    val messages: List<MessageUiModel>
) {
    /**
     * Formatted date header for the group
     */
    val dateHeader: String
        get() = formatDateHeader(date)

    private fun formatDateHeader(date: Date): String {
        val now = Date()
        val calendar = java.util.Calendar.getInstance()
        calendar.time = now

        val messageCalendar = java.util.Calendar.getInstance()
        messageCalendar.time = date

        // Check if today
        if (calendar.get(java.util.Calendar.YEAR) == messageCalendar.get(java.util.Calendar.YEAR) &&
            calendar.get(java.util.Calendar.DAY_OF_YEAR) == messageCalendar.get(java.util.Calendar.DAY_OF_YEAR)
        ) {
            return "Today"
        }

        // Check if yesterday
        calendar.add(java.util.Calendar.DAY_OF_YEAR, -1)
        if (calendar.get(java.util.Calendar.YEAR) == messageCalendar.get(java.util.Calendar.YEAR) &&
            calendar.get(java.util.Calendar.DAY_OF_YEAR) == messageCalendar.get(java.util.Calendar.DAY_OF_YEAR)
        ) {
            return "Yesterday"
        }

        // Format as date
        val dateFormat = SimpleDateFormat("MMMM d, yyyy", Locale.getDefault())
        return dateFormat.format(date)
    }
}

/**
 * UI model for a single message
 * Contains all information needed to display a message bubble
 */
data class MessageUiModel(
    val messageId: String,
    val conversationId: String,
    val senderDid: String,
    val senderName: String,
    val text: String,
    val timestamp: Date,
    val status: MessageStatus,
    val isFromCurrentUser: Boolean,
    val needsDecryption: Boolean = false,
    val isErrored: Boolean = false,
    val errorMessage: String? = null,
    val systemMessageType: SystemMessageType? = null,
    val actorDisplayName: String? = null,
    val targetDisplayName: String? = null,
    val reactions: List<ReactionSummary> = emptyList(),
    val imageEmbed: MLSImageEmbed? = null,
    val postEmbed: PostEmbed? = null,
    val contentWarning: String? = null,
    val readByCount: Int = 0,
    val isOptimistic: Boolean = false,
    val optimisticLocalId: String? = null
) {
    val isSystemMessage: Boolean
        get() = systemMessageType != null

    /**
     * Formatted time for display (e.g., "3:45 PM")
     */
    val formattedTime: String
        get() {
            val timeFormat = SimpleDateFormat("h:mm a", Locale.getDefault())
            return timeFormat.format(timestamp)
        }

    /**
     * Check if this message should show the sender name
     * (only for received messages in group conversations)
     */
    fun shouldShowSender(isGroupConversation: Boolean): Boolean {
        return !isFromCurrentUser && isGroupConversation
    }

    /**
     * Check if this message can be retried
     */
    val canRetry: Boolean
        get() = isErrored && isFromCurrentUser && status == MessageStatus.Failed
}

/**
 * Message delivery/read status
 */
enum class MessageStatus {
    Sending,    // Message is being sent
    Sent,       // Message has been sent to server
    Delivered,  // Message has been delivered to recipient(s)
    Read,       // Message has been read by recipient(s)
    Failed;     // Message failed to send

    /**
     * Get status text for display
     */
    fun toDisplayString(): String = when (this) {
        Sending -> "Sending..."
        Sent -> "Sent"
        Delivered -> "Delivered"
        Read -> "Read"
        Failed -> "Failed"
    }
}

/**
 * Typing indicator state
 */
sealed class TypingIndicatorState {
    /**
     * No one is typing
     */
    data object None : TypingIndicatorState()

    /**
     * Single user is typing
     */
    data class SingleUser(val userName: String) : TypingIndicatorState() {
        val displayText: String = "$userName is typing..."
    }

    /**
     * Multiple users are typing
     */
    data class MultipleUsers(val userNames: List<String>) : TypingIndicatorState() {
        val displayText: String = when (userNames.size) {
            0 -> ""
            1 -> "${userNames[0]} is typing..."
            2 -> "${userNames[0]} and ${userNames[1]} are typing..."
            else -> "${userNames[0]}, ${userNames[1]}, and ${userNames.size - 2} others are typing..."
        }
    }
}

/**
 * Error state for the conversation detail screen
 */
sealed class ErrorState(
    val message: String,
    val retryable: Boolean = false
) {
    /**
     * Failed to load conversation
     */
    data object ConversationNotFound : ErrorState(
        message = "Conversation not found",
        retryable = false
    )

    /**
     * Failed to load messages
     */
    data class LoadMessagesFailed(val errorMessage: String) : ErrorState(
        message = errorMessage,
        retryable = true
    )

    /**
     * Failed to send message
     */
    data class SendMessageFailed(val errorMessage: String) : ErrorState(
        message = errorMessage,
        retryable = true
    )

    /**
     * Failed to add member
     */
    data class AddMemberFailed(val errorMessage: String) : ErrorState(
        message = errorMessage,
        retryable = true
    )

    /**
     * Decryption failed
     */
    data class DecryptionFailed(val messageId: String) : ErrorState(
        message = "Failed to decrypt message",
        retryable = true
    )

    /**
     * Network connection error
     */
    data class NetworkError(val errorMessage: String) : ErrorState(
        message = errorMessage,
        retryable = true
    )

    /**
     * Generic error
     */
    data class Generic(val errorMessage: String) : ErrorState(
        message = errorMessage,
        retryable = true
    )
}

/**
 * Connection state for real-time messaging
 */
enum class ConnectionState {
    Disconnected,
    Connecting,
    Connected,
    Reconnecting,
    Error;

    /**
     * Check if connected
     */
    val isConnected: Boolean
        get() = this == Connected

    /**
     * Get display text for connection state
     */
    fun toDisplayString(): String = when (this) {
        Disconnected -> "Disconnected"
        Connecting -> "Connecting..."
        Connected -> "Connected"
        Reconnecting -> "Reconnecting..."
        Error -> "Connection Error"
    }
}

/**
 * Helper function to group messages by date
 */
fun List<MessageUiModel>.groupByDate(): List<MessageGroup> {
    val calendar = java.util.Calendar.getInstance()

    return this
        .groupBy { message ->
            calendar.time = message.timestamp
            calendar.set(java.util.Calendar.HOUR_OF_DAY, 0)
            calendar.set(java.util.Calendar.MINUTE, 0)
            calendar.set(java.util.Calendar.SECOND, 0)
            calendar.set(java.util.Calendar.MILLISECOND, 0)
            calendar.time
        }
        .map { (date, messages) ->
            MessageGroup(date, messages.sortedBy { it.timestamp })
        }
        .sortedBy { it.date }
}
