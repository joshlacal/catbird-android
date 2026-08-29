package blue.catbird.feature.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.data.settings.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

@HiltViewModel
class OnboardingViewModel @Inject constructor(
    private val searchRepository: SearchRepository,
    private val profileRepository: ProfileRepository,
    private val preferencesRepository: PreferencesRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(OnboardingUiState())
    val uiState: StateFlow<OnboardingUiState> = _uiState.asStateFlow()

    fun toggleInterest(interestId: String) {
        _uiState.update { state ->
            val updated = if (state.selectedInterests.contains(interestId)) {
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
                _uiState.update { it.copy(currentStep = OnboardingStep.SUGGESTED_ACCOUNTS) }
                loadSuggestedAccounts()
            }
            OnboardingStep.SUGGESTED_ACCOUNTS -> {
                _uiState.update { it.copy(currentStep = OnboardingStep.SUGGESTED_STARTER_PACKS) }
                loadSuggestedStarterPacks()
            }
            OnboardingStep.SUGGESTED_STARTER_PACKS -> {
                _uiState.update { it.copy(currentStep = OnboardingStep.FINISHED) }
            }
            OnboardingStep.FINISHED -> {
                finishOnboarding()
            }
        }
    }

    fun previousStep() {
        val current = _uiState.value.currentStep
        val prev = when (current) {
            OnboardingStep.INTERESTS -> null
            OnboardingStep.SUGGESTED_ACCOUNTS -> OnboardingStep.INTERESTS
            OnboardingStep.SUGGESTED_STARTER_PACKS -> OnboardingStep.SUGGESTED_ACCOUNTS
            OnboardingStep.FINISHED -> OnboardingStep.SUGGESTED_STARTER_PACKS
        }
        if (prev != null) {
            _uiState.update { it.copy(currentStep = prev) }
        }
    }

    fun toggleFollowUser(did: String) {
        val currentlyFollowed = _uiState.value.followedDids.contains(did)
        viewModelScope.launch {
            if (currentlyFollowed) {
                _uiState.update { it.copy(followedDids = it.followedDids - did) }
            } else {
                _uiState.update { it.copy(followedDids = it.followedDids + did) }
                profileRepository.followUser(did).onFailure { error ->
                    Timber.w(error, "Failed to follow $did in onboarding")
                }
            }
        }
    }

    fun toggleFollowStarterPack(uri: String) {
        val currentlyFollowed = _uiState.value.followedStarterPackUris.contains(uri)
        _uiState.update { state ->
            val updated = if (currentlyFollowed) {
                state.followedStarterPackUris - uri
            } else {
                state.followedStarterPackUris + uri
            }
            state.copy(followedStarterPackUris = updated)
        }
    }

    private fun loadSuggestedAccounts() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            val interests = _uiState.value.selectedInterests
            val query = interests.firstOrNull() ?: "tech"
            searchRepository.searchActors(query = query)
                .onSuccess { results ->
                    _uiState.update { it.copy(suggestedAccounts = results.items, isLoading = false) }
                }
                .onFailure { error ->
                    Timber.w(error, "Failed to load suggested onboarding accounts")
                    _uiState.update { it.copy(isLoading = false, error = error.message) }
                }
        }
    }

    private fun loadSuggestedStarterPacks() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            searchRepository.getSuggestedStarterPacks()
                .onSuccess { packs ->
                    _uiState.update { it.copy(suggestedStarterPacks = packs, isLoading = false) }
                }
                .onFailure { error ->
                    Timber.w(error, "Failed to load suggested starter packs")
                    _uiState.update { it.copy(isLoading = false) }
                }
        }
    }

    fun finishOnboarding() {
        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            settingsRepository.onboardingCompleted = true
            _uiState.update { it.copy(isSaving = false) }
        }
    }
}
