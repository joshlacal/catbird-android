package blue.catbird.ui.composer

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.messaging.MessagingRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * ViewModel for the message composer
 *
 * Manages the state and business logic for composing and sending messages.
 * Uses Hilt for dependency injection and SavedStateHandle for state restoration.
 *
 * Features:
 * - Text input with character counting
 * - Attachment management (placeholder for Phase 3/4)
 * - Draft saving and restoration
 * - Message validation
 * - Send message with error handling and retry
 * - Progress indication
 *
 * Usage:
 * ```
 * @HiltViewModel
 * class MessageComposerViewModel @Inject constructor(...)
 *
 * // In Composable:
 * val viewModel: MessageComposerViewModel = hiltViewModel()
 * val uiState by viewModel.uiState.collectAsState()
 * ```
 */
@HiltViewModel
class MessageComposerViewModel @Inject constructor(
    private val messagingRepository: MessagingRepository,
    private val savedStateHandle: SavedStateHandle
) : ViewModel() {

    companion object {
        private const val TAG = "MessageComposerVM"
        private const val KEY_CONVERSATION_ID = "conversation_id"
        private const val KEY_USER_DID = "user_did"
        private const val KEY_DRAFT_TEXT = "draft_text"
        private const val DRAFT_SAVE_DELAY_MS = 500L
    }

    private val _uiState = MutableStateFlow(ComposerUiState())
    val uiState: StateFlow<ComposerUiState> = _uiState.asStateFlow()

    private var draftSaveJob: Job? = null
    private val conversationId: String?
        get() = savedStateHandle.get<String>(KEY_CONVERSATION_ID)
    private val userDID: String?
        get() = savedStateHandle.get<String>(KEY_USER_DID)

    init {
        Log.d(TAG, "MessageComposerViewModel initialized")
        restoreDraft()
    }

    /**
     * Initialize the composer with conversation and user context
     *
     * @param conversationId The conversation to send messages to
     * @param userDID The current user's DID
     */
    fun initialize(conversationId: String, userDID: String) {
        Log.d(TAG, "Initializing composer for conversation: $conversationId, user: ${userDID.take(20)}")
        savedStateHandle[KEY_CONVERSATION_ID] = conversationId
        savedStateHandle[KEY_USER_DID] = userDID
        _uiState.update { it.copy(conversationId = conversationId) }
        restoreDraft()
    }

    /**
     * Update the message text
     *
     * Triggers validation and draft saving.
     *
     * @param text The new message text
     */
    fun updateText(text: String) {
        Log.v(TAG, "updateText: ${text.length} characters")

        _uiState.update { currentState ->
            val characterCount = text.length
            val isValid = validateMessage(text)

            currentState.copy(
                text = text,
                characterCount = characterCount,
                isValid = isValid,
                isDraft = text.isNotBlank(),
                error = if (characterCount > ComposerUiState.MAX_MESSAGE_LENGTH) {
                    ComposerError.ValidationError("Message exceeds maximum length of ${ComposerUiState.MAX_MESSAGE_LENGTH} characters")
                } else {
                    null
                }
            )
        }

        // Save draft after a delay (debounced)
        draftSaveJob?.cancel()
        draftSaveJob = viewModelScope.launch {
            delay(DRAFT_SAVE_DELAY_MS)
            saveDraft(text)
        }
    }

    /**
     * Send the current message
     *
     * Validates the message, sends it via the repository, and handles
     * success/error states.
     */
    fun sendMessage() {
        val currentState = _uiState.value
        val text = currentState.text.trim()
        val convoId = conversationId
        val did = userDID

        Log.i(TAG, "sendMessage called - convoId: $convoId [chars=${text.length}]")

        // Validation
        if (text.isBlank()) {
            Log.w(TAG, "Cannot send empty message")
            _uiState.update {
                it.copy(error = ComposerError.ValidationError("Message cannot be empty"))
            }
            return
        }

        if (convoId == null || did == null) {
            Log.e(TAG, "Missing conversation ID or user DID")
            _uiState.update {
                it.copy(error = ComposerError.ValidationError("Conversation not initialized"))
            }
            return
        }

        if (!currentState.canSend) {
            Log.w(TAG, "Cannot send message - validation failed")
            return
        }

        // Set sending state
        _uiState.update { it.copy(isSending = true, error = null) }

        // Send message
        viewModelScope.launch {
            try {
                Log.d(TAG, "Sending message to repository")
                val result = messagingRepository.sendMessage(
                    userDID = did,
                    conversationId = convoId,
                    text = text
                )

                result.fold(
                    onSuccess = { messageId ->
                        Log.i(TAG, "Message sent successfully: $messageId")
                        // Clear the composer
                        _uiState.update {
                            ComposerUiState(
                                conversationId = convoId,
                                isValid = false
                            )
                        }
                        // Clear draft
                        clearDraft()
                    },
                    onFailure = { error ->
                        Log.e(TAG, "Failed to send message", error)
                        _uiState.update {
                            it.copy(
                                isSending = false,
                                error = ComposerError.SendFailed(
                                    message = error.message ?: "Unknown error",
                                    canRetry = true
                                )
                            )
                        }
                    }
                )
            } catch (e: Exception) {
                Log.e(TAG, "Exception while sending message", e)
                _uiState.update {
                    it.copy(
                        isSending = false,
                        error = ComposerError.UnknownError(e.message ?: "Unknown error")
                    )
                }
            }
        }
    }

    /**
     * Add an attachment to the message
     *
     * Currently a placeholder for Phase 3/4 implementation.
     *
     * @param attachment The attachment to add
     */
    fun addAttachment(attachment: Attachment) {
        Log.d(TAG, "addAttachment: ${attachment.fileName}")

        val currentAttachments = _uiState.value.attachments

        if (currentAttachments.size >= ComposerUiState.MAX_ATTACHMENTS) {
            Log.w(TAG, "Cannot add more attachments - limit reached")
            _uiState.update {
                it.copy(
                    error = ComposerError.AttachmentError(
                        attachmentId = attachment.id,
                        message = "Maximum ${ComposerUiState.MAX_ATTACHMENTS} attachments allowed"
                    )
                )
            }
            return
        }

        if (attachment.fileSize > Attachment.MAX_FILE_SIZE) {
            Log.w(TAG, "Attachment too large: ${attachment.fileSize} bytes")
            _uiState.update {
                it.copy(
                    error = ComposerError.AttachmentError(
                        attachmentId = attachment.id,
                        message = "File size exceeds maximum of ${Attachment.MAX_FILE_SIZE / (1024 * 1024)}MB"
                    )
                )
            }
            return
        }

        _uiState.update {
            it.copy(
                attachments = currentAttachments + attachment,
                isDraft = true
            )
        }

        // TODO Phase 3/4: Upload attachment
        // uploadAttachment(attachment)
    }

    /**
     * Remove an attachment from the message
     *
     * @param attachmentId The ID of the attachment to remove
     */
    fun removeAttachment(attachmentId: String) {
        Log.d(TAG, "removeAttachment: $attachmentId")

        _uiState.update { currentState ->
            currentState.copy(
                attachments = currentState.attachments.filter { it.id != attachmentId },
                error = if (currentState.error is ComposerError.AttachmentError &&
                    currentState.error.attachmentId == attachmentId
                ) {
                    null
                } else {
                    currentState.error
                }
            )
        }

        // TODO Phase 3/4: Cancel upload if in progress
    }

    /**
     * Retry sending the message after a failure
     */
    fun retry() {
        Log.i(TAG, "Retrying message send")
        val error = _uiState.value.error

        if (error is ComposerError.SendFailed && error.canRetry) {
            _uiState.update { it.copy(error = null) }
            sendMessage()
        } else {
            Log.w(TAG, "Cannot retry - error not retryable")
        }
    }

    /**
     * Clear the current error
     */
    fun clearError() {
        Log.d(TAG, "clearError")
        _uiState.update { it.copy(error = null) }
    }

    /**
     * Clear the entire composer
     */
    fun clear() {
        Log.d(TAG, "Clearing composer")
        _uiState.update {
            ComposerUiState(conversationId = conversationId)
        }
        clearDraft()
    }

    /**
     * Validate the message text
     *
     * @param text The text to validate
     * @return true if the message is valid
     */
    private fun validateMessage(text: String): Boolean {
        return text.isNotBlank() && text.length <= ComposerUiState.MAX_MESSAGE_LENGTH
    }

    /**
     * Save the current draft to SavedStateHandle
     *
     * @param text The draft text to save
     */
    private fun saveDraft(text: String) {
        if (text.isBlank()) {
            clearDraft()
            return
        }

        Log.v(TAG, "Saving draft: ${text.length} characters")
        savedStateHandle[KEY_DRAFT_TEXT] = text
    }

    /**
     * Restore draft from SavedStateHandle
     */
    private fun restoreDraft() {
        val draftText = savedStateHandle.get<String>(KEY_DRAFT_TEXT)
        if (!draftText.isNullOrBlank()) {
            Log.d(TAG, "Restoring draft: ${draftText.length} characters")
            updateText(draftText)
        }
    }

    /**
     * Clear the saved draft
     */
    private fun clearDraft() {
        Log.d(TAG, "Clearing draft")
        savedStateHandle.remove<String>(KEY_DRAFT_TEXT)
    }

    override fun onCleared() {
        super.onCleared()
        Log.d(TAG, "ViewModel cleared")
        draftSaveJob?.cancel()
    }
}
