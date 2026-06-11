package blue.catbird.ui.profile

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.KeyPackageRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.services.mls.MLSDeviceManager
import blue.catbird.petrel.client.ATProtoClient
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import timber.log.Timber
import java.util.Date
import javax.inject.Inject

/**
 * ViewModel for the full profile screen.
 *
 * Handles profile loading for both own-profile and other-user profiles,
 * follow/unfollow/mute/block actions (with optimistic updates), author
 * feed pagination per tab, and MLS device/key-package info for own profile.
 */
@HiltViewModel
class ProfileViewModel @Inject constructor(
    private val profileRepository: ProfileRepository,
    private val sessionManager: SessionManager,
    private val atProtoClient: ATProtoClient,
    private val deviceManager: MLSDeviceManager,
    private val keyPackageRepository: KeyPackageRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    companion object {
        private const val TAG = "ProfileViewModel"
    }

  private val _uiState = MutableStateFlow<ProfileUiState>(ProfileUiState.Loading)
  val uiState: StateFlow<ProfileUiState> = _uiState.asStateFlow()

  // DID for the profile being viewed. Null = own profile.
  private var targetDid: String? = null
  private var didInitialized = false
  private val myDid: String? get() = sessionManager.getSession()?.did
  private val isOwnProfile: Boolean get() = targetDid == null || targetDid == myDid

    // Feed cursor cache per tab
    private val feedCursors = mutableMapOf<FeedTab, String?>()
    private val feedCache = mutableMapOf<FeedTab, MutableList<FeedPost>>()

    init {
        Timber.d("ProfileViewModel initialized")
    }

  /** Called by the composable to set which DID to display. */
  fun setUserDid(userDid: String?) {
    val effectiveDid = if (userDid.isNullOrBlank() || userDid == myDid) null else userDid
    if (!didInitialized || targetDid != effectiveDid) {
      didInitialized = true
      targetDid = effectiveDid
      feedCursors.clear()
      feedCache.clear()
      loadProfile()
    }
    }

    fun onEvent(event: ProfileUiEvent) {
        when (event) {
            is ProfileUiEvent.LoadProfile -> loadProfile()
            is ProfileUiEvent.RefreshProfile -> refreshProfile()
            is ProfileUiEvent.UpdateProfile -> updateProfile(event.displayName, event.bio)
            is ProfileUiEvent.Logout -> logout()
            is ProfileUiEvent.NavigateToSettings -> Timber.d("Navigate to settings")
            is ProfileUiEvent.RefreshKeyPackages -> refreshKeyPackages()
            is ProfileUiEvent.ReplenishKeyPackages -> replenishKeyPackages()
            is ProfileUiEvent.RecoverFromDesync -> recoverFromDesync()
            is ProfileUiEvent.ToggleFollow -> toggleFollow()
            is ProfileUiEvent.ToggleMute -> toggleMute()
            is ProfileUiEvent.ToggleBlock -> toggleBlock()
            is ProfileUiEvent.SelectTab -> selectTab(event.tab)
            is ProfileUiEvent.LoadMoreFeed -> loadMoreFeed()
        }
    }

    // ── Profile loading ──────────────────────────────────────────────────

    private fun loadProfile() {
        viewModelScope.launch {
            try {
                _uiState.value = ProfileUiState.Loading
                val actor = targetDid ?: myDid ?: run {
                    _uiState.value = ProfileUiState.Error("Not logged in")
                    return@launch
                }

                val profile = profileRepository.getProfile(actor).getOrThrow()

                // Load MLS info only for own profile
                var deviceInfo: DeviceInfoUiState? = null
                var kpStats: KeyPackageStatsUiState? = null
                if (isOwnProfile) {
                    deviceInfo = loadDeviceInfo(actor)
                    kpStats = loadKeyPackageStats(actor)
                }

                _uiState.value = ProfileUiState.Success(
                    profile = profile,
                    isOwnProfile = isOwnProfile,
                    deviceInfo = deviceInfo,
                    keyPackageStats = kpStats,
                )

                // Load initial feed
                loadFeedForTab(FeedTab.POSTS, reset = true)
            } catch (e: Exception) {
                Timber.e(e, "Failed to load profile")
                _uiState.value = ProfileUiState.Error(e.message ?: "Failed to load profile")
            }
        }
    }

    private fun refreshProfile() {
        viewModelScope.launch {
            val current = _uiState.value as? ProfileUiState.Success ?: return@launch
            _uiState.value = current.copy(isRefreshing = true)
            try {
                val actor = targetDid ?: myDid ?: return@launch
                val profile = profileRepository.getProfile(actor).getOrThrow()

                var deviceInfo = current.deviceInfo
                var kpStats = current.keyPackageStats
                if (isOwnProfile) {
                    deviceInfo = loadDeviceInfo(actor)
                    kpStats = loadKeyPackageStats(actor)
                }

                feedCursors.clear()
                feedCache.clear()

                _uiState.value = current.copy(
                    profile = profile,
                    isRefreshing = false,
                    feedPosts = emptyList(),
                    feedCursor = null,
                    feedHasMore = true,
                    deviceInfo = deviceInfo,
                    keyPackageStats = kpStats,
                )
                loadFeedForTab(current.selectedTab, reset = true)
            } catch (e: Exception) {
                Timber.e(e, "Failed to refresh profile")
                _uiState.value = current.copy(isRefreshing = false)
            }
        }
    }

    // ── Feed tab management ──────────────────────────────────────────────

    private fun selectTab(tab: FeedTab) {
        val current = _uiState.value as? ProfileUiState.Success ?: return
        if (current.selectedTab == tab) return

        val cached = feedCache[tab]
        _uiState.value = current.copy(
            selectedTab = tab,
            feedPosts = cached ?: emptyList(),
            feedCursor = feedCursors[tab],
            feedHasMore = feedCursors[tab] != null || cached == null,
            isFeedLoading = cached == null,
        )
        if (cached == null) {
            loadFeedForTab(tab, reset = true)
        }
    }

    private fun loadMoreFeed() {
        val current = _uiState.value as? ProfileUiState.Success ?: return
        if (current.isFeedLoading || !current.feedHasMore) return
        loadFeedForTab(current.selectedTab, reset = false)
    }

    private fun loadFeedForTab(tab: FeedTab, reset: Boolean) {
        viewModelScope.launch {
            val current = _uiState.value as? ProfileUiState.Success ?: return@launch
            _uiState.value = current.copy(isFeedLoading = true)

            try {
                val actor = targetDid ?: myDid ?: return@launch
                val cursor = if (reset) null else feedCursors[tab]

                if (tab == FeedTab.LIKES) {
                    // Likes endpoint is different — load via getActorLikes
                    loadLikesFeed(actor, cursor, tab, reset)
                    return@launch
                }

                val result = profileRepository.getAuthorFeed(
                    actor = actor,
                    filter = tab.filter,
                    cursor = cursor,
                ).getOrThrow()

                val newPosts = if (reset) result.posts else {
                    (feedCache[tab] ?: mutableListOf()) + result.posts
                }
                feedCache[tab] = newPosts.toMutableList()
                feedCursors[tab] = result.cursor

                val updatedState = _uiState.value as? ProfileUiState.Success ?: return@launch
                if (updatedState.selectedTab == tab) {
                    _uiState.value = updatedState.copy(
                        feedPosts = newPosts,
                        feedCursor = result.cursor,
                        feedHasMore = result.hasMore,
                        isFeedLoading = false,
                    )
                }
            } catch (e: Exception) {
                Timber.e(e, "Failed to load feed for tab $tab")
                val updatedState = _uiState.value as? ProfileUiState.Success ?: return@launch
                _uiState.value = updatedState.copy(isFeedLoading = false)
            }
        }
    }

    private suspend fun loadLikesFeed(actor: String, cursor: String?, tab: FeedTab, reset: Boolean) {
        try {
            val params = buildMap {
                put("actor", actor)
                put("limit", "30")
                if (cursor != null) put("cursor", cursor)
            }
            val response = atProtoClient.networkService.performRequest<JsonElement>(
                method = "GET",
                endpoint = "app.bsky.feed.getActorLikes",
                queryParams = params,
                headers = mapOf("Accept" to "application/json")
            )
            val json = response.data as? JsonObject

            val likeCursor = (json?.get("cursor") as? JsonPrimitive)?.contentOrNull
            val feedArray = (json?.get("feed") as? JsonArray).orEmpty()

            val posts = feedArray.mapNotNull { elem ->
                val obj = (elem as? JsonObject) ?: return@mapNotNull null
                val post = (obj["post"] as? JsonObject) ?: return@mapNotNull null
                val authorObj = (post["author"] as? JsonObject) ?: return@mapNotNull null
                val record = post["record"] as? JsonObject
                val viewer = post["viewer"] as? JsonObject
                FeedPost(
                    uri = (post["uri"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null,
                    cid = (post["cid"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null,
                    author = blue.catbird.domain.model.FeedAuthor(
                        did = (authorObj["did"] as? JsonPrimitive)?.contentOrNull ?: "",
                        handle = (authorObj["handle"] as? JsonPrimitive)?.contentOrNull ?: "",
                        displayName = (authorObj["displayName"] as? JsonPrimitive)?.contentOrNull,
                        avatarUrl = (authorObj["avatar"] as? JsonPrimitive)?.contentOrNull,
                    ),
                    text = (record?.get("text") as? JsonPrimitive)?.contentOrNull ?: "",
                    indexedAt = (post["indexedAt"] as? JsonPrimitive)?.contentOrNull ?: "",
                    replyCount = (post["replyCount"] as? JsonPrimitive)?.intOrNull ?: 0,
                    repostCount = (post["repostCount"] as? JsonPrimitive)?.intOrNull ?: 0,
                    likeCount = (post["likeCount"] as? JsonPrimitive)?.intOrNull ?: 0,
                    quoteCount = (post["quoteCount"] as? JsonPrimitive)?.intOrNull ?: 0,
                    isLiked = (viewer?.get("like") as? JsonPrimitive)?.contentOrNull != null,
                    isReposted = (viewer?.get("repost") as? JsonPrimitive)?.contentOrNull != null,
                    isBookmarked = false,
                    likeUri = (viewer?.get("like") as? JsonPrimitive)?.contentOrNull,
                    repostUri = (viewer?.get("repost") as? JsonPrimitive)?.contentOrNull,
                    embed = null,
                    labels = emptyList(),
                    reason = null,
                    reply = if (obj["reply"] != null) blue.catbird.domain.model.FeedReplyRef(null, null) else null,
                )
            }

            val newPosts = if (reset) posts else {
                (feedCache[tab] ?: mutableListOf()) + posts
            }
            feedCache[tab] = newPosts.toMutableList()
            feedCursors[tab] = likeCursor

            val updatedState = _uiState.value as? ProfileUiState.Success ?: return
            if (updatedState.selectedTab == tab) {
                _uiState.value = updatedState.copy(
                    feedPosts = newPosts,
                    feedCursor = likeCursor,
                    feedHasMore = likeCursor != null,
                    isFeedLoading = false,
                )
            }
        } catch (e: Exception) {
            Timber.e(e, "Failed to load likes feed")
            val updatedState = _uiState.value as? ProfileUiState.Success ?: return
            _uiState.value = updatedState.copy(isFeedLoading = false)
        }
    }

    // ── Follow / Block / Mute actions ────────────────────────────────────

    private fun toggleFollow() {
        val current = _uiState.value as? ProfileUiState.Success ?: return
        val profile = current.profile
        if (current.isFollowLoading) return

        viewModelScope.launch {
            _uiState.value = current.copy(isFollowLoading = true)

            // Optimistic update
            val optimistic = if (profile.isFollowing) {
                profile.copy(
                    isFollowing = false,
                    followUri = null,
                    followersCount = (profile.followersCount - 1).coerceAtLeast(0),
                )
            } else {
                profile.copy(
                    isFollowing = true,
                    followersCount = profile.followersCount + 1,
                )
            }
            _uiState.value = (_uiState.value as? ProfileUiState.Success)?.copy(
                profile = optimistic,
            ) ?: return@launch

            try {
                if (profile.isFollowing) {
                    val uri = profile.followUri
                        ?: throw IllegalStateException("No follow URI to unfollow")
                    profileRepository.unfollowUser(uri).getOrThrow()
                    updateProfileState { it.copy(isFollowing = false, followUri = null) }
                } else {
                    val uri = profileRepository.followUser(profile.did).getOrThrow()
                    updateProfileState { it.copy(isFollowing = true, followUri = uri) }
                }
            } catch (e: Exception) {
                Timber.e(e, "Follow/unfollow failed, reverting")
                updateProfileState { profile }
            } finally {
                val s = _uiState.value as? ProfileUiState.Success
                if (s != null) _uiState.value = s.copy(isFollowLoading = false)
            }
        }
    }

    private fun toggleMute() {
        val current = _uiState.value as? ProfileUiState.Success ?: return
        val profile = current.profile

        viewModelScope.launch {
            try {
                if (profile.isMuted) {
                    profileRepository.unmuteUser(profile.did).getOrThrow()
                    updateProfileState { it.copy(isMuted = false) }
                } else {
                    profileRepository.muteUser(profile.did).getOrThrow()
                    updateProfileState { it.copy(isMuted = true) }
                }
            } catch (e: Exception) {
                Timber.e(e, "Mute/unmute failed")
            }
        }
    }

    private fun toggleBlock() {
        val current = _uiState.value as? ProfileUiState.Success ?: return
        val profile = current.profile

        viewModelScope.launch {
            try {
                if (profile.isBlocked) {
                    val uri = profile.blockUri
                        ?: throw IllegalStateException("No block URI to unblock")
                    profileRepository.unblockUser(uri).getOrThrow()
                    updateProfileState { it.copy(isBlocked = false, blockUri = null) }
                } else {
                    val uri = profileRepository.blockUser(profile.did).getOrThrow()
                    updateProfileState { it.copy(isBlocked = true, blockUri = uri) }
                }
            } catch (e: Exception) {
                Timber.e(e, "Block/unblock failed")
            }
        }
    }

    private inline fun updateProfileState(transform: (ProfileDetailed) -> ProfileDetailed) {
        val current = _uiState.value as? ProfileUiState.Success ?: return
        _uiState.value = current.copy(profile = transform(current.profile))
    }

    // ── Profile update ───────────────────────────────────────────────────

    private fun updateProfile(displayName: String?, bio: String?) {
        viewModelScope.launch {
            try {
                profileRepository.updateProfile(displayName, bio, null, null).getOrThrow()
                loadProfile()
            } catch (e: Exception) {
                Timber.e(e, "Failed to update profile")
            }
        }
    }

    // ── Logout ───────────────────────────────────────────────────────────

    private fun logout() {
        viewModelScope.launch {
            try {
                Timber.d("Logging out...")
                sessionManager.clearSession()
            } catch (e: Exception) {
                Timber.e(e, "Failed to logout")
            }
        }
    }

    // ── MLS helpers (own profile only) ───────────────────────────────────

    private fun refreshKeyPackages() {
        viewModelScope.launch {
            try {
                val userDid = myDid ?: return@launch
                val keyPackageStats = loadKeyPackageStats(userDid)
                val currentState = _uiState.value as? ProfileUiState.Success ?: return@launch
                _uiState.value = currentState.copy(keyPackageStats = keyPackageStats)
            } catch (e: Exception) {
                Timber.e(e, "Failed to refresh key packages")
            }
        }
    }

    private fun replenishKeyPackages() {
        viewModelScope.launch {
            try {
                val userDid = myDid ?: return@launch
                deviceManager.monitorAndReplenishBundles(userDid)
                refreshKeyPackages()
            } catch (e: Exception) {
                Timber.e(e, "Failed to replenish key packages")
            }
        }
    }

    private fun recoverFromDesync() {
        viewModelScope.launch {
            try {
                val userDid = myDid ?: return@launch
                deviceManager.recoverFromKeyPackageDesync(userDid)
                loadProfile()
            } catch (e: Exception) {
                Timber.e(e, "Failed to recover from desync")
            }
        }
    }

    private suspend fun loadDeviceInfo(userDid: String): DeviceInfoUiState? {
        return try {
            val info = deviceManager.getDeviceInfo(userDid) ?: return null
            DeviceInfoUiState(
                deviceId = info.deviceId,
                mlsDid = info.mlsDid,
                deviceName = android.os.Build.MODEL ?: "Android Device",
                deviceUuid = info.deviceUUID,
                registeredAt = Date(info.registeredAt),
            )
        } catch (e: Exception) {
            Timber.e(e, "Failed to load device info")
            null
        }
    }

    private suspend fun loadKeyPackageStats(userDid: String): KeyPackageStatsUiState? {
        return try {
            val stats = keyPackageRepository.getKeyPackageStats(userDid).getOrThrow()
            KeyPackageStatsUiState(
                totalCount = stats.totalCount,
                availableCount = stats.availableCount,
                consumedCount = stats.consumedCount,
                expiredCount = stats.expiredCount,
                lastChecked = Date(),
            )
        } catch (e: Exception) {
            Timber.e(e, "Failed to load key package stats")
            null
        }
    }
}
