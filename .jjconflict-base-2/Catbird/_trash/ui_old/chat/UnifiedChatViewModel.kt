package blue.catbird.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.di.DatabaseProvider
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

/**
 * Tab within the unified Chat screen.
 */
enum class ChatTab {
  MESSAGES,
  GROUPS,
}

/**
 * Aggregate UI state for the unified Chat tab.
 */
data class UnifiedChatUiState(
  val activeTab: ChatTab = ChatTab.MESSAGES,
  val dmUnreadCount: Int = 0,
  val mlsUnreadCount: Int = 0,
  val isRefreshing: Boolean = false,
) {
  val totalUnreadCount: Int get() = dmUnreadCount + mlsUnreadCount
}

/**
 * ViewModel for the unified Chat tab that bridges Bluesky DMs and MLS groups.
 *
 * Responsibilities:
 * - Track active sub-tab (Messages / Groups)
 * - Aggregate unread counts from both data sources
 * - Expose total unread count for the bottom-nav badge
 * - Coordinate pull-to-refresh across both tabs
 */
@HiltViewModel
open class UnifiedChatViewModel @Inject constructor(
  private val blueskyRepository: BlueskyConversationRepository,
  private val authRepository: AuthRepository,
  private val databaseProvider: DatabaseProvider,
) : ViewModel() {

  companion object {
    private const val TAG = "UnifiedChatVM"
  }

  private val _uiState = MutableStateFlow(UnifiedChatUiState())
  val uiState: StateFlow<UnifiedChatUiState> = _uiState.asStateFlow()

  /** Total unread count exposed for the bottom-nav badge. */
  val totalUnreadCount: StateFlow<Int> = combine(
    _uiState,
  ) { states ->
    states.first().totalUnreadCount
  }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

  init {
    observeAuthAndLoadCounts()
  }

  // ── Public actions ──────────────────────────────────────────────────

  /** Switch the active sub-tab. */
  fun selectTab(tab: ChatTab) {
    _uiState.value = _uiState.value.copy(activeTab = tab)
    Timber.d("$TAG: Switched to tab $tab")
  }

  /** Refresh both data sources. */
  fun refreshAll() {
    Timber.d("$TAG: refreshAll")
    _uiState.value = _uiState.value.copy(isRefreshing = true)

    viewModelScope.launch {
      try {
        refreshDmUnreadCount()
        refreshMlsUnreadCount()
      } finally {
        _uiState.value = _uiState.value.copy(isRefreshing = false)
      }
    }
  }

  /** Refresh only the DM unread count. */
  fun refreshDmUnreadCount() {
    viewModelScope.launch {
      try {
        val result = blueskyRepository.listConversations()
        result.onSuccess { page ->
          val unread = page.conversations.sumOf { it.unreadCount }
          _uiState.value = _uiState.value.copy(dmUnreadCount = unread)
          Timber.d("$TAG: DM unread count = $unread")
        }
      } catch (e: Exception) {
        Timber.w(e, "$TAG: Failed to refresh DM unread count")
      }
    }
  }

  /** Refresh only the MLS unread count. */
  fun refreshMlsUnreadCount() {
    viewModelScope.launch {
      try {
        val userDid = (authRepository.authState.value as? AuthState.Authenticated)?.did
          ?: return@launch
        val total = fetchMlsUnreadCount(userDid)
        _uiState.value = _uiState.value.copy(mlsUnreadCount = total)
        Timber.d("$TAG: MLS unread count = $total")
      } catch (e: Exception) {
        Timber.w(e, "$TAG: Failed to refresh MLS unread count")
      }
    }
  }

  // ── Internal ────────────────────────────────────────────────────────

  /** Override point for testing — fetches MLS unread count for the given user. */
  internal open suspend fun fetchMlsUnreadCount(userDid: String): Int =
    databaseProvider.getDatabase(userDid).messageDao().getTotalUnreadCount()

  private fun observeAuthAndLoadCounts() {
    viewModelScope.launch {
      authRepository.authState.collect { state ->
        if (state is AuthState.Authenticated) {
          Timber.d("$TAG: Authenticated as ${state.did.take(20)}, loading counts")
          refreshDmUnreadCount()
          refreshMlsUnreadCount()
        }
      }
    }
  }
}
