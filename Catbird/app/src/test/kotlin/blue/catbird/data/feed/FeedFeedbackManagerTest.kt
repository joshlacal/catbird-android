package blue.catbird.data.feed

import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.AppBskyFeedSendInteractionsInput
import blue.catbird.petrel.generated.sendInteractions
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FeedFeedbackManagerTest {

    private val client = mockk<ATProtoClient>(relaxed = true)

    @Before
    fun setUp() {
        mockkStatic("blue.catbird.petrel.generated.AppBskyFeedSendInteractionsKt")
    }

    private fun info(
        uri: String,
        acceptsInteractions: Boolean = true,
        generatorDid: String? = "did:plc:gen",
        creatorDid: String? = "did:plc:creator",
    ) = FeedSourceInfo(
        savedFeed = null,
        descriptor = FeedDescriptor.Feedgen(uri),
        uri = uri,
        displayName = "Feed",
        avatarUrl = null,
        creatorDid = creatorDid,
        creatorHandle = "creator",
        likeCount = 10,
        acceptsInteractions = acceptsInteractions,
        generatorDid = generatorDid,
        contentMode = null,
    )

    @Test
    fun `disabled when generatorDid is null or acceptsInteractions is false on third party`() {
        val manager = FeedFeedbackManager(client)
        val noGenSession = manager.sessionFor(info(uri = "at://f/1", generatorDid = null))
        assertFalse(noGenSession.enabled)

        val unacceptedSession = manager.sessionFor(info(uri = "at://f/2", acceptsInteractions = false, creatorDid = "did:plc:other"))
        assertFalse(unacceptedSession.enabled)

        val discoverSession = manager.sessionFor(info(uri = FeedConstants.DISCOVER_FEED_URI, acceptsInteractions = false))
        assertTrue(discoverSession.enabled)
    }

    @Test
    fun `seen events dedupe across calls and send on flush`() = runTest {
        val manager = FeedFeedbackManager(client)
        val inputSlot = slot<AppBskyFeedSendInteractionsInput>()
        val feed = client.app.bsky.feed
        val sent = CompletableFuture<AppBskyFeedSendInteractionsInput>()
        coEvery { feed.sendInteractions(capture(inputSlot)) } coAnswers {
            sent.complete(inputSlot.captured)
            mockk(relaxed = true)
        }

        val session = manager.sessionFor(info(uri = FeedConstants.DISCOVER_FEED_URI))
        session.onItemSeen("at://did:plc:p/app.bsky.feed.post/1", "ctx1", "req1")
        session.onItemSeen("at://did:plc:p/app.bsky.feed.post/1", "ctx1", "req1") // Duplicate seen -> ignored
        session.onItemSeen("at://did:plc:p/app.bsky.feed.post/2", "ctx2", "req2")

        session.flush()

        val captured = sent.get(5, TimeUnit.SECONDS)
        coVerify(exactly = 1) { feed.sendInteractions(any()) }
        assertEquals(2, captured.interactions.size)
        assertEquals("at://did:plc:p/app.bsky.feed.post/1", captured.interactions[0].item?.value)
        assertEquals("at://did:plc:p/app.bsky.feed.post/2", captured.interactions[1].item?.value)
    }
}
