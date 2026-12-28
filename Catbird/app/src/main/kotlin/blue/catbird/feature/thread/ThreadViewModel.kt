package blue.catbird.feature.thread

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.ModerationPrefs
import blue.catbird.data.repository.PostInteractionRepository
import blue.catbird.data.repository.PostgateRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.QuoteEmbedInfo
import blue.catbird.data.repository.ThreadMuteRepository
import blue.catbird.data.repository.ThreadRepository
import blue.catbird.data.repository.ThreadgateRepository
import blue.catbird.data.repository.UnifiedChatRepository
import blue.catbird.data.repository.toFeedPost
import blue.catbird.di.ApplicationScope
import blue.catbird.di.DefaultDispatcher
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.ThreadItemV2
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedPost
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.feed.ProfileShadowManager
import blue.catbird.services.feed.ShadowUri
import blue.catbird.services.interactions.PostInteractionService
import blue.catbird.services.moderation.ModerationEngine
import blue.catbird.services.moderation.PostModeration
import blue.catbird.services.translation.TranslationService
import blue.catbird.ui.components.PostActionCoordinator
import blue.catbird.ui.components.PostActionFeedback
import blue.catbird.util.combine
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber
import java.net.URLDecoder
import javax.inject.Inject
import kotlinx.coroutines.flow.combine as stdCombine

data class ThreadUiState(
    val displayItems: List<ThreadDisplayItem> = emptyList(),
    val rawItems: List<ThreadItemV2> = emptyList(),
    val moderationByUri: Map<String, PostModeration> = emptyMap(),
    val collapsedBranchUris: Set<String> = emptySet(),
    val automatedFunnelRepliesExpanded: Boolean = false,
    val hasOtherReplies: Boolean = false,
    val otherItemsVisible: Boolean = false,
    val serverOtherItems: List<ThreadItemV2> = emptyList(),
    val viewerDid: String? = null,
    val threadRootUri: String = "",
    val threadgateHiddenReplies: Set<String> = emptySet(),
    val isLoading: Boolean = true,
    val error: String? = null,
    val errorTitle: String? = null,
)

@HiltViewModel
class ThreadViewModel
    @Inject
    constructor(
        private val savedStateHandle: SavedStateHandle,
        private val threadRepository: ThreadRepository,
        private val postInteractionRepository: PostInteractionRepository,
        private val postInteractionService: PostInteractionService,
        private val postShadowManager: PostShadowManager,
        private val profileShadowManager: ProfileShadowManager,
        private val profileRepository: ProfileRepository,
        private val preferencesRepository: PreferencesRepository,
        private val threadMuteRepository: ThreadMuteRepository,
        private val threadgateRepository: ThreadgateRepository,
        private val postgateRepository: PostgateRepository,
        val sessionManager: SessionManager,
        val translationService: TranslationService,
        val unifiedChatRepository: UnifiedChatRepository,
        private val postActionCoordinator: PostActionCoordinator,
        @ApplicationScope private val applicationScope: CoroutineScope,
        private val moderationEngine: ModerationEngine,
        @DefaultDispatcher private val defaultDispatcher: CoroutineDispatcher,
    ) : ViewModel() {
        private val _postUri =
            MutableStateFlow(
                runCatching {
                    URLDecoder.decode(savedStateHandle["postUri"] ?: "", "UTF-8")
                }.getOrDefault(savedStateHandle["postUri"] ?: ""),
            )
        val postUri: String get() = _postUri.value

        fun setPostUri(uri: String) {
            val decoded =
                if (uri.startsWith("at://") || uri.contains("%")) {
                    runCatching { URLDecoder.decode(uri, "UTF-8") }.getOrDefault(uri)
                } else {
                    uri
                }
            if (_postUri.value == decoded) return
            savedStateHandle["postUri"] = decoded
            _postUri.value = decoded
            _automatedFunnelRepliesExpanded.value = false
            loadThread()
        }

        private val threadPrefs = preferencesRepository.preferences.map { it.threadViewPrefs }
        private val _localSortOverride = MutableStateFlow<ThreadSortOption?>(null)
        private val _localViewOverride = MutableStateFlow<ThreadViewOption?>(null)

        private fun effectiveSort(): ThreadSortOption =
            _localSortOverride.value
                ?: ThreadSortOption.fromWire(preferencesRepository.preferences.value.threadViewPrefs.sort)

        private fun effectiveView(): ThreadViewOption =
            _localViewOverride.value ?: if (preferencesRepository.preferences.value.threadViewPrefs.treeViewEnabled) {
                ThreadViewOption.TREE
            } else {
                ThreadViewOption.LINEAR
            }

        val sort: StateFlow<ThreadSortOption> =
            stdCombine(
                threadPrefs,
                _localSortOverride,
            ) { prefs, override ->
                override ?: ThreadSortOption.fromWire(prefs.sort)
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.Eagerly,
                initialValue = ThreadSortOption.fromWire(preferencesRepository.preferences.value.threadViewPrefs.sort),
            )

        val view: StateFlow<ThreadViewOption> =
            stdCombine(
                threadPrefs,
                _localViewOverride,
            ) { prefs, override ->
                override ?: if (prefs.treeViewEnabled) ThreadViewOption.TREE else ThreadViewOption.LINEAR
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.Eagerly,
                initialValue =
                    if (preferencesRepository.preferences.value.threadViewPrefs.treeViewEnabled) {
                        ThreadViewOption.TREE
                    } else {
                        ThreadViewOption.LINEAR
                    },
            )

        private val _rawThreadItems = MutableStateFlow<List<ThreadItemV2>>(emptyList())
        private val _hasServerOtherReplies = MutableStateFlow(false)
        private val _otherItemsVisible = MutableStateFlow(false)
        private val _serverOtherItems = MutableStateFlow<List<ThreadItemV2>>(emptyList())
        private val _collapsedBranchUris = MutableStateFlow<Set<String>>(emptySet())
        val collapsedBranchUris: StateFlow<Set<String>> = _collapsedBranchUris.asStateFlow()
        private val _automatedFunnelRepliesExpanded = MutableStateFlow(false)
        private val _isLoading = MutableStateFlow(true)
        private val _error = MutableStateFlow<String?>(null)

        private val _actionFeedback = MutableSharedFlow<PostActionFeedback>(extraBufferCapacity = 8)
        val actionFeedback: SharedFlow<PostActionFeedback> = _actionFeedback.asSharedFlow()

        private var loadThreadJob: Job? = null

        val hiddenPosts: StateFlow<Set<String>> =
            preferencesRepository.preferences
                .map { it.moderationPrefs.hiddenPosts }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

        fun quoteEmbedOf(post: AppBskyFeedDefsPostView): QuoteEmbedInfo? =
            postgateRepository.quoteEmbedOf(post, sessionManager.getSession()?.did)

        fun sendPostToMlsChat(
            conversationId: String,
            shareUrl: String,
        ) {
            viewModelScope.launch {
                val feedback = postActionCoordinator.sendPostToMlsChat(conversationId, shareUrl)
                _actionFeedback.emit(feedback)
            }
        }

        private data class OtherRepliesState(
            val visible: Boolean = false,
            val hasServer: Boolean = false,
            val serverItems: List<ThreadItemV2> = emptyList(),
        )

        private val otherRepliesState =
            combine(
                _otherItemsVisible,
                _hasServerOtherReplies,
                _serverOtherItems,
            ) { visible, hasServer, serverItems ->
                OtherRepliesState(visible, hasServer, serverItems)
            }

        private data class LoadingErrorState(
            val isLoading: Boolean = true,
            val error: String? = null,
            val errorTitle: String? = null,
        )

        private val _errorTitle = MutableStateFlow<String?>(null)

        private val loadingErrorState =
            combine(
                _isLoading,
                _error,
                _errorTitle,
            ) { loading, err, title ->
                LoadingErrorState(loading, err, title)
            }

        private fun resolveThreadRootUri(
            items: List<ThreadItemV2>,
            fallbackUri: String,
        ): String {
            val anchor = items.firstOrNull { it.isAnchor } ?: items.firstOrNull { it.uri == fallbackUri }
            val replyRootUri =
                anchor?.post?.record?.let { recordEl ->
                    runCatching {
                        recordEl.jsonObject["reply"]
                            ?.jsonObject
                            ?.get("root")
                            ?.jsonObject
                            ?.get("uri")
                            ?.jsonPrimitive
                            ?.contentOrNull
                    }.getOrNull()
                }
            if (!replyRootUri.isNullOrBlank()) return replyRootUri
            return items.minByOrNull { it.depth }?.uri ?: fallbackUri
        }

        private data class ModeratedThread(
            val items: List<ThreadItemV2>,
            val other: OtherRepliesState,
            val moderationPrefs: ModerationPrefs,
            val decisions: Map<String, PostModeration>,
        )

        private val moderatedThread =
            combine(
                _rawThreadItems,
                otherRepliesState,
                preferencesRepository.preferences.map { it.moderationPrefs }.distinctUntilChanged(),
            ) { raw, other, prefs ->
                val decisions = mutableMapOf<String, PostModeration>()
                val items = moderationEngine.moderateThreadItems(raw, decisions)
                val otherItems = moderationEngine.moderateThreadItems(other.serverItems, decisions)
                ModeratedThread(items, other.copy(serverItems = otherItems), prefs, decisions)
            }.flowOn(defaultDispatcher)

        val uiState: StateFlow<ThreadUiState> =
            combine(
                moderatedThread,
                threadgateRepository.locallyHiddenReplies,
                postShadowManager.revision,
                profileShadowManager.revision,
                view,
                _collapsedBranchUris,
                _automatedFunnelRepliesExpanded,
                loadingErrorState,
                _postUri,
            ) { moderated, localHidden, _, _, currentView, collapsedBranches, funnelExpanded, loadErr, currentUri ->
                val items = moderated.items
                val otherState = moderated.other
                val viewerDid = sessionManager.getSession()?.did
                val resolvedRootUri = resolveThreadRootUri(items, currentUri)
                // Server-flagged threadgate hides count as hidden even before any local toggle.
                val localHiddenForRoot =
                    effectiveThreadgateHidden(
                        items = items,
                        locallyHidden = localHidden[resolvedRootUri].orEmpty(),
                        locallyUnhidden = threadgateRepository.locallyUnhiddenReplies.value[resolvedRootUri].orEmpty(),
                    )
                val authorFollowedOverrides =
                    buildMap {
                        for (item in items) {
                            val did =
                                item.post
                                    ?.author
                                    ?.did
                                    ?.toString()
                                    ?: continue
                            when (profileShadowManager.shadow(did)?.followingUri) {
                                is ShadowUri.Pending, is ShadowUri.Set -> put(did, true)
                                ShadowUri.Cleared -> put(did, false)
                                null -> Unit
                            }
                        }
                    }
                val display =
                    buildThreadDisplay(
                        items = items,
                        view = currentView,
                        viewerDid = viewerDid,
                        hiddenPostUris = moderated.moderationPrefs.hiddenPosts,
                        threadgateHiddenReplies = localHiddenForRoot,
                        otherItemsVisible = otherState.visible,
                        hasServerOtherReplies = otherState.hasServer,
                        serverOtherItems = otherState.serverItems,
                        collapsedBranchUris = collapsedBranches,
                        automatedFunnel =
                            ThreadAutomatedFunnelOptions(
                                moderationPrefs = moderated.moderationPrefs,
                                expanded = funnelExpanded,
                                authorFollowedOverrides = authorFollowedOverrides,
                            ),
                    )
                ThreadUiState(
                    displayItems = display,
                    moderationByUri = moderated.decisions,
                    rawItems = items,
                    collapsedBranchUris = collapsedBranches,
                    automatedFunnelRepliesExpanded = funnelExpanded,
                    hasOtherReplies = otherState.hasServer,
                    otherItemsVisible = otherState.visible,
                    serverOtherItems = otherState.serverItems,
                    viewerDid = viewerDid,
                    threadRootUri = resolvedRootUri,
                    threadgateHiddenReplies = localHiddenForRoot,
                    isLoading = loadErr.isLoading,
                    error = loadErr.error,
                    errorTitle = loadErr.errorTitle,
                )
            }.stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(5_000),
                ThreadUiState(
                    isLoading = true,
                    viewerDid = sessionManager.getSession()?.did,
                    threadRootUri = _postUri.value,
                ),
            )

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

        fun toggleAutomatedFunnelReplies() {
            _automatedFunnelRepliesExpanded.update { !it }
        }

        init {
            loadThread()
        }

        fun loadThread() {
            val currentUri = _postUri.value
            if (currentUri.isBlank()) return
            loadThreadJob?.cancel()
            loadThreadJob =
                viewModelScope.launch {
                    _isLoading.value = true
                    _error.value = null
                    _errorTitle.value = null

                    val currentView = effectiveView()
                    val currentSort = effectiveSort()
                    val isTree = currentView == ThreadViewOption.TREE
                    val below = if (isTree) 4 else 10
                    val branchingFactor = if (isTree) null else 1
                    val querySort = currentSort.queryValue

                    threadRepository
                        .getThreadV2(
                            anchor = currentUri,
                            above = true,
                            below = below,
                            branchingFactor = branchingFactor,
                            sort = querySort,
                        ).onSuccess { thread ->
                            _rawThreadItems.value = thread.items
                            _hasServerOtherReplies.value = thread.hasOtherReplies
                            _isLoading.value = false
                            _error.value = null
                            _errorTitle.value = null
                        }.onFailure { e ->
                            if (e is CancellationException) throw e
                            Timber.e(e, "Failed to load thread: $currentUri")
                            val mapped =
                                UiErrorMapper.map(
                                    throwable = e,
                                    fallbackTitle = "Couldn't load thread",
                                    fallbackMessage = "We couldn't load this thread right now. Please try again.",
                                )
                            _isLoading.value = false
                            _errorTitle.value = mapped.title
                            _error.value = mapped.message
                        }
                }
        }

        fun setSort(newSort: ThreadSortOption) {
            if (newSort == effectiveSort()) return
            _localSortOverride.value = newSort
            loadThread()
            applicationScope.launch {
                preferencesRepository
                    .setThreadViewPrefs(sort = newSort.wire)
                    .onSuccess {
                        _localSortOverride.update { current -> if (current == newSort) null else current }
                    }.onFailure { e ->
                        Timber.w(e, "Failed to persist thread sort preference (%s)", newSort.wire)
                    }
            }
        }

        fun setView(newView: ThreadViewOption) {
            if (newView == effectiveView()) return
            _localViewOverride.value = newView
            loadThread()
            applicationScope.launch {
                preferencesRepository
                    .setThreadViewPrefs(treeViewEnabled = newView == ThreadViewOption.TREE)
                    .onSuccess {
                        _localViewOverride.update { current -> if (current == newView) null else current }
                    }.onFailure { e ->
                        Timber.w(e, "Failed to persist thread view preference (%s)", newView)
                    }
            }
        }

        fun translatePost(
            postUri: String,
            text: String,
            sourceLangHints: List<String> = emptyList(),
        ) {
            if (text.isBlank()) return
            viewModelScope.launch {
                translationService.translate(
                    key = postUri,
                    text = text,
                    sourceLangHints = sourceLangHints,
                )
            }
        }

        fun clearTranslation(postUri: String) {
            translationService.clear(postUri)
        }

        fun showOtherReplies() {
            _otherItemsVisible.value = true
            if (_hasServerOtherReplies.value && _serverOtherItems.value.isEmpty()) {
                viewModelScope.launch {
                    threadRepository
                        .getThreadOtherV2(postUri)
                        .onSuccess { otherItems ->
                            _serverOtherItems.value = otherItems
                            _hasServerOtherReplies.value = false
                        }.onFailure { e ->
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

        fun toggleThreadMute(
            post: AppBskyFeedDefsPostView,
            record: AppBskyFeedPost?,
            onResult: (Boolean) -> Unit = {},
        ) {
            viewModelScope.launch {
                threadMuteRepository
                    .toggleThreadMute(post, record)
                    .onSuccess { muted ->
                        onResult(muted)
                        val msg =
                            if (muted) {
                                "You will no longer receive notifications for this thread"
                            } else {
                                "You will now receive notifications for this thread"
                            }
                        _actionFeedback.emit(PostActionFeedback.Success(msg))
                    }.onFailure { e ->
                        Timber.e(e, "toggleThreadMute failed")
                        _actionFeedback.emit(
                            PostActionFeedback.Error(
                                message = UiErrorMapper.map(e, fallbackMessage = "Failed to update thread mute").message,
                                retry = { toggleThreadMute(post, record, onResult) },
                            ),
                        )
                    }
            }
        }

        fun hidePostForMe(uri: String) {
            viewModelScope.launch {
                preferencesRepository
                    .hidePost(uri)
                    .onSuccess { _actionFeedback.emit(PostActionFeedback.Success("Post hidden")) }
                    .onFailure { e ->
                        Timber.e(e, "hidePost failed")
                        _actionFeedback.emit(
                            PostActionFeedback.Error(
                                message = UiErrorMapper.map(e, fallbackMessage = "Failed to hide post").message,
                                retry = { hidePostForMe(uri) },
                            ),
                        )
                    }
            }
        }

        fun toggleReplyVisibility(
            replyUri: String,
            hide: Boolean,
            rootPostUri: String = resolveThreadRootUri(_rawThreadItems.value, postUri),
        ) {
            viewModelScope.launch {
                threadgateRepository
                    .setReplyVisibility(rootPostUri, replyUri, hide)
                    .onSuccess {
                        _actionFeedback.emit(
                            PostActionFeedback.Success(
                                if (hide) "Reply hidden for everyone" else "Reply visible for everyone",
                            ),
                        )
                    }.onFailure { e ->
                        Timber.e(e, "toggleReplyVisibility failed")
                        val fallback = if (hide) "Failed to hide reply" else "Failed to show reply"
                        _actionFeedback.emit(
                            PostActionFeedback.Error(
                                message = UiErrorMapper.map(e, fallbackMessage = fallback).message,
                                retry = { toggleReplyVisibility(replyUri, hide, rootPostUri) },
                            ),
                        )
                    }
            }
        }

        fun toggleQuoteDetach(
            quotingPostUri: String,
            quotedPostUri: String,
            detach: Boolean,
        ) {
            viewModelScope.launch {
                postgateRepository
                    .toggleQuoteDetachment(quotingPostUri, quotedPostUri, detach)
                    .onSuccess {
                        _actionFeedback.emit(
                            PostActionFeedback.Success(
                                if (detach) "Quote detached" else "Quote re-attached",
                            ),
                        )
                    }.onFailure { e ->
                        Timber.e(e, "toggleQuoteDetach failed")
                        val fallback = if (detach) "Failed to detach quote" else "Failed to re-attach quote"
                        _actionFeedback.emit(
                            PostActionFeedback.Error(
                                message = UiErrorMapper.map(e, fallbackMessage = fallback).message,
                                retry = { toggleQuoteDetach(quotingPostUri, quotedPostUri, detach) },
                            ),
                        )
                    }
            }
        }

        fun setPinnedPost(
            postUri: String,
            postCid: String,
            pin: Boolean,
        ) {
            viewModelScope.launch {
                profileRepository
                    .setPinnedPost(postUri, postCid, pin)
                    .onSuccess {
                        postShadowManager.update(postUri) { it.copy(pinned = pin) }
                        _actionFeedback.emit(
                            PostActionFeedback.Success(
                                if (pin) "Pinned to profile" else "Unpinned from profile",
                            ),
                        )
                    }.onFailure { e ->
                        Timber.e(e, "setPinnedPost failed")
                        val fallback = if (pin) "Failed to pin post" else "Failed to unpin post"
                        _actionFeedback.emit(
                            PostActionFeedback.Error(
                                message = UiErrorMapper.map(e, fallbackMessage = fallback).message,
                                retry = { setPinnedPost(postUri, postCid, pin) },
                            ),
                        )
                    }
            }
        }

        fun deletePost(
            uri: String,
            onSuccess: () -> Unit = {},
        ) {
            viewModelScope.launch {
                postInteractionService
                    .deletePost(uri)
                    .onSuccess {
                        onSuccess()
                        _actionFeedback.emit(PostActionFeedback.Success("Post deleted"))
                    }.onFailure { e ->
                        Timber.e(e, "deletePost failed")
                        _actionFeedback.emit(
                            PostActionFeedback.Error(
                                message = UiErrorMapper.map(e, fallbackMessage = "Failed to delete post").message,
                                retry = { deletePost(uri, onSuccess) },
                            ),
                        )
                    }
            }
        }

        fun muteAuthor(did: String) {
            viewModelScope.launch {
                profileRepository
                    .muteUser(did)
                    .onSuccess {
                        profileShadowManager.update(did) { it.copy(muted = true) }
                        _actionFeedback.emit(PostActionFeedback.Success("Account muted"))
                    }.onFailure { e ->
                        Timber.e(e, "muteAuthor failed")
                        _actionFeedback.emit(
                            PostActionFeedback.Error(
                                message = UiErrorMapper.map(e, fallbackMessage = "Failed to mute account").message,
                                retry = { muteAuthor(did) },
                            ),
                        )
                    }
            }
        }

        fun blockAuthor(did: String) {
            viewModelScope.launch {
                profileRepository
                    .blockUser(did)
                    .onSuccess { blockUri ->
                        profileShadowManager.update(did) { it.copy(blockingUri = ShadowUri.Set(blockUri)) }
                        _actionFeedback.emit(PostActionFeedback.Success("Account blocked"))
                    }.onFailure { e ->
                        Timber.e(e, "blockAuthor failed")
                        _actionFeedback.emit(
                            PostActionFeedback.Error(
                                message = UiErrorMapper.map(e, fallbackMessage = "Failed to block account").message,
                                retry = { blockAuthor(did) },
                            ),
                        )
                    }
            }
        }

        fun onReplyPosted(
            replyToUri: String,
            newPostView: AppBskyFeedDefsPostView,
        ) {
            val currentItems = _rawThreadItems.value
            val parentIndex = currentItems.indexOfFirst { it.uri == replyToUri }
            val parentDepth = if (parentIndex >= 0) currentItems[parentIndex].depth else 0

            val newItem =
                ThreadItemV2(
                    uri = newPostView.uri.value,
                    depth = parentDepth + 1,
                    post = newPostView,
                    isAnchor = false,
                )

            val updated =
                if (parentIndex >= 0) {
                    currentItems.toMutableList().apply { add(parentIndex + 1, newItem) }
                } else {
                    currentItems + newItem
                }
            _rawThreadItems.value = updated
        }
    }
