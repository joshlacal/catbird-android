package blue.catbird.data.feed

import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.SavedFeed
import blue.catbird.data.prefs.model.SavedFeedType
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.domain.model.toDisplayCount
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.generated.AppBskyFeedDefsGeneratorView
import blue.catbird.petrel.generated.AppBskyFeedGetFeedGeneratorsParameters
import blue.catbird.petrel.generated.AppBskyGraphDefsListView
import blue.catbird.petrel.generated.AppBskyGraphGetListParameters
import blue.catbird.petrel.generated.getFeedGenerators
import blue.catbird.petrel.generated.getList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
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
class SavedFeedsHydrator
    @Inject
    constructor(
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

        /** Per-key in-flight fetches ("feed:<uri>" / "list:<uri>") shared by overlapping [hydrate] calls. */
        private val inFlight = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

        /** Bounds concurrent hydration RPCs across all callers. */
        private val networkPermits = Semaphore(MAX_CONCURRENT_REQUESTS)

        suspend fun hydrate(feeds: List<SavedFeed>): Result<List<FeedSourceInfo>> =
            runCatching {
                val feedUris = feeds.filter { it.type == SavedFeedType.FEED }.map { it.value }
                val listUris = feeds.filter { it.type == SavedFeedType.LIST }.map { it.value }

                val missingFeedUris = feedUris.filterNot { cachedGenerators.containsKey(it) }.distinct()
                val missingListUris = listUris.filterNot { cachedLists.containsKey(it) }.distinct()

                // Claim each missing URI; URIs another caller is already fetching are awaited instead.
                val feedClaim = claim(missingFeedUris, FEED_KEY) { cachedGenerators.containsKey(it) }
                val listClaim = claim(missingListUris, LIST_KEY) { cachedLists.containsKey(it) }
                try {
                    coroutineScope {
                        // 1. Feed generators in chunks of 25 (ATProto getFeedGenerators limit), in parallel.
                        for (chunk in feedClaim.owned.keys
                            .toList()
                            .chunked(25)) {
                            launch {
                                try {
                                    networkPermits.withPermit { fetchGeneratorChunk(chunk) }
                                } finally {
                                    chunk.forEach { feedClaim.release(it) }
                                }
                            }
                        }
                        // 2. Lists, in parallel (individual failures ignored).
                        for (lUri in listClaim.owned.keys.toList()) {
                            launch {
                                try {
                                    networkPermits.withPermit { fetchList(lUri) }
                                } finally {
                                    listClaim.release(lUri)
                                }
                            }
                        }
                    }
                    (feedClaim.awaited + listClaim.awaited).forEach { it.await() }
                } finally {
                    // Children cancelled before they started never ran their finally blocks.
                    feedClaim.releaseAll()
                    listClaim.releaseAll()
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
                                ),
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
                                    ),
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
                                    ),
                                )
                            }
                        }
                        SavedFeedType.UNKNOWN -> {}
                    }
                }

                infos
            }.onFailure { if (it is CancellationException) throw it }

        suspend fun hydrateGenerators(uris: List<String>): Result<List<FeedSourceInfo>> =
            runCatching {
                val missingUris = uris.filterNot { cachedGenerators.containsKey(it) }
                if (missingUris.isNotEmpty()) {
                    val response =
                        client.app.bsky.feed.getFeedGenerators(
                            AppBskyFeedGetFeedGeneratorsParameters(feeds = missingUris.map { ATProtocolURI(it) }),
                        )
                    response.data?.feeds?.forEach { gen ->
                        cachedGenerators[gen.uri.value] = gen
                    }
                }

                uris.mapNotNull { uri ->
                    cachedGenerators[uri]?.toFeedSourceInfo(savedFeed = null)
                }
            }

        private suspend fun fetchGeneratorChunk(chunk: List<String>) {
            try {
                val response =
                    client.app.bsky.feed.getFeedGenerators(
                        AppBskyFeedGetFeedGeneratorsParameters(feeds = chunk.map { ATProtocolURI(it) }),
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

        private suspend fun fetchList(lUri: String) {
            try {
                val response =
                    client.app.bsky.graph.getList(
                        AppBskyGraphGetListParameters(list = ATProtocolURI(lUri), limit = 1),
                    )
                response.data?.list?.let { listView ->
                    cachedLists[listView.uri.value] = listView
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Failed to hydrate list $lUri")
            }
        }

        private inner class Claim(
            private val prefix: String,
            val owned: Map<String, CompletableDeferred<Unit>>,
            val awaited: List<CompletableDeferred<Unit>>,
        ) {
            fun release(uri: String) {
                val deferred = owned[uri] ?: return
                inFlight.remove(prefix + uri, deferred)
                deferred.complete(Unit)
            }

            fun releaseAll() = owned.keys.forEach { release(it) }
        }

        private fun claim(
            uris: List<String>,
            prefix: String,
            isCached: (String) -> Boolean,
        ): Claim {
            val owned = LinkedHashMap<String, CompletableDeferred<Unit>>()
            val awaited = mutableListOf<CompletableDeferred<Unit>>()
            for (uri in uris) {
                val mine = CompletableDeferred<Unit>()
                val existing = inFlight.putIfAbsent(prefix + uri, mine)
                when {
                    existing != null -> awaited += existing
                    // Another caller finished between our cache check and the claim.
                    isCached(uri) -> {
                        inFlight.remove(prefix + uri, mine)
                        mine.complete(Unit)
                    }
                    else -> owned[uri] = mine
                }
            }
            return Claim(prefix, owned, awaited)
        }

        private companion object {
            const val MAX_CONCURRENT_REQUESTS = 4
            const val FEED_KEY = "feed:"
            const val LIST_KEY = "list:"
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
