package blue.catbird.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.ModerationProfile
import blue.catbird.services.feed.ProfileShadowManager
import blue.catbird.services.feed.ShadowUri
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

enum class ModerationTab {
    MUTED,
    BLOCKED
}

data class ModerationSettingsUiState(
    val selectedTab: ModerationTab = ModerationTab.MUTED,
    val mutedProfiles: List<ModerationProfile> = emptyList(),
    val isMutedLoading: Boolean = false,
    val isMutedLoadingMore: Boolean = false,
    val mutedCursor: String? = null,
    val mutedHasMore: Boolean = false,
    val blockedProfiles: List<ModerationProfile> = emptyList(),
    val isBlockedLoading: Boolean = false,
    val isBlockedLoadingMore: Boolean = false,
    val blockedCursor: String? = null,
    val blockedHasMore: Boolean = false,
    val error: String? = null,
) {
    val mutedAccounts: List<ModerationProfile> get() = mutedProfiles
    val blockedAccounts: List<ModerationProfile> get() = blockedProfiles
    val isLoading: Boolean get() = if (selectedTab == ModerationTab.MUTED) isMutedLoading else isBlockedLoading
    val isLoadingMore: Boolean get() = if (selectedTab == ModerationTab.MUTED) isMutedLoadingMore else isBlockedLoadingMore
}

@HiltViewModel
class ModerationSettingsViewModel @Inject constructor(
    private val moderationRepository: ModerationRepository,
    private val profileRepository: ProfileRepository,
    private val profileShadowManager: ProfileShadowManager,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ModerationSettingsUiState())
    val uiState: StateFlow<ModerationSettingsUiState> = _uiState.asStateFlow()

    private var mutedLoadJob: Job? = null
    private var blockedLoadJob: Job? = null

    init {
        loadMuted(reset = true)
        loadBlocked(reset = true)
    }

    fun onTabSelected(tab: ModerationTab) {
        _uiState.update { it.copy(selectedTab = tab) }
    }

    fun selectTab(tab: ModerationTab) = onTabSelected(tab)

    fun loadMuted(reset: Boolean) {
        if (reset) {
            mutedLoadJob?.cancel()
        } else if (mutedLoadJob?.isActive == true) {
            return
        }

        mutedLoadJob = viewModelScope.launch {
            val cursor = if (reset) null else _uiState.value.mutedCursor
            _uiState.update {
                it.copy(
                    isMutedLoading = reset,
                    isMutedLoadingMore = !reset,
                    error = null
                )
            }

            moderationRepository.getMutedAccounts(cursor)
                .onSuccess { page ->
                    _uiState.update { state ->
                        state.copy(
                            mutedProfiles = if (reset) page.profiles else state.mutedProfiles + page.profiles,
                            mutedCursor = page.cursor,
                            mutedHasMore = page.cursor != null,
                            isMutedLoading = false,
                            isMutedLoadingMore = false,
                        )
                    }
                }
                .onFailure { e ->
                    Timber.e(e, "Failed to load muted accounts")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = e,
                            fallbackTitle = "Couldn't load muted accounts",
                            fallbackMessage = "We couldn't load your muted accounts right now. Please try again.",
                        )
                    _uiState.update { state ->
                        state.copy(
                            isMutedLoading = false,
                            isMutedLoadingMore = false,
                            error = mapped.message,
                        )
                    }
                }
        }
    }

    fun loadMoreMuted() {
        val state = _uiState.value
        if (!state.mutedHasMore || state.isMutedLoadingMore || mutedLoadJob?.isActive == true) return
        loadMuted(reset = false)
    }

    fun loadBlocked(reset: Boolean) {
        if (reset) {
            blockedLoadJob?.cancel()
        } else if (blockedLoadJob?.isActive == true) {
            return
        }

        blockedLoadJob = viewModelScope.launch {
            val cursor = if (reset) null else _uiState.value.blockedCursor
            _uiState.update {
                it.copy(
                    isBlockedLoading = reset,
                    isBlockedLoadingMore = !reset,
                    error = null
                )
            }

            moderationRepository.getBlockedAccounts(cursor)
                .onSuccess { page ->
                    _uiState.update { state ->
                        state.copy(
                            blockedProfiles = if (reset) page.profiles else state.blockedProfiles + page.profiles,
                            blockedCursor = page.cursor,
                            blockedHasMore = page.cursor != null,
                            isBlockedLoading = false,
                            isBlockedLoadingMore = false,
                        )
                    }
                }
                .onFailure { e ->
                    Timber.e(e, "Failed to load blocked accounts")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = e,
                            fallbackTitle = "Couldn't load blocked accounts",
                            fallbackMessage = "We couldn't load your blocked accounts right now. Please try again.",
                        )
                    _uiState.update { state ->
                        state.copy(
                            isBlockedLoading = false,
                            isBlockedLoadingMore = false,
                            error = mapped.message,
                        )
                    }
                }
        }
    }

    fun loadMoreBlocked() {
        val state = _uiState.value
        if (!state.blockedHasMore || state.isBlockedLoadingMore || blockedLoadJob?.isActive == true) return
        loadBlocked(reset = false)
    }

    fun unmute(profile: ModerationProfile) = unmuteUser(profile)

    fun unmuteUser(profile: ModerationProfile) {
        val currentMutes = _uiState.value.mutedProfiles
        val index = currentMutes.indexOf(profile)
        if (index == -1) return

        // Optimistically update shadow & list
        profileShadowManager.update(profile.did) { it.copy(muted = false) }
        _uiState.update { state ->
            state.copy(
                mutedProfiles = state.mutedProfiles.filterNot { it.did == profile.did }
            )
        }

        viewModelScope.launch {
            moderationRepository.unmuteActor(profile.did)
                .onFailure { e ->
                    Timber.e(e, "Failed to unmute user: ${profile.did}")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = e,
                            fallbackTitle = "Couldn't unmute user",
                            fallbackMessage = "We couldn't unmute this user right now. Please try again.",
                        )
                    profileShadowManager.update(profile.did) { it.copy(muted = true) }
                    _uiState.update { state ->
                        if (state.mutedProfiles.none { it.did == profile.did }) {
                            val newList = state.mutedProfiles.toMutableList()
                            if (index <= newList.size) {
                                newList.add(index, profile)
                            } else {
                                newList.add(profile)
                            }
                            state.copy(
                                mutedProfiles = newList,
                                error = mapped.message,
                            )
                        } else {
                            state.copy(error = mapped.message)
                        }
                    }
                }
        }
    }

    fun unblock(profile: ModerationProfile) = unblockUser(profile)

    fun unblockUser(profile: ModerationProfile) {
        val currentBlocks = _uiState.value.blockedProfiles
        val index = currentBlocks.indexOf(profile)
        if (index == -1) return

        // Optimistically update shadow & list
        profileShadowManager.update(profile.did) { it.copy(blockingUri = ShadowUri.Cleared) }
        _uiState.update { state ->
            state.copy(
                blockedProfiles = state.blockedProfiles.filterNot { it.did == profile.did }
            )
        }

        viewModelScope.launch {
            profileRepository.getProfile(profile.did).fold(
                onSuccess = { profileDetailed ->
                    val blockUri = profileDetailed.blockUri
                    if (blockUri == null) {
                        return@launch
                    }
                    moderationRepository.unblockActor(blockUri)
                        .onFailure { e ->
                            Timber.e(e, "Failed to unblock user: ${profile.did}")
                            val mapped =
                                UiErrorMapper.map(
                                    throwable = e,
                                    fallbackTitle = "Couldn't unblock user",
                                    fallbackMessage = "We couldn't unblock this user right now. Please try again.",
                                )
                            revertUnblock(profile, index, mapped.message)
                        }
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to fetch profile to unblock: ${profile.did}")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = e,
                            fallbackTitle = "Couldn't unblock user",
                            fallbackMessage = "We couldn't fetch this profile to unblock right now. Please try again.",
                        )
                    revertUnblock(profile, index, mapped.message)
                }
            )
        }
    }

    private fun revertUnblock(profile: ModerationProfile, index: Int, errorMessage: String) {
        profileShadowManager.update(profile.did) { it.copy(blockingUri = ShadowUri.Pending) }
        _uiState.update { state ->
            if (state.blockedProfiles.none { it.did == profile.did }) {
                val newList = state.blockedProfiles.toMutableList()
                if (index <= newList.size) {
                    newList.add(index, profile)
                } else {
                    newList.add(profile)
                }
                state.copy(
                    blockedProfiles = newList,
                    error = errorMessage
                )
            } else {
                state.copy(error = errorMessage)
            }
        }
    }

    fun dismissError() = clearError()

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }
}
