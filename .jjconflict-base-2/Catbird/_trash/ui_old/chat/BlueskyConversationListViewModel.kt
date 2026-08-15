package blue.catbird.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.domain.model.BlueskyConvo
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

@HiltViewModel
class BlueskyConversationListViewModel @Inject constructor(
  private val repository: BlueskyConversationRepository,
  private val authRepository: AuthRepository,
) : ViewModel() {

  companion object {
    private const val TAG = "BskyConvoListVM"
  }

  private val _uiState =
    MutableStateFlow<BlueskyConvoListUiState>(BlueskyConvoListUiState.Loading)
  val uiState: StateFlow<BlueskyConvoListUiState> = _uiState.asStateFlow()

  private var loadJob: Job? = null
  private var currentCursor: String? = null
  private var currentUserDid: String? = null

  private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
    Timber.e(throwable, "$TAG: unhandled exception")
    _uiState.value = BlueskyConvoListUiState.Error(
      message = throwable.localizedMessage ?: "Unknown error",
      canRetry = true,
    )
  }

  init {
    observeAuth()
  }

  private fun observeAuth() {
    viewModelScope.launch {
      authRepository.authState.collect { state ->
        if (state is AuthState.Authenticated) {
          currentUserDid = state.did
          loadConversations()
        }
      }
    }
  }

  // ── Public actions ──────────────────────────────────────────────────

  fun loadConversations() {
    loadJob?.cancel()
    currentCursor = null
    loadJob = viewModelScope.launch(exceptionHandler) {
      _uiState.value = BlueskyConvoListUiState.Loading
      repository.listConversations().fold(
        onSuccess = { page ->
          currentCursor = page.cursor
          _uiState.value = BlueskyConvoListUiState.Success(
            conversations = page.conversations,
            isRefreshing = false,
            hasMore = page.hasMore,
          )
        },
        onFailure = { error ->
          _uiState.value = BlueskyConvoListUiState.Error(
            message = error.localizedMessage ?: "Failed to load conversations",
            canRetry = true,
          )
        },
      )
    }
  }

  fun refreshConversations() {
    currentCursor = null
    viewModelScope.launch(exceptionHandler) {
      val current = _uiState.value
      if (current is BlueskyConvoListUiState.Success) {
        _uiState.value = current.copy(isRefreshing = true)
      }
      repository.listConversations().fold(
        onSuccess = { page ->
          currentCursor = page.cursor
          _uiState.value = BlueskyConvoListUiState.Success(
            conversations = page.conversations,
            isRefreshing = false,
            hasMore = page.hasMore,
          )
        },
        onFailure = { error ->
          if (current is BlueskyConvoListUiState.Success) {
            _uiState.value = current.copy(isRefreshing = false)
          }
          Timber.w(error, "$TAG: refresh failed")
        },
      )
    }
  }

  fun loadMore() {
    val cursor = currentCursor ?: return
    val current = _uiState.value as? BlueskyConvoListUiState.Success ?: return
    if (current.isLoadingMore) return

    viewModelScope.launch(exceptionHandler) {
      _uiState.value = current.copy(isLoadingMore = true)
      repository.listConversations(cursor).fold(
        onSuccess = { page ->
          currentCursor = page.cursor
          _uiState.value = current.copy(
            conversations = current.conversations + page.conversations,
            isLoadingMore = false,
            hasMore = page.hasMore,
          )
        },
        onFailure = {
          _uiState.value = current.copy(isLoadingMore = false)
          Timber.w(it, "$TAG: loadMore failed")
        },
      )
    }
  }

  fun deleteConversation(convoId: String) {
    viewModelScope.launch(exceptionHandler) {
      repository.leaveConversation(convoId).onSuccess {
        val current = _uiState.value as? BlueskyConvoListUiState.Success ?: return@launch
        _uiState.value = current.copy(
          conversations = current.conversations.filter { it.id != convoId }
        )
      }
    }
  }

  fun muteConversation(convoId: String) {
    viewModelScope.launch(exceptionHandler) {
      repository.muteConversation(convoId).onSuccess {
        updateConvo(convoId) { it.copy(muted = true) }
      }
    }
  }

  fun unmuteConversation(convoId: String) {
    viewModelScope.launch(exceptionHandler) {
      repository.unmuteConversation(convoId).onSuccess {
        updateConvo(convoId) { it.copy(muted = false) }
      }
    }
  }

  fun retryLoad() = loadConversations()

  fun getUserDid(): String = currentUserDid ?: ""

  // ── Helpers ─────────────────────────────────────────────────────────

  private fun updateConvo(convoId: String, transform: (BlueskyConvo) -> BlueskyConvo) {
    val current = _uiState.value as? BlueskyConvoListUiState.Success ?: return
    _uiState.value = current.copy(
      conversations = current.conversations.map {
        if (it.id == convoId) transform(it) else it
      }
    )
  }
}

// ── UI state ────────────────────────────────────────────────────────────

sealed interface BlueskyConvoListUiState {
  data object Loading : BlueskyConvoListUiState

  data class Success(
    val conversations: List<BlueskyConvo>,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = false,
  ) : BlueskyConvoListUiState

  data class Error(
    val message: String,
    val canRetry: Boolean = true,
  ) : BlueskyConvoListUiState
}
