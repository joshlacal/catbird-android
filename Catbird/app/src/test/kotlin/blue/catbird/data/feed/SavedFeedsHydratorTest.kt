package blue.catbird.data.feed

import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.SavedFeed
import blue.catbird.data.prefs.model.SavedFeedType
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyActorDefsProfileView
import blue.catbird.petrel.generated.AppBskyFeedDefsGeneratorView
import blue.catbird.petrel.generated.AppBskyFeedGetFeedGeneratorsOutput
import blue.catbird.petrel.generated.AppBskyFeedGetFeedGeneratorsParameters
import blue.catbird.petrel.generated.AppBskyGraphDefsListPurpose
import blue.catbird.petrel.generated.AppBskyGraphDefsListView
import blue.catbird.petrel.generated.AppBskyGraphGetListOutput
import blue.catbird.petrel.generated.AppBskyGraphGetListParameters
import blue.catbird.petrel.generated.getFeedGenerators
import blue.catbird.petrel.generated.getList
import blue.catbird.petrel.network.ATProtoResponse
import blue.catbird.util.recordFixtureCid
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.mockkStatic
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class SavedFeedsHydratorTest {
    private val client = mockk<ATProtoClient>(relaxed = true)
    private val prefsRepo = mockk<PreferencesRepository>(relaxed = true)

    @Before
    fun setUp() {
        mockkStatic("blue.catbird.petrel.generated.AppBskyFeedGetFeedGeneratorsKt")
        mockkStatic("blue.catbird.petrel.generated.AppBskyGraphGetListKt")
    }

    private fun mockGenView(
        uri: String,
        name: String,
    ) = AppBskyFeedDefsGeneratorView(
        uri = ATProtocolURI(uri),
        cid = CID(recordFixtureCid(uri)),
        did = DID.parse("did:plc:creator"),
        creator =
            AppBskyActorDefsProfileView(
                did = DID.parse("did:plc:creator"),
                handle = Handle("creator.bsky.social"),
                displayName = "Creator",
                avatar = null,
            ),
        displayName = name,
        indexedAt = ATProtocolDate("2026-08-24T12:00:00Z"),
    )

    private fun mockListView(
        uri: String,
        name: String,
    ) = AppBskyGraphDefsListView(
        uri = ATProtocolURI(uri),
        cid = CID(recordFixtureCid(uri)),
        creator =
            AppBskyActorDefsProfileView(
                did = DID.parse("did:plc:listcreator"),
                handle = Handle("listcreator.bsky.social"),
                displayName = "List Creator",
                avatar = null,
            ),
        name = name,
        purpose = AppBskyGraphDefsListPurpose.APP_BSKY_GRAPH_DEFS_CURATELIST,
        indexedAt = ATProtocolDate("2026-08-24T12:00:00Z"),
    )

    @Test
    fun `hydrate processes timeline, feeds, and lists in preference order`() =
        runTest {
            val hydrator = SavedFeedsHydrator(client, prefsRepo)

            val feed1Uri = "at://did:plc:1/app.bsky.feed.generator/f1"
            val feed2Uri = "at://did:plc:1/app.bsky.feed.generator/f2"
            val list1Uri = "at://did:plc:2/app.bsky.graph.list/l1"

            val genParams =
                AppBskyFeedGetFeedGeneratorsParameters(
                    feeds = listOf(ATProtocolURI(feed1Uri), ATProtocolURI(feed2Uri)),
                )
            coEvery {
                client.app.bsky.feed
                    .getFeedGenerators(genParams)
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data =
                        AppBskyFeedGetFeedGeneratorsOutput(
                            feeds = listOf(mockGenView(feed1Uri, "Feed 1"), mockGenView(feed2Uri, "Feed 2")),
                        ),
                )

            val listParams =
                AppBskyGraphGetListParameters(
                    list = ATProtocolURI(list1Uri),
                    limit = 1,
                )
            coEvery {
                client.app.bsky.graph
                    .getList(listParams)
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data =
                        AppBskyGraphGetListOutput(
                            list = mockListView(list1Uri, "List 1"),
                            items = emptyList(),
                        ),
                )

            val saved =
                listOf(
                    SavedFeed("t1", SavedFeedType.TIMELINE, "following", pinned = true),
                    SavedFeed("f1", SavedFeedType.FEED, feed1Uri, pinned = true),
                    SavedFeed("l1", SavedFeedType.LIST, list1Uri, pinned = false),
                    SavedFeed("f2", SavedFeedType.FEED, feed2Uri, pinned = false),
                )

            val result = hydrator.hydrate(saved).getOrThrow()
            assertEquals(4, result.size)
            assertEquals("Following", result[0].displayName)
            assertEquals(FeedDescriptor.Following, result[0].descriptor)
            assertEquals("Feed 1", result[1].displayName)
            assertEquals(feed1Uri, result[1].uri)
            assertEquals("List 1", result[2].displayName)
            assertEquals(list1Uri, result[2].uri)
            assertEquals("Feed 2", result[3].displayName)
            assertEquals(feed2Uri, result[3].uri)
        }

    @Test
    fun `failing getList drops only that item without failing overall hydration`() =
        runTest {
            val hydrator = SavedFeedsHydrator(client, prefsRepo)

            val listUri = "at://did:plc:2/app.bsky.graph.list/missing"
            val listMissingParams =
                AppBskyGraphGetListParameters(
                    list = ATProtocolURI(listUri),
                    limit = 1,
                )
            coEvery {
                client.app.bsky.graph
                    .getList(listMissingParams)
            } throws RuntimeException("List not found")

            val saved =
                listOf(
                    SavedFeed("t1", SavedFeedType.TIMELINE, "following", pinned = true),
                    SavedFeed("l1", SavedFeedType.LIST, listUri, pinned = false),
                )

            val result = hydrator.hydrate(saved).getOrThrow()
            assertEquals(1, result.size)
            assertEquals("Following", result[0].displayName)
        }

    // --- Stitch insight d72eece1: bounded parallel hydration with in-flight dedupe ---

    private val active = AtomicInteger(0)
    private val maxActive = AtomicInteger(0)
    private val genCalls = AtomicInteger(0)
    private val listCalls = AtomicInteger(0)

    private suspend fun <T> tracked(
        counter: AtomicInteger,
        block: () -> T,
    ): T {
        counter.incrementAndGet()
        val now = active.incrementAndGet()
        maxActive.accumulateAndGet(now) { a, b -> maxOf(a, b) }
        try {
            delay(CALL_MS)
            return block()
        } finally {
            active.decrementAndGet()
        }
    }

    private fun feedUri(i: Int) = "at://did:plc:1/app.bsky.feed.generator/f$i"

    private fun listUri(i: Int) = "at://did:plc:2/app.bsky.graph.list/l$i"

    private fun stubNetwork(failingList: String? = null) {
        coEvery {
            client.app.bsky.feed
                .getFeedGenerators(any())
        } coAnswers {
            val params = secondArg<AppBskyFeedGetFeedGeneratorsParameters>()
            tracked(genCalls) {
                ATProtoResponse(
                    responseCode = 200,
                    data =
                        AppBskyFeedGetFeedGeneratorsOutput(
                            feeds = params.feeds.map { mockGenView(it.value, "Gen ${it.value.substringAfterLast('/')}") },
                        ),
                )
            }
        }
        coEvery {
            client.app.bsky.graph
                .getList(any())
        } coAnswers {
            val params = secondArg<AppBskyGraphGetListParameters>()
            tracked(listCalls) {
                if (params.list.value == failingList) throw IllegalStateException("boom")
                ATProtoResponse(
                    responseCode = 200,
                    data =
                        AppBskyGraphGetListOutput(
                            list = mockListView(params.list.value, "List ${params.list.value.substringAfterLast('/')}"),
                            items = emptyList(),
                        ),
                )
            }
        }
    }

    @Test
    fun `chunks and lists hydrate in a bounded parallel wave preserving order and isolating errors`() =
        runTest {
            stubNetwork(failingList = listUri(2))
            val hydrator = SavedFeedsHydrator(client, prefsRepo)
            // 30 feeds -> 2 chunks, plus 6 lists = 8 calls.
            val feeds = (0 until 30).map { SavedFeed("f$it", SavedFeedType.FEED, feedUri(it), pinned = true) }
            val lists = (0 until 6).map { SavedFeed("l$it", SavedFeedType.LIST, listUri(it), pinned = true) }
            val saved = (lists.take(3) + feeds + lists.drop(3))

            val start = currentTime
            val result = hydrator.hydrate(saved).getOrThrow()
            val elapsed = currentTime - start

            assertEquals(2, genCalls.get())
            assertEquals(6, listCalls.get())
            assertEquals(4, maxActive.get()) // bounded at 4, and actually parallel
            assertEquals(2 * CALL_MS, elapsed) // 8 calls / 4 permits = 2 waves, not 8 serial calls
            val expectedUris = saved.map { it.value }.filterNot { it == listUri(2) }
            assertEquals(expectedUris, result.map { it.uri })
            assertTrue(result.none { it.uri == listUri(2) })
        }

    @Test
    fun `concurrent overlapping hydrate calls share one request per uri`() =
        runTest {
            stubNetwork()
            val hydrator = SavedFeedsHydrator(client, prefsRepo)
            val saved =
                listOf(
                    SavedFeed("f0", SavedFeedType.FEED, feedUri(0), pinned = true),
                    SavedFeed("l0", SavedFeedType.LIST, listUri(0), pinned = true),
                    SavedFeed("l0dup", SavedFeedType.LIST, listUri(0), pinned = false),
                )

            val results = (0 until 3).map { async { hydrator.hydrate(saved).getOrThrow() } }.awaitAll()

            assertEquals(1, genCalls.get())
            assertEquals(1, listCalls.get())
            results.forEach { r ->
                assertEquals(listOf("Gen f0", "List l0", "List l0"), r.map { it.displayName })
            }
            // Cached afterwards: no further requests.
            hydrator.hydrate(saved).getOrThrow()
            assertEquals(1, genCalls.get())
            assertEquals(1, listCalls.get())
        }

    @Test
    fun `cancelling a hydrate mid-flight cancels it and releases the in-flight claim`() =
        runTest {
            stubNetwork()
            val hydrator = SavedFeedsHydrator(client, prefsRepo)
            val saved = listOf(SavedFeed("l0", SavedFeedType.LIST, listUri(0), pinned = true))

            var completed = false
            val job =
                launch {
                    hydrator.hydrate(saved)
                    completed = true
                }
            runCurrent()
            assertEquals(1, active.get()) // getList is suspended
            job.cancel()
            advanceTimeBy(10 * CALL_MS)
            assertTrue(job.isCancelled)
            assertEquals(false, completed)

            // The claim was released, so a later caller fetches instead of awaiting forever.
            val result = hydrator.hydrate(saved).getOrThrow()
            assertEquals(listOf(listUri(0)), result.map { it.uri })
            assertEquals(2, listCalls.get())
        }

    private companion object {
        const val CALL_MS = 100L
    }
}
