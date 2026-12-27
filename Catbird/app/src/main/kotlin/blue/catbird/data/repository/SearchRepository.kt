package blue.catbird.data.repository

import blue.catbird.data.mapper.toDomain
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.domain.model.FeedGenerator
import blue.catbird.domain.model.PostSearchPage
import blue.catbird.domain.model.ProfileView
import blue.catbird.domain.model.SearchResults
import blue.catbird.domain.model.StarterPackItem
import blue.catbird.domain.model.TrendingTopic
import blue.catbird.domain.model.TypeaheadProfile
import blue.catbird.domain.model.toDisplayCount
import blue.catbird.domain.search.SearchFilters
import blue.catbird.domain.search.SearchQueryParser
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATIdentifier
import blue.catbird.petrel.generated.AppBskyActorDefsProfileView
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewDetailed
import blue.catbird.petrel.generated.AppBskyActorGetProfilesParameters
import blue.catbird.petrel.generated.AppBskyActorSearchActorsParameters
import blue.catbird.petrel.generated.AppBskyActorSearchActorsTypeaheadParameters
import blue.catbird.petrel.generated.AppBskyFeedDefsGeneratorView
import blue.catbird.petrel.generated.AppBskyFeedSearchPostsV2Output
import blue.catbird.petrel.generated.AppBskyGraphDefsStarterPackView
import blue.catbird.petrel.generated.AppBskyGraphSearchStarterPacksV2Parameters
import blue.catbird.petrel.generated.AppBskyUnspeccedDefsTrendView
import blue.catbird.petrel.generated.AppBskyUnspeccedGetPopularFeedGeneratorsParameters
import blue.catbird.petrel.generated.AppBskyUnspeccedGetSuggestedFeedsParameters
import blue.catbird.petrel.generated.AppBskyUnspeccedGetSuggestedStarterPacksParameters
import blue.catbird.petrel.generated.AppBskyUnspeccedGetSuggestedUsersForExploreParameters
import blue.catbird.petrel.generated.AppBskyUnspeccedGetTrendsParameters
import blue.catbird.petrel.generated.getPopularFeedGenerators
import blue.catbird.petrel.generated.getProfiles
import blue.catbird.petrel.generated.getSuggestedFeeds
import blue.catbird.petrel.generated.getSuggestedStarterPacks
import blue.catbird.petrel.generated.getSuggestedUsersForExplore
import blue.catbird.petrel.generated.getTrends
import blue.catbird.petrel.generated.searchActors
import blue.catbird.petrel.generated.searchActorsTypeahead
import blue.catbird.petrel.generated.searchPostsV2
import blue.catbird.petrel.generated.searchStarterPacksV2
import blue.catbird.services.moderation.ModerationEngine
import blue.catbird.services.moderation.forContentList
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import javax.inject.Inject
import javax.inject.Singleton

interface SearchRepository {
    suspend fun searchActorsTypeahead(
        query: String,
        limit: Int = 8,
    ): Result<List<TypeaheadProfile>>

    suspend fun searchActors(
        query: String,
        cursor: String? = null,
    ): Result<SearchResults<ProfileView>>

    suspend fun searchPosts(
        query: String,
        filters: SearchFilters = SearchFilters(),
        sort: String = "top",
        cursor: String? = null,
    ): Result<PostSearchPage>

    suspend fun searchTopicPosts(
        topic: String,
        sort: String,
        cursor: String?,
        mode: TopicSearchMode,
    ): Result<TopicPostPage>

    suspend fun searchFeeds(
        query: String,
        cursor: String? = null,
    ): Result<SearchResults<FeedGenerator>>

    suspend fun searchStarterPacks(
        query: String,
        cursor: String? = null,
    ): Result<SearchResults<StarterPackItem>>

    suspend fun getTrends(limit: Int = 5): Result<List<TrendingTopic>>

    suspend fun getSuggestedFeeds(): Result<List<FeedGenerator>>

    suspend fun getSuggestedUsersForExplore(
        category: String? = null,
        limit: Int = 10,
    ): Result<List<ProfileView>>

    suspend fun getSuggestedStarterPacks(): Result<List<StarterPackItem>>

    suspend fun getProfiles(dids: List<String>): Result<List<ProfileView>>
}

@Singleton
class SearchRepositoryImpl
    @Inject
    constructor(
        private val atProtoClient: ATProtoClient,
        private val preferencesRepository: PreferencesRepository,
        private val settingsRepository: SettingsRepository,
        private val moderationEngine: ModerationEngine,
    ) : SearchRepository {
        private fun discoveryHeaders(): Map<String, String> =
            buildMap {
                put("Accept", "application/json")
                preferencesRepository.preferences.value.interests
                    .takeIf { it.isNotEmpty() }
                    ?.let { put("X-Bsky-Topics", it.joinToString(",")) }
                settingsRepository.contentLanguages
                    .takeIf { it.isNotEmpty() }
                    ?.let { put("Accept-Language", it.joinToString(",")) }
            }

        override suspend fun searchActorsTypeahead(
            query: String,
            limit: Int,
        ): Result<List<TypeaheadProfile>> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.actor.searchActorsTypeahead(
                        AppBskyActorSearchActorsTypeaheadParameters(
                            q = query,
                            limit = limit,
                        ),
                    )
                val data = response.data ?: error("searchActorsTypeahead failed (code ${response.responseCode})")
                data.actors.map { actor ->
                    TypeaheadProfile(
                        did = actor.did.toString(),
                        handle = actor.handle.toString(),
                        displayName = actor.displayName,
                        avatarUrl = actor.avatar?.toString(),
                        verification = actor.verification?.toDomain(),
                    )
                }
            }

        override suspend fun searchActors(
            query: String,
            cursor: String?,
        ): Result<SearchResults<ProfileView>> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.actor.searchActors(
                        AppBskyActorSearchActorsParameters(
                            q = query,
                            cursor = cursor,
                            limit = 25,
                        ),
                    )
                val data = response.data ?: error("searchActors failed (code ${response.responseCode})")
                val profiles = data.actors.map { it.toProfileView() }.distinctBy { it.did }
                SearchResults(
                    items = profiles,
                    cursor = data.cursor,
                    hasMore = data.cursor != null,
                )
            }

        override suspend fun searchPosts(
            query: String,
            filters: SearchFilters,
            sort: String,
            cursor: String?,
        ): Result<PostSearchPage> =
            runCatching {
                val params = SearchQueryParser.buildV2Parameters(query, filters, sort, cursor)
                val response =
                    atProtoClient.app.bsky.feed
                        .searchPostsV2(params)
                val data = response.data ?: error("searchPostsV2 failed (code ${response.responseCode})")
                data.toPostPage()
            }

        override suspend fun searchTopicPosts(
            topic: String,
            sort: String,
            cursor: String?,
            mode: TopicSearchMode,
        ): Result<TopicPostPage> =
            runCatching {
                val (data, usedMode) = atProtoClient.topicPosts(topic, sort, cursor, mode)
                TopicPostPage(data.toPostPage(), usedMode)
            }.onFailure {
                if (it is CancellationException || it is Error) throw it
            }

        private fun AppBskyFeedSearchPostsV2Output.toPostPage(): PostSearchPage =
            PostSearchPage(
                posts =
                    posts
                        .mapNotNull {
                            it.toFeedPost(
                                includeAuthorModeration = true,
                                errorMessage = "Failed to map PostView in SearchRepository",
                            )
                        }.distinctBy { it.uri }
                        .mapNotNull(moderationEngine::forContentList),
                cursor = cursor,
                hasMore = cursor != null,
                detectedQueryLanguages = detectedQueryLanguages.orEmpty(),
            )

        override suspend fun searchFeeds(
            query: String,
            cursor: String?,
        ): Result<SearchResults<FeedGenerator>> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.unspecced.getPopularFeedGenerators(
                        AppBskyUnspeccedGetPopularFeedGeneratorsParameters(
                            query = query.takeIf { it.isNotBlank() },
                            cursor = cursor,
                            limit = 25,
                        ),
                    )
                val data = response.data ?: error("getPopularFeedGenerators failed (code ${response.responseCode})")
                val feeds = data.feeds.map { it.toFeedGenerator() }
                SearchResults(
                    items = feeds,
                    cursor = data.cursor,
                    hasMore = data.cursor != null,
                )
            }

        override suspend fun searchStarterPacks(
            query: String,
            cursor: String?,
        ): Result<SearchResults<StarterPackItem>> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.graph.searchStarterPacksV2(
                        AppBskyGraphSearchStarterPacksV2Parameters(
                            q = query,
                            cursor = cursor,
                            limit = 25,
                        ),
                    )
                val data = response.data ?: error("searchStarterPacksV2 failed (code ${response.responseCode})")
                val starterPacks = data.starterPacks.map { it.toStarterPackItem() }.distinctBy { it.uri }
                SearchResults(
                    items = starterPacks,
                    cursor = data.cursor,
                    hasMore = data.cursor != null,
                )
            }

        override suspend fun getTrends(limit: Int): Result<List<TrendingTopic>> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.unspecced.getTrends(
                        AppBskyUnspeccedGetTrendsParameters(limit = limit),
                    )
                val data = response.data ?: error("getTrends failed (code ${response.responseCode})")
                data.trends.map { it.toTrendingTopic() }.distinctBy { it.link }
            }

        override suspend fun getSuggestedFeeds(): Result<List<FeedGenerator>> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.unspecced.getSuggestedFeeds(
                        AppBskyUnspeccedGetSuggestedFeedsParameters(limit = 15),
                    )
                val data = response.data ?: error("getSuggestedFeeds failed (code ${response.responseCode})")
                data.feeds.map { it.toFeedGenerator() }
            }

        override suspend fun getSuggestedUsersForExplore(
            category: String?,
            limit: Int,
        ): Result<List<ProfileView>> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.unspecced.getSuggestedUsersForExplore(
                        AppBskyUnspeccedGetSuggestedUsersForExploreParameters(
                            category = category,
                            limit = limit,
                        ),
                    )
                val data = response.data ?: error("getSuggestedUsersForExplore failed (code ${response.responseCode})")
                data.actors.map { it.toProfileView() }.distinctBy { it.did }
            }

        override suspend fun getSuggestedStarterPacks(): Result<List<StarterPackItem>> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.unspecced.getSuggestedStarterPacks(
                        AppBskyUnspeccedGetSuggestedStarterPacksParameters(limit = 10),
                    )
                val data = response.data ?: error("getSuggestedStarterPacks failed (code ${response.responseCode})")
                data.starterPacks.map { it.toStarterPackItem() }.distinctBy { it.uri }
            }

        override suspend fun getProfiles(dids: List<String>): Result<List<ProfileView>> =
            runCatching {
                if (dids.isEmpty()) return@runCatching emptyList()
                val response =
                    atProtoClient.app.bsky.actor.getProfiles(
                        AppBskyActorGetProfilesParameters(
                            actors = dids.map { ATIdentifier.parse(it) },
                        ),
                    )
                val data = response.data ?: error("getProfiles failed (code ${response.responseCode})")
                data.profiles.map { it.toProfileView() }
            }

        private fun AppBskyActorDefsProfileView.toProfileView(): ProfileView =
            ProfileView(
                did = did.toString(),
                handle = handle.toString(),
                displayName = displayName,
                avatarUrl = avatar?.toString(),
                description = description,
                isFollowing = viewer?.following != null,
                followUri = viewer?.following?.value,
                isFollowedBy = viewer?.followedBy != null,
                verification = verification?.toDomain(),
            )

        private fun AppBskyActorDefsProfileViewDetailed.toProfileView(): ProfileView =
            ProfileView(
                did = did.toString(),
                handle = handle.toString(),
                displayName = displayName,
                avatarUrl = avatar?.toString(),
                description = description,
                isFollowing = viewer?.following != null,
                followUri = viewer?.following?.value,
                isFollowedBy = viewer?.followedBy != null,
                verification = verification?.toDomain(),
            )

        private fun AppBskyActorDefsProfileViewBasic.toProfileView(): ProfileView =
            ProfileView(
                did = did.toString(),
                handle = handle.toString(),
                displayName = displayName,
                avatarUrl = avatar?.toString(),
                description = null,
                isFollowing = viewer?.following != null,
                followUri = viewer?.following?.value,
                isFollowedBy = viewer?.followedBy != null,
                verification = verification?.toDomain(),
            )

        private fun AppBskyFeedDefsGeneratorView.toFeedGenerator(): FeedGenerator =
            FeedGenerator(
                uri = uri.value,
                cid = cid.value,
                did = did.toString(),
                creator = creator.toProfileView(),
                displayName = displayName,
                description = description,
                avatarUrl = avatar?.toString(),
                likeCount = likeCount?.toDisplayCount() ?: 0,
                isOnline = acceptsInteractions ?: true,
                isValid = true,
            )

        private fun AppBskyGraphDefsStarterPackView.toStarterPackItem(): StarterPackItem {
            val name = record.jsonObject["name"]?.jsonPrimitive?.contentOrNull ?: ""
            val description = record.jsonObject["description"]?.jsonPrimitive?.contentOrNull
            val sampleAvatars = listItemsSample?.mapNotNull { it.subject.avatar?.toString() }.orEmpty()
            val joinedCount = (joinedAllTimeCount ?: joinedWeekCount)?.toDisplayCount() ?: 0
            return StarterPackItem(
                uri = uri.value,
                cid = cid.value,
                name = name,
                description = description,
                creatorHandle = creator.handle.toString(),
                creatorDisplayName = creator.displayName,
                sampleAvatarUrls = sampleAvatars,
                joinedCount = joinedCount,
            )
        }

        private fun AppBskyUnspeccedDefsTrendView.toTrendingTopic(): TrendingTopic =
            TrendingTopic(
                topic = topic,
                displayName = displayName,
                link = link,
                description = description,
                postCount = postCount.toDisplayCount(),
                category = category,
                status = status,
                actorAvatarUrls = actors.take(3).mapNotNull { it.avatar?.toString() },
            )
    }
