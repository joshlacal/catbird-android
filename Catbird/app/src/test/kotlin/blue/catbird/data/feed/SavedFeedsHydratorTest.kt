package blue.catbird.data.feed

import blue.catbird.util.recordFixtureCid
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.SavedFeed
import blue.catbird.data.prefs.model.SavedFeedType
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.network.ATProtoResponse
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.generated.getFeedGenerators
import blue.catbird.petrel.generated.getList
import blue.catbird.petrel.generated.AppBskyActorDefsProfileView
import blue.catbird.petrel.generated.AppBskyFeedDefsGeneratorView
import blue.catbird.petrel.generated.AppBskyFeedGetFeedGeneratorsOutput
import blue.catbird.petrel.generated.AppBskyFeedGetFeedGeneratorsParameters
import blue.catbird.petrel.generated.AppBskyGraphDefsListPurpose
import blue.catbird.petrel.generated.AppBskyGraphDefsListView
import blue.catbird.petrel.generated.AppBskyGraphGetListOutput
import blue.catbird.petrel.generated.AppBskyGraphGetListParameters
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.mockkStatic
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SavedFeedsHydratorTest {

    private val client = mockk<ATProtoClient>(relaxed = true)
    private val prefsRepo = mockk<PreferencesRepository>(relaxed = true)

    @Before
    fun setUp() {
        mockkStatic("blue.catbird.petrel.generated.AppBskyFeedGetFeedGeneratorsKt")
        mockkStatic("blue.catbird.petrel.generated.AppBskyGraphGetListKt")
    }

    private fun mockGenView(uri: String, name: String) = AppBskyFeedDefsGeneratorView(
        uri = ATProtocolURI(uri),
        cid = CID(recordFixtureCid(uri)),
        did = DID.parse("did:plc:creator"),
        creator = AppBskyActorDefsProfileView(
            did = DID.parse("did:plc:creator"),
            handle = Handle("creator.bsky.social"),
            displayName = "Creator",
            avatar = null,
        ),
        displayName = name,
        indexedAt = ATProtocolDate("2026-08-24T12:00:00Z"),
    )

    private fun mockListView(uri: String, name: String) = AppBskyGraphDefsListView(
        uri = ATProtocolURI(uri),
        cid = CID(recordFixtureCid(uri)),
        creator = AppBskyActorDefsProfileView(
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
    fun `hydrate processes timeline, feeds, and lists in preference order`() = runTest {
        val hydrator = SavedFeedsHydrator(client, prefsRepo)

        val feed1Uri = "at://did:plc:1/app.bsky.feed.generator/f1"
        val feed2Uri = "at://did:plc:1/app.bsky.feed.generator/f2"
        val list1Uri = "at://did:plc:2/app.bsky.graph.list/l1"

        val genParams = AppBskyFeedGetFeedGeneratorsParameters(
            feeds = listOf(ATProtocolURI(feed1Uri), ATProtocolURI(feed2Uri)),
        )
        coEvery { client.app.bsky.feed.getFeedGenerators(genParams) } returns
            ATProtoResponse(
                responseCode = 200,
                data = AppBskyFeedGetFeedGeneratorsOutput(
                    feeds = listOf(mockGenView(feed1Uri, "Feed 1"), mockGenView(feed2Uri, "Feed 2")),
                ),
            )

        val listParams = AppBskyGraphGetListParameters(
            list = ATProtocolURI(list1Uri),
            limit = 1,
        )
        coEvery { client.app.bsky.graph.getList(listParams) } returns
            ATProtoResponse(
                responseCode = 200,
                data = AppBskyGraphGetListOutput(
                    list = mockListView(list1Uri, "List 1"),
                    items = emptyList(),
                ),
            )

        val saved = listOf(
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
    fun `failing getList drops only that item without failing overall hydration`() = runTest {
        val hydrator = SavedFeedsHydrator(client, prefsRepo)

        val listUri = "at://did:plc:2/app.bsky.graph.list/missing"
        val listMissingParams = AppBskyGraphGetListParameters(
            list = ATProtocolURI(listUri),
            limit = 1,
        )
        coEvery { client.app.bsky.graph.getList(listMissingParams) } throws RuntimeException("List not found")

        val saved = listOf(
            SavedFeed("t1", SavedFeedType.TIMELINE, "following", pinned = true),
            SavedFeed("l1", SavedFeedType.LIST, listUri, pinned = false),
        )

        val result = hydrator.hydrate(saved).getOrThrow()
        assertEquals(1, result.size)
        assertEquals("Following", result[0].displayName)
    }
}
