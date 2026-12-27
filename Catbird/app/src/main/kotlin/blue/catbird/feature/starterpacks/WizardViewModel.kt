package blue.catbird.feature.starterpacks

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.data.repository.StarterPackRepository
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.FeedGenerator
import blue.catbird.domain.model.ListMember
import blue.catbird.domain.model.StarterPack
import blue.catbird.domain.model.StarterPackFeed
import blue.catbird.domain.model.TypeaheadProfile
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

enum class WizardStep {
    DETAILS,
    PROFILES,
    FEEDS,
}

data class WizardState(
    val step: WizardStep = WizardStep.DETAILS,
    val editingPack: StarterPack? = null,
    val name: String = "",
    val description: String = "",
    val profiles: List<ListMember> = emptyList(),
    val feeds: List<StarterPackFeed> = emptyList(),
    val searchQuery: String = "",
    val searchResults: List<TypeaheadProfile> = emptyList(),
    val isSearching: Boolean = false,
    val feedSearchQuery: String = "",
    val feedSearchResults: List<StarterPackFeed> = emptyList(),
    val suggestedFeeds: List<StarterPackFeed> = emptyList(),
    val isSearchingFeeds: Boolean = false,
    val isLoadingSuggestedFeeds: Boolean = false,
    val processing: Boolean = false,
    val error: String? = null,
    val limitToast: String? = null,
) {
    companion object {
        const val MAX_NAME = 50
        const val MAX_PROFILES = 150
        const val MAX_FEEDS = 3
    }
}

sealed interface WizardEvent {
    data class Created(val packUri: String) : WizardEvent
    data object Updated : WizardEvent
    data class Toast(val message: String) : WizardEvent
}

@HiltViewModel
class WizardViewModel @Inject constructor(
    private val starterPackRepository: StarterPackRepository,
    private val searchRepository: SearchRepository,
    private val profileRepository: ProfileRepository,
    private val sessionManager: SessionManager,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val editRkey: String? = savedStateHandle["editRkey"]
    private val targetDid: String? = savedStateHandle["targetDid"]

    private val _state = MutableStateFlow(WizardState())
    val state: StateFlow<WizardState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<WizardEvent>()
    val events: SharedFlow<WizardEvent> = _events.asSharedFlow()

    private var searchJob: Job? = null
    private var feedSearchJob: Job? = null

    init {
        initialize()
    }

    private fun initialize() {
        viewModelScope.launch {
            val currentDid = sessionManager.getSession()?.did ?: return@launch

            if (!editRkey.isNullOrBlank()) {
                // Edit mode
                val packUri = "at://$currentDid/app.bsky.graph.starterpack/$editRkey"
                starterPackRepository.getStarterPack(packUri).fold(
                    onSuccess = { pack ->
                        val members = if (pack.listUri != null) {
                            starterPackRepository.getAllListMembers(pack.listUri).getOrDefault(emptyList())
                        } else {
                            pack.sampleMembers
                        }
                        _state.value = _state.value.copy(
                            editingPack = pack,
                            name = pack.name,
                            description = pack.description ?: "",
                            profiles = members,
                            feeds = pack.feeds,
                        )
                    },
                    onFailure = { e ->
                        Timber.e(e, "Failed to load starter pack for edit")
                        _state.value = _state.value.copy(error = "Failed to load starter pack")
                    }
                )
            } else {
                // Create mode - populate default name from profile
                profileRepository.getProfile(currentDid).onSuccess { profile ->
                    val rawName = profile.displayName ?: profile.handle
                    val sanitized = rawName.take(25)
                    _state.value = _state.value.copy(
                        name = "$sanitized's Starter Pack".take(WizardState.MAX_NAME)
                    )
                }

                // Add self to profiles by default
                profileRepository.getProfile(currentDid).onSuccess { myProfile ->
                    val selfMember = ListMember(
                        did = myProfile.did,
                        handle = myProfile.handle,
                        displayName = myProfile.displayName,
                        avatarUrl = myProfile.avatarUrl,
                        itemUri = "",
                    )
                    _state.value = _state.value.copy(profiles = listOf(selfMember))
                }

                // If targetDid is provided, fetch and add target to profiles
                if (!targetDid.isNullOrBlank()) {
                    profileRepository.getProfile(targetDid).onSuccess { targetProfile ->
                        val targetMember = ListMember(
                            did = targetProfile.did,
                            handle = targetProfile.handle,
                            displayName = targetProfile.displayName,
                            avatarUrl = targetProfile.avatarUrl,
                            itemUri = "",
                        )
                        _state.value = _state.value.copy(
                            profiles = _state.value.profiles + targetMember
                        )
                    }
                }
            }
        }
    }

    fun setName(name: String) {
        _state.value = _state.value.copy(name = name.take(WizardState.MAX_NAME))
    }

    fun setDescription(desc: String) {
        _state.value = _state.value.copy(description = desc.take(300))
    }

    fun clearLimitToast() {
        _state.value = _state.value.copy(limitToast = null)
    }

    fun addProfile(member: ListMember) {
        val current = _state.value.profiles
        if (current.any { it.did == member.did }) return
        if (current.size >= WizardState.MAX_PROFILES) {
            _state.value = _state.value.copy(limitToast = "You may only add up to 150 profiles")
            return
        }
        _state.value = _state.value.copy(profiles = current + member)
    }

    fun removeProfile(did: String) {
        _state.value = _state.value.copy(
            profiles = _state.value.profiles.filterNot { it.did == did }
        )
    }

    fun addFeed(feed: StarterPackFeed) {
        val current = _state.value.feeds
        if (current.any { it.uri == feed.uri }) return
        if (current.size >= WizardState.MAX_FEEDS) {
            _state.value = _state.value.copy(limitToast = "You may only add up to 3 feeds")
            return
        }
        _state.value = _state.value.copy(feeds = current + feed)
    }

    fun removeFeed(uri: String) {
        _state.value = _state.value.copy(
            feeds = _state.value.feeds.filterNot { it.uri == uri }
        )
    }

    fun toggleFeed(feed: StarterPackFeed) {
        if (_state.value.feeds.any { it.uri == feed.uri }) {
            removeFeed(feed.uri)
        } else {
            addFeed(feed)
        }
    }

    fun loadSuggestedFeeds() {
        if (_state.value.suggestedFeeds.isNotEmpty() || _state.value.isLoadingSuggestedFeeds) return
        viewModelScope.launch {
            _state.value = _state.value.copy(isLoadingSuggestedFeeds = true)
            searchRepository.getSuggestedFeeds().fold(
                onSuccess = { feedGens ->
                    val mapped = feedGens.map { it.toStarterPackFeed() }
                    _state.value = _state.value.copy(
                        suggestedFeeds = mapped,
                        isLoadingSuggestedFeeds = false
                    )
                },
                onFailure = {
                    // Fallback to popular feeds search with empty query
                    searchRepository.searchFeeds("").fold(
                        onSuccess = { res ->
                            _state.value = _state.value.copy(
                                suggestedFeeds = res.items.map { it.toStarterPackFeed() },
                                isLoadingSuggestedFeeds = false
                            )
                        },
                        onFailure = {
                            _state.value = _state.value.copy(isLoadingSuggestedFeeds = false)
                        }
                    )
                }
            )
        }
    }

    fun updateFeedSearchQuery(query: String) {
        _state.value = _state.value.copy(feedSearchQuery = query)
        feedSearchJob?.cancel()

        if (query.isBlank()) {
            _state.value = _state.value.copy(feedSearchResults = emptyList(), isSearchingFeeds = false)
            return
        }

        feedSearchJob = viewModelScope.launch {
            delay(300)
            _state.value = _state.value.copy(isSearchingFeeds = true)
            searchRepository.searchFeeds(query).fold(
                onSuccess = { results ->
                    val mapped = results.items.map { it.toStarterPackFeed() }
                    _state.value = _state.value.copy(
                        feedSearchResults = mapped,
                        isSearchingFeeds = false
                    )
                },
                onFailure = {
                    _state.value = _state.value.copy(isSearchingFeeds = false)
                }
            )
        }
    }

    fun updateSearchQuery(query: String) {
        _state.value = _state.value.copy(searchQuery = query)
        searchJob?.cancel()

        if (query.isBlank()) {
            _state.value = _state.value.copy(searchResults = emptyList(), isSearching = false)
            return
        }

        searchJob = viewModelScope.launch {
            delay(300)
            _state.value = _state.value.copy(isSearching = true)
            searchRepository.searchActorsTypeahead(query, limit = 15).fold(
                onSuccess = { results ->
                    _state.value = _state.value.copy(searchResults = results, isSearching = false)
                },
                onFailure = {
                    _state.value = _state.value.copy(isSearching = false)
                }
            )
        }
    }

    fun next() {
        val currentStep = _state.value.step
        when (currentStep) {
            WizardStep.DETAILS -> {
                if (_state.value.name.isNotBlank()) {
                    _state.value = _state.value.copy(step = WizardStep.PROFILES)
                }
            }
            WizardStep.PROFILES -> {
                if (_state.value.profiles.isNotEmpty()) {
                    _state.value = _state.value.copy(step = WizardStep.FEEDS)
                    loadSuggestedFeeds()
                }
            }
            WizardStep.FEEDS -> {
                finish()
            }
        }
    }

    fun back(): Boolean {
        val currentStep = _state.value.step
        return when (currentStep) {
            WizardStep.DETAILS -> false
            WizardStep.PROFILES -> {
                _state.value = _state.value.copy(step = WizardStep.DETAILS)
                true
            }
            WizardStep.FEEDS -> {
                _state.value = _state.value.copy(step = WizardStep.PROFILES)
                true
            }
        }
    }

    fun finish() {
        val s = _state.value
        if (s.name.isBlank() || s.profiles.isEmpty() || s.processing) return

        viewModelScope.launch {
            _state.value = s.copy(processing = true, error = null)

            val editing = s.editingPack
            if (editing != null) {
                // Edit
                starterPackRepository.editStarterPack(
                    pack = editing,
                    name = s.name.trim(),
                    description = s.description.trim().ifBlank { null },
                    profileDids = s.profiles.map { it.did },
                    feedUris = s.feeds.map { it.uri },
                ).fold(
                    onSuccess = {
                        _state.value = _state.value.copy(processing = false)
                        _events.emit(WizardEvent.Updated)
                    },
                    onFailure = { e ->
                        Timber.e(e, "Failed to update starter pack")
                        _state.value = _state.value.copy(
                            processing = false,
                            error = UiErrorMapper.map(e).message,
                        )
                    }
                )
            } else {
                // Create
                starterPackRepository.createStarterPack(
                    name = s.name.trim(),
                    description = s.description.trim().ifBlank { null },
                    profileDids = s.profiles.map { it.did },
                    feedUris = s.feeds.map { it.uri },
                ).fold(
                    onSuccess = { createdUri ->
                        _state.value = _state.value.copy(processing = false)
                        _events.emit(WizardEvent.Created(createdUri))
                    },
                    onFailure = { e ->
                        Timber.e(e, "Failed to create starter pack")
                        _state.value = _state.value.copy(
                            processing = false,
                            error = UiErrorMapper.map(e).message,
                        )
                    }
                )
            }
        }
    }

    private fun FeedGenerator.toStarterPackFeed() = StarterPackFeed(
        uri = uri,
        displayName = displayName,
        avatarUrl = avatarUrl,
        creatorHandle = creator.handle,
        likeCount = likeCount,
    )
}
