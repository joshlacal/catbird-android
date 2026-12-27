package blue.catbird.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.feed.FeedConstants
import blue.catbird.data.feed.FeedSourceInfo
import blue.catbird.data.feed.SavedFeedsHydrator
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.SavedFeed
import blue.catbird.data.prefs.model.SavedFeedType
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.domain.error.UiError
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.util.Tid
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

data class HomeUiState(
    val pinnedFeeds: List<FeedSourceInfo> = emptyList(),
    val savedFeeds: List<FeedSourceInfo> = emptyList(),
    val selectedIndex: Int = 0,
    val isLoading: Boolean = true,
    val noFeedsPinned: Boolean = false,
    val pinnedFeedsError: UiError? = null,
    val userAvatarUrl: String? = null,
    val currentUserDid: String = "",
)

@HiltViewModel
class HomeViewModel
    @Inject
    constructor(
        private val hydrator: SavedFeedsHydrator,
        private val settingsRepository: SettingsRepository,
        private val preferencesRepository: PreferencesRepository,
        private val accountManager: AccountManager,
        private val authRepository: AuthRepository,
        private val profileRepository: ProfileRepository,
    ) : ViewModel() {
        private val _uiState = MutableStateFlow(HomeUiState())
        val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

        private var pinnedFeedsJob: Job? = null

        init {
            loadUserAvatar()
            observePinnedFeeds()
            observeSavedFeeds()
        }

        private fun loadUserAvatar() {
            viewModelScope.launch {
                combine(
                    authRepository.authState,
                    accountManager.accounts,
                    accountManager.currentDid,
                ) { auth, accounts, currentDid ->
                    val did =
                        when {
                            auth is AuthState.Authenticated && auth.did.isNotBlank() -> auth.did
                            !currentDid.isNullOrBlank() -> currentDid
                            else -> accounts.firstOrNull()?.did.orEmpty()
                        }
                    val currentAccount = accounts.firstOrNull { it.did == did }
                    did to currentAccount?.avatarUrl
                }.collectLatest { (did, cachedAvatarUrl) ->
                    // Keep the shown avatar only while it still belongs to the same account.
                    val sameAccount = did == _uiState.value.currentUserDid
                    _uiState.value =
                        _uiState.value.copy(
                            userAvatarUrl = cachedAvatarUrl ?: _uiState.value.userAvatarUrl.takeIf { sameAccount },
                            currentUserDid = did,
                        )
                    if (did.isNotBlank() && cachedAvatarUrl.isNullOrBlank()) {
                        profileRepository.getProfile(did).onSuccess { profile ->
                            _uiState.value =
                                _uiState.value.copy(
                                    userAvatarUrl = profile.avatarUrl,
                                    currentUserDid = did,
                                )
                            if (!profile.avatarUrl.isNullOrBlank()) {
                                accountManager.upsertAccount(
                                    did = did,
                                    handle = profile.handle,
                                    avatarUrl = profile.avatarUrl,
                                )
                            }
                        }
                    }
                }
            }
        }

        private fun observePinnedFeeds() {
            pinnedFeedsJob?.cancel()
            pinnedFeedsJob =
                viewModelScope.launch {
                    hydrator.pinnedFeedInfos().collectLatest { result ->
                        result
                            .onSuccess { pinned ->
                                val lastSelectedKey = settingsRepository.selectedFeedKey

                                val targetIndex =
                                    if (pinned.isNotEmpty()) {
                                        val matchingIndex = pinned.indexOfFirst { it.descriptor.key == lastSelectedKey }
                                        if (matchingIndex >= 0) matchingIndex else 0
                                    } else {
                                        0
                                    }

                                _uiState.value =
                                    _uiState.value.copy(
                                        pinnedFeeds = pinned,
                                        selectedIndex = targetIndex,
                                        isLoading = false,
                                        noFeedsPinned = pinned.isEmpty(),
                                        pinnedFeedsError = null,
                                    )
                            }.onFailure { e ->
                                Timber.e(e, "Failed to load pinned feeds")
                                _uiState.value =
                                    _uiState.value.copy(
                                        isLoading = false,
                                        noFeedsPinned = false,
                                        pinnedFeedsError =
                                            UiErrorMapper.map(
                                                throwable = e,
                                                fallbackTitle = "Couldn't load feeds",
                                                fallbackMessage = "We couldn't load your pinned feeds. Please try again.",
                                            ),
                                    )
                            }
                    }
                }
        }

        fun retryPinnedFeeds() {
            _uiState.value =
                _uiState.value.copy(
                    isLoading = true,
                    pinnedFeedsError = null,
                )
            observePinnedFeeds()
        }

        private fun observeSavedFeeds() {
            viewModelScope.launch {
                hydrator.savedFeedInfos().collectLatest { result ->
                    val unpinned = result.getOrDefault(emptyList())
                    _uiState.value = _uiState.value.copy(savedFeeds = unpinned)
                }
            }
        }

        fun onPageSelected(index: Int) {
            val feeds = _uiState.value.pinnedFeeds
            if (index in feeds.indices) {
                _uiState.value = _uiState.value.copy(selectedIndex = index)
                val selectedKey = feeds[index].descriptor.key
                settingsRepository.selectedFeedKey = selectedKey
            }
        }

        fun togglePinFeed(feed: SavedFeed) {
            viewModelScope.launch {
                preferencesRepository.updateSavedFeeds(listOf(feed.copy(pinned = !feed.pinned)))
            }
        }

        fun addRecommendedFeeds() {
            viewModelScope.launch {
                val recommended =
                    listOf(
                        SavedFeed(
                            id = Tid.next(),
                            type = SavedFeedType.TIMELINE,
                            value = "following",
                            pinned = true,
                        ),
                        SavedFeed(
                            id = Tid.next(),
                            type = SavedFeedType.FEED,
                            value = FeedConstants.DISCOVER_FEED_URI,
                            pinned = true,
                        ),
                    )
                preferencesRepository.addSavedFeeds(recommended)
            }
        }
    }
