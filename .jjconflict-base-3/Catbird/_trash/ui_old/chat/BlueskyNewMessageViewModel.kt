package blue.catbird.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.domain.model.BlueskyProfile
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

@HiltViewModel
class BlueskyNewMessageViewModel @Inject constructor(
  private val repository: BlueskyConversationRepository,
  private val authRepository: AuthRepository,
) : ViewModel() {

  companion object {
    private const val TAG = "BskyNewMsgVM"
    private const val SEARCH_DEBOUNCE_MS = 300L
  }

  private val _uiState = MutableStateFlow(NewMessageUiState())
  val uiState: StateFlow<NewMessageUiState> = _uiState.asStateFlow()

  private var searchJob: Job? = null
  private var currentUserDid: String? = null

  init {
    viewModelScope.launch {
      authRepository.authState.collect { state ->
        if (state is AuthState.Authenticated) {
          currentUserDid = state.did
        }
      }
    }
  }

  fun updateSearchQuery(query: String) {
    _uiState.value = _uiState.value.copy(searchQuery = query)

    searchJob?.cancel()
    if (query.length < 2) {
      _uiState.value = _uiState.value.copy(searchResults = emptyList(), isSearching = false)
      return
    }

    searchJob = viewModelScope.launch {
      delay(SEARCH_DEBOUNCE_MS)
      _uiState.value = _uiState.value.copy(isSearching = true)
      repository.searchUsers(query).fold(
        onSuccess = { results ->
          _uiState.value = _uiState.value.copy(
            searchResults = results.filter {
              it.did != currentUserDid && !it.chatDisabled
            },
            isSearching = false,
          )
        },
        onFailure = { error ->
          Timber.w(error, "$TAG: search failed")
          _uiState.value = _uiState.value.copy(isSearching = false)
        },
      )
    }
  }

  fun selectRecipient(profile: BlueskyProfile) {
    _uiState.value = _uiState.value.copy(
      selectedRecipient = profile,
      searchQuery = profile.effectiveDisplayName,
      searchResults = emptyList(),
    )
  }

  fun clearRecipient() {
    _uiState.value = _uiState.value.copy(
      selectedRecipient = null,
      searchQuery = "",
      searchResults = emptyList(),
    )
  }

  fun updateMessageText(text: String) {
    _uiState.value = _uiState.value.copy(messageText = text)
  }

  /**
   * Creates the conversation (or retrieves existing one) and sends the
   * first message. Returns the conversation ID on success.
   */
  fun sendFirstMessage(onSuccess: (String) -> Unit) {
    val recipient = _uiState.value.selectedRecipient ?: return
    val text = _uiState.value.messageText.trim()
    if (text.isBlank()) return

    val myDid = currentUserDid ?: return
    _uiState.value = _uiState.value.copy(isSending = true)

    viewModelScope.launch {
      repository.getOrCreateConversation(listOf(myDid, recipient.did)).fold(
        onSuccess = { convo ->
          repository.sendMessage(convo.id, text).fold(
            onSuccess = {
              _uiState.value = _uiState.value.copy(isSending = false)
              onSuccess(convo.id)
            },
            onFailure = { error ->
              Timber.e(error, "$TAG: send failed")
              _uiState.value = _uiState.value.copy(
                isSending = false,
                error = error.localizedMessage ?: "Failed to send message",
              )
            },
          )
        },
        onFailure = { error ->
          Timber.e(error, "$TAG: getOrCreate failed")
          _uiState.value = _uiState.value.copy(
            isSending = false,
            error = error.localizedMessage ?: "Failed to create conversation",
          )
        },
      )
    }
  }

  fun clearError() {
    _uiState.value = _uiState.value.copy(error = null)
  }
}

data class NewMessageUiState(
  val searchQuery: String = "",
  val searchResults: List<BlueskyProfile> = emptyList(),
  val isSearching: Boolean = false,
  val selectedRecipient: BlueskyProfile? = null,
  val messageText: String = "",
  val isSending: Boolean = false,
  val error: String? = null,
)
