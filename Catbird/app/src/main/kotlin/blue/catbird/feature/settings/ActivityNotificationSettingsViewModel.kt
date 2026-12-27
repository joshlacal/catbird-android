package blue.catbird.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.ActivitySubscriptionRepository
import blue.catbird.data.repository.AllowSubscriptions
import blue.catbird.data.repository.NotificationPref
import blue.catbird.data.repository.NotificationPrefsRepository
import blue.catbird.data.repository.PrefCategory
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.ActivitySubscription
import blue.catbird.domain.model.ProfileSummary
import dagger.hilt.android.lifecycle.HiltViewModel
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
    val isLoadingMore: Boolean = false,
    val cursor: String? = null,
    val hasMore: Boolean = false,
    val declaration: AllowSubscriptions = AllowSubscriptions.FOLLOWERS,
    val subscribedPostPref: NotificationPref? = null,
    val error: String? = null,
)

@HiltViewModel
class ActivityNotificationSettingsViewModel @Inject constructor(
    private val activitySubscriptionRepository: ActivitySubscriptionRepository,
    private val notificationPrefsRepository: NotificationPrefsRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ActivityNotificationSettingsUiState())
    val uiState: StateFlow<ActivityNotificationSettingsUiState> = _uiState.asStateFlow()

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
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }

            val declResult = activitySubscriptionRepository.getDeclaration()
            val listResult = activitySubscriptionRepository.listSubscriptions(cursor = null, limit = 30)

            val declaration = declResult.getOrDefault(AllowSubscriptions.FOLLOWERS)
            listResult.onSuccess { (profiles, nextCursor) ->
                _uiState.update {
                    it.copy(
                        subscriptions = profiles,
                        cursor = nextCursor,
                        hasMore = nextCursor != null,
                        declaration = declaration,
                        isLoading = false,
                        error = null,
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
                        error = mapped.message,
                    )
                }
            }
        }
    }

    fun loadMore() {
        val state = _uiState.value
        if (state.isLoading || state.isLoadingMore || !state.hasMore || state.cursor == null) return

        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMore = true) }
            val result = activitySubscriptionRepository.listSubscriptions(cursor = state.cursor, limit = 30)
            result.onSuccess { (newProfiles, nextCursor) ->
                _uiState.update {
                    it.copy(
                        subscriptions = it.subscriptions + newProfiles,
                        cursor = nextCursor,
                        hasMore = nextCursor != null,
                        isLoadingMore = false,
                    )
                }
            }.onFailure { err ->
                Timber.e(err, "Failed to load more activity subscriptions")
                _uiState.update { it.copy(isLoadingMore = false) }
            }
        }
    }

    fun updateSubscription(did: String, sub: ActivitySubscription) {
        viewModelScope.launch {
            activitySubscriptionRepository.setSubscription(did, sub)
                .onSuccess { updated ->
                    _uiState.update { state ->
                        val updatedList = if (!updated.isActive) {
                            state.subscriptions.filterNot { it.did == did }
                        } else {
                            state.subscriptions.map { profile ->
                                if (profile.did == did) {
                                    profile.copy(activitySubscription = updated)
                                } else profile
                            }
                        }
                        state.copy(subscriptions = updatedList)
                    }
                }
                .onFailure { err ->
                    Timber.e(err, "Failed to update subscription for $did")
                }
        }
    }

    fun updateDeclaration(value: AllowSubscriptions) {
        viewModelScope.launch {
            _uiState.update { it.copy(declaration = value) }
            activitySubscriptionRepository.setDeclaration(value)
                .onFailure { err ->
                    Timber.e(err, "Failed to set activity declaration")
                    // Rollback on failure
                    val current = activitySubscriptionRepository.getDeclaration().getOrDefault(AllowSubscriptions.FOLLOWERS)
                    _uiState.update { it.copy(declaration = current) }
                }
        }
    }

    fun updateSubscribedPostPref(pref: NotificationPref) {
        viewModelScope.launch {
            notificationPrefsRepository.update(PrefCategory.SUBSCRIBED_POST, pref)
        }
    }
}
