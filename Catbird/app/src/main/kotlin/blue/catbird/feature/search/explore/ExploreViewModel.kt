package blue.catbird.feature.search.explore

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.SavedFeedType
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.FeedGenerator
import blue.catbird.domain.model.ProfileView
import blue.catbird.domain.model.StarterPackItem
import blue.catbird.domain.model.TrendingTopic
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

sealed interface ModuleState<out T> {
    data object Loading : ModuleState<Nothing>

    data class Error(
        val message: String,
        val detail: String? = null,
    ) : ModuleState<Nothing>

    data class Loaded<T>(
        val value: T,
    ) : ModuleState<T>
}

data class ExploreUiState(
    val trending: ModuleState<List<TrendingTopic>> = ModuleState.Loading,
    val trendingHidden: Boolean = false,
    val suggestedFeeds: ModuleState<List<FeedGenerator>> = ModuleState.Loading,
    val feedsExpanded: Boolean = false,
    val interests: List<String> = emptyList(),
    val selectedInterest: String? = null, // null = "For You"
    val suggestedUsers: ModuleState<List<ProfileView>> = ModuleState.Loading,
    val starterPacks: ModuleState<List<StarterPackItem>> = ModuleState.Loading,
    val isRefreshing: Boolean = false,
)

val POPULAR_INTERESTS =
    listOf(
        "news",
        "journalism",
        "tech",
        "gaming",
        "art",
        "music",
        "books",
        "photography",
        "sports",
        "science",
        "food",
        "nature",
        "film",
        "anime",
    )

@HiltViewModel
class ExploreViewModel
    @Inject
    constructor(
        private val searchRepository: SearchRepository,
        private val preferencesRepository: PreferencesRepository,
        private val settingsRepository: SettingsRepository,
        private val profileRepository: ProfileRepository,
    ) : ViewModel() {
        private val _uiState = MutableStateFlow(ExploreUiState())
        val uiState: StateFlow<ExploreUiState> = _uiState.asStateFlow()

        init {
            observeSettingsAndPreferences()
            loadAllModules()
        }

        private fun observeSettingsAndPreferences() {
            viewModelScope.launch {
                settingsRepository.observeTrendingTopicsDisabled().collectLatest { disabled ->
                    _uiState.update { it.copy(trendingHidden = disabled) }
                }
            }
            viewModelScope.launch {
                var isFirstEmission = true
                preferencesRepository.preferences
                    .map { it.interests }
                    .distinctUntilChanged()
                    .collectLatest { interests ->
                        val combinedInterests = (interests + POPULAR_INTERESTS).distinct()
                        _uiState.update { it.copy(interests = combinedInterests) }
                        if (isFirstEmission) {
                            isFirstEmission = false
                        } else {
                            coroutineScope {
                                val fJob = async { loadSuggestedFeeds() }
                                val uJob = async { loadSuggestedUsers(_uiState.value.selectedInterest) }
                                val sJob = async { loadStarterPacks() }
                                awaitAll(fJob, uJob, sJob)
                            }
                        }
                    }
            }
        }

        private fun loadAllModules() {
            viewModelScope.launch {
                val tJob = async { loadTrending() }
                val fJob = async { loadSuggestedFeeds() }
                val uJob = async { loadSuggestedUsers(_uiState.value.selectedInterest) }
                val sJob = async { loadStarterPacks() }
                awaitAll(tJob, fJob, uJob, sJob)
            }
        }

        fun selectInterest(interest: String?) {
            _uiState.update { it.copy(selectedInterest = interest, suggestedUsers = ModuleState.Loading) }
            viewModelScope.launch {
                loadSuggestedUsers(interest)
            }
        }

        fun expandFeeds() {
            _uiState.update { it.copy(feedsExpanded = true) }
        }

        fun hideTrending() {
            settingsRepository.trendingTopicsDisabled = true
            _uiState.update { it.copy(trendingHidden = true) }
        }

        fun refresh() {
            _uiState.update { it.copy(isRefreshing = true) }
            viewModelScope.launch {
                val tJob = async { loadTrending() }
                val fJob = async { loadSuggestedFeeds() }
                val uJob = async { loadSuggestedUsers(_uiState.value.selectedInterest) }
                val sJob = async { loadStarterPacks() }
                awaitAll(tJob, fJob, uJob, sJob)
                _uiState.update { it.copy(isRefreshing = false) }
            }
        }

        fun onFollowClick(profile: ProfileView) {
            viewModelScope.launch {
                val wasFollowing = profile.isFollowing
                val prevFollowUri = profile.followUri
                _uiState.update { state ->
                    val users = (state.suggestedUsers as? ModuleState.Loaded)?.value ?: return@update state
                    val updated =
                        users.map {
                            if (it.did == profile.did) {
                                it.copy(
                                    isFollowing = !wasFollowing,
                                    followUri = if (wasFollowing) null else it.followUri,
                                )
                            } else {
                                it
                            }
                        }
                    state.copy(suggestedUsers = ModuleState.Loaded(updated))
                }
                if (wasFollowing) {
                    if (prevFollowUri != null) {
                        profileRepository.unfollowUser(prevFollowUri).onFailure {
                            _uiState.update { state ->
                                val users = (state.suggestedUsers as? ModuleState.Loaded)?.value ?: return@update state
                                state.copy(
                                    suggestedUsers =
                                        ModuleState.Loaded(
                                            users.map {
                                                if (it.did == profile.did) it.copy(isFollowing = true, followUri = prevFollowUri) else it
                                            },
                                        ),
                                )
                            }
                        }
                    }
                } else {
                    profileRepository.followUser(profile.did).fold(
                        onSuccess = { newUri ->
                            _uiState.update { state ->
                                val users = (state.suggestedUsers as? ModuleState.Loaded)?.value ?: return@update state
                                state.copy(
                                    suggestedUsers =
                                        ModuleState.Loaded(
                                            users.map {
                                                if (it.did == profile.did) it.copy(isFollowing = true, followUri = newUri) else it
                                            },
                                        ),
                                )
                            }
                        },
                        onFailure = {
                            _uiState.update { state ->
                                val users = (state.suggestedUsers as? ModuleState.Loaded)?.value ?: return@update state
                                state.copy(
                                    suggestedUsers =
                                        ModuleState.Loaded(
                                            users.map {
                                                if (it.did == profile.did) it.copy(isFollowing = false, followUri = null) else it
                                            },
                                        ),
                                )
                            }
                        },
                    )
                }
            }
        }

        private suspend fun loadTrending() {
            _uiState.update { it.copy(trending = ModuleState.Loading) }
            val result = searchRepository.getTrends(limit = 10)
            result
                .onSuccess { trends ->
                    val mutedWords = preferencesRepository.preferences.value.moderationPrefs.mutedWords
                    val filtered =
                        trends.filter { topic ->
                            val combinedText = "${topic.topic} ${topic.displayName} ${topic.category.orEmpty()}".lowercase()
                            mutedWords.none { word -> combinedText.contains(word.value.lowercase()) }
                        }
                    _uiState.update { it.copy(trending = ModuleState.Loaded(filtered)) }
                }.onFailure { err ->
                    Timber.e(err, "Failed to load trending topics")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = err,
                            fallbackTitle = "Couldn't load trending topics",
                            fallbackMessage = "We couldn't load trending topics right now. Please try again.",
                        )
                    _uiState.update {
                        it.copy(trending = ModuleState.Error(mapped.title, mapped.message))
                    }
                }
        }

        private suspend fun loadSuggestedFeeds() {
            _uiState.update { it.copy(suggestedFeeds = ModuleState.Loading) }
            val result = searchRepository.getSuggestedFeeds()
            result
                .onSuccess { feeds ->
                    val savedFeedValues =
                        preferencesRepository.preferences.value.savedFeeds
                            .filter { it.type == SavedFeedType.FEED }
                            .map { it.value }
                            .toSet()
                    val filtered = feeds.filterNot { it.uri in savedFeedValues }
                    _uiState.update { it.copy(suggestedFeeds = ModuleState.Loaded(filtered)) }
                }.onFailure { err ->
                    Timber.e(err, "Failed to load suggested feeds")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = err,
                            fallbackTitle = "Couldn't load suggested feeds",
                            fallbackMessage = "We couldn't load suggested feeds right now. Please try again.",
                        )
                    _uiState.update {
                        it.copy(suggestedFeeds = ModuleState.Error(mapped.title, mapped.message))
                    }
                }
        }

        private suspend fun loadSuggestedUsers(category: String?) {
            _uiState.update { it.copy(suggestedUsers = ModuleState.Loading) }
            val result = searchRepository.getSuggestedUsersForExplore(category = category, limit = 10)
            result
                .onSuccess { users ->
                    val filtered = users.filterNot { it.isFollowing }.distinctBy { it.did }
                    val finalUsers = if (category == null) filtered.take(5) else filtered
                    _uiState.update { it.copy(suggestedUsers = ModuleState.Loaded(finalUsers)) }
                }.onFailure { err ->
                    Timber.e(err, "Failed to load suggested users")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = err,
                            fallbackTitle = "Couldn't load suggested users",
                            fallbackMessage = "We couldn't load suggested users right now. Please try again.",
                        )
                    _uiState.update {
                        it.copy(suggestedUsers = ModuleState.Error(mapped.title, mapped.message))
                    }
                }
        }

        private suspend fun loadStarterPacks() {
            _uiState.update { it.copy(starterPacks = ModuleState.Loading) }
            val result = searchRepository.getSuggestedStarterPacks()
            result
                .onSuccess { packs ->
                    _uiState.update { it.copy(starterPacks = ModuleState.Loaded(packs)) }
                }.onFailure { err ->
                    Timber.e(err, "Failed to load suggested starter packs")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = err,
                            fallbackTitle = "Couldn't load starter packs",
                            fallbackMessage = "We couldn't load suggested starter packs right now. Please try again.",
                        )
                    _uiState.update {
                        it.copy(starterPacks = ModuleState.Error(mapped.title, mapped.message))
                    }
                }
        }

        // A synchronous value prevents even a first-frame request when previews are disabled.
        val videosHidden: Boolean get() = settingsRepository.trendingVideosDisabled
        val videoVisibilityChanges = settingsRepository.observeTrendingVideosDisabled()
    }
