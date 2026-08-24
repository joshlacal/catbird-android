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
    val hasOtherReplies: Boolean = false,
    val otherItemsVisible: Boolean = false,
    val serverOtherItems: List<ThreadItemV2> = emptyList(),
    val isLoading: Boolean = true,
    val error: String? = null,
)

@HiltViewModel
class ThreadViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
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

    val postUri: String = URLDecoder.decode(
        savedStateHandle["postUri"] ?: "",
        "UTF-8"
    )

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
    private val _isLoading = MutableStateFlow(true)
    private val _error = MutableStateFlow<String?>(null)

    private var persistPrefsJob: Job? = null

    val hiddenPosts: StateFlow<Set<String>> = preferencesRepository.preferences
        .map { it.moderationPrefs.hiddenPosts }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    val uiState: StateFlow<ThreadUiState> = combine(
        _rawThreadItems,
        hiddenPosts,
        threadgateRepository.locallyHiddenReplies,
        postShadowManager.revision,
        _otherItemsVisible,
        _hasServerOtherReplies,
        _serverOtherItems,
        view,
        _isLoading,
        _error
    ) { items, hiddenPostUris, localHidden, _, showOther, hasServerOther, serverOther, currentView, loading, err ->
        val localHiddenForRoot = localHidden[postUri].orEmpty()
        val display = buildThreadDisplay(
            items = items,
            view = currentView,
            viewerDid = sessionManager.getSession()?.did,
            hiddenPostUris = hiddenPostUris,
            threadgateHiddenReplies = localHiddenForRoot,
            otherItemsVisible = showOther,
            hasServerOtherReplies = hasServerOther,
            serverOtherItems = serverOther,
        )
        ThreadUiState(
            displayItems = display,
            rawItems = items,
            hasOtherReplies = hasServerOther,
            otherItemsVisible = showOther,
            serverOtherItems = serverOther,
            isLoading = loading,
            error = err
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ThreadUiState(isLoading = true))

    init {
        loadThread()
    }

    fun loadThread() {
        if (postUri.isBlank()) return
        viewModelScope.launch {
            _isLoading.value = true
            _error.value = null

            val isTree = view.value == ThreadViewOption.TREE
            val below = if (isTree) 4 else 10
            val branchingFactor = if (isTree) null else 1
            val querySort = sort.value.queryValue

            threadRepository.getThreadV2(
                anchor = postUri,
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
