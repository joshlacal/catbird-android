package blue.catbird.ui.notifications

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.NotificationRepository
import blue.catbird.domain.model.AppNotification
import blue.catbird.domain.model.NotificationGroup
import blue.catbird.domain.model.NotificationReason
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface NotificationsUiState {
  data object Loading : NotificationsUiState
  data class Success(
    val groups: List<NotificationGroup>,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = true,
    val selectedFilter: NotificationFilter = NotificationFilter.ALL,
  ) : NotificationsUiState

  data class Error(val message: String) : NotificationsUiState
}

enum class NotificationFilter(val label: String) {
  ALL("All"),
  MENTIONS("Mentions"),
  FOLLOWS("Follows"),
}

@HiltViewModel
class NotificationsViewModel @Inject constructor(
  private val repository: NotificationRepository,
) : ViewModel() {

  private val _uiState = MutableStateFlow<NotificationsUiState>(NotificationsUiState.Loading)
  val uiState: StateFlow<NotificationsUiState> = _uiState.asStateFlow()

  private val _unreadCount = MutableStateFlow(0)
  val unreadCount: StateFlow<Int> = _unreadCount.asStateFlow()

  private var allNotifications = mutableListOf<AppNotification>()
  private var cursor: String? = null
  private var hasMore = true

  init {
    loadNotifications()
    refreshUnreadCount()
  }

  fun loadNotifications() {
    viewModelScope.launch {
      _uiState.value = NotificationsUiState.Loading
      repository.getNotifications()
        .onSuccess { page ->
          allNotifications = page.notifications.toMutableList()
          cursor = page.cursor
          hasMore = page.hasMore
          emitSuccess()
        }
        .onFailure { e ->
          _uiState.value = NotificationsUiState.Error(
            e.message ?: "Failed to load notifications"
          )
        }
    }
  }

  fun refresh() {
    viewModelScope.launch {
      _uiState.update { current ->
        if (current is NotificationsUiState.Success) current.copy(isRefreshing = true)
        else current
      }
      repository.getNotifications()
        .onSuccess { page ->
          allNotifications = page.notifications.toMutableList()
          cursor = page.cursor
          hasMore = page.hasMore
          emitSuccess()
          refreshUnreadCount()
        }
        .onFailure { emitSuccess() }
    }
  }

  fun loadMore() {
    if (!hasMore) return
    val current = _uiState.value
    if (current is NotificationsUiState.Success && current.isLoadingMore) return

    viewModelScope.launch {
      _uiState.update { state ->
        if (state is NotificationsUiState.Success) state.copy(isLoadingMore = true)
        else state
      }
      repository.getNotifications(cursor = cursor)
        .onSuccess { page ->
          allNotifications.addAll(page.notifications)
          cursor = page.cursor
          hasMore = page.hasMore
          emitSuccess()
        }
        .onFailure { emitSuccess() }
    }
  }

  fun markSeen() {
    viewModelScope.launch {
      repository.markAllSeen()
      _unreadCount.value = 0
    }
  }

  fun setFilter(filter: NotificationFilter) {
    _uiState.update { current ->
      if (current is NotificationsUiState.Success) current.copy(selectedFilter = filter)
      else current
    }
  }

  private fun refreshUnreadCount() {
    viewModelScope.launch {
      repository.getUnreadCount()
        .onSuccess { _unreadCount.value = it }
    }
  }

  private fun emitSuccess() {
    val filter = (_uiState.value as? NotificationsUiState.Success)?.selectedFilter
      ?: NotificationFilter.ALL
    _uiState.value = NotificationsUiState.Success(
      groups = groupNotifications(allNotifications, filter),
      isRefreshing = false,
      isLoadingMore = false,
      hasMore = hasMore,
      selectedFilter = filter,
    )
  }

  companion object {
    /**
     * Groups raw notifications by (reason, reasonSubject).
     *
     * Consecutive notifications with the same reason *and* the same subject
     * are merged into a single [NotificationGroup].
     */
    fun groupNotifications(
      notifications: List<AppNotification>,
      filter: NotificationFilter = NotificationFilter.ALL,
    ): List<NotificationGroup> {
      val filtered = when (filter) {
        NotificationFilter.ALL -> notifications
        NotificationFilter.MENTIONS -> notifications.filter {
          it.reason == NotificationReason.MENTION || it.reason == NotificationReason.REPLY
        }
        NotificationFilter.FOLLOWS -> notifications.filter {
          it.reason == NotificationReason.FOLLOW
        }
      }

      if (filtered.isEmpty()) return emptyList()

      val groups = mutableListOf<MutableList<AppNotification>>()
      var currentGroup = mutableListOf(filtered.first())

      for (i in 1 until filtered.size) {
        val n = filtered[i]
        val prev = currentGroup.first()
        if (n.reason == prev.reason && n.reasonSubject == prev.reasonSubject) {
          currentGroup.add(n)
        } else {
          groups.add(currentGroup)
          currentGroup = mutableListOf(n)
        }
      }
      groups.add(currentGroup)

      return groups.map { group ->
        val first = group.first()
        NotificationGroup(
          reason = first.reason,
          authors = group.map { it.author }.distinctBy { it.did },
          subjectUri = first.reasonSubject,
          subjectText = first.record as? String,
          count = group.size,
          indexedAt = first.indexedAt,
          isRead = group.all { it.isRead },
        )
      }
    }
  }
}
