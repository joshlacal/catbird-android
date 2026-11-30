package blue.catbird.data.feed

import blue.catbird.domain.model.toDisplayCount
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.SavedFeed
import blue.catbird.data.prefs.model.SavedFeedType
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.generated.AppBskyFeedDefsGeneratorView
import blue.catbird.petrel.generated.AppBskyFeedGetFeedGeneratorsParameters
import blue.catbird.petrel.generated.AppBskyGraphDefsListView
import blue.catbird.petrel.generated.AppBskyGraphGetListParameters
import blue.catbird.petrel.generated.getFeedGenerators
import blue.catbird.petrel.generated.getList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

data class FeedSourceInfo(
    val savedFeed: SavedFeed?,
    val descriptor: FeedDescriptor,
    val uri: String,
    val displayName: String,
    val avatarUrl: String?,
    val creatorDid: String?,
    val creatorHandle: String?,
    val likeCount: Int?,
    val acceptsInteractions: Boolean,
    val generatorDid: String?,
    val contentMode: String?,
)

@Singleton
class SavedFeedsHydrator @Inject constructor(
    private val client: ATProtoClient,
    private val preferencesRepository: PreferencesRepository,
) {
    private val cachedGenerators = ConcurrentHashMap<String, AppBskyFeedDefsGeneratorView>()
    private val cachedLists = ConcurrentHashMap<String, AppBskyGraphDefsListView>()

    fun pinnedFeedInfos(): Flow<Result<List<FeedSourceInfo>>> =
        preferencesRepository.preferences
            .map { it.savedFeeds.filter { feed -> feed.pinned } }
            .distinctUntilChanged()
            .map { pinnedFeeds -> hydrate(pinnedFeeds) }

    fun savedFeedInfos(): Flow<Result<List<FeedSourceInfo>>> =
        preferencesRepository.preferences
            .map { it.savedFeeds.filter { feed -> !feed.pinned } }
            .distinctUntilChanged()
            .map { unpinnedFeeds -> hydrate(unpinnedFeeds) }

    suspend fun hydrate(feeds: List<SavedFeed>): Result<List<FeedSourceInfo>> = runCatching {
        val feedUris = feeds.filter { it.type == SavedFeedType.FEED }.map { it.value }
        val listUris = feeds.filter { it.type == SavedFeedType.LIST }.map { it.value }

        // 1. Batch fetch feed generators in chunks of 25 (ATProto getFeedGenerators limit)
        val missingFeedUris = feedUris.filterNot { cachedGenerators.containsKey(it) }
        for (chunk in missingFeedUris.chunked(25)) {
            try {
                val response = client.app.bsky.feed.getFeedGenerators(
                    AppBskyFeedGetFeedGeneratorsParameters(feeds = chunk.map { ATProtocolURI(it) })
                )
                response.data?.feeds?.forEach { gen ->
                    cachedGenerators[gen.uri.value] = gen
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Failed to batch fetch feed generators; using fallback cards")
            }
        }

        // 2. Fetch lists (individual failures ignored)
        val missingListUris = listUris.filterNot { cachedLists.containsKey(it) }
        for (lUri in missingListUris) {
            try {
                val response = client.app.bsky.graph.getList(
                    AppBskyGraphGetListParameters(list = ATProtocolURI(lUri), limit = 1)
                )
                response.data?.list?.let { listView ->
                    cachedLists[listView.uri.value] = listView
                }
            } catch (e: Exception) {
                Timber.w(e, "Failed to hydrate list $lUri")
            }
        }

        // 3. Assemble in preference order
        val infos = mutableListOf<FeedSourceInfo>()
        for (sf in feeds) {
            when (sf.type) {
                SavedFeedType.TIMELINE -> {
                    infos.add(
                        FeedSourceInfo(
                            savedFeed = sf,
                            descriptor = FeedDescriptor.Following,
                            uri = "",
                            displayName = "Following",
                            avatarUrl = null,
                            creatorDid = null,
                            creatorHandle = null,
                            likeCount = null,
                            acceptsInteractions = false,
                            generatorDid = null,
                            contentMode = null,
                        )
                    )
                }
                SavedFeedType.FEED -> {
                    val gen = cachedGenerators[sf.value]
                    if (gen != null) {
                        infos.add(gen.toFeedSourceInfo(sf))
                    } else {
                        // Fallback card while hydrating or if not returned
                        infos.add(
                            FeedSourceInfo(
                                savedFeed = sf,
                                descriptor = FeedDescriptor.Feedgen(sf.value),
                                uri = sf.value,
                                displayName = sf.value.substringAfterLast('/'),
                                avatarUrl = null,
                                creatorDid = null,
                                creatorHandle = null,
                                likeCount = null,
                                acceptsInteractions = false,
                                generatorDid = null,
                                contentMode = null,
                            )
                        )
                    }
                }
                SavedFeedType.LIST -> {
                    val listView = cachedLists[sf.value]
                    if (listView != null) {
                        infos.add(
                            FeedSourceInfo(
                                savedFeed = sf,
                                descriptor = FeedDescriptor.ListFeed(sf.value),
                                uri = sf.value,
                                displayName = listView.name,
                                avatarUrl = listView.avatar?.toString(),
                                creatorDid = listView.creator.did.toString(),
                                creatorHandle = listView.creator.handle.toString(),
                                likeCount = null,
                                acceptsInteractions = false,
                                generatorDid = null,
                                contentMode = null,
                            )
                        )
                    }
                }
                SavedFeedType.UNKNOWN -> {}
            }
        }

        infos
    }

    suspend fun hydrateGenerators(uris: List<String>): Result<List<FeedSourceInfo>> = runCatching {
        val missingUris = uris.filterNot { cachedGenerators.containsKey(it) }
        if (missingUris.isNotEmpty()) {
            val response = client.app.bsky.feed.getFeedGenerators(
                AppBskyFeedGetFeedGeneratorsParameters(feeds = missingUris.map { ATProtocolURI(it) })
            )
            response.data?.feeds?.forEach { gen ->
                cachedGenerators[gen.uri.value] = gen
            }
        }

        uris.mapNotNull { uri ->
            cachedGenerators[uri]?.toFeedSourceInfo(savedFeed = null)
        }
    }

    private fun AppBskyFeedDefsGeneratorView.toFeedSourceInfo(savedFeed: SavedFeed?): FeedSourceInfo {
        val isBskyFeedback = uri.value in FeedConstants.FEEDBACK_FEEDS
        val accepts = acceptsInteractions == true || isBskyFeedback
        return FeedSourceInfo(
            savedFeed = savedFeed,
            descriptor = FeedDescriptor.Feedgen(uri.value),
            uri = uri.value,
            displayName = displayName,
            avatarUrl = avatar?.toString(),
            creatorDid = creator.did.toString(),
            creatorHandle = creator.handle.toString(),
            likeCount = likeCount?.toDisplayCount(),
            acceptsInteractions = accepts,
            generatorDid = did.toString(),
            contentMode = contentMode,
        )
    }
}
