package blue.catbird.ui.chat

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.BlueskyProfile
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.Date
import java.util.UUID
import javax.inject.Inject

@HiltViewModel
class BlueskyConversationViewModel @Inject constructor(
  private val repository: BlueskyConversationRepository,
  private val authRepository: AuthRepository,
  savedStateHandle: SavedStateHandle,
) : ViewModel() {

  companion object {
    private const val TAG = "BskyConvoVM"
    private const val POLL_INTERVAL_MS = 5_000L
  }

  val conversationId: String =
    savedStateHandle.get<String>("conversationId")
      ?: throw IllegalArgumentException("conversationId required")

  private val _uiState =
    MutableStateFlow<BlueskyConvoUiState>(BlueskyConvoUiState.Loading)
  val uiState: StateFlow<BlueskyConvoUiState> = _uiState.asStateFlow()

  private val _inputText = MutableStateFlow("")
  val inputText: StateFlow<String> = _inputText.asStateFlow()

  private var currentUserDid: String? = null
  private var messageCursor: String? = null
  private var pollJob: Job? = null
  private var convoDetail: BlueskyConvo? = null

  private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
    Timber.e(throwable, "$TAG: unhandled exception")
    _uiState.value = BlueskyConvoUiState.Error(
      message = throwable.localizedMessage ?: "Unknown error",
    )
  }

  init {
    viewModelScope.launch {
      authRepository.authState.collect { state ->
        if (state is AuthState.Authenticated) {
          currentUserDid = state.did
          loadConversation()
        }
      }
    }
  }

  // ── Public actions ──────────────────────────────────────────────────

  fun loadConversation() {
    viewModelScope.launch(exceptionHandler) {
      _uiState.value = BlueskyConvoUiState.Loading

      // Load convo metadata and first page of messages in parallel
      val convoResult = repository.getConversation(conversationId)
      val messagesResult = repository.getMessages(conversationId)

      val convo = convoResult.getOrElse { error ->
        _uiState.value = BlueskyConvoUiState.Error(
          message = error.localizedMessage ?: "Failed to load conversation",
        )
        return@launch
      }
      convoDetail = convo

      val messagePage = messagesResult.getOrElse { error ->
        _uiState.value = BlueskyConvoUiState.Error(
          message = error.localizedMessage ?: "Failed to load messages",
        )
        return@launch
      }

      messageCursor = messagePage.cursor
      _uiState.value = BlueskyConvoUiState.Success(
        convo = convo,
        messages = messagePage.messages,
        hasMoreMessages = messagePage.hasMore,
        isLoadingMore = false,
      )

      startPolling()
    }
  }

  fun loadMoreMessages() {
    val cursor = messageCursor ?: return
    val current = _uiState.value as? BlueskyConvoUiState.Success ?: return
    if (current.isLoadingMore) return

    viewModelScope.launch(exceptionHandler) {
      _uiState.value = current.copy(isLoadingMore = true)
      repository.getMessages(conversationId, cursor).fold(
        onSuccess = { page ->
          messageCursor = page.cursor
          _uiState.value = current.copy(
            messages = current.messages + page.messages,
            hasMoreMessages = page.hasMore,
            isLoadingMore = false,
          )
        },
        onFailure = {
          _uiState.value = current.copy(isLoadingMore = false)
          Timber.w(it, "$TAG: loadMore failed")
        },
      )
    }
  }

  fun updateInputText(text: String) {
    _inputText.value = text
  }

  fun sendMessage() {
    val text = _inputText.value.trim()
    if (text.isBlank()) return
    _inputText.value = ""

    val optimisticId = "pending-${UUID.randomUUID()}"
    val optimisticMessage = BlueskyMessage(
      id = optimisticId,
      rev = "",
      senderDid = currentUserDid ?: "",
      text = text,
      sentAt = Date(),
      isFromMe = true,
      isPending = true,
    )

    // Insert optimistically
    val current = _uiState.value as? BlueskyConvoUiState.Success ?: return
    _uiState.value = current.copy(
      messages = listOf(optimisticMessage) + current.messages,
    )

    viewModelScope.launch(exceptionHandler) {
      repository.sendMessage(conversationId, text).fold(
        onSuccess = { confirmed ->
          replaceMessage(optimisticId, confirmed)
        },
        onFailure = { error ->
          Timber.e(error, "$TAG: sendMessage failed")
          // Mark the optimistic message as failed
          replaceMessage(
            optimisticId,
            optimisticMessage.copy(isPending = false, text = "$text (failed to send)")
          )
        },
      )
    }
  }

  fun deleteMessage(messageId: String) {
    viewModelScope.launch(exceptionHandler) {
      repository.deleteMessage(conversationId, messageId).onSuccess {
        val current = _uiState.value as? BlueskyConvoUiState.Success ?: return@launch
        _uiState.value = current.copy(
          messages = current.messages.map {
            if (it.id == messageId) it.copy(isDeleted = true, text = "") else it
          },
        )
      }
    }
  }

  fun copyMessageText(messageId: String): String? {
    val current = _uiState.value as? BlueskyConvoUiState.Success ?: return null
    return current.messages.find { it.id == messageId }?.text
  }

  fun getUserDid(): String = currentUserDid ?: ""

  fun getOtherMembers(): List<BlueskyProfile> {
    val convo = convoDetail ?: return emptyList()
    return convo.members.filter { it.did != currentUserDid }
  }

  // ── Polling ─────────────────────────────────────────────────────────

  fun startPolling() {
    pollJob?.cancel()
    pollJob = viewModelScope.launch {
      while (isActive) {
        delay(POLL_INTERVAL_MS)
        pollForNewMessages()
      }
    }
  }

  fun stopPolling() {
    pollJob?.cancel()
    pollJob = null
  }

  private suspend fun pollForNewMessages() {
    val current = _uiState.value as? BlueskyConvoUiState.Success ?: return
    repository.getMessages(conversationId).fold(
      onSuccess = { page ->
        val existingIds = current.messages.map { it.id }.toSet()
        val newMessages = page.messages.filter { it.id !in existingIds && !it.id.startsWith("pending-") }
        if (newMessages.isNotEmpty()) {
          _uiState.value = current.copy(
            messages = newMessages + current.messages,
          )
        }
      },
      onFailure = { Timber.d(it, "$TAG: poll failed (non-fatal)") },
    )
  }

  // ── Helpers ─────────────────────────────────────────────────────────

  private fun replaceMessage(oldId: String, newMessage: BlueskyMessage) {
    val current = _uiState.value as? BlueskyConvoUiState.Success ?: return
    _uiState.value = current.copy(
      messages = current.messages.map { if (it.id == oldId) newMessage else it },
    )
  }

  override fun onCleared() {
    super.onCleared()
    stopPolling()
  }
}

// ── UI state ────────────────────────────────────────────────────────────

sealed interface BlueskyConvoUiState {
  data object Loading : BlueskyConvoUiState

  data class Success(
    val convo: BlueskyConvo,
    val messages: List<BlueskyMessage>,
    val hasMoreMessages: Boolean = false,
    val isLoadingMore: Boolean = false,
  ) : BlueskyConvoUiState

  data class Error(val message: String) : BlueskyConvoUiState
}
