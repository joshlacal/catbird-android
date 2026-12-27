package blue.catbird.feature.lists

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.SavedFeed
import blue.catbird.data.prefs.model.SavedFeedType
import blue.catbird.data.repository.ListRepository
import blue.catbird.data.repository.ListSubscriptionRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.AppList
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ListMember
import blue.catbird.domain.model.ListPurpose
import blue.catbird.domain.model.TypeaheadProfile
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.interactions.PostInteractionService
import blue.catbird.services.moderation.ModerationContext
import blue.catbird.services.moderation.ModerationEngine
import blue.catbird.services.moderation.ModerationSubjectProfile
import blue.catbird.services.moderation.ModerationSubjectUserList
import blue.catbird.services.moderation.ViewerRelation
import blue.catbird.util.Tid
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

sealed interface ListDetailUiState {
    data object Loading : ListDetailUiState
    data class Success(
        val list: AppList,
        val members: List<ListMember>,
        val feedPosts: List<FeedPost>,
        val isOwner: Boolean,
        val isMuted: Boolean = false,
        val blockedUri: String? = null,
        val isPinned: Boolean = false,
        val savedFeedId: String? = null,
        val hidden: HiddenReason? = null,
        val overrideHidden: Boolean = false,
        val canOverride: Boolean = true,
        val actionInFlight: Boolean = false,
        val selectedTab: ListDetailTab = ListDetailTab.POSTS,
        val isRefreshing: Boolean = false,
        val membersCursor: String? = null,
        val membersHasMore: Boolean = false,
        val feedCursor: String? = null,
        val feedHasMore: Boolean = false,
        val isFeedLoading: Boolean = false,
        val searchQuery: String = "",
        val searchResults: List<TypeaheadProfile> = emptyList(),
        val isSearching: Boolean = false,
        val addMemberError: String? = null,
    ) : ListDetailUiState
    data class Error(val message: String) : ListDetailUiState
}

enum class ListDetailTab { POSTS, PEOPLE }

sealed interface ListDetailEvent {
    data class Toast(val message: String) : ListDetailEvent
    data object Deleted : ListDetailEvent
}

@HiltViewModel
class ListDetailViewModel @Inject constructor(
    private val listRepository: ListRepository,
    private val subscriptionRepository: ListSubscriptionRepository,
    private val preferencesRepository: PreferencesRepository,
    private val moderationEngine: ModerationEngine,
    private val searchRepository: SearchRepository,
    private val sessionManager: SessionManager,
    private val postInteractionService: PostInteractionService,
    private val postShadowManager: PostShadowManager,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    val listUri: String = checkNotNull(savedStateHandle["listUri"]) { "listUri argument required" }

    private val _uiState = MutableStateFlow<ListDetailUiState>(ListDetailUiState.Loading)
    val uiState: StateFlow<ListDetailUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<ListDetailEvent>()
    val events: SharedFlow<ListDetailEvent> = _events.asSharedFlow()

    private var searchJob: Job? = null

    init {
        loadList()
        observePreferences()
        observePostShadows()
    }

    private fun observePostShadows() {
        viewModelScope.launch {
            postShadowManager.revision.collect {
                val current = _uiState.value as? ListDetailUiState.Success ?: return@collect
                _uiState.value = current.copy(
                    feedPosts = current.feedPosts.mapNotNull { postShadowManager.mergeInto(it) }
                )
            }
        }
    }

    fun toggleLike(post: FeedPost) {
        viewModelScope.launch {
            postInteractionService.toggleLike(post)
        }
    }

    fun toggleRepost(post: FeedPost) {
        viewModelScope.launch {
            postInteractionService.toggleRepost(post)
        }
    }

    fun toggleBookmark(post: FeedPost) {
        viewModelScope.launch {
            postInteractionService.toggleBookmark(post)
        }
    }

    private fun observePreferences() {
        viewModelScope.launch {
            preferencesRepository.preferences.collectLatest { prefs ->
                val current = _uiState.value as? ListDetailUiState.Success ?: return@collectLatest
                val savedEntry = prefs.savedFeeds.firstOrNull { it.type == SavedFeedType.LIST && it.value == listUri }
                _uiState.value = current.copy(
                    isPinned = savedEntry?.pinned == true,
                    savedFeedId = savedEntry?.id,
                )
            }
        }
    }

    fun loadList() {
        viewModelScope.launch {
            _uiState.value = ListDetailUiState.Loading
            listRepository.getList(listUri).fold(
                onSuccess = { result ->
                    val currentDid = sessionManager.getSession()?.did
                    val isOwner = currentDid == result.list.creator.did
                    val savedEntry = preferencesRepository.preferences.value.savedFeeds
                        .firstOrNull { it.type == SavedFeedType.LIST && it.value == listUri }

                    val modSubject = ModerationSubjectUserList(
                        uri = result.list.uri,
                        creator = ModerationSubjectProfile(
                            did = result.list.creator.did,
                            handle = result.list.creator.handle,
                            displayName = result.list.creator.displayName,
                            viewer = ViewerRelation(
                                blocking = if (result.list.creatorBlockedByViewer) "blocked" else null,
                                blockedBy = result.list.creatorBlockingViewer,
                            )
                        ),
                        labels = emptyList()
                    )
                    val modDecision = moderationEngine.moderateUserList(modSubject)
                    val modUi = modDecision.ui(ModerationContext.CONTENT_VIEW)

                    val hiddenReason = when {
                        result.list.creatorBlockedByViewer || result.list.creatorBlockingViewer -> HiddenReason.CREATOR_BLOCK
                        modUi.filter || modUi.blur || result.list.labels.contains("!hide") -> HiddenReason.LABEL_HIDE
                        else -> null
                    }

                    val defaultTab = if (result.list.purpose == ListPurpose.CURATE_LIST) {
                        ListDetailTab.POSTS
                    } else {
                        ListDetailTab.PEOPLE
                    }

                    val successState = ListDetailUiState.Success(
                        list = result.list,
                        members = result.members,
                        feedPosts = emptyList(),
                        isOwner = isOwner,
                        isMuted = result.list.isMuted,
                        blockedUri = result.list.blockedUri,
                        isPinned = savedEntry?.pinned == true,
                        savedFeedId = savedEntry?.id,
                        hidden = hiddenReason,
                        canOverride = !modUi.noOverride,
                        selectedTab = defaultTab,
                        membersCursor = result.cursor,
                        membersHasMore = result.hasMore,
                    )
                    _uiState.value = successState

                    if (defaultTab == ListDetailTab.POSTS) {
                        loadFeed()
                    }
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to load list")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = e,
                            fallbackTitle = "Couldn't load list",
                            fallbackMessage = "We couldn't load this list right now. Please try again.",
                        )
                    _uiState.value = ListDetailUiState.Error(mapped.message)
                },
            )
        }
    }

    fun refresh() {
        viewModelScope.launch {
            val current = _uiState.value as? ListDetailUiState.Success ?: return@launch
            _uiState.value = current.copy(isRefreshing = true)

            listRepository.getList(listUri).fold(
                onSuccess = { result ->
                    val currentDid = sessionManager.getSession()?.did
                    val isOwner = currentDid == result.list.creator.did
                    val savedEntry = preferencesRepository.preferences.value.savedFeeds
                        .firstOrNull { it.type == SavedFeedType.LIST && it.value == listUri }

                    _uiState.value = current.copy(
                        list = result.list,
                        members = result.members,
                        isOwner = isOwner,
                        isMuted = result.list.isMuted,
                        blockedUri = result.list.blockedUri,
                        isPinned = savedEntry?.pinned == true,
                        savedFeedId = savedEntry?.id,
                        membersCursor = result.cursor,
                        membersHasMore = result.hasMore,
                        isRefreshing = false,
                    )

                    if (current.selectedTab == ListDetailTab.POSTS) {
                        loadFeed()
                    }
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to refresh list")
                    _uiState.value = current.copy(isRefreshing = false)
                },
            )
        }
    }

    fun selectTab(tab: ListDetailTab) {
        val current = _uiState.value as? ListDetailUiState.Success ?: return
        _uiState.value = current.copy(selectedTab = tab)
        if (tab == ListDetailTab.POSTS && current.feedPosts.isEmpty()) {
            loadFeed()
        }
    }

    fun loadFeed() {
        viewModelScope.launch {
            val current = _uiState.value as? ListDetailUiState.Success ?: return@launch
            _uiState.value = current.copy(isFeedLoading = true)

            listRepository.getListFeed(listUri, null).fold(
                onSuccess = { page ->
                    _uiState.value = current.copy(
                        feedPosts = page.posts,
                        feedCursor = page.cursor,
                        feedHasMore = page.hasMore,
                        isFeedLoading = false,
                    )
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to load list feed")
                    _uiState.value = current.copy(isFeedLoading = false)
                },
            )
        }
    }

    fun loadMoreFeed() {
        val current = _uiState.value as? ListDetailUiState.Success ?: return
        if (!current.feedHasMore || current.isFeedLoading || current.feedCursor == null) return

        viewModelScope.launch {
            _uiState.value = current.copy(isFeedLoading = true)
            listRepository.getListFeed(listUri, current.feedCursor).fold(
                onSuccess = { page ->
                    _uiState.value = current.copy(
                        feedPosts = current.feedPosts + page.posts,
                        feedCursor = page.cursor,
                        feedHasMore = page.hasMore,
                        isFeedLoading = false,
                    )
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to load more list feed")
                    _uiState.value = current.copy(isFeedLoading = false)
                },
            )
        }
    }

    fun loadMoreMembers() {
        val current = _uiState.value as? ListDetailUiState.Success ?: return
        if (!current.membersHasMore || current.membersCursor == null) return

        viewModelScope.launch {
            listRepository.getList(listUri, current.membersCursor).fold(
                onSuccess = { result ->
                    _uiState.value = current.copy(
                        members = current.members + result.members,
                        membersCursor = result.cursor,
                        membersHasMore = result.hasMore,
                    )
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to load more members")
                },
            )
        }
    }

    fun togglePin() = viewModelScope.launch {
        val current = _uiState.value as? ListDetailUiState.Success ?: return@launch
        val savedId = current.savedFeedId

        if (savedId == null) {
            val newFeed = SavedFeed(
                id = Tid.next(),
                type = SavedFeedType.LIST,
                value = current.list.uri,
                pinned = true
            )
            preferencesRepository.addSavedFeeds(listOf(newFeed)).onSuccess {
                _events.emit(ListDetailEvent.Toast("Pinned to home"))
            }.onFailure {
                _events.emit(ListDetailEvent.Toast("Failed to pin list"))
            }
        } else {
            val existing = preferencesRepository.preferences.value.savedFeeds.firstOrNull { it.id == savedId }
            if (existing != null) {
                val updated = existing.copy(pinned = !existing.pinned)
                preferencesRepository.updateSavedFeeds(listOf(updated)).onSuccess {
                    _events.emit(ListDetailEvent.Toast(if (updated.pinned) "Pinned to home" else "Unpinned"))
                }.onFailure {
                    _events.emit(ListDetailEvent.Toast("Failed to update pin state"))
                }
            }
        }
    }

    fun removeFromSavedFeeds() = viewModelScope.launch {
        val current = _uiState.value as? ListDetailUiState.Success ?: return@launch
        val savedId = current.savedFeedId ?: return@launch
        preferencesRepository.removeSavedFeeds(listOf(savedId)).onSuccess {
            _events.emit(ListDetailEvent.Toast("Removed from my feeds"))
        }
    }

    fun toggleMute() = viewModelScope.launch {
        val current = _uiState.value as? ListDetailUiState.Success ?: return@launch
        _uiState.value = current.copy(actionInFlight = true)

        val op = if (current.isMuted) subscriptionRepository.unmuteList(current.list.uri)
        else subscriptionRepository.muteList(current.list.uri)

        op.fold(
            onSuccess = {
                _events.emit(ListDetailEvent.Toast(if (current.isMuted) "Unmuted list" else "Muted accounts on list"))
                refresh()
            },
            onFailure = { e ->
                Timber.e(e, "Failed to toggle list mute")
                val mapped =
                    UiErrorMapper.map(
                        throwable = e,
                        fallbackTitle = "Couldn't update list",
                        fallbackMessage = "We couldn't update mute settings for this list right now. Please try again.",
                    )
                _events.emit(ListDetailEvent.Toast(mapped.message))
                (_uiState.value as? ListDetailUiState.Success)?.let {
                    _uiState.value = it.copy(actionInFlight = false)
                }
            },
        )
    }

    fun toggleBlock() = viewModelScope.launch {
        val current = _uiState.value as? ListDetailUiState.Success ?: return@launch
        _uiState.value = current.copy(actionInFlight = true)

        val op = if (current.blockedUri != null) {
            subscriptionRepository.unblockList(current.blockedUri)
        } else {
            subscriptionRepository.blockList(current.list.uri).map { }
        }

        op.fold(
            onSuccess = {
                _events.emit(ListDetailEvent.Toast(if (current.blockedUri != null) "Unblocked list" else "Blocked accounts on list"))
                refresh()
            },
            onFailure = { e ->
                Timber.e(e, "Failed to toggle list block")
                val mapped =
                    UiErrorMapper.map(
                        throwable = e,
                        fallbackTitle = "Couldn't update list",
                        fallbackMessage = "We couldn't update block settings for this list right now. Please try again.",
                    )
                _events.emit(ListDetailEvent.Toast(mapped.message))
                (_uiState.value as? ListDetailUiState.Success)?.let {
                    _uiState.value = it.copy(actionInFlight = false)
                }
            },
        )
    }

    fun unsubscribe() = viewModelScope.launch {
        val current = _uiState.value as? ListDetailUiState.Success ?: return@launch
        if (current.isMuted) subscriptionRepository.unmuteList(current.list.uri)
        if (current.blockedUri != null) subscriptionRepository.unblockList(current.blockedUri)
        if (current.savedFeedId != null) preferencesRepository.removeSavedFeeds(listOf(current.savedFeedId))
        _events.emit(ListDetailEvent.Toast("Unsubscribed from list"))
        refresh()
    }

    fun showAnyway() {
        val current = _uiState.value as? ListDetailUiState.Success ?: return
        _uiState.value = current.copy(overrideHidden = true)
    }

    fun deleteList(onSuccess: () -> Unit) = viewModelScope.launch {
        val current = _uiState.value as? ListDetailUiState.Success ?: return@launch
        if (current.savedFeedId != null) {
            preferencesRepository.removeSavedFeeds(listOf(current.savedFeedId))
        }
        listRepository.deleteList(current.list.uri).fold(
            onSuccess = {
                _events.emit(ListDetailEvent.Toast("List deleted"))
                onSuccess()
            },
            onFailure = { e ->
                Timber.e(e, "Failed to delete list")
                val mapped =
                    UiErrorMapper.map(
                        throwable = e,
                        fallbackTitle = "Couldn't delete list",
                        fallbackMessage = "We couldn't delete this list right now. Please try again.",
                    )
                _events.emit(ListDetailEvent.Toast(mapped.message))
            },
        )
    }

    fun updateSearchQuery(query: String) {
        val current = _uiState.value as? ListDetailUiState.Success ?: return
        _uiState.value = current.copy(searchQuery = query, addMemberError = null)

        searchJob?.cancel()
        if (query.isBlank()) {
            _uiState.value = current.copy(searchQuery = "", searchResults = emptyList(), isSearching = false)
            return
        }

        searchJob = viewModelScope.launch {
            delay(300)
            _uiState.value = (_uiState.value as? ListDetailUiState.Success)?.copy(isSearching = true) ?: return@launch

            searchRepository.searchActorsTypeahead(query, limit = 10).fold(
                onSuccess = { results ->
                    _uiState.value = (_uiState.value as? ListDetailUiState.Success)?.copy(
                        searchResults = results,
                        isSearching = false,
                    ) ?: return@launch
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to search users")
                    _uiState.value = (_uiState.value as? ListDetailUiState.Success)?.copy(
                        isSearching = false,
                    ) ?: return@launch
                },
            )
        }
    }

    fun addMember(did: String) {
        viewModelScope.launch {
            val current = _uiState.value as? ListDetailUiState.Success ?: return@launch
            listRepository.addMember(listUri, did).fold(
                onSuccess = {
                    _events.emit(ListDetailEvent.Toast("Account added to list"))
                    delay(1000)
                    refresh()
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to add member")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = e,
                            fallbackTitle = "Couldn't add user",
                            fallbackMessage = "We couldn't add this user to the list right now. Please try again.",
                        )
                    _uiState.value = current.copy(addMemberError = mapped.message)
                },
            )
        }
    }

    fun removeMember(itemUri: String) {
        viewModelScope.launch {
            val current = _uiState.value as? ListDetailUiState.Success ?: return@launch
            listRepository.removeMember(itemUri).fold(
                onSuccess = {
                    _events.emit(ListDetailEvent.Toast("Account removed from list"))
                    _uiState.value = current.copy(
                        members = current.members.filterNot { it.itemUri == itemUri }
                    )
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to remove member")
                    _events.emit(ListDetailEvent.Toast("Failed to remove member"))
                },
            )
        }
    }

    fun updateList(
        listUri: String,
        name: String,
        description: String?,
        avatar: ByteArray?,
        clearAvatar: Boolean,
        onSuccess: () -> Unit,
        onFailure: (Throwable) -> Unit,
    ) = viewModelScope.launch {
        listRepository.updateList(
            listUri = listUri,
            name = name,
            description = description,
            newAvatar = avatar,
            clearAvatar = clearAvatar,
        ).fold(
            onSuccess = {
                refresh()
                onSuccess()
            },
            onFailure = { onFailure(it) }
        )
    }

}
