package blue.catbird.feature.notifications

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.NotificationRepository
import blue.catbird.domain.model.AppNotification
import blue.catbird.domain.model.NotificationAuthor
import blue.catbird.domain.model.NotificationGroup
import blue.catbird.domain.model.NotificationReason
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import javax.inject.Inject

data class NotificationsUiState(
    val groups: List<NotificationGroup> = emptyList(),
    val isLoading: Boolean = true,
    val isLoadingMore: Boolean = false,
    val cursor: String? = null,
    val hasMore: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class NotificationsViewModel @Inject constructor(
    private val notificationRepository: NotificationRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(NotificationsUiState())
    val uiState: StateFlow<NotificationsUiState> = _uiState
    private var loadJob: Job? = null
    private var loadMoreJob: Job? = null

    init {
        loadNotifications(reset = true)
    }

    fun refresh() {
        loadNotifications(reset = true)
    }

    fun loadMore() {
        val state = _uiState.value
        if (state.isLoadingMore || !state.hasMore) return
        loadNotifications(reset = false)
    }

    private fun loadNotifications(reset: Boolean) {
        if (reset) {
            loadJob?.cancel()
            loadMoreJob?.cancel()
        } else if (loadMoreJob?.isActive == true) {
            return
        }

        val job = viewModelScope.launch {
            val cursor = if (reset) null else _uiState.value.cursor
            _uiState.value = _uiState.value.copy(
                isLoading = reset && _uiState.value.groups.isEmpty(),
                isLoadingMore = !reset,
                error = null,
            )

            notificationRepository.getNotifications(cursor)
                .onSuccess { page ->
                    val groups = groupNotifications(page.notifications)
                    _uiState.value = _uiState.value.copy(
                        groups = if (reset) groups else _uiState.value.groups + groups,
                        cursor = page.cursor,
                        hasMore = page.hasMore,
                        isLoading = false,
                        isLoadingMore = false,
                    )
                    // Mark as seen
                    if (reset) notificationRepository.markAllSeen()
                }
                .onFailure { e ->
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        isLoadingMore = false,
                        error = e.message,
                    )
                }
        }
        if (reset) loadJob = job else loadMoreJob = job
    }

    private fun groupNotifications(notifications: List<AppNotification>): List<NotificationGroup> {
        // Group by reason + subject URI
        return notifications
            .groupBy { "${it.reason.apiValue}:${it.reasonSubject ?: it.uri}" }
            .map { (_, items) ->
                val first = items.first()
                NotificationGroup(
                    reason = first.reason,
                    authors = items.map { it.author }.distinctBy { it.did },
                    subjectUri = first.reasonSubject ?: first.uri,
                    subjectText = items.firstNotNullOfOrNull { it.record as? String },
                    count = items.size,
                    indexedAt = first.indexedAt,
                    isRead = items.all { it.isRead },
                )
            }
    }
}
