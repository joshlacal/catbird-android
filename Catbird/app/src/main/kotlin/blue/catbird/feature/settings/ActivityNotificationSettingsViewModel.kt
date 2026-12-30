package blue.catbird.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.ActivitySubscriptionRepository
import blue.catbird.data.repository.AllowSubscriptions
import blue.catbird.data.repository.NotificationPref
import blue.catbird.data.repository.NotificationPrefsRepository
import blue.catbird.data.repository.PrefCategory
import blue.catbird.domain.error.UiError
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.ActivitySubscription
import blue.catbird.domain.model.ProfileSummary
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

data class ActivityNotificationSettingsUiState(
    val subscriptions: List<ProfileSummary> = emptyList(),
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val cursor: String? = null,
    val hasMore: Boolean = false,
    val declaration: AllowSubscriptions = AllowSubscriptions.FOLLOWERS,
    val subscribedPostPref: NotificationPref? = null,
    val loadError: UiError? = null,
    val loadMoreError: UiError? = null,
    val actionError: String? = null,
)

@HiltViewModel
class ActivityNotificationSettingsViewModel
    @Inject
    constructor(
        private val activitySubscriptionRepository: ActivitySubscriptionRepository,
        private val notificationPrefsRepository: NotificationPrefsRepository,
    ) : ViewModel() {
        private val _uiState = MutableStateFlow(ActivityNotificationSettingsUiState())
        val uiState: StateFlow<ActivityNotificationSettingsUiState> = _uiState.asStateFlow()

        private var loadJob: Job? = null
        private var loadGeneration: Long = 0L

        init {
            // Observe subscribedPost pref
            viewModelScope.launch {
                notificationPrefsRepository.preferences.collect { prefs ->
                    val pref = prefs?.get(PrefCategory.SUBSCRIBED_POST)
                    _uiState.update { it.copy(subscribedPostPref = pref) }
                }
            }
            loadInitial()
        }

        fun loadInitial() {
            loadSubscriptions(isRefresh = false)
        }

        fun refresh() {
            loadSubscriptions(isRefresh = true)
        }

        private fun loadSubscriptions(isRefresh: Boolean) {
            loadJob?.cancel()
            val requestGeneration = ++loadGeneration
            loadJob =
                viewModelScope.launch {
                    _uiState.update {
                        it.copy(
                            isLoading = !isRefresh,
                            isRefreshing = isRefresh,
                            isLoadingMore = false,
                            loadError = null,
                            loadMoreError = null,
                        )
                    }

                    val declResult = activitySubscriptionRepository.getDeclaration()
                    currentCoroutineContext().ensureActive()
                    if (requestGeneration != loadGeneration) return@launch

                    val listResult = activitySubscriptionRepository.listSubscriptions(cursor = null, limit = 30)
                    currentCoroutineContext().ensureActive()
                    if (requestGeneration != loadGeneration) return@launch

                    val declaration = declResult.getOrDefault(_uiState.value.declaration)
                    listResult
                        .onSuccess { (profiles, nextCursor) ->
                            _uiState.update {
                                it.copy(
                                    subscriptions = profiles.distinctBy { profile -> profile.did },
                                    cursor = nextCursor,
                                    hasMore = !nextCursor.isNullOrBlank(),
                                    declaration = declaration,
                                    isLoading = false,
                                    isRefreshing = false,
                                    isLoadingMore = false,
                                    loadError = null,
                                    loadMoreError = null,
                                )
                            }
                        }.onFailure { err ->
                            Timber.e(err, "Failed to load activity subscriptions")
                            val mapped =
                                UiErrorMapper.map(
                                    throwable = err,
                                    fallbackTitle = "Couldn't load subscriptions",
                                    fallbackMessage = "We couldn't load your activity subscriptions right now. Please try again.",
                                )
                            _uiState.update {
                                it.copy(
                                    declaration = declaration,
                                    isLoading = false,
                                    isRefreshing = false,
                                    loadError = mapped,
                                )
                            }
                        }
                }
        }

        fun loadMore() {
            val state = _uiState.value
            val cursor = state.cursor
            if (!state.canLoadMore() || cursor.isNullOrBlank() || loadJob?.isActive == true) return

            val requestGeneration = ++loadGeneration
            loadJob =
                viewModelScope.launch {
                    _uiState.update { it.copy(isLoadingMore = true, loadMoreError = null) }
                    val result = activitySubscriptionRepository.listSubscriptions(cursor = cursor, limit = 30)
                    currentCoroutineContext().ensureActive()
                    if (requestGeneration != loadGeneration) return@launch

                    result
                        .onSuccess { (newProfiles, nextCursor) ->
                            _uiState.update {
                                it.copy(
                                    subscriptions = (it.subscriptions + newProfiles).distinctBy { profile -> profile.did },
                                    cursor = nextCursor,
                                    hasMore = !nextCursor.isNullOrBlank() && nextCursor != cursor,
                                    isLoadingMore = false,
                                    loadMoreError = null,
                                )
                            }
                        }.onFailure { err ->
                            Timber.e(err, "Failed to load more activity subscriptions")
                            val mapped =
                                UiErrorMapper.map(
                                    throwable = err,
                                    fallbackTitle = "Couldn't load more subscriptions",
                                    fallbackMessage = "We couldn't load more activity subscriptions right now. Please try again.",
                                )
                            _uiState.update {
                                it.copy(
                                    isLoadingMore = false,
                                    loadMoreError = mapped,
                                )
                            }
                        }
                }
        }

        fun updateSubscription(
            did: String,
            sub: ActivitySubscription,
        ) {
            viewModelScope.launch {
                activitySubscriptionRepository
                    .setSubscription(did, sub)
                    .onSuccess { updated ->
                        _uiState.update { state ->
                            val updatedList =
                                if (!updated.isActive) {
                                    state.subscriptions.filterNot { it.did == did }
                                } else {
                                    state.subscriptions.map { profile ->
                                        if (profile.did == did) {
                                            profile.copy(activitySubscription = updated)
                                        } else {
                                            profile
                                        }
                                    }
                                }
                            state.copy(subscriptions = updatedList)
                        }
                    }.onFailure { err ->
                        Timber.e(err, "Failed to update subscription for $did")
                        val mapped =
                            UiErrorMapper.map(
                                throwable = err,
                                fallbackTitle = "Couldn't update subscription",
                                fallbackMessage = "We couldn't update this subscription right now. Please try again.",
                            )
                        _uiState.update { it.copy(actionError = mapped.message) }
                    }
            }
        }

        fun updateDeclaration(value: AllowSubscriptions) {
            val previousDeclaration = _uiState.value.declaration
            viewModelScope.launch {
                _uiState.update { it.copy(declaration = value) }
                activitySubscriptionRepository
                    .setDeclaration(value)
                    .onFailure { err ->
                        Timber.e(err, "Failed to set activity declaration")
                        val mapped =
                            UiErrorMapper.map(
                                throwable = err,
                                fallbackTitle = "Couldn't update preference",
                                fallbackMessage = "We couldn't save who can subscribe to your activity. Please try again.",
                            )
                        _uiState.update {
                            it.copy(
                                declaration = previousDeclaration,
                                actionError = mapped.message,
                            )
                        }
                    }
            }
        }

        fun updateSubscribedPostPref(pref: NotificationPref) {
            viewModelScope.launch {
                notificationPrefsRepository
                    .update(PrefCategory.SUBSCRIBED_POST, pref)
                    .onFailure { err ->
                        Timber.e(err, "Failed to update subscribed post notification preference")
                        val mapped =
                            UiErrorMapper.map(
                                throwable = err,
                                fallbackTitle = "Couldn't update notification settings",
                                fallbackMessage = "We couldn't update your notification settings right now. Please try again.",
                            )
                        _uiState.update { it.copy(actionError = mapped.message) }
                    }
            }
        }

        fun dismissLoadError() {
            _uiState.update { it.copy(loadError = null) }
        }

        fun dismissActionError() {
            _uiState.update { it.copy(actionError = null) }
        }
    }

private fun ActivityNotificationSettingsUiState.canLoadMore(): Boolean {
    val isBusy = isLoading || isRefreshing || isLoadingMore
    return !isBusy && hasMore
}
