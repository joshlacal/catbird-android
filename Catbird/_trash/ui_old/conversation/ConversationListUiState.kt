package blue.catbird.ui.conversation

import blue.catbird.domain.model.Conversation
import blue.catbird.domain.model.Member
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * UI state for the conversation list screen
 *
 * This sealed interface represents the different states the conversation list can be in.
 * Following the MVI/MVVM pattern for unidirectional data flow.
 *
 * States:
 * - [Loading]: Initial state when loading conversations
 * - [Success]: Successfully loaded conversations with data
 * - [Error]: Failed to load conversations with error details
 */
sealed interface ConversationListUiState {
    /**
     * Loading state - shown when initially fetching conversations
     * or when refreshing the entire list
     */
    data object Loading : ConversationListUiState

    /**
     * Success state - conversations loaded successfully
     *
     * @property conversations List of conversation UI models to display
     * @property isRefreshing Whether a background refresh is in progress
     */
    data class Success(
        val conversations: List<ConversationUiModel>,
        val isRefreshing: Boolean = false
    ) : ConversationListUiState

    /**
     * Error state - failed to load conversations
     *
     * @property message User-friendly error message
     * @property canRetry Whether the user can retry the operation
     * @property throwable The underlying exception (for debugging)
     */
    data class Error(
        val message: String,
        val canRetry: Boolean = true,
        val throwable: Throwable? = null
    ) : ConversationListUiState
}

/**
 * UI model for displaying a conversation in the list
 *
 * This model transforms the domain [Conversation] model into a presentation-friendly format
 * with pre-computed display values, formatted timestamps, and UI-specific properties.
 *
 * @property conversationId Unique identifier for the conversation
 * @property title Optional conversation title set by users
 * @property displayName Computed display name (title or member names)
 * @property avatarUrl Optional URL for conversation avatar
 * @property lastMessagePreview Preview text of the last message
 * @property lastMessageTime Human-readable time of last message
 * @property lastMessageTimestamp Raw timestamp for sorting
 * @property unreadCount Number of unread messages
 * @property hasUnread Whether there are unread messages
 * @property members List of conversation members
 * @property memberCount Total number of members
 * @property isActive Whether the conversation is active
 * @property needsRejoin Whether the conversation needs to be rejoined
 * @property statusBadge Optional status badge (e.g., "Needs Rejoin")
 */
data class ConversationUiModel(
    val conversationId: String,
    val title: String?,
    val displayName: String,
    val avatarUrl: String?,
    val lastMessagePreview: String,
    val lastMessageTime: String,
    val lastMessageTimestamp: Long,
    val unreadCount: Int,
    val hasUnread: Boolean,
    val members: List<MemberUiModel>,
    val memberCount: Int,
    val isActive: Boolean,
    val needsRejoin: Boolean,
    val statusBadge: String?
) {
    companion object {
        /**
         * Convert domain Conversation to UI model
         *
         * @param conversation Domain conversation model
         * @param lastMessage Optional last message text for preview
         * @return UI model ready for display
         */
        fun fromDomain(
            conversation: Conversation,
            lastMessage: String? = null
        ): ConversationUiModel {
            val lastMessageAt = conversation.lastMessageAt
            val (formattedTime, timestamp) = if (lastMessageAt != null) {
                formatLastMessageTime(lastMessageAt) to lastMessageAt.time
            } else {
                "No messages yet" to 0L
            }

            return ConversationUiModel(
                conversationId = conversation.conversationID,
                title = conversation.title,
                displayName = conversation.displayName,
                avatarUrl = conversation.avatarURL,
                lastMessagePreview = lastMessage ?: "Tap to start messaging",
                lastMessageTime = formattedTime,
                lastMessageTimestamp = timestamp,
                unreadCount = conversation.unreadCount,
                hasUnread = conversation.unreadCount > 0,
                members = conversation.members.map { MemberUiModel.fromDomain(it) },
                memberCount = conversation.memberCount,
                isActive = conversation.isActive,
                needsRejoin = conversation.needsRejoin,
                statusBadge = when {
                    !conversation.isActive -> "Inactive"
                    else -> null
                }
            )
        }

        /**
         * Format last message timestamp to human-readable time
         *
         * Examples:
         * - "Just now" (< 1 minute)
         * - "5m ago" (< 1 hour)
         * - "2h ago" (< 24 hours)
         * - "Yesterday" (yesterday)
         * - "Mon" (this week)
         * - "Dec 5" (this year)
         * - "12/5/23" (older)
         *
         * @param date The timestamp to format
         * @return Human-readable time string
         */
        private fun formatLastMessageTime(date: Date): String {
            val now = System.currentTimeMillis()
            val diff = now - date.time

            return when {
                // Less than 1 minute
                diff < TimeUnit.MINUTES.toMillis(1) -> "Just now"

                // Less than 1 hour - show minutes
                diff < TimeUnit.HOURS.toMillis(1) -> {
                    val minutes = TimeUnit.MILLISECONDS.toMinutes(diff)
                    "${minutes}m ago"
                }

                // Less than 24 hours - show hours
                diff < TimeUnit.DAYS.toMillis(1) -> {
                    val hours = TimeUnit.MILLISECONDS.toHours(diff)
                    "${hours}h ago"
                }

                // Yesterday
                diff < TimeUnit.DAYS.toMillis(2) && isYesterday(date) -> "Yesterday"

                // This week - show day name
                diff < TimeUnit.DAYS.toMillis(7) && isSameWeek(date) -> {
                    SimpleDateFormat("EEE", Locale.getDefault()).format(date)
                }

                // This year - show month and day
                isSameYear(date) -> {
                    SimpleDateFormat("MMM d", Locale.getDefault()).format(date)
                }

                // Older - show full date
                else -> {
                    SimpleDateFormat("M/d/yy", Locale.getDefault()).format(date)
                }
            }
        }

        /**
         * Check if date is yesterday
         */
        private fun isYesterday(date: Date): Boolean {
            val yesterday = Date(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1))
            return isSameDay(date, yesterday)
        }

        /**
         * Check if date is in the same week as today
         */
        private fun isSameWeek(date: Date): Boolean {
            val now = Date()
            val diff = now.time - date.time
            return diff < TimeUnit.DAYS.toMillis(7)
        }

        /**
         * Check if date is in the same year as today
         */
        private fun isSameYear(date: Date): Boolean {
            val nowYear = SimpleDateFormat("yyyy", Locale.getDefault()).format(Date())
            val dateYear = SimpleDateFormat("yyyy", Locale.getDefault()).format(date)
            return nowYear == dateYear
        }

        /**
         * Check if two dates are on the same day
         */
        private fun isSameDay(date1: Date, date2: Date): Boolean {
            val format = SimpleDateFormat("yyyyMMdd", Locale.getDefault())
            return format.format(date1) == format.format(date2)
        }
    }
}

/**
 * UI model for displaying a conversation member
 *
 * @property memberId Unique member identifier
 * @property did Decentralized identifier
 * @property handle User handle (e.g., @user.bsky.social)
 * @property displayName User's display name
 * @property effectiveDisplayName Best display name to show
 * @property isAdmin Whether the member is an admin
 * @property isActive Whether the member is currently active
 * @property role Member's role in the conversation
 */
data class MemberUiModel(
    val memberId: String,
    val did: String,
    val handle: String?,
    val displayName: String?,
    val effectiveDisplayName: String,
    val isAdmin: Boolean,
    val isActive: Boolean,
    val role: String
) {
    companion object {
        /**
         * Convert domain Member to UI model
         *
         * @param member Domain member model
         * @return UI model ready for display
         */
        fun fromDomain(member: Member): MemberUiModel {
            return MemberUiModel(
                memberId = member.memberID,
                did = member.did,
                handle = member.handle,
                displayName = member.displayName,
                effectiveDisplayName = member.effectiveDisplayName,
                isAdmin = member.isAdmin,
                isActive = member.isActive,
                role = member.role
            )
        }
    }
}

/**
 * Timestamp formatting utilities for UI display
 */
object TimestampFormatter {
    private val timeFormat = SimpleDateFormat("h:mm a", Locale.getDefault())
    private val dateFormat = SimpleDateFormat("MMM d", Locale.getDefault())
    private val fullDateFormat = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())

    /**
     * Format timestamp for message display
     *
     * @param timestamp Unix timestamp in milliseconds
     * @return Formatted time string
     */
    fun formatMessageTime(timestamp: Long): String {
        val date = Date(timestamp)
        val now = Date()
        val diff = now.time - timestamp

        return when {
            diff < TimeUnit.HOURS.toMillis(24) && isSameDay(date, now) -> {
                timeFormat.format(date)
            }
            diff < TimeUnit.DAYS.toMillis(7) && isSameWeek(date) -> {
                SimpleDateFormat("EEE h:mm a", Locale.getDefault()).format(date)
            }
            isSameYear(date) -> {
                dateFormat.format(date)
            }
            else -> {
                fullDateFormat.format(date)
            }
        }
    }

    /**
     * Format timestamp for full date display
     *
     * @param date Date to format
     * @return Formatted date string
     */
    fun formatFullDate(date: Date): String {
        return fullDateFormat.format(date)
    }

    private fun isSameDay(date1: Date, date2: Date): Boolean {
        val format = SimpleDateFormat("yyyyMMdd", Locale.getDefault())
        return format.format(date1) == format.format(date2)
    }

    private fun isSameWeek(date: Date): Boolean {
        val now = Date()
        val diff = now.time - date.time
        return diff < TimeUnit.DAYS.toMillis(7)
    }

    private fun isSameYear(date: Date): Boolean {
        val nowYear = SimpleDateFormat("yyyy", Locale.getDefault()).format(Date())
        val dateYear = SimpleDateFormat("yyyy", Locale.getDefault()).format(date)
        return nowYear == dateYear
    }
}
