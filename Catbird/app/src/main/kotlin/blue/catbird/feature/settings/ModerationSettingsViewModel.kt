package blue.catbird.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.ModerationProfile
import blue.catbird.domain.model.ProfilePage
import blue.catbird.services.feed.ProfileShadowManager
import blue.catbird.services.feed.ShadowUri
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

enum class ModerationTab {
    MUTED,
    BLOCKED,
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
class ModerationSettingsViewModel
    @Inject
    constructor(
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

        fun loadMuted(reset: Boolean) = loadAccounts(ModerationTab.MUTED, reset)

        fun loadMoreMuted() = loadMoreAccounts(ModerationTab.MUTED)

        fun loadBlocked(reset: Boolean) = loadAccounts(ModerationTab.BLOCKED, reset)

        fun loadMoreBlocked() = loadMoreAccounts(ModerationTab.BLOCKED)

        private fun loadAccounts(
            tab: ModerationTab,
            reset: Boolean,
        ) {
            val currentJob = loadJobFor(tab)
            if (reset) {
                currentJob?.cancel()
            } else if (currentJob?.isActive == true) {
                return
            }

            val job =
                viewModelScope.launch {
                    val cursor = if (reset) null else _uiState.value.cursorFor(tab)
                    _uiState.update { state ->
                        state.withLoadingState(
                            tab = tab,
                            isLoading = reset,
                            isLoadingMore = !reset,
                            error = null,
                        )
                    }

                    val result =
                        when (tab) {
                            ModerationTab.MUTED -> moderationRepository.getMutedAccounts(cursor)
                            ModerationTab.BLOCKED -> moderationRepository.getBlockedAccounts(cursor)
                        }
                    currentCoroutineContext().ensureActive()

                    result
                        .onSuccess { page ->
                            _uiState.update { state ->
                                state.withLoadedPage(tab = tab, page = page, reset = reset)
                            }
                        }.onFailure { e ->
                            val accountLabel = if (tab == ModerationTab.MUTED) "muted" else "blocked"
                            Timber.e(e, "Failed to load $accountLabel accounts")
                            val mapped =
                                UiErrorMapper.map(
                                    throwable = e,
                                    fallbackTitle = "Couldn't load $accountLabel accounts",
                                    fallbackMessage = "We couldn't load your $accountLabel accounts right now. Please try again.",
                                )
                            _uiState.update { state ->
                                state.withLoadingState(
                                    tab = tab,
                                    isLoading = false,
                                    isLoadingMore = false,
                                    error = mapped.message,
                                )
                            }
                        }
                }
            setLoadJob(tab, job)
        }

        private fun loadMoreAccounts(tab: ModerationTab) {
            val state = _uiState.value
            val hasMore = if (tab == ModerationTab.MUTED) state.mutedHasMore else state.blockedHasMore
            val isLoadingMore = if (tab == ModerationTab.MUTED) state.isMutedLoadingMore else state.isBlockedLoadingMore
            if (!hasMore || isLoadingMore || loadJobFor(tab)?.isActive == true) return
            loadAccounts(tab = tab, reset = false)
        }

        private fun loadJobFor(tab: ModerationTab): Job? =
            when (tab) {
                ModerationTab.MUTED -> mutedLoadJob
                ModerationTab.BLOCKED -> blockedLoadJob
            }

        private fun setLoadJob(
            tab: ModerationTab,
            job: Job,
        ) {
            when (tab) {
                ModerationTab.MUTED -> mutedLoadJob = job
                ModerationTab.BLOCKED -> blockedLoadJob = job
            }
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
                    mutedProfiles = state.mutedProfiles.filterNot { it.did == profile.did },
                )
            }

            viewModelScope.launch {
                moderationRepository
                    .unmuteActor(profile.did)
                    .onFailure { e ->
                        Timber.e(e, "Failed to unmute user: ${profile.did}")
                        val mapped =
                            UiErrorMapper.map(
                                throwable = e,
                                fallbackTitle = "Couldn't unmute user",
                                fallbackMessage = "We couldn't unmute this user right now. Please try again.",
                            )
                        profileShadowManager.update(profile.did) { it.copy(muted = true) }
                        reinsertProfile(
                            tab = ModerationTab.MUTED,
                            profile = profile,
                            index = index,
                            errorMessage = mapped.message,
                        )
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
                    blockedProfiles = state.blockedProfiles.filterNot { it.did == profile.did },
                )
            }

            viewModelScope.launch {
                profileRepository.getProfile(profile.did).fold(
                    onSuccess = { profileDetailed ->
                        val blockUri = profileDetailed.blockUri
                        if (blockUri == null) {
                            return@launch
                        }
                        moderationRepository
                            .unblockActor(blockUri)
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
                    },
                )
            }
        }

        private fun revertUnblock(
            profile: ModerationProfile,
            index: Int,
            errorMessage: String,
        ) {
            profileShadowManager.update(profile.did) { it.copy(blockingUri = ShadowUri.Pending) }
            reinsertProfile(
                tab = ModerationTab.BLOCKED,
                profile = profile,
                index = index,
                errorMessage = errorMessage,
            )
        }

        private fun reinsertProfile(
            tab: ModerationTab,
            profile: ModerationProfile,
            index: Int,
            errorMessage: String,
        ) {
            _uiState.update { state ->
                when (tab) {
                    ModerationTab.MUTED ->
                        state.copy(
                            mutedProfiles = insertProfileAtBoundedIndex(state.mutedProfiles, profile, index),
                            error = errorMessage,
                        )
                    ModerationTab.BLOCKED ->
                        state.copy(
                            blockedProfiles = insertProfileAtBoundedIndex(state.blockedProfiles, profile, index),
                            error = errorMessage,
                        )
                }
            }
        }

        fun dismissError() = clearError()

        fun clearError() {
            _uiState.update { it.copy(error = null) }
        }
    }

private fun ModerationSettingsUiState.cursorFor(tab: ModerationTab): String? =
    when (tab) {
        ModerationTab.MUTED -> mutedCursor
        ModerationTab.BLOCKED -> blockedCursor
    }

private fun ModerationSettingsUiState.withLoadingState(
    tab: ModerationTab,
    isLoading: Boolean,
    isLoadingMore: Boolean,
    error: String?,
): ModerationSettingsUiState =
    when (tab) {
        ModerationTab.MUTED ->
            copy(
                isMutedLoading = isLoading,
                isMutedLoadingMore = isLoadingMore,
                error = error,
            )
        ModerationTab.BLOCKED ->
            copy(
                isBlockedLoading = isLoading,
                isBlockedLoadingMore = isLoadingMore,
                error = error,
            )
    }

private fun ModerationSettingsUiState.withLoadedPage(
    tab: ModerationTab,
    page: ProfilePage,
    reset: Boolean,
): ModerationSettingsUiState =
    when (tab) {
        ModerationTab.MUTED ->
            copy(
                mutedProfiles =
                    (if (reset) page.profiles else mutedProfiles + page.profiles).distinctBy { it.did },
                mutedCursor = page.cursor,
                mutedHasMore = !page.cursor.isNullOrBlank() && (reset || page.cursor != mutedCursor),
                isMutedLoading = false,
                isMutedLoadingMore = false,
            )
        ModerationTab.BLOCKED ->
            copy(
                blockedProfiles =
                    (if (reset) page.profiles else blockedProfiles + page.profiles).distinctBy { it.did },
                blockedCursor = page.cursor,
                blockedHasMore = !page.cursor.isNullOrBlank() && (reset || page.cursor != blockedCursor),
                isBlockedLoading = false,
                isBlockedLoadingMore = false,
            )
    }

private fun insertProfileAtBoundedIndex(
    profiles: List<ModerationProfile>,
    profile: ModerationProfile,
    index: Int,
): List<ModerationProfile> {
    if (profiles.any { it.did == profile.did }) return profiles
    val clampedIndex = index.coerceIn(0, profiles.size)
    return profiles.toMutableList().apply { add(clampedIndex, profile) }
}
