package blue.catbird.feature.thread

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.repository.PostInteractionRepository
import blue.catbird.data.repository.PostgateRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.ThreadMuteRepository
import blue.catbird.data.repository.ThreadRepository
import blue.catbird.data.repository.ThreadgateRepository
import blue.catbird.data.repository.toFeedPost
import blue.catbird.util.combine
import blue.catbird.domain.model.ThreadItemV2
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedPost
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.interactions.PostInteractionService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import java.net.URLDecoder
import javax.inject.Inject

data class ThreadUiState(
    val displayItems: List<ThreadDisplayItem> = emptyList(),
    val rawItems: List<ThreadItemV2> = emptyList(),
    val collapsedBranchUris: Set<String> = emptySet(),
    val hasOtherReplies: Boolean = false,
    val otherItemsVisible: Boolean = false,
    val serverOtherItems: List<ThreadItemV2> = emptyList(),
    val isLoading: Boolean = true,
    val error: String? = null,
)

@HiltViewModel
class ThreadViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val threadRepository: ThreadRepository,
    private val postInteractionRepository: PostInteractionRepository,
    private val postInteractionService: PostInteractionService,
    private val postShadowManager: PostShadowManager,
    private val profileRepository: ProfileRepository,
    private val preferencesRepository: PreferencesRepository,
    private val threadMuteRepository: ThreadMuteRepository,
    private val threadgateRepository: ThreadgateRepository,
    private val postgateRepository: PostgateRepository,
    private val sessionManager: SessionManager,
) : ViewModel() {

    private val _postUri = MutableStateFlow(
        runCatching {
            URLDecoder.decode(savedStateHandle["postUri"] ?: "", "UTF-8")
        }.getOrDefault(savedStateHandle["postUri"] ?: "")
    )
    val postUri: String get() = _postUri.value

    fun setPostUri(uri: String) {
        val decoded = if (uri.startsWith("at://") || uri.contains("%")) {
            runCatching { URLDecoder.decode(uri, "UTF-8") }.getOrDefault(uri)
        } else {
            uri
        }
        if (_postUri.value == decoded) return
        savedStateHandle["postUri"] = decoded
        _postUri.value = decoded
        loadThread()
    }

    private val threadPrefs = preferencesRepository.preferences.map { it.threadViewPrefs }

    val sort: StateFlow<ThreadSortOption> = threadPrefs.map { ThreadSortOption.fromWire(it.sort) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ThreadSortOption.HOTNESS)

    val view: StateFlow<ThreadViewOption> = threadPrefs.map {
        if (it.treeViewEnabled) ThreadViewOption.TREE else ThreadViewOption.LINEAR
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ThreadViewOption.LINEAR)

    private val _rawThreadItems = MutableStateFlow<List<ThreadItemV2>>(emptyList())
    private val _hasServerOtherReplies = MutableStateFlow(false)
    private val _otherItemsVisible = MutableStateFlow(false)
    private val _serverOtherItems = MutableStateFlow<List<ThreadItemV2>>(emptyList())
    private val _collapsedBranchUris = MutableStateFlow<Set<String>>(emptySet())
    val collapsedBranchUris: StateFlow<Set<String>> = _collapsedBranchUris.asStateFlow()
    private val _isLoading = MutableStateFlow(true)
    private val _error = MutableStateFlow<String?>(null)

    private var persistPrefsJob: Job? = null

    val hiddenPosts: StateFlow<Set<String>> = preferencesRepository.preferences
        .map { it.moderationPrefs.hiddenPosts }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    private data class OtherRepliesState(
        val visible: Boolean = false,
        val hasServer: Boolean = false,
        val serverItems: List<ThreadItemV2> = emptyList(),
    )

    private val otherRepliesState = combine(
        _otherItemsVisible,
        _hasServerOtherReplies,
        _serverOtherItems,
    ) { visible, hasServer, serverItems ->
        OtherRepliesState(visible, hasServer, serverItems)
    }

    private data class LoadingErrorState(
        val isLoading: Boolean = true,
        val error: String? = null,
    )

    private val loadingErrorState = combine(
        _isLoading,
        _error,
    ) { loading, err ->
        LoadingErrorState(loading, err)
    }

    val uiState: StateFlow<ThreadUiState> = combine(
        _rawThreadItems,
        hiddenPosts,
        threadgateRepository.locallyHiddenReplies,
        postShadowManager.revision,
        otherRepliesState,
        view,
        _collapsedBranchUris,
        loadingErrorState,
        _postUri,
    ) { items, hiddenPostUris, localHidden, _, otherState, currentView, collapsedBranches, loadErr, currentUri ->
        val localHiddenForRoot = localHidden[currentUri].orEmpty()
        val display = buildThreadDisplay(
            items = items,
            view = currentView,
            viewerDid = sessionManager.getSession()?.did,
            hiddenPostUris = hiddenPostUris,
            threadgateHiddenReplies = localHiddenForRoot,
            otherItemsVisible = otherState.visible,
            hasServerOtherReplies = otherState.hasServer,
            serverOtherItems = otherState.serverItems,
            collapsedBranchUris = collapsedBranches,
        )
        ThreadUiState(
            displayItems = display,
            rawItems = items,
            collapsedBranchUris = collapsedBranches,
            hasOtherReplies = otherState.hasServer,
            otherItemsVisible = otherState.visible,
            serverOtherItems = otherState.serverItems,
            isLoading = loadErr.isLoading,
            error = loadErr.error,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ThreadUiState(isLoading = true))

    fun toggleBranchCollapse(uri: String) {
        _collapsedBranchUris.update { current ->
            if (uri in current) current - uri else current + uri
        }
    }

    fun expandBranch(uri: String) {
        _collapsedBranchUris.update { it - uri }
    }

    fun collapseBranch(uri: String) {
        _collapsedBranchUris.update { it + uri }
    }

    fun expandAllBranches() {
        _collapsedBranchUris.value = emptySet()
    }

    init {
        loadThread()
    }

    fun loadThread() {
        val currentUri = _postUri.value
        if (currentUri.isBlank()) return
        viewModelScope.launch {
            _isLoading.value = true
            _error.value = null

            val isTree = view.value == ThreadViewOption.TREE
            val below = if (isTree) 4 else 10
            val branchingFactor = if (isTree) null else 1
            val querySort = sort.value.queryValue

            threadRepository.getThreadV2(
                anchor = currentUri,
                above = true,
                below = below,
                branchingFactor = branchingFactor,
                sort = querySort
            ).onSuccess { thread ->
                _rawThreadItems.value = thread.items
                _hasServerOtherReplies.value = thread.hasOtherReplies
                _isLoading.value = false
                _error.value = null
            }.onFailure { e ->
                Timber.e(e, "Failed to load thread: $postUri")
                _isLoading.value = false
                _error.value = e.message ?: "Failed to load thread"
            }
        }
    }

    fun setSort(newSort: ThreadSortOption) {
        if (newSort == sort.value) return
        persistPrefsJob?.cancel()
        persistPrefsJob = viewModelScope.launch {
            delay(2000)
            preferencesRepository.setThreadViewPrefs(sort = newSort.wire)
        }
        loadThread()
    }

    fun setView(newView: ThreadViewOption) {
        if (newView == view.value) return
        persistPrefsJob?.cancel()
        persistPrefsJob = viewModelScope.launch {
            delay(2000)
            preferencesRepository.setThreadViewPrefs(treeViewEnabled = newView == ThreadViewOption.TREE)
        }
        loadThread()
    }

    fun showOtherReplies() {
        _otherItemsVisible.value = true
        if (_hasServerOtherReplies.value && _serverOtherItems.value.isEmpty()) {
            viewModelScope.launch {
                threadRepository.getThreadOtherV2(postUri)
                    .onSuccess { otherItems ->
                        _serverOtherItems.value = otherItems
                        _hasServerOtherReplies.value = false
                    }
                    .onFailure { e ->
                        Timber.e(e, "Failed to load server other replies")
                    }
            }
        }
    }

    fun toggleLike(post: AppBskyFeedDefsPostView) {
        val domain = post.toFeedPost() ?: return
        viewModelScope.launch {
            postInteractionRepository.toggleLike(domain)
        }
    }

    fun toggleRepost(post: AppBskyFeedDefsPostView) {
        val domain = post.toFeedPost() ?: return
        viewModelScope.launch {
            postInteractionRepository.toggleRepost(domain)
        }
    }

    fun toggleBookmark(post: AppBskyFeedDefsPostView) {
        val domain = post.toFeedPost() ?: return
        viewModelScope.launch {
            postInteractionService.toggleBookmark(domain)
        }
    }

    fun toggleThreadMute(post: AppBskyFeedDefsPostView, record: AppBskyFeedPost?, onResult: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            threadMuteRepository.toggleThreadMute(post, record)
                .onSuccess { muted -> onResult(muted) }
                .onFailure { e -> Timber.e(e, "toggleThreadMute failed") }
        }
    }

    fun hidePostForMe(uri: String) {
        viewModelScope.launch {
            preferencesRepository.hidePost(uri)
                .onFailure { Timber.e(it, "hidePost failed") }
        }
    }

    fun toggleReplyVisibility(replyUri: String, hide: Boolean) {
        viewModelScope.launch {
            threadgateRepository.setReplyVisibility(postUri, replyUri, hide)
                .onFailure { Timber.e(it, "toggleReplyVisibility failed") }
        }
    }

    fun toggleQuoteDetach(quotingPostUri: String, quotedPostUri: String, detach: Boolean) {
        viewModelScope.launch {
            postgateRepository.toggleQuoteDetachment(quotingPostUri, quotedPostUri, detach)
                .onFailure { Timber.e(it, "toggleQuoteDetach failed") }
        }
    }

    fun setPinnedPost(postUri: String, postCid: String, pin: Boolean) {
        viewModelScope.launch {
            profileRepository.setPinnedPost(postUri, postCid, pin)
                .onFailure { Timber.e(it, "setPinnedPost failed") }
        }
    }

    fun deletePost(uri: String, onSuccess: () -> Unit = {}) {
        viewModelScope.launch {
            postInteractionService.deletePost(uri)
                .onSuccess { onSuccess() }
                .onFailure { Timber.e(it, "deletePost failed") }
        }
    }

    fun muteAuthor(did: String) {
        viewModelScope.launch {
            profileRepository.muteUser(did).onFailure { Timber.e(it, "muteAuthor failed") }
        }
    }

    fun blockAuthor(did: String) {
        viewModelScope.launch {
            profileRepository.blockUser(did).onFailure { Timber.e(it, "blockAuthor failed") }
        }
    }

    fun onReplyPosted(replyToUri: String, newPostView: AppBskyFeedDefsPostView) {
        val currentItems = _rawThreadItems.value
        val parentIndex = currentItems.indexOfFirst { it.uri == replyToUri }
        val parentDepth = if (parentIndex >= 0) currentItems[parentIndex].depth else 0

        val newItem = ThreadItemV2(
            uri = newPostView.uri.value,
            depth = parentDepth + 1,
            post = newPostView,
            isAnchor = false,
        )

        val updated = if (parentIndex >= 0) {
            currentItems.toMutableList().apply { add(parentIndex + 1, newItem) }
        } else {
            currentItems + newItem
        }
        _rawThreadItems.value = updated
    }

    override fun onCleared() {
        super.onCleared()
        persistPrefsJob?.cancel()
    }
}
