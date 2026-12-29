package blue.catbird.feature.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.data.repository.StarterPackRepository
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.ProfileView
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

@HiltViewModel
class OnboardingViewModel
    @Inject
    constructor(
        private val searchRepository: SearchRepository,
        private val profileRepository: ProfileRepository,
        private val preferencesRepository: PreferencesRepository,
        private val starterPackRepository: StarterPackRepository,
        private val settingsRepository: SettingsRepository,
        private val accountManager: AccountManager,
    ) : ViewModel() {
        private val _uiState = MutableStateFlow(OnboardingUiState())
        val uiState: StateFlow<OnboardingUiState> = _uiState.asStateFlow()

        private var lastPersistedInterests: Set<String>? = null

        fun toggleInterest(interestId: String) {
            _uiState.update { state ->
                val updated =
                    if (state.selectedInterests.contains(interestId)) {
                        state.selectedInterests - interestId
                    } else {
                        state.selectedInterests + interestId
                    }
                state.copy(selectedInterests = updated)
            }
        }

        fun nextStep() {
            val current = _uiState.value.currentStep
            when (current) {
                OnboardingStep.INTERESTS -> {
                    val selected = _uiState.value.selectedInterests
                    _uiState.update { it.copy(currentStep = OnboardingStep.SUGGESTED_ACCOUNTS, error = null, actionError = null) }
                    if (selected.isNotEmpty()) {
                        viewModelScope.launch { persistInterests(selected) }
                    }
                    loadSuggestedAccounts()
                }
                OnboardingStep.SUGGESTED_ACCOUNTS -> {
                    _uiState.update { it.copy(currentStep = OnboardingStep.SUGGESTED_STARTER_PACKS, error = null, actionError = null) }
                    loadSuggestedStarterPacks()
                }
                OnboardingStep.SUGGESTED_STARTER_PACKS -> {
                    finishOnboarding()
                }
            }
        }

        fun previousStep() {
            val current = _uiState.value.currentStep
            val prev =
                when (current) {
                    OnboardingStep.INTERESTS -> null
                    OnboardingStep.SUGGESTED_ACCOUNTS -> OnboardingStep.INTERESTS
                    OnboardingStep.SUGGESTED_STARTER_PACKS -> OnboardingStep.SUGGESTED_ACCOUNTS
                }
            if (prev != null) {
                _uiState.update { it.copy(currentStep = prev, error = null, actionError = null) }
            }
        }

        fun goToStep(target: OnboardingStep) {
            val state = _uiState.value
            if (target == state.currentStep) return
            _uiState.update { it.copy(currentStep = target, error = null, actionError = null) }
            when (target) {
                OnboardingStep.INTERESTS -> Unit
                OnboardingStep.SUGGESTED_ACCOUNTS -> {
                    if (state.suggestedAccounts.isEmpty() && !state.isLoading) {
                        loadSuggestedAccounts()
                    }
                }
                OnboardingStep.SUGGESTED_STARTER_PACKS -> {
                    if (state.suggestedStarterPacks.isEmpty() && !state.isLoading) {
                        loadSuggestedStarterPacks()
                    }
                }
            }
        }

        fun retryCurrentStep() {
            when (_uiState.value.currentStep) {
                OnboardingStep.SUGGESTED_ACCOUNTS -> loadSuggestedAccounts()
                OnboardingStep.SUGGESTED_STARTER_PACKS -> loadSuggestedStarterPacks()
                OnboardingStep.INTERESTS -> Unit
            }
        }

        fun dismissActionError() {
            _uiState.update { it.copy(actionError = null) }
        }

        fun toggleFollowUser(did: String) {
            val state = _uiState.value
            if (did in state.inFlightFollowDids) return
            val currentlyFollowed = state.followedDids.contains(did)
            val existingFollowUri = state.followRecordUris[did]

            _uiState.update {
                it.copy(
                    inFlightFollowDids = it.inFlightFollowDids + did,
                    followedDids = if (currentlyFollowed) it.followedDids - did else it.followedDids + did,
                    actionError = null,
                )
            }

            viewModelScope.launch {
                try {
                    if (currentlyFollowed) {
                        if (existingFollowUri != null) {
                            profileRepository
                                .unfollowUser(existingFollowUri)
                                .onSuccess {
                                    _uiState.update { it.copy(followRecordUris = it.followRecordUris - did) }
                                }.onFailure { error ->
                                    Timber.w(error, "Failed to unfollow $did in onboarding")
                                    _uiState.update {
                                        it.copy(
                                            followedDids = it.followedDids + did,
                                            actionError = "Couldn't unfollow that account. Please try again.",
                                        )
                                    }
                                }
                        }
                    } else {
                        profileRepository
                            .followUser(did)
                            .onSuccess { followUri ->
                                _uiState.update {
                                    it.copy(followRecordUris = it.followRecordUris + (did to followUri))
                                }
                            }.onFailure { error ->
                                Timber.w(error, "Failed to follow $did in onboarding")
                                _uiState.update {
                                    it.copy(
                                        followedDids = it.followedDids - did,
                                        actionError = "Couldn't follow that account. Please try again.",
                                    )
                                }
                            }
                    }
                } finally {
                    _uiState.update { it.copy(inFlightFollowDids = it.inFlightFollowDids - did) }
                }
            }
        }

        fun toggleFollowStarterPack(uri: String) {
            val snapshot = _uiState.value
            if (uri in snapshot.followedStarterPackUris || uri in snapshot.followingPackUris) {
                return
            }

            viewModelScope.launch {
                _uiState.update {
                    it.copy(
                        followingPackUris = it.followingPackUris + uri,
                        actionError = null,
                    )
                }

                val result =
                    runCatching {
                        val pack = starterPackRepository.getStarterPack(uri).getOrThrow()
                        val listUri =
                            pack.listUri
                                ?: throw IllegalStateException("Starter pack has no member list")
                        val members = starterPackRepository.getAllListMembers(listUri).getOrThrow()
                        val memberDids = members.map { it.did }.distinct()
                        if (memberDids.isEmpty()) {
                            emptyMap()
                        } else {
                            starterPackRepository
                                .followAll(
                                    dids = memberDids,
                                    viaUri = pack.uri,
                                    viaCid = pack.cid,
                                ).getOrThrow()
                        }
                    }

                result
                    .onSuccess { createdFollows ->
                        _uiState.update { state ->
                            state.copy(
                                followingPackUris = state.followingPackUris - uri,
                                followedStarterPackUris = state.followedStarterPackUris + uri,
                                followedDids = state.followedDids + createdFollows.keys,
                                followRecordUris = state.followRecordUris + createdFollows,
                            )
                        }
                    }.onFailure { error ->
                        Timber.w(error, "Failed to follow starter pack $uri in onboarding")
                        _uiState.update { state ->
                            state.copy(
                                followingPackUris = state.followingPackUris - uri,
                                actionError = "Couldn't follow starter pack members. Please try again.",
                            )
                        }
                    }
            }
        }

        private fun loadSuggestedAccounts() {
            viewModelScope.launch {
                _uiState.update { it.copy(isLoading = true, error = null) }
                val interests = _uiState.value.selectedInterests.toList()
                val merged = linkedMapOf<String, ProfileView>()
                var lastError: Throwable? = null

                val categories: List<String?> = if (interests.isEmpty()) listOf(null) else interests
                for (category in categories) {
                    searchRepository
                        .getSuggestedUsersForExplore(category = category, limit = 15)
                        .onSuccess { profiles ->
                            for (profile in profiles) {
                                merged.putIfAbsent(profile.did, profile)
                            }
                        }.onFailure { error ->
                            Timber.w(error, "Failed to load explore suggestions for category=$category")
                            lastError = error
                        }
                }

                // Fallback to actor search if explore endpoint returned empty with no network failure
                if (merged.isEmpty() && lastError == null && interests.isNotEmpty()) {
                    for (interest in interests.take(3)) {
                        searchRepository
                            .searchActors(query = interest)
                            .onSuccess { results ->
                                for (profile in results.items) {
                                    merged.putIfAbsent(profile.did, profile)
                                }
                            }.onFailure { error ->
                                Timber.w(error, "Fallback actor search failed for interest=$interest")
                                lastError = error
                            }
                    }
                }

                if (merged.isNotEmpty() || lastError == null) {
                    _uiState.update {
                        it.copy(
                            suggestedAccounts = merged.values.toList(),
                            isLoading = false,
                            error = null,
                        )
                    }
                } else {
                    val mapped =
                        UiErrorMapper.map(
                            throwable = lastError ?: IllegalStateException("Couldn't load suggested accounts."),
                            fallbackTitle = "Couldn't load suggested accounts",
                            fallbackMessage = "We couldn't load suggested accounts right now. Please try again.",
                        )
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = mapped.message,
                        )
                    }
                }
            }
        }

        private fun loadSuggestedStarterPacks() {
            viewModelScope.launch {
                _uiState.update { it.copy(isLoading = true, error = null) }
                searchRepository
                    .getSuggestedStarterPacks()
                    .onSuccess { packs ->
                        _uiState.update { it.copy(suggestedStarterPacks = packs, isLoading = false, error = null) }
                    }.onFailure { error ->
                        Timber.w(error, "Failed to load suggested starter packs")
                        val mapped =
                            UiErrorMapper.map(
                                throwable = error,
                                fallbackTitle = "Couldn't load starter packs",
                                fallbackMessage = "We couldn't load starter packs right now. Please try again.",
                            )
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                error = mapped.message,
                            )
                        }
                    }
            }
        }

        fun skipOnboarding() {
            completeOnboarding()
        }

        fun finishOnboarding() {
            completeOnboarding()
        }

        private fun completeOnboarding() {
            if (_uiState.value.isSaving || _uiState.value.isCompleted) return
            viewModelScope.launch {
                _uiState.update { it.copy(isSaving = true, actionError = null) }
                val selected = _uiState.value.selectedInterests
                if (selected.isNotEmpty() && selected != lastPersistedInterests) {
                    persistInterests(selected)
                }
                settingsRepository.setOnboardingCompleted(accountManager.currentDid.value, true)
                _uiState.update { it.copy(isSaving = false, isCompleted = true) }
            }
        }

        private suspend fun persistInterests(selected: Set<String>) {
            preferencesRepository
                .setInterests(selected.toList())
                .onSuccess {
                    lastPersistedInterests = selected
                }.onFailure { error ->
                    Timber.w(error, "Failed to persist onboarding interests; continuing")
                }
        }
    }
