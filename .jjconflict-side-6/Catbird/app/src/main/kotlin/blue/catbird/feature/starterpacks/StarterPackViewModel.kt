package blue.catbird.feature.starterpacks

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ListRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.StarterPackRepository
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ListMember
import blue.catbird.domain.model.ListPurpose
import blue.catbird.domain.model.StarterPack
import blue.catbird.services.feed.ProfileShadowManager
import blue.catbird.services.feed.ShadowUri
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

enum class StarterPackTab {
    PEOPLE,
    FEEDS,
    POSTS,
}

sealed interface StarterPackUiState {
    data object Loading : StarterPackUiState
    data class Success(
        val pack: StarterPack,
        val isOwner: Boolean,
        val selectedTab: StarterPackTab = StarterPackTab.PEOPLE,
        val tabs: List<StarterPackTab> = listOf(StarterPackTab.PEOPLE),
        val members: List<ListMember> = emptyList(),
        val membersCursor: String? = null,
        val membersHasMore: Boolean = false,
        val posts: List<FeedPost> = emptyList(),
        val postsCursor: String? = null,
        val postsHasMore: Boolean = false,
        val isPostsLoading: Boolean = false,
        val isFollowingAll: Boolean = false,
        val isRefreshing: Boolean = false,
        val showShareDialog: Boolean = false,
    ) : StarterPackUiState
    data object InvalidOwnPack : StarterPackUiState
    data class Error(val message: String) : StarterPackUiState
}

sealed interface StarterPackEvent {
    data class Toast(val message: String) : StarterPackEvent
    data class CreatedList(val listUri: String) : StarterPackEvent
    data object Deleted : StarterPackEvent
}

@HiltViewModel
class StarterPackViewModel @Inject constructor(
    private val starterPackRepository: StarterPackRepository,
    private val listRepository: ListRepository,
    private val profileRepository: ProfileRepository,
    private val profileShadowManager: ProfileShadowManager,
    private val sessionManager: SessionManager,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val routeDid: String? = savedStateHandle["did"]
    private val routeRkey: String? = savedStateHandle["rkey"]
    private val routeUri: String? = savedStateHandle["uri"]
    private val isNew: Boolean = savedStateHandle["new"] ?: false

    private val _uiState = MutableStateFlow<StarterPackUiState>(StarterPackUiState.Loading)
    val uiState: StateFlow<StarterPackUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<StarterPackEvent>()
    val events: SharedFlow<StarterPackEvent> = _events.asSharedFlow()

    init {
        loadPack()
    }

    fun loadPack() {
        viewModelScope.launch {
            _uiState.value = StarterPackUiState.Loading

            val resolvedUri = when {
                !routeUri.isNullOrBlank() -> {
                    if (routeUri.startsWith("at://")) routeUri
                    else "at://$routeUri"
                }
                !routeDid.isNullOrBlank() && !routeRkey.isNullOrBlank() -> {
                    val did = if (routeDid.startsWith("did:")) {
                        routeDid
                    } else {
                        // Resolve handle to did
                        profileRepository.getProfile(routeDid).map { it.did }.getOrDefault(routeDid)
                    }
                    "at://$did/app.bsky.graph.starterpack/$routeRkey"
                }
                else -> {
                    _uiState.value = StarterPackUiState.Error("Invalid starter pack parameters")
                    return@launch
                }
            }

            starterPackRepository.getStarterPack(resolvedUri).fold(
                onSuccess = { pack ->
                    val myDid = sessionManager.getSession()?.did
                    val isOwner = myDid == pack.creator.did

                    if (isOwner && pack.listUri == null) {
                        _uiState.value = StarterPackUiState.InvalidOwnPack
                        return@launch
                    }

                    val tabs = buildList {
                        add(StarterPackTab.PEOPLE)
                        if (pack.feeds.isNotEmpty()) add(StarterPackTab.FEEDS)
                        if (pack.listUri != null) add(StarterPackTab.POSTS)
                    }

                    val successState = StarterPackUiState.Success(
                        pack = pack,
                        isOwner = isOwner,
                        selectedTab = StarterPackTab.PEOPLE,
                        tabs = tabs,
                        showShareDialog = isNew,
                    )
                    _uiState.value = successState

                    // Load members
                    if (pack.listUri != null) {
                        listRepository.getList(pack.listUri, null).onSuccess { res ->
                            (_uiState.value as? StarterPackUiState.Success)?.let { current ->
                                _uiState.value = current.copy(
                                    members = res.members,
                                    membersCursor = res.cursor,
                                    membersHasMore = res.hasMore,
                                )
                            }
                        }
                    }
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to load starter pack")
                    _uiState.value = StarterPackUiState.Error(e.message ?: "Failed to load starter pack")
                }
            )
        }
    }

    fun refresh() {
        val current = _uiState.value as? StarterPackUiState.Success ?: return
        viewModelScope.launch {
            _uiState.value = current.copy(isRefreshing = true)

            starterPackRepository.getStarterPack(current.pack.uri).fold(
                onSuccess = { pack ->
                    val myDid = sessionManager.getSession()?.did
                    val isOwner = myDid == pack.creator.did

                    if (isOwner && pack.listUri == null) {
                        _uiState.value = StarterPackUiState.InvalidOwnPack
                        return@launch
                    }

                    val tabs = buildList {
                        add(StarterPackTab.PEOPLE)
                        if (pack.feeds.isNotEmpty()) add(StarterPackTab.FEEDS)
                        if (pack.listUri != null) add(StarterPackTab.POSTS)
                    }

                    _uiState.value = current.copy(
                        pack = pack,
                        isOwner = isOwner,
                        tabs = tabs,
                        isRefreshing = false,
                    )

                    if (pack.listUri != null) {
                        listRepository.getList(pack.listUri, null).onSuccess { res ->
                            (_uiState.value as? StarterPackUiState.Success)?.let { state ->
                                _uiState.value = state.copy(
                                    members = res.members,
                                    membersCursor = res.cursor,
                                    membersHasMore = res.hasMore,
                                )
                            }
                        }

                        if (current.selectedTab == StarterPackTab.POSTS) {
                            loadPosts()
                        }
                    }
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to refresh starter pack")
                    _uiState.value = current.copy(isRefreshing = false)
                }
            )
        }
    }

    fun selectTab(tab: StarterPackTab) {
        val current = _uiState.value as? StarterPackUiState.Success ?: return
        _uiState.value = current.copy(selectedTab = tab)
        if (tab == StarterPackTab.POSTS && current.posts.isEmpty()) {
            loadPosts()
        }
    }

    fun loadPosts() {
        val current = _uiState.value as? StarterPackUiState.Success ?: return
        val listUri = current.pack.listUri ?: return

        viewModelScope.launch {
            _uiState.value = current.copy(isPostsLoading = true)
            listRepository.getListFeed(listUri, null).fold(
                onSuccess = { page ->
                    _uiState.value = current.copy(
                        posts = page.posts,
                        postsCursor = page.cursor,
                        postsHasMore = page.hasMore,
                        isPostsLoading = false,
                    )
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to load posts for starter pack")
                    _uiState.value = current.copy(isPostsLoading = false)
                }
            )
        }
    }

    fun loadMorePosts() {
        val current = _uiState.value as? StarterPackUiState.Success ?: return
        val listUri = current.pack.listUri ?: return
        if (!current.postsHasMore || current.isPostsLoading || current.postsCursor == null) return

        viewModelScope.launch {
            _uiState.value = current.copy(isPostsLoading = true)
            listRepository.getListFeed(listUri, current.postsCursor).fold(
                onSuccess = { page ->
                    _uiState.value = current.copy(
                        posts = current.posts + page.posts,
                        postsCursor = page.cursor,
                        postsHasMore = page.hasMore,
                        isPostsLoading = false,
                    )
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to load more posts for starter pack")
                    _uiState.value = current.copy(isPostsLoading = false)
                }
            )
        }
    }

    fun loadMoreMembers() {
        val current = _uiState.value as? StarterPackUiState.Success ?: return
        val listUri = current.pack.listUri ?: return
        if (!current.membersHasMore || current.membersCursor == null) return

        viewModelScope.launch {
            listRepository.getList(listUri, current.membersCursor).fold(
                onSuccess = { res ->
                    _uiState.value = current.copy(
                        members = current.members + res.members,
                        membersCursor = res.cursor,
                        membersHasMore = res.hasMore,
                    )
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to load more members for starter pack")
                }
            )
        }
    }

    fun followAll() = viewModelScope.launch {
        val s = _uiState.value as? StarterPackUiState.Success ?: return@launch
        val listUri = s.pack.listUri ?: return@launch
        val myDid = sessionManager.getSession()?.did

        _uiState.value = s.copy(isFollowingAll = true)

        starterPackRepository.getAllListMembers(listUri).fold(
            onSuccess = { allMembers ->
                val toFollow = allMembers.filter { m ->
                    m.did != myDid && !m.isFollowing && !m.isBlocked && !m.isMuted
                }.map { it.did }

                if (toFollow.isEmpty()) {
                    _events.emit(StarterPackEvent.Toast("All accounts are already followed!"))
                    (_uiState.value as? StarterPackUiState.Success)?.let {
                        _uiState.value = it.copy(isFollowingAll = false)
                    }
                    return@fold
                }

                // Optimistic shadow update
                toFollow.forEach { did ->
                    profileShadowManager.update(did) { it.copy(followingUri = ShadowUri.Pending) }
                }

                starterPackRepository.followAll(toFollow, s.pack.uri, s.pack.cid).fold(
                    onSuccess = { uris ->
                        toFollow.forEach { did ->
                            val followUri = uris[did]
                            profileShadowManager.update(did) {
                                it.copy(followingUri = if (followUri != null) ShadowUri.Set(followUri) else null)
                            }
                        }
                        _events.emit(StarterPackEvent.Toast("All accounts have been followed!"))
                        // Refresh members to reflect following state
                        listRepository.getList(listUri, null).onSuccess { res ->
                            (_uiState.value as? StarterPackUiState.Success)?.let { st ->
                                _uiState.value = st.copy(
                                    members = res.members,
                                    membersCursor = res.cursor,
                                    membersHasMore = res.hasMore,
                                )
                            }
                        }
                    },
                    onFailure = { e ->
                        Timber.e(e, "Follow all failed")
                        toFollow.forEach { did ->
                            profileShadowManager.update(did) { it.copy(followingUri = null) }
                        }
                        _events.emit(StarterPackEvent.Toast("An error occurred while trying to follow all"))
                    }
                )

                (_uiState.value as? StarterPackUiState.Success)?.let {
                    _uiState.value = it.copy(isFollowingAll = false)
                }
            },
            onFailure = { e ->
                Timber.e(e, "Failed to load members for follow all")
                _events.emit(StarterPackEvent.Toast("Failed to follow accounts: ${e.message}"))
                (_uiState.value as? StarterPackUiState.Success)?.let {
                    _uiState.value = it.copy(isFollowingAll = false)
                }
            }
        )
    }

    fun dismissShareDialog() {
        val current = _uiState.value as? StarterPackUiState.Success ?: return
        _uiState.value = current.copy(showShareDialog = false)
    }

    fun openShareDialog() {
        val current = _uiState.value as? StarterPackUiState.Success ?: return
        _uiState.value = current.copy(showShareDialog = true)
    }

    fun deleteStarterPack(onSuccess: () -> Unit) = viewModelScope.launch {
        val current = _uiState.value as? StarterPackUiState.Success
        val pack = current?.pack
        val rkey = pack?.uri?.substringAfterLast("/") ?: routeRkey ?: return@launch
        val listUri = pack?.listUri

        starterPackRepository.deleteStarterPack(rkey, listUri).fold(
            onSuccess = {
                _events.emit(StarterPackEvent.Toast("Starter pack deleted"))
                onSuccess()
            },
            onFailure = { e ->
                Timber.e(e, "Failed to delete starter pack")
                _events.emit(StarterPackEvent.Toast("Failed to delete starter pack: ${e.message}"))
            }
        )
    }

    fun deleteInvalidPack(onSuccess: () -> Unit) = viewModelScope.launch {
        val rkey = routeRkey ?: return@launch
        starterPackRepository.deleteStarterPack(rkey, null).fold(
            onSuccess = {
                _events.emit(StarterPackEvent.Toast("Starter pack deleted"))
                onSuccess()
            },
            onFailure = { e ->
                Timber.e(e, "Failed to delete starter pack")
                _events.emit(StarterPackEvent.Toast("Failed to delete starter pack: ${e.message}"))
            }
        )
    }

    fun createListFromMembers() = viewModelScope.launch {
        val current = _uiState.value as? StarterPackUiState.Success ?: return@launch
        val listUri = current.pack.listUri ?: return@launch

        starterPackRepository.getAllListMembers(listUri).fold(
            onSuccess = { members ->
                listRepository.createList(
                    name = current.pack.name,
                    purpose = ListPurpose.CURATE_LIST,
                    description = current.pack.description,
                ).fold(
                    onSuccess = { newListUri ->
                        members.forEach { m ->
                            listRepository.addMember(newListUri, m.did)
                        }
                        _events.emit(StarterPackEvent.CreatedList(newListUri))
                    },
                    onFailure = { e ->
                        Timber.e(e, "Failed to create list from members")
                        _events.emit(StarterPackEvent.Toast("Failed to create list: ${e.message}"))
                    }
                )
            },
            onFailure = { e ->
                Timber.e(e, "Failed to fetch members to clone list")
                _events.emit(StarterPackEvent.Toast("Failed to clone list: ${e.message}"))
            }
        )
    }
}
