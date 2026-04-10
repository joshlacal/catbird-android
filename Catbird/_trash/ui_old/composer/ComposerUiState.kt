package blue.catbird.ui.composer

/**
 * UI state models for message composer
 *
 * These sealed classes represent the various states and data models
 * used by the message composer UI components.
 */

/**
 * Main UI state for the message composer
 *
 * Tracks the current state of the composer including text, attachments,
 * validation, and sending status.
 */
data class ComposerUiState(
    val text: String = "",
    val attachments: List<Attachment> = emptyList(),
    val isDraft: Boolean = false,
    val isSending: Boolean = false,
    val error: ComposerError? = null,
    val characterCount: Int = 0,
    val isValid: Boolean = false,
    val conversationId: String? = null
) {
    companion object {
        const val MAX_MESSAGE_LENGTH = 5000
        const val MAX_ATTACHMENTS = 10
    }

    /**
     * Check if the send button should be enabled
     */
    val canSend: Boolean
        get() = isValid && !isSending && (text.isNotBlank() || attachments.isNotEmpty())

    /**
     * Check if character limit is exceeded
     */
    val isOverLimit: Boolean
        get() = characterCount > MAX_MESSAGE_LENGTH

    /**
     * Check if more attachments can be added
     */
    val canAddAttachment: Boolean
        get() = attachments.size < MAX_ATTACHMENTS

    /**
     * Remaining characters before limit
     */
    val remainingCharacters: Int
        get() = MAX_MESSAGE_LENGTH - characterCount

    /**
     * Check if the composer has content
     */
    val hasContent: Boolean
        get() = text.isNotBlank() || attachments.isNotEmpty()
}

/**
 * Attachment model for the composer
 *
 * Represents a file or media attachment that will be sent with the message.
 * Currently a placeholder for Phase 2; full implementation in Phase 3/4.
 */
data class Attachment(
    val id: String,
    val type: AttachmentType,
    val uri: String,
    val fileName: String,
    val fileSize: Long,
    val mimeType: String,
    val uploadState: UploadState = UploadState.Pending,
    val uploadProgress: Float = 0f,
    val thumbnailUri: String? = null,
    val error: String? = null
) {
    companion object {
        const val MAX_FILE_SIZE = 100 * 1024 * 1024 // 100MB
    }

    /**
     * Check if attachment is ready to send
     */
    val isReady: Boolean
        get() = uploadState == UploadState.Completed

    /**
     * Check if attachment has an error
     */
    val hasError: Boolean
        get() = uploadState == UploadState.Failed || error != null

    /**
     * Display name with size
     */
    val displayInfo: String
        get() = "$fileName (${formatFileSize(fileSize)})"

    private fun formatFileSize(bytes: Long): String {
        return when {
            bytes < 1024 -> "$bytes B"
            bytes < 1024 * 1024 -> "${bytes / 1024} KB"
            else -> "${bytes / (1024 * 1024)} MB"
        }
    }
}

/**
 * Types of attachments supported
 */
enum class AttachmentType {
    IMAGE,
    VIDEO,
    AUDIO,
    DOCUMENT,
    OTHER
}

/**
 * Upload state for attachments
 */
enum class UploadState {
    Pending,
    Uploading,
    Completed,
    Failed
}

/**
 * Validation state for the composer
 */
sealed class ValidationState {
    object Valid : ValidationState()
    data class Invalid(val reason: String) : ValidationState()
    object Empty : ValidationState()
    object TooLong : ValidationState()
    object NoConversation : ValidationState()
}

/**
 * Error states for the composer
 */
sealed class ComposerError {
    data class SendFailed(val message: String, override val canRetry: Boolean = true) : ComposerError()
    data class AttachmentError(val attachmentId: String, val message: String) : ComposerError()
    data class ValidationError(val message: String) : ComposerError()
    data class NetworkError(val message: String) : ComposerError()
    data class UnknownError(val message: String) : ComposerError()

    /**
     * Get user-facing error message
     */
    val displayMessage: String
        get() = when (this) {
            is SendFailed -> "Failed to send message: $message"
            is AttachmentError -> "Attachment error: $message"
            is ValidationError -> message
            is NetworkError -> "Network error: $message"
            is UnknownError -> "An error occurred: $message"
        }

    /**
     * Check if user can retry
     */
    open val canRetry: Boolean
        get() = when (this) {
            is SendFailed -> canRetry
            is NetworkError -> true
            else -> false
        }
}

/**
 * Draft state for saving/restoring drafts
 */
data class DraftState(
    val conversationId: String,
    val text: String,
    val attachmentIds: List<String> = emptyList(),
    val timestamp: Long = System.currentTimeMillis()
) {
    /**
     * Check if draft is recent (within last 24 hours)
     */
    val isRecent: Boolean
        get() = System.currentTimeMillis() - timestamp < 24 * 60 * 60 * 1000

    /**
     * Check if draft has content
     */
    val hasContent: Boolean
        get() = text.isNotBlank() || attachmentIds.isNotEmpty()
}

/**
 * UI state for new conversation sheet
 */
data class NewConversationUiState(
    val selectedMembers: List<String> = emptyList(),
    val title: String = "",
    val description: String = "",
    val isSearching: Boolean = false,
    val isCreating: Boolean = false,
    val error: ConversationError? = null,
    val searchResults: List<UserSearchResult> = emptyList(),
    val searchQuery: String = ""
) {
    companion object {
        const val MIN_MEMBERS = 1
        const val MAX_MEMBERS = 100
        const val MAX_TITLE_LENGTH = 100
        const val MAX_DESCRIPTION_LENGTH = 500
    }

    /**
     * Check if conversation can be created
     */
    val canCreate: Boolean
        get() = selectedMembers.size >= MIN_MEMBERS &&
                selectedMembers.size <= MAX_MEMBERS &&
                !isCreating &&
                title.length <= MAX_TITLE_LENGTH &&
                description.length <= MAX_DESCRIPTION_LENGTH

    /**
     * Check if more members can be added
     */
    val canAddMembers: Boolean
        get() = selectedMembers.size < MAX_MEMBERS

    /**
     * Selected member count display
     */
    val memberCountDisplay: String
        get() = "${selectedMembers.size}/$MAX_MEMBERS members"
}

/**
 * User search result for member picker
 */
data class UserSearchResult(
    val did: String,
    val handle: String?,
    val displayName: String?,
    val avatarUrl: String?,
    val isSelected: Boolean = false
) {
    /**
     * Display name for the user
     */
    val effectiveDisplayName: String
        get() = displayName ?: handle ?: did.substringAfter("did:plc:").take(8)
}

/**
 * Error states for conversation creation
 */
sealed class ConversationError {
    data class CreateFailed(val message: String, override val canRetry: Boolean = true) : ConversationError()
    data class SearchFailed(val message: String) : ConversationError()
    data class ValidationError(val message: String) : ConversationError()
    data class NetworkError(val message: String) : ConversationError()
    data class UnknownError(val message: String) : ConversationError()

    /**
     * Get user-facing error message
     */
    val displayMessage: String
        get() = when (this) {
            is CreateFailed -> "Failed to create conversation: $message"
            is SearchFailed -> "Search failed: $message"
            is ValidationError -> message
            is NetworkError -> "Network error: $message"
            is UnknownError -> "An error occurred: $message"
        }

    /**
     * Check if user can retry
     */
    open val canRetry: Boolean
        get() = when (this) {
            is CreateFailed -> canRetry
            is NetworkError -> true
            is SearchFailed -> true
            else -> false
        }
}
