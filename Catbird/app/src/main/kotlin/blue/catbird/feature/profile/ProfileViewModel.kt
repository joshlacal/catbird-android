package blue.catbird.feature.profile

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.LabelPreference
import blue.catbird.data.repository.ActivitySubscriptionRepository
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.data.repository.LabelerRepository
import blue.catbird.data.repository.ListRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.error.UiError
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.ActivitySubscription
import blue.catbird.domain.model.AppList
import blue.catbird.domain.model.FeedGenerator
import blue.catbird.domain.model.FeedPage
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.LabelerDetails
import blue.catbird.domain.model.ListPurpose
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.domain.model.ProfileView
import blue.catbird.domain.model.ResolvedLiveStatus
import blue.catbird.domain.model.StarterPackView
import blue.catbird.domain.model.adjustDisplayCount
import blue.catbird.mls.MLSBlockCoordinator
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.feed.ProfileShadowManager
import blue.catbird.services.feed.ShadowUri
import blue.catbird.services.interactions.PostInteractionService
import blue.catbird.services.live.LiveStatusResolver
import blue.catbird.services.moderation.ModerationDecision
import blue.catbird.services.moderation.ModerationEngine
import blue.catbird.services.moderation.ModerationSubjectProfile
import blue.catbird.services.moderation.ViewerRelation
import blue.catbird.services.notifications.AutomatedFunnelLabelPolicy
import blue.catbird.util.combine
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

enum class ProfileTab(
    val label: String,
    val filter: String?,
) {
    LABELS("Labels", null),
    POSTS("Posts", "posts_and_author_threads"),
    REPLIES("Replies", "posts_with_replies"),
    MEDIA("Media", "posts_with_media"),
    VIDEOS("Videos", "posts_with_video"),
    LIKES("Likes", null),
    FEEDS("Feeds", null),
    STARTER_PACKS("Starter Packs", null),
    LISTS("Lists", null),
}

fun profileTabs(
    p: ProfileDetailed,
    isMe: Boolean,
    hasSession: Boolean,
): List<ProfileTab> =
    buildList {
        val labeler = p.associated.isLabeler
        if (labeler) add(ProfileTab.LABELS)
        if (labeler && hasSession && (isMe || listOnlyCount(p) > 0)) add(ProfileTab.LISTS)
        add(ProfileTab.POSTS)
        if (hasSession) add(ProfileTab.REPLIES)
        if (!labeler) {
            add(ProfileTab.MEDIA)
            add(ProfileTab.VIDEOS)
        }
        if (isMe) add(ProfileTab.LIKES)
        if (isMe || p.associated.feedgensCount > 0) add(ProfileTab.FEEDS)
        if (isMe || p.associated.starterPacksCount > 0) add(ProfileTab.STARTER_PACKS)
        if (!labeler && hasSession && (isMe || listOnlyCount(p) > 0)) add(ProfileTab.LISTS)
    }

private fun listOnlyCount(p: ProfileDetailed) = (p.associated.listsCount - p.associated.starterPacksCount).coerceAtLeast(0)

sealed interface ProfileEvent {
    data class Toast(
        val message: String,
    ) : ProfileEvent

    data class Error(
        val message: String,
    ) : ProfileEvent

    data class NavigateToChat(
        val convoId: String,
    ) : ProfileEvent
}

/**
 * Whether the viewer may subscribe to this account's activity, mirroring the official app:
 * `followers` (or unset) needs the viewer to follow; `mutuals` needs a mutual follow; `none` never.
 */
fun canSubscribeToActivity(
    p: ProfileDetailed,
    isMe: Boolean,
    hasSession: Boolean,
): Boolean {
    val blocked = p.isBlocked || p.viewer.blockedBy
    if (isMe || !hasSession || blocked) return false
    return when (p.associated.allowSubscriptions) {
        null, "followers" -> p.isFollowing
        "mutuals" -> p.isFollowing && p.isFollowedBy
        else -> false
    }
}

data class ProfileUiState(
    val profile: ProfileDetailed? = null,
    val isOwnProfile: Boolean = false,
    val hasSession: Boolean = false,
    val selectedTab: ProfileTab = ProfileTab.POSTS,
    val visibleTabs: List<ProfileTab> = listOf(ProfileTab.POSTS),
    val posts: Map<ProfileTab, List<FeedPost>> = emptyMap(),
    val feeds: List<FeedGenerator> = emptyList(),
    val lists: List<AppList> = emptyList(),
    val starterPacks: List<StarterPackView> = emptyList(),
    val labelerDetails: LabelerDetails? = null,
    val labelerError: UiError? = null,
    val labelPrefs: Map<String, LabelPreference> = emptyMap(),
    val isLabelerSubscribed: Boolean = false,
    val canSubscribeToActivity: Boolean = false,
    val labelerLikedByViewer: Boolean = false,
    val labelerLikeCount: Int = 0,
    val suggestedFollows: List<ProfileView> = emptyList(),
    val showSuggestedFollows: Boolean = false,
    val moderation: ModerationDecision = ModerationDecision(emptyList(), false),
    val showAutomatedFunnelCallout: Boolean = false,
    val liveStatus: ResolvedLiveStatus = ResolvedLiveStatus.NOT_LIVE,
    val hideBadgesPref: Boolean = false,
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isStartingChat: Boolean = false,
    val tabLoadStates: Map<ProfileTab, Boolean> = emptyMap(),
    val tabHasMore: Map<ProfileTab, Boolean> = emptyMap(),
    val tabErrors: Map<ProfileTab, UiError> = emptyMap(),
    val error: String? = null,
    val errorTitle: String? = null,
    val isResolveError: Boolean = false,
) {
    val currentPosts: List<FeedPost>
        get() = posts[selectedTab] ?: emptyList()

    val isLoadingMore: Boolean
        get() = tabLoadStates[selectedTab] ?: false

    val currentTabError: UiError?
        get() = tabErrors[selectedTab]
}

@HiltViewModel
class ProfileViewModel
    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        private val profileRepository: ProfileRepository,
        private val labelerRepository: LabelerRepository,
        private val listRepository: ListRepository,
        private val preferencesRepository: PreferencesRepository,
        private val moderationEngine: ModerationEngine,
        private val postShadowManager: PostShadowManager,
        private val profileShadowManager: ProfileShadowManager,
        private val postInteractionService: PostInteractionService,
        private val sessionManager: SessionManager,
        private val liveStatusResolver: LiveStatusResolver,
        private val activitySubscriptionRepository: ActivitySubscriptionRepository,
        private val blueskyConversationRepository: BlueskyConversationRepository,
    ) : ViewModel() {
        /**
         * Field-injected so existing test call sites remain compatible while production
         * profile blocks always route through [MLSBlockCoordinator].
         */
        @Inject
        lateinit var blockCoordinator: MLSBlockCoordinator

        private val rawActorParam: String = savedStateHandle["did"] ?: ""
        private var resolvedDid: String = if (rawActorParam.startsWith("did:")) rawActorParam else ""

        private val rawProfile = MutableStateFlow<ProfileDetailed?>(null)
        private val rawPostsByTab = MutableStateFlow<Map<ProfileTab, List<FeedPost>>>(emptyMap())
        private val rawCursorsByTab = MutableStateFlow<Map<ProfileTab, String?>>(emptyMap())
        private val rawHasMoreByTab = MutableStateFlow<Map<ProfileTab, Boolean>>(emptyMap())
        private val rawLoadingByTab = MutableStateFlow<Map<ProfileTab, Boolean>>(emptyMap())
        private val rawErrorsByTab = MutableStateFlow<Map<ProfileTab, UiError>>(emptyMap())

        private val rawFeeds = MutableStateFlow<List<FeedGenerator>>(emptyList())
        private val rawLists = MutableStateFlow<List<AppList>>(emptyList())
        private val rawStarterPacks = MutableStateFlow<List<StarterPackView>>(emptyList())
        private val rawLabelerDetails = MutableStateFlow<LabelerDetails?>(null)
        private val rawLabelerError = MutableStateFlow<UiError?>(null)

        private val suggestedFollowsList = MutableStateFlow<List<ProfileView>>(emptyList())
        private val showSuggestedFollowsState = MutableStateFlow(false)
        private var hasSeenAllSuggestedFollows = false

        private val selectedTabState = MutableStateFlow(ProfileTab.POSTS)
        private val isLoadingProfile = MutableStateFlow(true)
        private val isRefreshingState = MutableStateFlow(false)
        private val isStartingChatState = MutableStateFlow(false)
        private val profileError = MutableStateFlow<String?>(null)
        private val profileErrorTitle = MutableStateFlow<String?>(null)
        private val isResolveErrorState = MutableStateFlow(false)

        private val _events = MutableSharedFlow<ProfileEvent>()
        val events: SharedFlow<ProfileEvent> = _events.asSharedFlow()

        private var profileJob: Job? = null
        private val tabJobs = mutableMapOf<ProfileTab, Job>()
        private var isLabelerLikeInFlight = false

        val myDid: String? get() = sessionManager.getSession()?.did

        // Merged profile with ProfileShadowManager
        private val mergedProfile: StateFlow<ProfileDetailed?> =
            combine(rawProfile, profileShadowManager.revision) { base, _ ->
                if (base == null) return@combine null
                val shadow = profileShadowManager.shadow(base.did) ?: return@combine base
                base.copy(
                    viewer =
                        base.viewer.copy(
                            following =
                                when (val f = shadow.followingUri) {
                                    null -> base.viewer.following
                                    is ShadowUri.Pending -> base.viewer.following ?: "pending"
                                    is ShadowUri.Set -> f.uri
                                    ShadowUri.Cleared -> null
                                },
                            muted = shadow.muted ?: base.viewer.muted,
                            blocking =
                                when (val b = shadow.blockingUri) {
                                    null -> base.viewer.blocking
                                    is ShadowUri.Pending -> base.viewer.blocking ?: "pending"
                                    is ShadowUri.Set -> b.uri
                                    ShadowUri.Cleared -> null
                                },
                        ),
                )
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

        private val secondaryStateRevision =
            combine(
                rawFeeds,
                rawLists,
                rawStarterPacks,
                combine(rawLabelerDetails, rawLabelerError) { _, _ -> Unit },
                rawLoadingByTab,
                rawHasMoreByTab,
                rawErrorsByTab,
                combine(suggestedFollowsList, showSuggestedFollowsState) { list, show -> list to show },
            ) { _, _, _, _, _, _, _, _ ->
                System.nanoTime()
            }

        // Combined UI State
        val uiState: StateFlow<ProfileUiState> =
            combine(
                mergedProfile,
                selectedTabState,
                rawPostsByTab,
                postShadowManager.revision,
                preferencesRepository.preferences,
                isLoadingProfile,
                isRefreshingState,
                profileError,
                combine(isResolveErrorState, isStartingChatState, secondaryStateRevision) { resolveErr, startingChat, _ ->
                    resolveErr to startingChat
                },
            ) { p, tab, rawPosts, _, prefs, loading, refreshing, err, (resolveErr, startingChat) ->
                val isMe = p != null && p.did == myDid
                val hasSession = myDid != null

                val visibleTabs = if (p != null) profileTabs(p, isMe, hasSession) else listOf(ProfileTab.POSTS)
                val currentSelectedTab = if (tab in visibleTabs) tab else visibleTabs.firstOrNull() ?: ProfileTab.POSTS

                val modSubject =
                    p?.let {
                        ModerationSubjectProfile(
                            did = it.did,
                            handle = it.handle,
                            displayName = it.displayName,
                            description = it.description,
                            labels = emptyList(),
                            viewer =
                                ViewerRelation(
                                    muted = it.viewer.muted,
                                    mutedByList = it.viewer.mutedByList,
                                    blocking = it.viewer.blocking,
                                    blockedBy = it.viewer.blockedBy,
                                    following = it.viewer.following,
                                ),
                        )
                    }
                val moderation =
                    modSubject?.let { moderationEngine.moderateProfile(it) }
                        ?: ModerationDecision(emptyList(), isMe)

                val liveStatus =
                    p?.status?.let {
                        liveStatusResolver.resolve(p.did, it, moderation)
                    } ?: ResolvedLiveStatus.NOT_LIVE

                val mergedPosts =
                    rawPosts.mapValues { (_, posts) ->
                        posts.mapNotNull { postShadowManager.mergeInto(it) }
                    }

                val isSubscribed = p?.let { prefs.moderationPrefs.labelers.contains(it.did) } ?: false
                val labelerPrefsMap = p?.let { prefs.moderationPrefs.labelersPrefs[it.did] } ?: emptyMap()
                val showAutomatedFunnelCallout =
                    AutomatedFunnelLabelPolicy.shouldShowProfileCallout(
                        profile = p,
                        viewerDid = myDid,
                        isOwnProfile = isMe,
                        moderationPrefs = prefs.moderationPrefs,
                    )

                ProfileUiState(
                    profile = p,
                    isOwnProfile = isMe,
                    hasSession = hasSession,
                    selectedTab = currentSelectedTab,
                    visibleTabs = visibleTabs,
                    posts = mergedPosts,
                    feeds = rawFeeds.value,
                    lists = rawLists.value,
                    starterPacks = rawStarterPacks.value,
                    labelerDetails = rawLabelerDetails.value,
                    labelerError = rawLabelerError.value,
                    labelPrefs = labelerPrefsMap,
                    isLabelerSubscribed = isSubscribed,
                    canSubscribeToActivity = p?.let { canSubscribeToActivity(it, isMe, hasSession) } ?: false,
                    labelerLikedByViewer = rawLabelerDetails.value?.likedByViewer != null,
                    labelerLikeCount = rawLabelerDetails.value?.likeCount ?: 0,
                    suggestedFollows = suggestedFollowsList.value,
                    showSuggestedFollows = showSuggestedFollowsState.value,
                    moderation = moderation,
                    showAutomatedFunnelCallout = showAutomatedFunnelCallout,
                    liveStatus = liveStatus,
                    hideBadgesPref = prefs.verificationHideBadges,
                    isLoading = loading,
                    isRefreshing = refreshing,
                    isStartingChat = startingChat,
                    tabLoadStates = rawLoadingByTab.value,
                    tabHasMore = rawHasMoreByTab.value,
                    tabErrors = rawErrorsByTab.value,
                    error = err,
                    errorTitle = profileErrorTitle.value,
                    isResolveError = resolveErr,
                )
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ProfileUiState())

        init {
            loadProfile()
        }

        fun loadProfile() {
            profileJob?.cancel()
            profileJob =
                viewModelScope.launch {
                    isLoadingProfile.value = true
                    profileError.value = null
                    profileErrorTitle.value = null
                    isResolveErrorState.value = false

                    // getProfile and getAuthorFeed both accept a handle or a DID as `actor`, so a handle
                    // route is fetched directly; resolveHandle only runs on failure to classify the error.
                    val actorToFetch =
                        if (resolvedDid.isNotBlank()) {
                            resolvedDid
                        } else if (rawActorParam == "me" || rawActorParam.isBlank()) {
                            val me = myDid
                            if (me != null) {
                                resolvedDid = me
                                me
                            } else {
                                isLoadingProfile.value = false
                                profileError.value = "Not signed in"
                                return@launch
                            }
                        } else {
                            rawActorParam
                        }

                    // Start the first POSTS page alongside the profile (one round trip instead of 2-3).
                    // Registered as the POSTS tab job, so a reload or tab reset cancels it like any tab load.
                    val speculativePosts = startPostsPrefetch(actorToFetch)

                    profileRepository
                        .getProfile(actorToFetch)
                        .onSuccess { p ->
                            resolvedDid = p.did
                            rawProfile.value = p
                            isLoadingProfile.value = false

                            val isMe = p.did == myDid
                            val hasSession = myDid != null
                            val initialTab = profileTabs(p, isMe, hasSession).firstOrNull() ?: ProfileTab.POSTS
                            selectedTabState.value = initialTab

                            if (initialTab == ProfileTab.POSTS && !p.associated.isLabeler) {
                                applyPostsPrefetch(speculativePosts)
                            } else {
                                cancelPostsPrefetch(speculativePosts)
                                if (p.associated.isLabeler && initialTab != ProfileTab.LABELS) {
                                    loadLabelerDetails(p.did)
                                }
                                loadTab(initialTab, reset = true)
                            }
                        }.onFailure { e ->
                            cancelPostsPrefetch(speculativePosts)
                            if (!isActive) return@launch // superseded by a reload; leave its state alone
                            isLoadingProfile.value = false
                            val isHandleRoute = resolvedDid.isBlank() && !rawActorParam.startsWith("did:")
                            if (isHandleRoute &&
                                profileRepository
                                    .resolveHandle(rawActorParam)
                                    .also { r ->
                                        r.onSuccess { resolvedDid = it }
                                    }.isFailure
                            ) {
                                isResolveErrorState.value = true
                                profileErrorTitle.value = "Account not found"
                                profileError.value = "Could not resolve handle: $rawActorParam"
                            } else {
                                Timber.e(e, "Failed to load profile for $actorToFetch")
                                isResolveErrorState.value = false
                                val mapped =
                                    UiErrorMapper.map(
                                        throwable = e,
                                        fallbackTitle = "Couldn't load profile",
                                        fallbackMessage = "We couldn't load this profile right now. Please try again.",
                                    )
                                profileErrorTitle.value = mapped.title
                                profileError.value = mapped.message
                            }
                        }
                }
        }

        fun refresh() {
            val actorToFetch = resolveRefreshActor()
            if (isRefreshingState.value || actorToFetch == null) return

            isRefreshingState.value = true
            viewModelScope.launch {
                try {
                    profileRepository
                        .getProfile(actorToFetch)
                        .onSuccess { p ->
                            resolvedDid = p.did
                            rawProfile.value = p
                            profileError.value = null
                            isResolveErrorState.value = false

                            val activeTab = selectedTabState.value
                            val labelerDeferred =
                                if (p.associated.isLabeler) {
                                    async { fetchLabelerDetails(p.did) }
                                } else {
                                    null
                                }
                            if (activeTab != ProfileTab.LABELS) {
                                loadTab(activeTab, reset = true)
                                tabJobs[activeTab]?.join()
                            }
                            labelerDeferred?.await()
                        }.onFailure { e ->
                            Timber.e(e, "Failed to refresh profile")
                            val mapped =
                                UiErrorMapper.map(
                                    throwable = e,
                                    fallbackTitle = "Couldn't refresh profile",
                                    fallbackMessage = "We couldn't refresh this profile right now. Please try again.",
                                )
                            _events.emit(ProfileEvent.Error(mapped.message))
                        }
                } finally {
                    isRefreshingState.value = false
                }
            }
        }

        private fun resolveRefreshActor(): String? {
            val candidate =
                resolvedDid.ifBlank {
                    rawProfile.value?.did
                        ?: if (rawActorParam == "me" || rawActorParam.isBlank()) {
                            myDid
                        } else {
                            rawActorParam
                        }
                }
            return candidate?.takeIf { it.isNotBlank() }
        }

        private fun startPostsPrefetch(actor: String): Deferred<Result<FeedPage>> {
            tabJobs[ProfileTab.POSTS]?.cancel()
            rawLoadingByTab.update { it + (ProfileTab.POSTS to true) }
            rawErrorsByTab.update { it - ProfileTab.POSTS }
            val deferred =
                viewModelScope.async {
                    profileRepository.getAuthorFeed(actor, ProfileTab.POSTS.filter, null, includePins = true)
                }
            tabJobs[ProfileTab.POSTS] = deferred
            return deferred
        }

        private suspend fun applyPostsPrefetch(deferred: Deferred<Result<FeedPage>>) {
            // Throws CancellationException if a reload/tab reset superseded it: the stale page is dropped.
            val result = deferred.await()
            if (tabJobs[ProfileTab.POSTS] !== deferred) return
            result
                .onSuccess { page ->
                    rawPostsByTab.update { it + (ProfileTab.POSTS to page.posts) }
                    rawCursorsByTab.update { it + (ProfileTab.POSTS to page.cursor) }
                    rawHasMoreByTab.update { it + (ProfileTab.POSTS to page.hasMore) }
                    rawErrorsByTab.update { it - ProfileTab.POSTS }
                    rawLoadingByTab.update { it + (ProfileTab.POSTS to false) }
                }.onFailure { e ->
                    Timber.e(e, "Failed to prefetch posts tab")
                    rawErrorsByTab.update { it + (ProfileTab.POSTS to mapTabError(ProfileTab.POSTS, e)) }
                    rawLoadingByTab.update { it + (ProfileTab.POSTS to false) }
                }
        }

        private fun cancelPostsPrefetch(deferred: Deferred<Result<FeedPage>>) {
            deferred.cancel()
            if (tabJobs[ProfileTab.POSTS] === deferred) {
                tabJobs.remove(ProfileTab.POSTS)
                rawLoadingByTab.update { it + (ProfileTab.POSTS to false) }
            }
        }

        fun selectTab(tab: ProfileTab) {
            if (tab == selectedTabState.value) return
            selectedTabState.value = tab
            val tabHasData =
                when (tab) {
                    ProfileTab.LABELS -> rawLabelerDetails.value != null
                    ProfileTab.FEEDS -> rawFeeds.value.isNotEmpty()
                    ProfileTab.LISTS -> rawLists.value.isNotEmpty()
                    ProfileTab.STARTER_PACKS -> rawStarterPacks.value.isNotEmpty()
                    else -> rawPostsByTab.value[tab]?.isNotEmpty() == true
                }
            if (!tabHasData) {
                loadTab(tab, reset = true)
            }
        }

        fun loadMore() {
            val tab = selectedTabState.value
            val isLoading = rawLoadingByTab.value[tab] == true
            val hasMore = rawHasMoreByTab.value[tab] == true
            if (isLoading || !hasMore) return
            loadTab(tab, reset = false)
        }

        fun retryTab(tab: ProfileTab) {
            loadTab(tab, reset = true)
        }

        private fun mapTabError(
            tab: ProfileTab,
            throwable: Throwable,
        ): UiError {
            val fallbackTitle =
                when (tab) {
                    ProfileTab.POSTS -> "Couldn't load posts"
                    ProfileTab.REPLIES -> "Couldn't load replies"
                    ProfileTab.MEDIA -> "Couldn't load media"
                    ProfileTab.VIDEOS -> "Couldn't load videos"
                    ProfileTab.LIKES -> "Couldn't load likes"
                    ProfileTab.FEEDS -> "Couldn't load feeds"
                    ProfileTab.STARTER_PACKS -> "Couldn't load starter packs"
                    ProfileTab.LISTS -> "Couldn't load lists"
                    ProfileTab.LABELS -> "Couldn't load labels"
                }
            return UiErrorMapper.map(throwable = throwable, fallbackTitle = fallbackTitle)
        }

        private fun loadTab(
            tab: ProfileTab,
            reset: Boolean,
        ) {
            val did = resolvedDid.ifBlank { rawProfile.value?.did ?: return }
            val job = tabJobs[tab]
            if (reset) {
                job?.cancel()
            } else if (job?.isActive == true) {
                return
            }

            tabJobs[tab] =
                viewModelScope.launch {
                    rawLoadingByTab.update { it + (tab to true) }
                    rawErrorsByTab.update { it - tab }

                    when (tab) {
                        ProfileTab.POSTS, ProfileTab.REPLIES, ProfileTab.MEDIA, ProfileTab.VIDEOS -> {
                            val cursor = if (reset) null else rawCursorsByTab.value[tab]
                            val includePins = tab == ProfileTab.POSTS && cursor == null
                            profileRepository
                                .getAuthorFeed(did, tab.filter, cursor, includePins = includePins)
                                .onSuccess { page ->
                                    val current = if (reset) emptyList() else rawPostsByTab.value[tab].orEmpty()
                                    rawPostsByTab.update { it + (tab to current + page.posts) }
                                    rawCursorsByTab.update { it + (tab to page.cursor) }
                                    rawHasMoreByTab.update { it + (tab to page.hasMore) }
                                    rawErrorsByTab.update { it - tab }
                                    rawLoadingByTab.update { it + (tab to false) }
                                }.onFailure { e ->
                                    Timber.e(e, "Failed to load profile tab $tab")
                                    rawErrorsByTab.update { it + (tab to mapTabError(tab, e)) }
                                    rawLoadingByTab.update { it + (tab to false) }
                                }
                        }
                        ProfileTab.LIKES -> {
                            val cursor = if (reset) null else rawCursorsByTab.value[tab]
                            val isMe = did == myDid
                            profileRepository
                                .getActorLikes(did, cursor, isMe)
                                .onSuccess { page ->
                                    val current = if (reset) emptyList() else rawPostsByTab.value[tab].orEmpty()
                                    rawPostsByTab.update { it + (tab to current + page.posts) }
                                    rawCursorsByTab.update { it + (tab to page.cursor) }
                                    rawHasMoreByTab.update { it + (tab to page.hasMore) }
                                    rawErrorsByTab.update { it - tab }
                                    rawLoadingByTab.update { it + (tab to false) }
                                }.onFailure { e ->
                                    Timber.e(e, "Failed to load profile likes tab")
                                    rawErrorsByTab.update { it + (tab to mapTabError(tab, e)) }
                                    rawLoadingByTab.update { it + (tab to false) }
                                }
                        }
                        ProfileTab.FEEDS -> {
                            val cursor = if (reset) null else rawCursorsByTab.value[tab]
                            profileRepository
                                .getActorFeeds(did, cursor)
                                .onSuccess { results ->
                                    val current = if (reset) emptyList() else rawFeeds.value
                                    rawFeeds.value = current + results.items
                                    rawCursorsByTab.update { it + (tab to results.cursor) }
                                    rawHasMoreByTab.update { it + (tab to results.hasMore) }
                                    rawErrorsByTab.update { it - tab }
                                    rawLoadingByTab.update { it + (tab to false) }
                                }.onFailure { e ->
                                    Timber.e(e, "Failed to load profile feeds tab")
                                    rawErrorsByTab.update { it + (tab to mapTabError(tab, e)) }
                                    rawLoadingByTab.update { it + (tab to false) }
                                }
                        }
                        ProfileTab.STARTER_PACKS -> {
                            val cursor = if (reset) null else rawCursorsByTab.value[tab]
                            profileRepository
                                .getActorStarterPacks(did, cursor)
                                .onSuccess { page ->
                                    val current = if (reset) emptyList() else rawStarterPacks.value
                                    rawStarterPacks.value = current + page.packs
                                    rawCursorsByTab.update { it + (tab to page.cursor) }
                                    rawHasMoreByTab.update { it + (tab to page.hasMore) }
                                    rawErrorsByTab.update { it - tab }
                                    rawLoadingByTab.update { it + (tab to false) }
                                }.onFailure { e ->
                                    Timber.e(e, "Failed to load profile starter packs tab")
                                    rawErrorsByTab.update { it + (tab to mapTabError(tab, e)) }
                                    rawLoadingByTab.update { it + (tab to false) }
                                }
                        }
                        ProfileTab.LISTS -> {
                            val cursor = if (reset) null else rawCursorsByTab.value[tab]
                            listRepository
                                .getUserLists(did, cursor)
                                .onSuccess { page ->
                                    val filtered = page.lists.filter { it.purpose != ListPurpose.REFERENCE_LIST }
                                    val current = if (reset) emptyList() else rawLists.value
                                    rawLists.value = current + filtered
                                    rawCursorsByTab.update { it + (tab to page.cursor) }
                                    rawHasMoreByTab.update { it + (tab to page.hasMore) }
                                    rawErrorsByTab.update { it - tab }
                                    rawLoadingByTab.update { it + (tab to false) }
                                }.onFailure { e ->
                                    Timber.e(e, "Failed to load profile lists tab")
                                    rawErrorsByTab.update { it + (tab to mapTabError(tab, e)) }
                                    rawLoadingByTab.update { it + (tab to false) }
                                }
                        }
                        ProfileTab.LABELS -> {
                            loadLabelerDetails(did)
                        }
                    }
                }
        }

        fun retryLoadLabeler() {
            val did = uiState.value.profile?.did ?: return
            loadLabelerDetails(did)
        }

        private fun loadLabelerDetails(did: String) {
            rawLoadingByTab.update { it + (ProfileTab.LABELS to true) }
            rawLabelerError.value = null
            rawErrorsByTab.update { it - ProfileTab.LABELS }
            viewModelScope.launch {
                fetchLabelerDetails(did)
            }
        }

        private suspend fun fetchLabelerDetails(did: String) {
            labelerRepository
                .getLabelerDetails(did)
                .onSuccess { details ->
                    rawLabelerDetails.value = details
                    rawLabelerError.value = null
                    rawErrorsByTab.update { it - ProfileTab.LABELS }
                    rawLoadingByTab.update { it + (ProfileTab.LABELS to false) }
                }.onFailure { e ->
                    Timber.e(e, "Failed to load labeler details")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = e,
                            fallbackTitle = "Couldn't load labels",
                            fallbackMessage = "There was a problem communicating with the labeling service.",
                        )
                    rawLabelerError.value = mapped
                    rawErrorsByTab.update { it + (ProfileTab.LABELS to mapped) }
                    rawLoadingByTab.update { it + (ProfileTab.LABELS to false) }
                }
        }

        fun toggleFollow() {
            val p = uiState.value.profile ?: return
            val wasFollowing = p.viewer.following != null
            val followUri = p.viewer.following
            val profileDid = p.did

            if (wasFollowing) {
                profileShadowManager.update(profileDid) { it.copy(followingUri = ShadowUri.Cleared) }
                viewModelScope.launch {
                    if (followUri != null && followUri != "pending") {
                        profileRepository
                            .unfollowUser(followUri)
                            .onSuccess {
                                _events.emit(ProfileEvent.Toast("No longer following @${p.handle}"))
                            }.onFailure {
                                profileShadowManager.update(profileDid) { it.copy(followingUri = ShadowUri.Set(followUri)) }
                                _events.emit(ProfileEvent.Error("Couldn't unfollow @${p.handle}"))
                            }
                    }
                }
            } else {
                profileShadowManager.update(profileDid) { it.copy(followingUri = ShadowUri.Pending) }
                viewModelScope.launch {
                    profileRepository
                        .followUser(profileDid)
                        .onSuccess { newUri ->
                            profileShadowManager.update(profileDid) { it.copy(followingUri = ShadowUri.Set(newUri)) }
                            _events.emit(ProfileEvent.Toast("Following @${p.handle}"))
                            loadSuggestedFollows(profileDid)
                        }.onFailure {
                            profileShadowManager.update(profileDid) { it.copy(followingUri = ShadowUri.Cleared) }
                            _events.emit(ProfileEvent.Error("Couldn't follow @${p.handle}"))
                        }
                }
            }
        }

        private fun loadSuggestedFollows(actorDid: String) {
            if (hasSeenAllSuggestedFollows) return
            viewModelScope.launch {
                profileRepository
                    .getSuggestedFollows(actorDid)
                    .onSuccess { suggestions ->
                        if (suggestions.isNotEmpty()) {
                            suggestedFollowsList.value = suggestions
                            showSuggestedFollowsState.value = true
                        }
                    }
            }
        }

        fun dismissSuggestedFollows() {
            showSuggestedFollowsState.value = false
            hasSeenAllSuggestedFollows = true
        }

        fun toggleSuggestedFollow(target: ProfileView) {
            val wasFollowing = target.isFollowing
            val prevFollowUri = target.followUri
            val targetDid = target.did

            if (wasFollowing) {
                suggestedFollowsList.update { list ->
                    list.map { if (it.did == targetDid) it.copy(isFollowing = false, followUri = null) else it }
                }
                profileShadowManager.update(targetDid) { it.copy(followingUri = ShadowUri.Cleared) }
                viewModelScope.launch {
                    if (prevFollowUri != null && prevFollowUri != "pending") {
                        profileRepository
                            .unfollowUser(prevFollowUri)
                            .onFailure {
                                suggestedFollowsList.update { list ->
                                    list.map { if (it.did == targetDid) it.copy(isFollowing = true, followUri = prevFollowUri) else it }
                                }
                                profileShadowManager.update(targetDid) { it.copy(followingUri = ShadowUri.Set(prevFollowUri)) }
                                _events.emit(ProfileEvent.Error("Couldn't unfollow @${target.handle}"))
                            }
                    }
                }
            } else {
                suggestedFollowsList.update { list ->
                    list.map { if (it.did == targetDid) it.copy(isFollowing = true, followUri = "pending") else it }
                }
                profileShadowManager.update(targetDid) { it.copy(followingUri = ShadowUri.Pending) }
                viewModelScope.launch {
                    profileRepository
                        .followUser(targetDid)
                        .onSuccess { newUri ->
                            suggestedFollowsList.update { list ->
                                list.map { if (it.did == targetDid) it.copy(isFollowing = true, followUri = newUri) else it }
                            }
                            profileShadowManager.update(targetDid) { it.copy(followingUri = ShadowUri.Set(newUri)) }
                            _events.emit(ProfileEvent.Toast("Following @${target.handle}"))
                        }.onFailure {
                            suggestedFollowsList.update { list ->
                                list.map { if (it.did == targetDid) it.copy(isFollowing = false, followUri = null) else it }
                            }
                            profileShadowManager.update(targetDid) { it.copy(followingUri = ShadowUri.Cleared) }
                            _events.emit(ProfileEvent.Error("Couldn't follow @${target.handle}"))
                        }
                }
            }
        }

        fun toggleLabelerLike() {
            val current = rawLabelerDetails.value
            val canToggle =
                myDid != null &&
                    current != null &&
                    !isLabelerLikeInFlight &&
                    current.likedByViewer != PENDING_LABELER_LIKE_URI
            if (!canToggle) return

            val previousLikeUri = current.likedByViewer
            val wasLiked = previousLikeUri != null
            if (!wasLiked && (current.uri.isBlank() || current.cid.isBlank())) return

            isLabelerLikeInFlight = true
            updateLabelerDetails(current.did) { details ->
                details.copy(
                    likedByViewer = if (wasLiked) null else PENDING_LABELER_LIKE_URI,
                    likeCount =
                        if (wasLiked) {
                            (details.likeCount - 1).coerceAtLeast(0)
                        } else {
                            details.likeCount.adjustDisplayCount(1)
                        },
                )
            }

            viewModelScope.launch {
                try {
                    if (previousLikeUri != null) {
                        persistLabelerUnlike(current, previousLikeUri)
                    } else {
                        persistLabelerLike(current)
                    }
                } finally {
                    isLabelerLikeInFlight = false
                }
            }
        }

        private suspend fun persistLabelerLike(previous: LabelerDetails) {
            labelerRepository
                .likeLabeler(previous.uri, previous.cid)
                .onSuccess { newLikeUri ->
                    updateLabelerDetails(previous.did) { it.copy(likedByViewer = newLikeUri) }
                }.onFailure {
                    updateLabelerDetails(previous.did) {
                        it.copy(likedByViewer = previous.likedByViewer, likeCount = previous.likeCount)
                    }
                    _events.emit(ProfileEvent.Error("Couldn't like labeler"))
                }
        }

        private suspend fun persistLabelerUnlike(
            previous: LabelerDetails,
            likeUri: String,
        ) {
            labelerRepository
                .unlikeLabeler(likeUri)
                .onFailure {
                    updateLabelerDetails(previous.did) {
                        it.copy(likedByViewer = previous.likedByViewer, likeCount = previous.likeCount)
                    }
                    _events.emit(ProfileEvent.Error("Couldn't unlike labeler"))
                }
        }

        private fun updateLabelerDetails(
            did: String,
            transform: (LabelerDetails) -> LabelerDetails,
        ) {
            rawLabelerDetails.update { details ->
                if (details == null || details.did != did) details else transform(details)
            }
        }

        /** Saves post/reply activity notifications for this profile; optimistic with rollback. */
        fun setActivitySubscription(sub: ActivitySubscription) {
            val p = uiState.value.profile ?: return
            val previous = p.viewer.activitySubscription

            fun apply(value: ActivitySubscription?) {
                rawProfile.update { current ->
                    if (current?.did != p.did) {
                        current
                    } else {
                        current.copy(viewer = current.viewer.copy(activitySubscription = value))
                    }
                }
            }
            apply(sub)
            viewModelScope.launch {
                activitySubscriptionRepository
                    .setSubscription(p.did, sub)
                    .onSuccess { saved ->
                        apply(saved)
                        val message =
                            if (saved.post || saved.reply) {
                                "You'll be notified about activity from @${p.handle}"
                            } else {
                                "Activity notifications turned off for @${p.handle}"
                            }
                        _events.emit(ProfileEvent.Toast(message))
                    }.onFailure {
                        apply(previous)
                        _events.emit(ProfileEvent.Error("Couldn't update notifications for @${p.handle}"))
                    }
            }
        }

        fun toggleMute() {
            val p = uiState.value.profile ?: return
            val wasMuted = p.viewer.muted
            val profileDid = p.did

            profileShadowManager.update(profileDid) { it.copy(muted = !wasMuted) }
            viewModelScope.launch {
                if (wasMuted) {
                    profileRepository
                        .unmuteUser(profileDid)
                        .onSuccess { _events.emit(ProfileEvent.Toast("Account unmuted")) }
                        .onFailure {
                            profileShadowManager.update(profileDid) { it.copy(muted = true) }
                            _events.emit(ProfileEvent.Error("Failed to unmute account"))
                        }
                } else {
                    profileRepository
                        .muteUser(profileDid)
                        .onSuccess { _events.emit(ProfileEvent.Toast("Account muted")) }
                        .onFailure {
                            profileShadowManager.update(profileDid) { it.copy(muted = false) }
                            _events.emit(ProfileEvent.Error("Failed to mute account"))
                        }
                }
            }
        }

        fun toggleBlock() {
            val p = uiState.value.profile ?: return
            val wasBlocked = p.viewer.blocking != null
            val blockUri = p.viewer.blocking
            val profileDid = p.did

            if (wasBlocked) {
                profileShadowManager.update(profileDid) { it.copy(blockingUri = ShadowUri.Cleared) }
                viewModelScope.launch {
                    if (blockUri != null && blockUri != "pending") {
                        profileRepository
                            .unblockUser(blockUri)
                            .onSuccess { _events.emit(ProfileEvent.Toast("Account unblocked")) }
                            .onFailure {
                                profileShadowManager.update(profileDid) { it.copy(blockingUri = ShadowUri.Set(blockUri)) }
                                _events.emit(ProfileEvent.Error("Failed to unblock account"))
                            }
                    }
                }
            } else {
                profileShadowManager.update(profileDid) { it.copy(blockingUri = ShadowUri.Pending) }
                viewModelScope.launch {
                    if (this@ProfileViewModel::blockCoordinator.isInitialized) {
                        runCatching {
                            val outcome = blockCoordinator.block(profileDid)
                            val blockUri =
                                profileRepository
                                    .getProfile(profileDid)
                                    .getOrNull()
                                    ?.viewer
                                    ?.blocking ?: "blocked"
                            profileShadowManager.update(profileDid) { it.copy(blockingUri = ShadowUri.Set(blockUri)) }
                            outcome
                        }.onSuccess { outcome ->
                            if (outcome.hasPendingOrFailedLeaves) {
                                _events.emit(ProfileEvent.Error(outcome.summaryMessage()))
                            } else {
                                _events.emit(ProfileEvent.Toast(outcome.summaryMessage()))
                            }
                        }.onFailure {
                            profileShadowManager.update(profileDid) { it.copy(blockingUri = ShadowUri.Cleared) }
                            _events.emit(ProfileEvent.Error("Failed to block account"))
                        }
                    } else {
                        profileRepository
                            .blockUser(profileDid)
                            .onSuccess { newUri ->
                                profileShadowManager.update(profileDid) { it.copy(blockingUri = ShadowUri.Set(newUri)) }
                                _events.emit(ProfileEvent.Toast("Account blocked"))
                            }.onFailure {
                                profileShadowManager.update(profileDid) { it.copy(blockingUri = ShadowUri.Cleared) }
                                _events.emit(ProfileEvent.Error("Failed to block account"))
                            }
                    }
                }
            }
        }

        fun muteReposts(mute: Boolean) {
            val p = uiState.value.profile ?: return
            viewModelScope.launch {
                if (mute) {
                    profileRepository
                        .muteUser(p.did, onlyReposts = true)
                        .onSuccess {
                            _events.emit(ProfileEvent.Toast("Reposts hidden in feeds"))
                            loadProfile()
                        }
                } else {
                    profileRepository
                        .unmuteUser(p.did)
                        .onSuccess {
                            _events.emit(ProfileEvent.Toast("Reposts shown in feeds"))
                            loadProfile()
                        }
                }
            }
        }

        fun togglePin(post: FeedPost) {
            val currentPinnedUri = uiState.value.profile?.pinnedPostUri
            val isTargetPinned = post.isPinned || post.uri == currentPinnedUri

            postShadowManager.update(post.uri) { it.copy(pinned = !isTargetPinned) }
            if (!isTargetPinned && currentPinnedUri != null && currentPinnedUri != post.uri) {
                postShadowManager.update(currentPinnedUri) { it.copy(pinned = false) }
            }

            viewModelScope.launch {
                val uriToPin = if (!isTargetPinned) post.uri else null
                val cidToPin = if (!isTargetPinned) post.cid else null
                profileRepository
                    .setPinnedPost(uriToPin, cidToPin)
                    .onSuccess {
                        _events.emit(ProfileEvent.Toast(if (!isTargetPinned) "Post pinned" else "Post unpinned"))
                        loadTab(ProfileTab.POSTS, reset = true)
                        loadProfile()
                    }.onFailure {
                        postShadowManager.update(post.uri) { s -> s.copy(pinned = isTargetPinned) }
                        if (currentPinnedUri != null) {
                            postShadowManager.update(currentPinnedUri) { s -> s.copy(pinned = true) }
                        }
                        _events.emit(ProfileEvent.Error("Couldn't update pinned post"))
                    }
            }
        }

        fun toggleLabelerSubscribe() {
            val p = uiState.value.profile ?: return
            val isSubscribed = uiState.value.isLabelerSubscribed

            viewModelScope.launch {
                if (isSubscribed) {
                    preferencesRepository
                        .removeLabeler(p.did)
                        .onSuccess { _events.emit(ProfileEvent.Toast("Unsubscribed from labeler")) }
                } else {
                    preferencesRepository
                        .addLabeler(p.did)
                        .onSuccess { _events.emit(ProfileEvent.Toast("Subscribed to labeler")) }
                        .onFailure { e ->
                            Timber.e(e, "Failed to subscribe to labeler")
                            _events.emit(
                                ProfileEvent.Error(
                                    UiErrorMapper
                                        .map(
                                            throwable = e,
                                            fallbackMessage =
                                                "Couldn't subscribe to this labeler. " +
                                                    "You may have reached the maximum of 20 labelers.",
                                        ).message,
                                ),
                            )
                        }
                }
            }
        }

        fun setLabelPreference(
            label: String,
            pref: LabelPreference,
        ) {
            val p = uiState.value.profile ?: return
            viewModelScope.launch {
                preferencesRepository.setContentLabelPref(label, pref, labelerDid = p.did)
            }
        }

        fun onLike(post: FeedPost) {
            viewModelScope.launch {
                postInteractionService.toggleLike(post)
            }
        }

        fun onRepost(post: FeedPost) {
            viewModelScope.launch {
                postInteractionService.toggleRepost(post)
            }
        }

        fun onBookmark(post: FeedPost) {
            viewModelScope.launch {
                postInteractionService.toggleBookmark(post)
            }
        }

        fun openDirectMessage() {
            val targetDid = uiState.value.profile?.did ?: resolvedDid.takeIf { it.isNotBlank() } ?: return
            val canStart = myDid != null && targetDid != myDid && !isStartingChatState.value
            if (!canStart) return

            isStartingChatState.value = true
            viewModelScope.launch {
                try {
                    blueskyConversationRepository.getConvoAvailability(listOf(targetDid)).fold(
                        onSuccess = { availability ->
                            val existingId = availability.existingConvo?.id
                            if (existingId != null) {
                                _events.emit(ProfileEvent.NavigateToChat(existingId))
                            } else if (availability.canChat) {
                                blueskyConversationRepository.getOrCreateConversation(listOf(targetDid)).fold(
                                    onSuccess = { convo ->
                                        _events.emit(ProfileEvent.NavigateToChat(convo.id))
                                    },
                                    onFailure = { err ->
                                        Timber.e(err, "Failed to create conversation with $targetDid")
                                        _events.emit(
                                            ProfileEvent.Error("Couldn't start the chat. Check your connection and try again."),
                                        )
                                    },
                                )
                            } else {
                                _events.emit(ProfileEvent.Error("This account can't receive your messages"))
                            }
                        },
                        onFailure = { err ->
                            Timber.e(err, "Failed to check DM availability for $targetDid")
                            _events.emit(
                                ProfileEvent.Error(
                                    "Couldn't check whether this person can receive messages. Check your connection and try again.",
                                ),
                            )
                        },
                    )
                } finally {
                    isStartingChatState.value = false
                }
            }
        }

        private companion object {
            private const val PENDING_LABELER_LIKE_URI = "pending"
        }
    }
