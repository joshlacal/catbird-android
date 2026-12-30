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
import blue.catbird.feature.circles.data.CircleAvailability
import blue.catbird.feature.circles.data.CircleReadRepository
import blue.catbird.mls.MlsSdkManager
import blue.catbird.util.Tid
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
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
    val circlesEntryVisible: Boolean = false,
)

private data class CirclesEligibilityTrigger(
    val did: String?,
    val scopeVersion: Long,
    val knownPdsSupportsSpaces: Boolean?,
    val mlsOptInEnabled: Boolean,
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
        private val circleReadRepository: CircleReadRepository,
    ) : ViewModel() {
        private val _uiState = MutableStateFlow(HomeUiState())
        val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

        private var pinnedFeedsJob: Job? = null

        init {
            loadUserAvatar()
            observePinnedFeeds()
            observeSavedFeeds()
            observeCirclesEligibility()
        }

        private fun observeCirclesEligibility() {
            viewModelScope.launch {
                var lastObservedDid: String? = null
                var lastScopeUpgradeVersion: Long? = null
                combine(
                    authRepository.authState,
                    authRepository.scopeUpgradeVersion,
                    authRepository.pdsSupportsSpacesByDid,
                    settingsRepository.observeMlsChatEnabled(),
                ) { auth, scopeVersion, pdsSupportsByDid, mlsOptInEnabled ->
                    val did = (auth as? AuthState.Authenticated)?.did?.takeIf { it.isNotBlank() }
                    val knownPdsSupportsSpaces = did?.let { pdsSupportsByDid[MlsSdkManager.normalizeAccountDid(it)] }
                    CirclesEligibilityTrigger(
                        did = did,
                        scopeVersion = scopeVersion,
                        knownPdsSupportsSpaces = knownPdsSupportsSpaces,
                        mlsOptInEnabled = mlsOptInEnabled,
                    )
                }.distinctUntilChanged().collectLatest { trigger ->
                    handleEligibilityTransition(
                        did = trigger.did,
                        scopeVersion = trigger.scopeVersion,
                        lastObservedDid = lastObservedDid,
                        lastScopeUpgradeVersion = lastScopeUpgradeVersion,
                    )
                    lastObservedDid = trigger.did
                    lastScopeUpgradeVersion = trigger.scopeVersion
                    val did = trigger.did
                    if (did == null) {
                        _uiState.update { it.copy(circlesEntryVisible = false) }
                        return@collectLatest
                    }
                    resolveAndObserveCirclesForAccount(
                        did = did,
                        knownPdsSupportsSpaces = trigger.knownPdsSupportsSpaces,
                        mlsOptInEnabled = trigger.mlsOptInEnabled,
                    )
                }
            }
        }

        private fun handleEligibilityTransition(
            did: String?,
            scopeVersion: Long,
            lastObservedDid: String?,
            lastScopeUpgradeVersion: Long?,
        ) {
            if (!MlsSdkManager.canonicalDidEquals(lastObservedDid, did)) {
                _uiState.update { it.copy(circlesEntryVisible = false) }
                if (did == null) {
                    circleReadRepository.invalidateCapabilities()
                } else if (lastObservedDid != null) {
                    circleReadRepository.invalidateCapabilities(lastObservedDid)
                }
            } else if (lastScopeUpgradeVersion != null && scopeVersion != lastScopeUpgradeVersion) {
                did?.let { circleReadRepository.invalidateCapabilities(it) }
            }
        }

        private suspend fun resolveAndObserveCirclesForAccount(
            did: String,
            knownPdsSupportsSpaces: Boolean?,
            mlsOptInEnabled: Boolean,
        ) {
            when {
                knownPdsSupportsSpaces == false -> {
                    _uiState.update { it.copy(circlesEntryVisible = false) }
                    try {
                        circleReadRepository.resolveCapabilities(accountDid = did, knownPdsSupportsSpaces = false)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Leave Circles hidden when recording the unsupported state fails.
                    }
                }
                !mlsOptInEnabled -> {
                    // Respect ctl #2 default-off opt-in: never send Spaces/Circles network probes on Home startup.
                    collectCachedCirclesAvailability(did)
                }
                else -> {
                    val resolved =
                        try {
                            circleReadRepository.resolveCapabilities(
                                accountDid = did,
                                knownPdsSupportsSpaces = knownPdsSupportsSpaces,
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        }
                    if (!authRepository.isActiveAccountDid(did)) return
                    _uiState.update {
                        it.copy(circlesEntryVisible = resolved?.availability?.isCirclesEntryVisible() == true)
                    }
                    collectCachedCirclesAvailability(did)
                }
            }
        }

        private suspend fun collectCachedCirclesAvailability(did: String) {
            circleReadRepository.observeCapabilities(did).collect { cached ->
                if (!authRepository.isActiveAccountDid(did)) return@collect
                _uiState.update { it.copy(circlesEntryVisible = cached?.availability?.isCirclesEntryVisible() == true) }
            }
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
                    val needsAvatar = cachedAvatarUrl.isNullOrBlank()
                    val needsFollowProgressHydration = !settingsRepository.isFollowProgressHydrated(did)
                    if (did.isNotBlank() && (needsAvatar || needsFollowProgressHydration)) {
                        profileRepository.getProfile(did).onSuccess { profile ->
                            _uiState.value =
                                _uiState.value.copy(
                                    userAvatarUrl = profile.avatarUrl ?: _uiState.value.userAvatarUrl,
                                    currentUserDid = did,
                                )
                            if (!profile.avatarUrl.isNullOrBlank() && profile.avatarUrl != cachedAvatarUrl) {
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

private fun AuthRepository.isActiveAccountDid(did: String): Boolean {
    val activeDid = (authState.value as? AuthState.Authenticated)?.did
    return MlsSdkManager.canonicalDidEquals(activeDid, did)
}

internal fun CircleAvailability.isCirclesEntryVisible(): Boolean =
    this != CircleAvailability.Unsupported && this != CircleAvailability.Disabled
