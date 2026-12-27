package blue.catbird.ui.feed.interstitial

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.feed.FeedConstants
import blue.catbird.data.feed.FeedSourceFactory
import blue.catbird.data.repository.FollowProgressGuideRepository
import blue.catbird.data.repository.FollowProgressState
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ProfileView
import blue.catbird.domain.model.TrendingTopic
import blue.catbird.services.moderation.ModerationEngine
import blue.catbird.services.moderation.ModerationUi
import blue.catbird.services.moderation.forContentList
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

@Immutable
data class InterstitialVideoPreview(
    val postUri: String,
    val authorHandle: String,
    val thumbnailUrl: String?,
    val altText: String?,
    val covered: Boolean,
)

@Immutable
data class FeedInterstitialUiState(
    val followProgress: FollowProgressState = FollowProgressState(),
    val trendingTopicsDisabled: Boolean = false,
    val trendingVideosDisabled: Boolean = false,
    val trends: List<TrendingTopic> = emptyList(),
    val suggestedFollows: List<ProfileView> = emptyList(),
    val trendingVideos: List<InterstitialVideoPreview> = emptyList(),
    val followedDids: Set<String> = emptySet(),
    val followUris: Map<String, String> = emptyMap(),
    val inFlightFollowDids: Set<String> = emptySet(),
)

@HiltViewModel
class FeedInterstitialViewModel
    @Inject
    constructor(
        private val followProgressGuideRepository: FollowProgressGuideRepository,
        private val searchRepository: SearchRepository,
        private val profileRepository: ProfileRepository,
        private val feedSourceFactory: FeedSourceFactory,
        private val moderationEngine: ModerationEngine,
        private val settingsRepository: SettingsRepository,
        private val accountManager: AccountManager,
    ) : ViewModel() {
        private val _uiState =
            MutableStateFlow(
                FeedInterstitialUiState(
                    followProgress = followProgressGuideRepository.currentState(accountManager.currentDid.value),
                    trendingTopicsDisabled = settingsRepository.trendingTopicsDisabled,
                    trendingVideosDisabled = settingsRepository.trendingVideosDisabled,
                ),
            )
        val uiState: StateFlow<FeedInterstitialUiState> = _uiState.asStateFlow()

        private var activeCacheDid: String? = accountManager.currentDid.value
        private var trendsAttempted = false
        private var suggestedFollowsAttempted = false
        private var trendingVideosAttempted = false

        init {
            viewModelScope.launch {
                followProgressGuideRepository.observeState().collect { progress ->
                    _uiState.update { it.copy(followProgress = progress) }
                }
            }
            viewModelScope.launch {
                settingsRepository.observeTrendingTopicsDisabled().distinctUntilChanged().collect { disabled ->
                    _uiState.update { it.copy(trendingTopicsDisabled = disabled) }
                }
            }
            viewModelScope.launch {
                settingsRepository.observeTrendingVideosDisabled().distinctUntilChanged().collect { disabled ->
                    _uiState.update { it.copy(trendingVideosDisabled = disabled) }
                }
            }
            viewModelScope.launch {
                accountManager.currentDid.collect { did ->
                    if (did != activeCacheDid) {
                        activeCacheDid = did
                        resetSessionCache()
                    }
                }
            }
        }

        private fun resetSessionCache() {
            trendsAttempted = false
            suggestedFollowsAttempted = false
            trendingVideosAttempted = false
            _uiState.update {
                it.copy(
                    trends = emptyList(),
                    suggestedFollows = emptyList(),
                    trendingVideos = emptyList(),
                    followedDids = emptySet(),
                    followUris = emptyMap(),
                    inFlightFollowDids = emptySet(),
                )
            }
        }

        fun dismissProgressGuide() {
            followProgressGuideRepository.dismiss(accountManager.currentDid.value)
        }

        fun ensureTrendsLoaded() {
            if (_uiState.value.trendingTopicsDisabled || trendsAttempted) return
            trendsAttempted = true
            val requestDid = activeCacheDid
            viewModelScope.launch {
                searchRepository
                    .getTrends(limit = TRENDS_LIMIT)
                    .onSuccess { topics ->
                        if (activeCacheDid == requestDid) {
                            _uiState.update { it.copy(trends = topics.take(TRENDS_LIMIT)) }
                        }
                    }.onFailure { error ->
                        Timber.d(error, "Suppressing trending topics interstitial after fetch failure")
                    }
            }
        }

        fun ensureSuggestedFollowsLoaded() {
            if (suggestedFollowsAttempted) return
            suggestedFollowsAttempted = true
            val requestDid = activeCacheDid
            viewModelScope.launch {
                searchRepository
                    .getSuggestedUsersForExplore(limit = SUGGESTED_FOLLOWS_LIMIT)
                    .onSuccess { profiles ->
                        if (activeCacheDid == requestDid) {
                            val initialFollowed = profiles.filter { it.isFollowing }.map { it.did }.toSet()
                            val initialUris =
                                profiles
                                    .mapNotNull { profile -> profile.followUri?.let { profile.did to it } }
                                    .toMap()
                            _uiState.update {
                                it.copy(
                                    suggestedFollows = profiles.take(SUGGESTED_FOLLOWS_LIMIT),
                                    followedDids = it.followedDids + initialFollowed,
                                    followUris = it.followUris + initialUris,
                                )
                            }
                        }
                    }.onFailure { error ->
                        Timber.d(error, "Suppressing suggested follows interstitial after fetch failure")
                    }
            }
        }

        fun ensureTrendingVideosLoaded() {
            if (_uiState.value.trendingVideosDisabled || trendingVideosAttempted) return
            trendingVideosAttempted = true
            val requestDid = activeCacheDid
            viewModelScope.launch {
                runCatching {
                    val source = feedSourceFactory.create(FeedDescriptor.Feedgen(FeedConstants.THE_VIDS_FEED_URI))
                    val page = source.fetch(cursor = null, limit = VIDEO_FETCH_LIMIT)
                    page.posts
                        .asSequence()
                        .mapNotNull { post -> moderationEngine.forContentList(post) }
                        .mapNotNull { post -> post.toInterstitialVideoPreview() }
                        .distinctBy { it.postUri }
                        .take(TRENDING_VIDEOS_LIMIT)
                        .toList()
                }.onSuccess { videos ->
                    if (activeCacheDid == requestDid) {
                        _uiState.update { it.copy(trendingVideos = videos) }
                    }
                }.onFailure { error ->
                    if (error is CancellationException) throw error
                    Timber.d(error, "Suppressing trending videos interstitial after fetch failure")
                }
            }
        }

        fun toggleFollowSuggestedUser(profile: ProfileView) {
            val did = profile.did
            val current = _uiState.value
            if (did in current.inFlightFollowDids) return

            val requestDid = activeCacheDid
            val wasFollowing = did in current.followedDids
            val existingUri = current.followUris[did] ?: profile.followUri

            _uiState.update {
                it.copy(
                    inFlightFollowDids = it.inFlightFollowDids + did,
                    followedDids = if (wasFollowing) it.followedDids - did else it.followedDids + did,
                )
            }

            viewModelScope.launch {
                applyFollowToggleResult(
                    did = did,
                    wasFollowing = wasFollowing,
                    existingUri = existingUri,
                    requestDid = requestDid,
                )
            }
        }

        private suspend fun applyFollowToggleResult(
            did: String,
            wasFollowing: Boolean,
            existingUri: String?,
            requestDid: String?,
        ) {
            if (wasFollowing) {
                val result =
                    if (existingUri != null) {
                        profileRepository.unfollowUser(existingUri)
                    } else {
                        Result.failure(IllegalStateException("Missing follow URI"))
                    }
                if (activeCacheDid != requestDid) return
                result
                    .onSuccess {
                        _uiState.update {
                            it.copy(
                                inFlightFollowDids = it.inFlightFollowDids - did,
                                followUris = it.followUris - did,
                            )
                        }
                    }.onFailure {
                        _uiState.update {
                            it.copy(
                                inFlightFollowDids = it.inFlightFollowDids - did,
                                followedDids = it.followedDids + did,
                            )
                        }
                    }
            } else {
                val result = profileRepository.followUser(did)
                if (activeCacheDid != requestDid) return
                result
                    .onSuccess { followUri ->
                        _uiState.update {
                            it.copy(
                                inFlightFollowDids = it.inFlightFollowDids - did,
                                followedDids = it.followedDids + did,
                                followUris = it.followUris + (did to followUri),
                            )
                        }
                    }.onFailure {
                        _uiState.update {
                            it.copy(
                                inFlightFollowDids = it.inFlightFollowDids - did,
                                followedDids = it.followedDids - did,
                            )
                        }
                    }
            }
        }

        private fun FeedPost.toInterstitialVideoPreview(): InterstitialVideoPreview? {
            val restrictions = listOfNotNull(moderationListUi, moderationMediaUi)
            val videoEmbed =
                when (val currentEmbed = embed) {
                    is FeedEmbed.Video -> currentEmbed
                    is FeedEmbed.RecordWithMedia -> currentEmbed.media as? FeedEmbed.Video
                    is FeedEmbed.LinkedRecord -> currentEmbed.media as? FeedEmbed.Video
                    else -> null
                }
            if (restrictions.any(ModerationUi::filter) || videoEmbed == null) {
                return null
            }
            val covered = restrictions.any { it.blur || it.alert || it.noOverride }
            return InterstitialVideoPreview(
                postUri = uri,
                authorHandle = author.handle,
                thumbnailUrl = videoEmbed.thumbnail.takeUnless { covered },
                altText = videoEmbed.alt.takeUnless { covered },
                covered = covered,
            )
        }

        companion object {
            private const val TRENDS_LIMIT = 5
            private const val SUGGESTED_FOLLOWS_LIMIT = 8
            private const val VIDEO_FETCH_LIMIT = 15
            private const val TRENDING_VIDEOS_LIMIT = 8
        }
    }
