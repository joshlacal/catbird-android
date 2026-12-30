package blue.catbird.feature.notifications

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.notifications.UnreadNotificationsManager
import blue.catbird.data.repository.NotificationPref
import blue.catbird.data.repository.NotificationPrefsRepository
import blue.catbird.data.repository.NotificationRepository
import blue.catbird.data.repository.PrefCategory
import blue.catbird.data.repository.PrefInclude
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.preferenceCategory
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.NotificationAuthor
import blue.catbird.domain.model.NotificationFilter
import blue.catbird.domain.model.NotificationItem
import blue.catbird.domain.model.NotificationType
import blue.catbird.domain.model.adjustDisplayCount
import blue.catbird.services.feed.ProfileShadowManager
import blue.catbird.services.feed.ShadowUri
import blue.catbird.services.interactions.PostInteractionService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

data class NotificationsUiState(
    val filter: NotificationFilter = NotificationFilter.ALL,
    val isPriorityOnly: Boolean = false,
    val items: List<NotificationItem> = emptyList(),
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val cursor: String? = null,
    val hasMore: Boolean = false,
    val error: String? = null,
    val errorTitle: String? = null,
    val showLoadLatestPill: Boolean = false,
    val mentionsListDisabled: Boolean = false,
    val hasUnread: Boolean = false,
    val hasUnreadMentions: Boolean = false,
)

private val MENTION_NOTIFICATION_TYPES =
    setOf(
        NotificationType.REPLY,
        NotificationType.MENTION,
        NotificationType.QUOTE,
    )

private fun visibleNotifications(
    groups: List<NotificationItem>,
    prefs: Map<PrefCategory, NotificationPref>?,
): List<NotificationItem> {
    if (prefs.isNullOrEmpty()) return groups
    var primaryChanged = false
    val visible =
        groups.mapNotNull { group ->
            val pref = prefs[group.primary.reason.preferenceCategory()] ?: return@mapNotNull group
            if (!pref.list) return@mapNotNull null
            if (pref.include != PrefInclude.FOLLOWS) return@mapNotNull group
            val others = group.additional.filter { it.author.isFollowedByViewer }
            if (group.primary.author.isFollowedByViewer) {
                if (others.size == group.additional.size) group else group.copy(additional = others)
            } else {
                val first = others.firstOrNull() ?: return@mapNotNull null
                primaryChanged = true
                group.copy(primary = first, additional = others.drop(1))
            }
        }
    return if (primaryChanged) visible.sortedByDescending { it.primary.indexedAtInstant } else visible
}

private fun NotificationAuthor.withShadow(profileShadowManager: ProfileShadowManager): NotificationAuthor {
    val shadow = profileShadowManager.shadow(did) ?: return this
    val updatedFollowed =
        when (shadow.followingUri) {
            null -> isFollowedByViewer
            is ShadowUri.Pending -> true
            is ShadowUri.Set -> true
            ShadowUri.Cleared -> false
        }
    val updatedUri =
        when (val f = shadow.followingUri) {
            null -> followingUri
            is ShadowUri.Pending -> followingUri ?: "pending"
            is ShadowUri.Set -> f.uri
            ShadowUri.Cleared -> null
        }
    return if (updatedFollowed == isFollowedByViewer && updatedUri == followingUri) {
        this
    } else {
        copy(isFollowedByViewer = updatedFollowed, followingUri = updatedUri)
    }
}

private fun applyProfileShadows(
    items: List<NotificationItem>,
    profileShadowManager: ProfileShadowManager,
): List<NotificationItem> =
    items.map { item ->
        val updatedPrimaryAuthor = item.primary.author.withShadow(profileShadowManager)
        val primaryChanged = updatedPrimaryAuthor !== item.primary.author
        var additionalChanged = false
        val updatedAdditional =
            item.additional.map { notif ->
                val updatedAuthor = notif.author.withShadow(profileShadowManager)
                if (updatedAuthor !== notif.author) {
                    additionalChanged = true
                    notif.copy(author = updatedAuthor)
                } else {
                    notif
                }
            }
        if (primaryChanged || additionalChanged) {
            item.copy(
                primary = if (primaryChanged) item.primary.copy(author = updatedPrimaryAuthor) else item.primary,
                additional = if (additionalChanged) updatedAdditional else item.additional,
            )
        } else {
            item
        }
    }

@HiltViewModel
class NotificationsViewModel
    @Inject
    constructor(
        private val repository: NotificationRepository,
        private val unreadNotificationsManager: UnreadNotificationsManager,
        private val notificationPrefsRepository: NotificationPrefsRepository,
        private val postInteractionService: PostInteractionService,
        private val profileRepository: ProfileRepository,
        private val profileShadowManager: ProfileShadowManager,
    ) : ViewModel() {
        companion object {
            var lastActiveTab: NotificationFilter = NotificationFilter.ALL

            /** Raw notifications per listNotifications call while paginating (API max). */
            internal const val LOAD_MORE_PAGE_SIZE = 100

            /** Pages one scroll may chain while filling a batch of grouped rows. */
            internal const val MAX_LOAD_MORE_PAGES = 15
        }

        private data class TabState(
            val items: List<NotificationItem> = emptyList(),
            val isLoading: Boolean = true,
            val isRefreshing: Boolean = false,
            val isLoadingMore: Boolean = false,
            val cursor: String? = null,
            val hasMore: Boolean = false,
            val error: String? = null,
            val errorTitle: String? = null,
            val showLoadLatestPill: Boolean = false,
            val hasLoaded: Boolean = false,
        )

        private val tabStates =
            MutableStateFlow(
                mapOf(
                    NotificationFilter.ALL to TabState(),
                    NotificationFilter.MENTIONS to TabState(isLoading = false),
                ),
            )

        private val currentFilter = MutableStateFlow(lastActiveTab)

        private val _uiState = MutableStateFlow(NotificationsUiState(filter = lastActiveTab))
        val uiState: StateFlow<NotificationsUiState> = _uiState.asStateFlow()

        private val loadMoreJobs = mutableMapOf<NotificationFilter, Job>()
        private val pendingUnfollows = mutableSetOf<String>()

        init {
            // Combine tab state with unread indicator, mentions warning, priority filter, and profile shadows
            viewModelScope.launch {
                val shadowedTabs =
                    combine(tabStates, profileShadowManager.revision) { tabs, _ ->
                        tabs.mapValues { (_, tabState) ->
                            tabState.copy(items = applyProfileShadows(tabState.items, profileShadowManager))
                        }
                    }
                combine(
                    shadowedTabs,
                    currentFilter,
                    unreadNotificationsManager.hasUnread,
                    notificationPrefsRepository.preferences,
                    notificationPrefsRepository.isPriorityEnabled,
                ) { tabs, filter, hasUnread, prefs, isPriorityOnly ->
                    val tab = tabs[filter] ?: TabState()
                    val allTab = tabs[NotificationFilter.ALL] ?: TabState()
                    val mentionsTab = tabs[NotificationFilter.MENTIONS] ?: TabState()
                    val allVisible = visibleNotifications(allTab.items, prefs)
                    val mentionsVisible = visibleNotifications(mentionsTab.items, prefs)
                    val activeVisible = if (filter == NotificationFilter.ALL) allVisible else mentionsVisible
                    val hasUnreadMentions =
                        if (mentionsTab.hasLoaded) {
                            mentionsVisible.any { it.isUnread }
                        } else {
                            allVisible.any { it.type in MENTION_NOTIFICATION_TYPES && it.isUnread }
                        }
                    val mentionsDisabled =
                        if (prefs != null) {
                            val replyPref = prefs[PrefCategory.REPLY]?.list ?: true
                            val quotePref = prefs[PrefCategory.QUOTE]?.list ?: true
                            val mentionPref = prefs[PrefCategory.MENTION]?.list ?: true
                            !replyPref && !quotePref && !mentionPref
                        } else {
                            false
                        }

                    NotificationsUiState(
                        filter = filter,
                        isPriorityOnly = isPriorityOnly,
                        items = activeVisible,
                        isLoading = tab.isLoading,
                        isRefreshing = tab.isRefreshing,
                        isLoadingMore = tab.isLoadingMore,
                        cursor = tab.cursor,
                        hasMore = tab.hasMore,
                        error = tab.error,
                        errorTitle = tab.errorTitle,
                        showLoadLatestPill = tab.showLoadLatestPill,
                        mentionsListDisabled = mentionsDisabled,
                        hasUnread = hasUnread,
                        hasUnreadMentions = hasUnreadMentions,
                    )
                }.collect { combinedState ->
                    _uiState.value = combinedState
                }
            }

            // Listen for push feed invalidations -> refresh ALL
            viewModelScope.launch {
                unreadNotificationsManager.feedInvalidations.collect {
                    refreshTab(NotificationFilter.ALL)
                }
            }

            // Initialize tabs
            val cachedAllPage = unreadNotificationsManager.consumeCachedFirstPage()
            if (cachedAllPage != null && cachedAllPage.items.isNotEmpty()) {
                val needsHydration =
                    cachedAllPage.items.any { item ->
                        item.subjectPost == null && item.subjectUri?.contains("app.bsky.feed.post") == true
                    }
                if (needsHydration) {
                    loadInitialPage(NotificationFilter.ALL)
                } else {
                    tabStates.update { current ->
                        current + (
                            NotificationFilter.ALL to
                                TabState(
                                    items = cachedAllPage.items,
                                    cursor = cachedAllPage.cursor,
                                    hasMore = cachedAllPage.cursor != null,
                                    isLoading = false,
                                    error = null,
                                    hasLoaded = true,
                                )
                        )
                    }
                    if (lastActiveTab == NotificationFilter.ALL) {
                        viewModelScope.launch {
                            unreadNotificationsManager.markAllRead()
                        }
                    }
                }
            } else {
                loadInitialPage(NotificationFilter.ALL)
            }

            if (lastActiveTab == NotificationFilter.MENTIONS) {
                loadInitialPage(NotificationFilter.MENTIONS)
            }
        }

        fun selectTab(filter: NotificationFilter) {
            lastActiveTab = filter
            currentFilter.value = filter

            val currentTabState = tabStates.value[filter]
            if (currentTabState == null || (currentTabState.items.isEmpty() && !currentTabState.isLoading)) {
                loadInitialPage(filter)
            }

            if (filter == NotificationFilter.ALL) {
                viewModelScope.launch {
                    unreadNotificationsManager.markAllRead()
                }
            }
        }

        fun togglePriorityFilter() {
            val newPriority = !_uiState.value.isPriorityOnly
            viewModelScope.launch {
                notificationPrefsRepository.setPriorityEnabled(newPriority)
                unreadNotificationsManager.invalidateCache()
                refreshTab(currentFilter.value, priority = if (newPriority) true else null)
                unreadNotificationsManager.checkUnread(invalidate = true)
            }
        }

        fun refresh() {
            refreshTab(currentFilter.value)
        }

        fun onLoadLatest() {
            tabStates.update { current ->
                val tab = current[currentFilter.value] ?: TabState()
                current + (currentFilter.value to tab.copy(showLoadLatestPill = false))
            }
            refreshTab(currentFilter.value)
        }

        fun setScrolledDown(isScrolledDown: Boolean) {
            tabStates.update { current ->
                val tab = current[currentFilter.value] ?: TabState()
                current + (currentFilter.value to tab.copy(showLoadLatestPill = isScrolledDown))
            }
        }

        private fun beginTabLoad(
            filter: NotificationFilter,
            isRefresh: Boolean,
        ) {
            loadMoreJobs.remove(filter)?.cancel()
            tabStates.update { current ->
                val tab = current[filter] ?: TabState()
                current + (
                    filter to
                        tab.copy(
                            isLoading = !isRefresh,
                            isRefreshing = isRefresh,
                            isLoadingMore = false,
                            error = null,
                            errorTitle = null,
                        )
                )
            }
        }

        private fun refreshTab(
            filter: NotificationFilter,
            priority: Boolean? = if (notificationPrefsRepository.isPriorityEnabled.value) true else null,
        ) {
            beginTabLoad(filter = filter, isRefresh = true)

            viewModelScope.launch {
                val result =
                    repository.getFeedPage(
                        filter = filter,
                        cursor = null,
                        limit = 30,
                        hydrateSubjects = true,
                        priority = priority,
                    )

                result
                    .onSuccess { page ->
                        tabStates.update { current ->
                            current + (
                                filter to
                                    TabState(
                                        items = page.items,
                                        cursor = page.cursor,
                                        hasMore = page.cursor != null,
                                        isLoading = false,
                                        error = null,
                                        showLoadLatestPill = false,
                                        hasLoaded = true,
                                    )
                            )
                        }
                        if (filter == NotificationFilter.ALL && currentFilter.value == NotificationFilter.ALL) {
                            unreadNotificationsManager.markAllRead()
                        }
                    }.onFailure { e ->
                        Timber.e(e, "Failed to refresh notifications for filter $filter")
                        val mapped =
                            UiErrorMapper.map(
                                throwable = e,
                                fallbackTitle = "Couldn't load notifications",
                                fallbackMessage = "We couldn't refresh your notifications right now. Please try again.",
                            )
                        tabStates.update { current ->
                            val tab = current[filter] ?: TabState()
                            current + (
                                filter to
                                    tab.copy(
                                        isLoading = false,
                                        isRefreshing = false,
                                        error = mapped.message,
                                        errorTitle = mapped.title,
                                    )
                            )
                        }
                    }
            }
        }

        private fun loadInitialPage(
            filter: NotificationFilter,
            priority: Boolean? = if (notificationPrefsRepository.isPriorityEnabled.value) true else null,
        ) {
            beginTabLoad(filter = filter, isRefresh = false)

            viewModelScope.launch {
                val result =
                    repository.getFeedPage(
                        filter = filter,
                        cursor = null,
                        limit = 30,
                        hydrateSubjects = true,
                        priority = priority,
                    )

                result
                    .onSuccess { page ->
                        tabStates.update { current ->
                            current + (
                                filter to
                                    TabState(
                                        items = page.items,
                                        cursor = page.cursor,
                                        hasMore = page.cursor != null,
                                        isLoading = false,
                                        error = null,
                                        hasLoaded = true,
                                    )
                            )
                        }
                        if (filter == NotificationFilter.ALL && currentFilter.value == NotificationFilter.ALL) {
                            unreadNotificationsManager.markAllRead()
                        }
                    }.onFailure { e ->
                        Timber.e(e, "Failed to load notifications for filter $filter")
                        val mapped =
                            UiErrorMapper.map(
                                throwable = e,
                                fallbackTitle = "Couldn't load notifications",
                                fallbackMessage = "We couldn't load your notifications right now. Please try again.",
                            )
                        tabStates.update { current ->
                            val tab = current[filter] ?: TabState()
                            current + (
                                filter to
                                    tab.copy(
                                        isLoading = false,
                                        error = mapped.message,
                                        errorTitle = mapped.title,
                                    )
                            )
                        }
                    }
            }
        }

        fun loadMore() {
            val filter = currentFilter.value
            val state = tabStates.value[filter] ?: return
            val isBusy = state.isLoading || state.isRefreshing || state.isLoadingMore
            if (isBusy || !state.hasMore || state.cursor == null) {
                return
            }

            loadMoreJobs.remove(filter)?.cancel()
            tabStates.update { current ->
                val tab = current[filter] ?: TabState()
                current + (filter to tab.copy(isLoadingMore = true))
            }

            val job =
                viewModelScope.launch {
                    val isPriority = notificationPrefsRepository.isPriorityEnabled.value
                    var currentCursor = state.cursor
                    var currentItems = state.items
                    var hasMore = true
                    var attempts = 0
                    val targetCount = currentItems.size + 30

                    while (attempts < MAX_LOAD_MORE_PAGES && hasMore && currentCursor != null && currentItems.size < targetCount) {
                        ensureActive()
                        attempts++
                        val result =
                            repository.getFeedPage(
                                filter = filter,
                                cursor = currentCursor,
                                limit = LOAD_MORE_PAGE_SIZE,
                                hydrateSubjects = true,
                                priority = if (isPriority) true else null,
                            )
                        ensureActive()

                        if (result.isSuccess) {
                            val page = result.getOrThrow()
                            currentItems = (currentItems + page.items).distinctBy { it.key }
                            currentCursor = page.cursor?.takeUnless { it == currentCursor }
                            hasMore = currentCursor != null
                            // Show each page as it lands; the footer spinner stays until the batch is done.
                            val emittedItems = currentItems
                            val emittedCursor = currentCursor
                            val emittedHasMore = hasMore
                            tabStates.update { current ->
                                val tab = current[filter] ?: TabState()
                                current + (
                                    filter to
                                        tab.copy(
                                            items = emittedItems,
                                            cursor = emittedCursor,
                                            hasMore = emittedHasMore,
                                            isLoadingMore = true,
                                        )
                                )
                            }
                        } else {
                            val err = result.exceptionOrNull()
                            Timber.e(err, "Failed to load more notifications for filter $filter")
                            val mapped =
                                UiErrorMapper.map(
                                    throwable = err,
                                    fallbackTitle = "Couldn't load more notifications",
                                    fallbackMessage = "We couldn't load more notifications right now. Please try again.",
                                )
                            tabStates.update { current ->
                                val tab = current[filter] ?: TabState()
                                current + (
                                    filter to
                                        tab.copy(
                                            isLoadingMore = false,
                                            error = mapped.message,
                                            errorTitle = mapped.title,
                                        )
                                )
                            }
                            return@launch
                        }
                    }

                    ensureActive()
                    tabStates.update { current ->
                        current + (
                            filter to
                                TabState(
                                    items = currentItems,
                                    cursor = currentCursor,
                                    hasMore = hasMore,
                                    isLoading = false,
                                    isLoadingMore = false,
                                    error = null,
                                    hasLoaded = true,
                                )
                        )
                    }
                }
            loadMoreJobs[filter] = job
            job.invokeOnCompletion {
                if (loadMoreJobs[filter] === job) {
                    loadMoreJobs.remove(filter)
                }
            }
        }

        fun toggleLike(post: FeedPost) {
            viewModelScope.launch {
                postInteractionService.toggleLike(post)
                updatePostInState(post.uri) { p ->
                    val wasLiked = p.isLiked
                    p.copy(
                        isLiked = !wasLiked,
                        likeCount = if (wasLiked) (p.likeCount - 1).coerceAtLeast(0) else p.likeCount.adjustDisplayCount(1),
                        likeUri = if (wasLiked) null else "pending-like-uri",
                    )
                }
            }
        }

        fun toggleRepost(post: FeedPost) {
            viewModelScope.launch {
                postInteractionService.toggleRepost(post)
                updatePostInState(post.uri) { p ->
                    val wasReposted = p.isReposted
                    p.copy(
                        isReposted = !wasReposted,
                        repostCount = if (wasReposted) (p.repostCount - 1).coerceAtLeast(0) else p.repostCount.adjustDisplayCount(1),
                        repostUri = if (wasReposted) null else "pending-repost-uri",
                    )
                }
            }
        }

        fun toggleBookmark(post: FeedPost) {
            viewModelScope.launch {
                postInteractionService.toggleBookmark(post)
                updatePostInState(post.uri) { p ->
                    p.copy(isBookmarked = !p.isBookmarked)
                }
            }
        }

        fun toggleFollow(author: NotificationAuthor) {
            val authorDid = author.did
            if (authorDid in pendingUnfollows) return
            val currentShadow = profileShadowManager.shadow(authorDid)?.followingUri
            if (currentShadow is ShadowUri.Pending || author.followingUri == "pending") {
                return
            }
            val (wasFollowing, followUri) =
                when (currentShadow) {
                    is ShadowUri.Set -> true to currentShadow.uri
                    ShadowUri.Cleared -> false to null
                    null -> author.isFollowedByViewer to author.followingUri
                    is ShadowUri.Pending -> true to "pending"
                }

            if (wasFollowing) {
                if (followUri != null) {
                    pendingUnfollows.add(authorDid)
                    profileShadowManager.update(authorDid) { it.copy(followingUri = ShadowUri.Cleared) }
                    viewModelScope.launch {
                        try {
                            val result = profileRepository.unfollowUser(followUri)
                            if (result.isFailure) {
                                val err = result.exceptionOrNull()
                                Timber.e(err, "Failed to unfollow user $authorDid")
                                profileShadowManager.update(authorDid) { it.copy(followingUri = ShadowUri.Set(followUri)) }
                                reportFollowError(err, isFollow = false)
                            }
                        } finally {
                            pendingUnfollows.remove(authorDid)
                        }
                    }
                }
            } else {
                profileShadowManager.update(authorDid) { it.copy(followingUri = ShadowUri.Pending) }
                viewModelScope.launch {
                    profileRepository
                        .followUser(authorDid)
                        .onSuccess { newUri ->
                            profileShadowManager.update(authorDid) { it.copy(followingUri = ShadowUri.Set(newUri)) }
                        }.onFailure { err ->
                            Timber.e(err, "Failed to follow user $authorDid")
                            profileShadowManager.update(authorDid) { it.copy(followingUri = ShadowUri.Cleared) }
                            reportFollowError(err, isFollow = true)
                        }
                }
            }
        }

        private fun reportFollowError(
            throwable: Throwable?,
            isFollow: Boolean,
        ) {
            val mapped =
                UiErrorMapper.map(
                    throwable = throwable,
                    fallbackTitle = if (isFollow) "Couldn't follow user" else "Couldn't unfollow user",
                    fallbackMessage =
                        if (isFollow) {
                            "We couldn't follow this user right now. Please try again."
                        } else {
                            "We couldn't unfollow this user right now. Please try again."
                        },
                )
            val activeFilter = currentFilter.value
            tabStates.update { current ->
                val tab = current[activeFilter] ?: TabState()
                current + (
                    activeFilter to
                        tab.copy(
                            error = mapped.message,
                            errorTitle = mapped.title,
                        )
                )
            }
        }

        private fun updatePostInState(
            postUri: String,
            update: (FeedPost) -> FeedPost,
        ) {
            tabStates.update { currentMap ->
                currentMap.mapValues { (_, tabState) ->
                    val updatedItems =
                        tabState.items.map { item ->
                            val sp = item.subjectPost
                            if (sp != null && sp.uri == postUri) {
                                item.copy(subjectPost = update(sp))
                            } else {
                                item
                            }
                        }
                    tabState.copy(items = updatedItems)
                }
            }
        }
    }
