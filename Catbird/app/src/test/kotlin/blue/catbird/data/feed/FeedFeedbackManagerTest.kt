package blue.catbird.data.feed

import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.AppBskyFeedSendInteractionsInput
import blue.catbird.petrel.generated.AppBskyFeedSendInteractionsOutput
import blue.catbird.petrel.network.ATProtoResponse
import blue.catbird.petrel.network.NetworkService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import timber.log.Timber
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class FeedFeedbackManagerTest {
    private val networkService = mockk<NetworkService>(relaxed = true)
    private val client =
        mockk<ATProtoClient>(relaxed = true) {
            every { this@mockk.networkService } returns this@FeedFeedbackManagerTest.networkService
        }

    private val warningLogs = mutableListOf<String>()
    private val recordingTree =
        object : Timber.Tree() {
            override fun log(
                priority: Int,
                tag: String?,
                message: String,
                t: Throwable?,
            ) {
                if (priority >= android.util.Log.WARN) {
                    warningLogs.add(message)
                }
            }
        }

    @Before
    fun setUp() {
        warningLogs.clear()
        Timber.plant(recordingTree)
    }

    @After
    fun tearDown() {
        Timber.uproot(recordingTree)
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
    fun `seen events dedupe across calls and send on flush with atproto-proxy header`() =
        runTest {
            val testScope = TestScope(StandardTestDispatcher(testScheduler))
            val manager = FeedFeedbackManager(client = client, scope = testScope, flushDelayMs = 60_000L)
            val headersSlot = slot<Map<String, String>>()
            val bodySlot = slot<Any>()
            coEvery {
                networkService.performRequestInternal<AppBskyFeedSendInteractionsOutput>(
                    typeInfo = any(),
                    method = "POST",
                    endpoint = FeedFeedbackManager.SEND_INTERACTIONS_ENDPOINT,
                    queryParams = any(),
                    headers = capture(headersSlot),
                    body = capture(bodySlot),
                    queryItems = any(),
                )
            } returns ATProtoResponse(200, AppBskyFeedSendInteractionsOutput())

            val session = manager.sessionFor(info(uri = FeedConstants.DISCOVER_FEED_URI, generatorDid = "did:web:discover.bsky.app"))
            session.onItemSeen("at://did:plc:p/app.bsky.feed.post/1", "ctx1", "req1")
            session.onItemSeen("at://did:plc:p/app.bsky.feed.post/1", "ctx1", "req1") // Duplicate seen -> ignored
            session.onItemSeen("at://did:plc:p/app.bsky.feed.post/2", "ctx2", "req2")

            session.flush()
            testScope.advanceUntilIdle()

            coVerify(exactly = 1) {
                networkService.performRequestInternal<AppBskyFeedSendInteractionsOutput>(
                    typeInfo = any(),
                    method = "POST",
                    endpoint = FeedFeedbackManager.SEND_INTERACTIONS_ENDPOINT,
                    queryParams = any(),
                    headers = any(),
                    body = any(),
                    queryItems = any(),
                )
            }
            assertEquals("did:web:discover.bsky.app#bsky_fg", headersSlot.captured["atproto-proxy"])
            val decoded = Json.decodeFromString<AppBskyFeedSendInteractionsInput>(bodySlot.captured as String)
            assertEquals(2, decoded.interactions.size)
            assertEquals("at://did:plc:p/app.bsky.feed.post/1", decoded.interactions[0].item?.value)
            assertEquals("ctx1", decoded.interactions[0].feedContext)
            assertEquals("req1", decoded.interactions[0].reqId)
            assertEquals("at://did:plc:p/app.bsky.feed.post/2", decoded.interactions[1].item?.value)
            assertEquals("ctx2", decoded.interactions[1].feedContext)
            assertEquals("req2", decoded.interactions[1].reqId)
        }

    @Test
    fun `non-2xx response logs warning and requeues up to retry limit`() =
        runTest {
            val testScope = TestScope(StandardTestDispatcher(testScheduler))
            val manager = FeedFeedbackManager(client = client, scope = testScope, flushDelayMs = 60_000L)
            coEvery {
                networkService.performRequestInternal<AppBskyFeedSendInteractionsOutput>(
                    typeInfo = any(),
                    method = "POST",
                    endpoint = FeedFeedbackManager.SEND_INTERACTIONS_ENDPOINT,
                    queryParams = any(),
                    headers = any(),
                    body = any(),
                    queryItems = any(),
                )
            } returns ATProtoResponse(503, null, errorBody = "Service Unavailable")

            val session = manager.sessionFor(info(uri = "at://did:plc:creator/app.bsky.feed.generator/custom"))
            session.send(FeedInteractionEvent.REQUEST_MORE, "at://did:plc:p/app.bsky.feed.post/1", "ctx-1", "req-1")

            // Initial attempt + 2 retries = 3 total attempts; 4th flush should find empty queue
            repeat(4) {
                session.flush()
                testScope.advanceUntilIdle()
            }

            coVerify(exactly = 3) {
                networkService.performRequestInternal<AppBskyFeedSendInteractionsOutput>(
                    typeInfo = any(),
                    method = "POST",
                    endpoint = FeedFeedbackManager.SEND_INTERACTIONS_ENDPOINT,
                    queryParams = any(),
                    headers = any(),
                    body = any(),
                    queryItems = any(),
                )
            }
            assertEquals(3, warningLogs.size)
        }

    @Test
    fun `network exception logs warning and requeues batch for next flush`() =
        runTest {
            val testScope = TestScope(StandardTestDispatcher(testScheduler))
            val manager = FeedFeedbackManager(client = client, scope = testScope, flushDelayMs = 60_000L)
            var callCount = 0
            val capturedBodies = mutableListOf<String>()
            coEvery {
                networkService.performRequestInternal<AppBskyFeedSendInteractionsOutput>(
                    typeInfo = any(),
                    method = "POST",
                    endpoint = FeedFeedbackManager.SEND_INTERACTIONS_ENDPOINT,
                    queryParams = any(),
                    headers = any(),
                    body = any(),
                    queryItems = any(),
                )
            } coAnswers {
                callCount++
                capturedBodies.add(arg<Any>(5) as String)
                if (callCount == 1) {
                    throw IOException("offline")
                }
                ATProtoResponse(200, AppBskyFeedSendInteractionsOutput())
            }

            val session = manager.sessionFor(info(uri = "at://did:plc:creator/app.bsky.feed.generator/custom2"))
            session.send(FeedInteractionEvent.REQUEST_LESS, "at://did:plc:p/app.bsky.feed.post/9", "ctx-9", "req-9")

            session.flush()
            testScope.advanceUntilIdle()
            assertEquals(1, warningLogs.size)

            // Re-queued batch succeeds on the next flush
            session.flush()
            testScope.advanceUntilIdle()
            assertEquals(2, callCount)

            val retryPayload = Json.decodeFromString<AppBskyFeedSendInteractionsInput>(capturedBodies[1])
            assertEquals(1, retryPayload.interactions.size)
            assertEquals("at://did:plc:p/app.bsky.feed.post/9", retryPayload.interactions[0].item?.value)
            assertEquals("ctx-9", retryPayload.interactions[0].feedContext)
            assertEquals("req-9", retryPayload.interactions[0].reqId)

            // Subsequent flush does nothing since batch succeeded
            session.flush()
            testScope.advanceUntilIdle()
            assertEquals(2, callCount)
        }

    @Test
    fun `queue stays bounded at max queue size`() =
        runTest {
            val testScope = TestScope(StandardTestDispatcher(testScheduler))
            val manager = FeedFeedbackManager(client = client, scope = testScope, flushDelayMs = 60_000L)
            val bodySlot = slot<Any>()
            coEvery {
                networkService.performRequestInternal<AppBskyFeedSendInteractionsOutput>(
                    typeInfo = any(),
                    method = "POST",
                    endpoint = FeedFeedbackManager.SEND_INTERACTIONS_ENDPOINT,
                    queryParams = any(),
                    headers = any(),
                    body = capture(bodySlot),
                    queryItems = any(),
                )
            } returns ATProtoResponse(200, AppBskyFeedSendInteractionsOutput())

            val session = manager.sessionFor(info(uri = "at://did:plc:creator/app.bsky.feed.generator/bounded"))
            repeat(120) { index ->
                session.send(
                    FeedInteractionEvent.REQUEST_MORE,
                    "at://did:plc:p/app.bsky.feed.post/$index",
                    "ctx-$index",
                    "req-$index",
                )
            }

            session.flush()
            testScope.advanceUntilIdle()

            val decoded = Json.decodeFromString<AppBskyFeedSendInteractionsInput>(bodySlot.captured as String)
            assertEquals(FeedFeedbackManager.MAX_QUEUE_SIZE, decoded.interactions.size)
            val firstInteraction = decoded.interactions.first()
            val lastInteraction = decoded.interactions.last()
            assertEquals("at://did:plc:p/app.bsky.feed.post/20", firstInteraction.item?.value)
            assertEquals("at://did:plc:p/app.bsky.feed.post/119", lastInteraction.item?.value)
        }
}
