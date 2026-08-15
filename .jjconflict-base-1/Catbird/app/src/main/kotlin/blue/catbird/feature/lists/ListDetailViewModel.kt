package blue.catbird.feature.lists

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ListRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.data.repository.TypeaheadProfile
import blue.catbird.domain.model.AppList
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ListMember
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
        val selectedTab: ListDetailTab = ListDetailTab.MEMBERS,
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

enum class ListDetailTab { MEMBERS, FEED }

@HiltViewModel
class ListDetailViewModel @Inject constructor(
    private val listRepository: ListRepository,
    private val searchRepository: SearchRepository,
    private val sessionManager: SessionManager,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val listUri: String = checkNotNull(savedStateHandle["listUri"]) { "listUri argument required" }

    private val _uiState = MutableStateFlow<ListDetailUiState>(ListDetailUiState.Loading)
    val uiState: StateFlow<ListDetailUiState> = _uiState.asStateFlow()

    private var searchJob: Job? = null

    init {
        loadList()
    }

    fun loadList() {
        viewModelScope.launch {
            _uiState.value = ListDetailUiState.Loading
            listRepository.getList(listUri).fold(
                onSuccess = { result ->
                    val currentDid = sessionManager.getSession()?.did
                    _uiState.value = ListDetailUiState.Success(
                        list = result.list,
                        members = result.members,
                        feedPosts = emptyList(),
                        isOwner = currentDid == result.list.creator.did,
                        membersCursor = result.cursor,
                        membersHasMore = result.hasMore,
                    )
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to load list")
                    _uiState.value = ListDetailUiState.Error(e.message ?: "Failed to load list")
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
                    val updatedState = current.copy(
                        list = result.list,
                        members = result.members,
                        isOwner = currentDid == result.list.creator.did,
                        membersCursor = result.cursor,
                        membersHasMore = result.hasMore,
                        isRefreshing = false,
                    )
                    _uiState.value = updatedState
                    
                    // If feed tab is selected, also refresh feed
                    if (current.selectedTab == ListDetailTab.FEED) {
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
        if (tab == ListDetailTab.FEED && current.feedPosts.isEmpty()) {
            loadFeed()
        }
    }

    fun loadFeed() {
        viewModelScope.launch {
            val current = _uiState.value as? ListDetailUiState.Success ?: return@launch
            _uiState.value = current.copy(isFeedLoading = true)

            listRepository.getListFeed(listUri).fold(
                onSuccess = { page ->
                    val updated = _uiState.value as? ListDetailUiState.Success ?: return@launch
                    _uiState.value = updated.copy(
                        feedPosts = page.posts,
                        feedCursor = page.cursor,
                        feedHasMore = page.hasMore,
                        isFeedLoading = false,
                    )
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to load list feed")
                    val updated = _uiState.value as? ListDetailUiState.Success ?: return@launch
                    _uiState.value = updated.copy(isFeedLoading = false)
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
                    val updated = _uiState.value as? ListDetailUiState.Success ?: return@launch
                    _uiState.value = updated.copy(
                        members = updated.members + result.members,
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

    fun loadMoreFeed() {
        val current = _uiState.value as? ListDetailUiState.Success ?: return
        if (!current.feedHasMore || current.feedCursor == null) return

        viewModelScope.launch {
            listRepository.getListFeed(listUri, current.feedCursor).fold(
                onSuccess = { page ->
                    val updated = _uiState.value as? ListDetailUiState.Success ?: return@launch
                    _uiState.value = updated.copy(
                        feedPosts = updated.feedPosts + page.posts,
                        feedCursor = page.cursor,
                        feedHasMore = page.hasMore,
                    )
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to load more feed")
                },
            )
        }
    }

    fun onSearchQueryChanged(query: String) {
        val current = _uiState.value as? ListDetailUiState.Success ?: return
        _uiState.value = current.copy(searchQuery = query, addMemberError = null)

        searchJob?.cancel()
        if (query.isBlank()) {
            _uiState.value = current.copy(searchQuery = query, searchResults = emptyList(), isSearching = false)
            return
        }

        _uiState.value = (_uiState.value as ListDetailUiState.Success).copy(isSearching = true)
        searchJob = viewModelScope.launch {
            delay(250)
            searchRepository.searchActorsTypeahead(query, limit = 10).fold(
                onSuccess = { profiles ->
                    val activeState = _uiState.value as? ListDetailUiState.Success ?: return@launch
                    _uiState.value = activeState.copy(searchResults = profiles, isSearching = false)
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to search actors typeahead")
                    val activeState = _uiState.value as? ListDetailUiState.Success ?: return@launch
                    _uiState.value = activeState.copy(searchResults = emptyList(), isSearching = false)
                }
            )
        }
    }

    fun addMember(did: String) {
        val current = _uiState.value as? ListDetailUiState.Success ?: return
        viewModelScope.launch {
            listRepository.addMember(listUri, did).fold(
                onSuccess = {
                    val activeState = _uiState.value as? ListDetailUiState.Success ?: return@launch
                    _uiState.value = activeState.copy(
                        searchQuery = "",
                        searchResults = emptyList(),
                        addMemberError = null
                    )
                    refresh()
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to add member")
                    val activeState = _uiState.value as? ListDetailUiState.Success ?: return@launch
                    _uiState.value = activeState.copy(addMemberError = e.message ?: "Failed to add member")
                }
            )
        }
    }

    fun removeMember(itemUri: String) {
        val current = _uiState.value as? ListDetailUiState.Success ?: return
        viewModelScope.launch {
            listRepository.removeMember(itemUri).fold(
                onSuccess = {
                    val updated = _uiState.value as? ListDetailUiState.Success ?: return@launch
                    _uiState.value = updated.copy(
                        members = updated.members.filter { it.itemUri != itemUri },
                        list = updated.list.copy(memberCount = updated.list.memberCount - 1),
                    )
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to remove member")
                },
            )
        }
    }

    fun deleteList(onDeleted: () -> Unit) {
        viewModelScope.launch {
            listRepository.deleteList(listUri).fold(
                onSuccess = { onDeleted() },
                onFailure = { e ->
                    Timber.e(e, "Failed to delete list")
                },
            )
        }
    }
}
