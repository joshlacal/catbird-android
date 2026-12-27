package blue.catbird.feature.settings.prefs

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.prefs.PreferencesRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class FollowingFeedPrefsUiState(
    val showReplies: Boolean = true,
    val hideRepliesByUnfollowed: Boolean = false,
    val hideRepliesByLikeCount: Long? = null,
    val showReposts: Boolean = true,
    val showQuotePosts: Boolean = true,
    val saving: Boolean = false,
)

private data class LocalOverrides(
    val showReplies: Boolean? = null,
    val hideRepliesByUnfollowed: Boolean? = null,
    val hasLikeCountOverride: Boolean = false,
    val hideRepliesByLikeCount: Long? = null,
    val showReposts: Boolean? = null,
    val showQuotePosts: Boolean? = null,
)

@HiltViewModel
class FollowingFeedPrefsViewModel
    @Inject
    constructor(
        private val preferencesRepository: PreferencesRepository,
    ) : ViewModel() {
        private val localOverrides = MutableStateFlow(LocalOverrides())
        private val _toastEvents = MutableSharedFlow<String>()
        val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

        val uiState: StateFlow<FollowingFeedPrefsUiState> =
            combine(
                preferencesRepository.preferences,
                localOverrides,
            ) { prefs, overrides ->
                val feedPrefs = prefs.feedViewPrefs
                FollowingFeedPrefsUiState(
                    showReplies = overrides.showReplies ?: !feedPrefs.hideReplies,
                    hideRepliesByUnfollowed = overrides.hideRepliesByUnfollowed ?: feedPrefs.hideRepliesByUnfollowed,
                    hideRepliesByLikeCount =
                        if (overrides.hasLikeCountOverride) {
                            overrides.hideRepliesByLikeCount
                        } else {
                            feedPrefs.hideRepliesByLikeCount
                        },
                    showReposts = overrides.showReposts ?: !feedPrefs.hideReposts,
                    showQuotePosts = overrides.showQuotePosts ?: !feedPrefs.hideQuotePosts,
                    saving = false,
                )
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = FollowingFeedPrefsUiState(),
            )

        fun setShowReplies(show: Boolean) {
            val prev = localOverrides.value
            localOverrides.value = prev.copy(showReplies = show)
            viewModelScope.launch {
                val result = preferencesRepository.setFeedViewPrefs { it.copy(hideReplies = !show) }
                if (result.isFailure) {
                    localOverrides.value = prev
                    _toastEvents.emit("Failed to save preference")
                }
            }
        }

        fun setHideRepliesByUnfollowed(hide: Boolean) {
            val prev = localOverrides.value
            localOverrides.value = prev.copy(hideRepliesByUnfollowed = hide)
            viewModelScope.launch {
                val result = preferencesRepository.setFeedViewPrefs { it.copy(hideRepliesByUnfollowed = hide) }
                if (result.isFailure) {
                    localOverrides.value = prev
                    _toastEvents.emit("Failed to save preference")
                }
            }
        }

        fun setHideRepliesByLikeCount(minLikes: Long?) {
            val normalized = minLikes?.takeIf { it > 0L }
            val prev = localOverrides.value
            localOverrides.value = prev.copy(hasLikeCountOverride = true, hideRepliesByLikeCount = normalized)
            viewModelScope.launch {
                val result = preferencesRepository.setFeedViewPrefs { it.copy(hideRepliesByLikeCount = normalized) }
                if (result.isFailure) {
                    localOverrides.value = prev
                    _toastEvents.emit("Failed to save preference")
                }
            }
        }

        fun setShowReposts(show: Boolean) {
            val prev = localOverrides.value
            localOverrides.value = prev.copy(showReposts = show)
            viewModelScope.launch {
                val result = preferencesRepository.setFeedViewPrefs { it.copy(hideReposts = !show) }
                if (result.isFailure) {
                    localOverrides.value = prev
                    _toastEvents.emit("Failed to save preference")
                }
            }
        }

        fun setShowQuotePosts(show: Boolean) {
            val prev = localOverrides.value
            localOverrides.value = prev.copy(showQuotePosts = show)
            viewModelScope.launch {
                val result = preferencesRepository.setFeedViewPrefs { it.copy(hideQuotePosts = !show) }
                if (result.isFailure) {
                    localOverrides.value = prev
                    _toastEvents.emit("Failed to save preference")
                }
            }
        }
    }
