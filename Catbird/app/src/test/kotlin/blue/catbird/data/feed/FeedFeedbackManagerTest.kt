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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class FeedFeedbackManagerTest {
    private val client = mockk<ATProtoClient>(relaxed = true)
    private val networkService = mockk<NetworkService>(relaxed = true)

    @Before
    fun setUp() {
        every { client.networkService } returns networkService
    }

    private fun TestScope.newManager(
        maxRetryAttempts: Int = 2,
        maxQueueSize: Int = 100,
    ): FeedFeedbackManager =
        FeedFeedbackManager(
            client = client,
            scope = kotlinx.coroutines.CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
            flushDelayMs = 10_000L,
            retryDelayMs = 2_000L,
            maxRetryAttempts = maxRetryAttempts,
            maxQueueSize = maxQueueSize,
        )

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
    fun `disabled when generatorDid is null or acceptsInteractions is false on third party`() =
        runTest {
            val manager = newManager()
            val noGenSession = manager.sessionFor(info(uri = "at://did:plc:creator/app.bsky.feed.generator/1", generatorDid = null))
            assertFalse(noGenSession.enabled)

            val unacceptedSession =
                manager.sessionFor(
                    info(
                        uri = "at://did:plc:other/app.bsky.feed.generator/2",
                        acceptsInteractions = false,
                        creatorDid = "did:plc:other",
                    ),
                )
            assertFalse(unacceptedSession.enabled)

            val discoverSession = manager.sessionFor(info(uri = FeedConstants.DISCOVER_FEED_URI, acceptsInteractions = false))
            assertTrue(discoverSession.enabled)
        }

    @Test
    fun `seen events dedupe across calls and send with atproto-proxy header and tokens on flush`() =
        runTest {
            val manager = newManager()
            var capturedHeaders: Map<String, String>? = null
            var capturedBody: Any? = null
            coEvery {
                networkService.performRequestInternal<AppBskyFeedSendInteractionsOutput>(
                    typeInfo = any(),
                    method = "POST",
                    endpoint = "app.bsky.feed.sendInteractions",
                    queryParams = any(),
                    headers = any(),
                    body = any(),
                    queryItems = any(),
                )
            } coAnswers {
                capturedHeaders = arg(4)
                capturedBody = arg(5)
                ATProtoResponse(responseCode = 200, data = AppBskyFeedSendInteractionsOutput())
            }

            val session = manager.sessionFor(info(uri = FeedConstants.DISCOVER_FEED_URI, generatorDid = "did:plc:discovergen"))
            session.onItemSeen("at://did:plc:p/app.bsky.feed.post/1", "ctx1", "req1")
            session.onItemSeen("at://did:plc:p/app.bsky.feed.post/1", "ctx1", "req1") // Duplicate seen -> ignored
            session.onItemSeen("at://did:plc:p/app.bsky.feed.post/2", "ctx2", "req2")

            session.flush()
            advanceUntilIdle()

            coVerify(exactly = 1) {
                networkService.performRequestInternal<AppBskyFeedSendInteractionsOutput>(
                    typeInfo = any(),
                    method = "POST",
                    endpoint = "app.bsky.feed.sendInteractions",
                    queryParams = any(),
                    headers = any(),
                    body = any(),
                    queryItems = any(),
                )
            }
            assertEquals("did:plc:discovergen#bsky_fg", capturedHeaders?.get("atproto-proxy"))
            assertEquals("application/json", capturedHeaders?.get("Content-Type"))

            val payload = Json.decodeFromString<AppBskyFeedSendInteractionsInput>(capturedBody as String)
            assertEquals(FeedConstants.DISCOVER_FEED_URI, payload.feed?.value)
            assertEquals(2, payload.interactions.size)
            assertEquals("at://did:plc:p/app.bsky.feed.post/1", payload.interactions[0].item?.value)
            assertEquals("ctx1", payload.interactions[0].feedContext)
            assertEquals("req1", payload.interactions[0].reqId)
            assertEquals("at://did:plc:p/app.bsky.feed.post/2", payload.interactions[1].item?.value)
            assertEquals("ctx2", payload.interactions[1].feedContext)
            assertEquals("req2", payload.interactions[1].reqId)
        }

    @Test
    fun `third party feed filters disallowed events and preserves requestMore and requestLess tokens`() =
        runTest {
            val manager = newManager()
            var capturedBody: Any? = null
            coEvery {
                networkService.performRequestInternal<AppBskyFeedSendInteractionsOutput>(
                    typeInfo = any(),
                    method = "POST",
                    endpoint = "app.bsky.feed.sendInteractions",
                    queryParams = any(),
                    headers = any(),
                    body = any(),
                    queryItems = any(),
                )
            } coAnswers {
                capturedBody = arg(5)
                ATProtoResponse(responseCode = 200, data = AppBskyFeedSendInteractionsOutput())
            }

            val session =
                manager.sessionFor(
                    info(
                        uri = "at://did:plc:thirdparty/app.bsky.feed.generator/custom",
                        acceptsInteractions = true,
                        generatorDid = "did:plc:thirdparty",
                        creatorDid = "did:plc:thirdparty",
                    ),
                )
            // Disallowed for third-party feeds
            session.send(FeedInteractionEvent.CLICK_ITEM, "at://did:plc:p/app.bsky.feed.post/0", "ctx0", "req0")
            // Allowed for third-party feeds
            session.send(FeedInteractionEvent.REQUEST_LESS, "at://did:plc:p/app.bsky.feed.post/1", "ctx-less", "req-less")
            session.send(FeedInteractionEvent.REQUEST_MORE, "at://did:plc:p/app.bsky.feed.post/2", "ctx-more", "req-more")

            session.flush()
            advanceUntilIdle()

            val payload = Json.decodeFromString<AppBskyFeedSendInteractionsInput>(capturedBody as String)
            assertEquals(2, payload.interactions.size)
            assertEquals(FeedInteractionEvent.REQUEST_LESS.token, payload.interactions[0].event)
            assertEquals("ctx-less", payload.interactions[0].feedContext)
            assertEquals("req-less", payload.interactions[0].reqId)
            assertEquals(FeedInteractionEvent.REQUEST_MORE.token, payload.interactions[1].event)
            assertEquals("ctx-more", payload.interactions[1].feedContext)
            assertEquals("req-more", payload.interactions[1].reqId)
        }

    @Test
    fun `non-2xx permanent error does not retry and emits error signal for Show less and Show more`() =
        runTest {
            val manager = newManager(maxRetryAttempts = 2)
            coEvery {
                networkService.performRequestInternal<AppBskyFeedSendInteractionsOutput>(
                    typeInfo = any(),
                    method = "POST",
                    endpoint = "app.bsky.feed.sendInteractions",
                    queryParams = any(),
                    headers = any(),
                    body = any(),
                    queryItems = any(),
                )
            } returns ATProtoResponse(responseCode = 400, data = null, errorBody = "Bad Request")

            val session = manager.sessionFor(info(uri = FeedConstants.DISCOVER_FEED_URI))
            val errors = mutableListOf<FeedFeedbackError>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                session.errors.toList(errors)
            }

            session.send(FeedInteractionEvent.REQUEST_LESS, "at://did:plc:p/app.bsky.feed.post/1", "ctx1", "req1")
            session.send(FeedInteractionEvent.SEEN, "at://did:plc:p/app.bsky.feed.post/2", "ctx2", "req2")
            session.flush()
            advanceTimeBy(30_000L)
            advanceUntilIdle()

            coVerify(exactly = 1) {
                networkService.performRequestInternal<AppBskyFeedSendInteractionsOutput>(
                    typeInfo = any(),
                    method = "POST",
                    endpoint = "app.bsky.feed.sendInteractions",
                    queryParams = any(),
                    headers = any(),
                    body = any(),
                    queryItems = any(),
                )
            }
            assertEquals(1, errors.size)
            assertEquals(FeedInteractionEvent.REQUEST_LESS, errors[0].event)
            assertEquals(400, errors[0].statusCode)
            assertEquals("at://did:plc:p/app.bsky.feed.post/1", errors[0].postUri)
        }

    @Test
    fun `transient 500 error retries up to max attempts then emits error signal for Show more`() =
        runTest {
            val manager = newManager(maxRetryAttempts = 2)
            coEvery {
                networkService.performRequestInternal<AppBskyFeedSendInteractionsOutput>(
                    typeInfo = any(),
                    method = "POST",
                    endpoint = "app.bsky.feed.sendInteractions",
                    queryParams = any(),
                    headers = any(),
                    body = any(),
                    queryItems = any(),
                )
            } returns ATProtoResponse(responseCode = 503, data = null, errorBody = "Service Unavailable")

            val session = manager.sessionFor(info(uri = FeedConstants.DISCOVER_FEED_URI))
            val errors = mutableListOf<FeedFeedbackError>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                session.errors.toList(errors)
            }

            session.send(FeedInteractionEvent.REQUEST_MORE, "at://did:plc:p/app.bsky.feed.post/9", "ctx9", "req9")
            session.flush()
            advanceTimeBy(30_000L)
            advanceUntilIdle()

            // Initial attempt + 2 retries = 3 calls total
            coVerify(exactly = 3) {
                networkService.performRequestInternal<AppBskyFeedSendInteractionsOutput>(
                    typeInfo = any(),
                    method = "POST",
                    endpoint = "app.bsky.feed.sendInteractions",
                    queryParams = any(),
                    headers = any(),
                    body = any(),
                    queryItems = any(),
                )
            }
            assertEquals(1, errors.size)
            assertEquals(FeedInteractionEvent.REQUEST_MORE, errors[0].event)
            assertEquals(503, errors[0].statusCode)
        }

    @Test
    fun `transient exception retries and succeeds without emitting error`() =
        runTest {
            val manager = newManager(maxRetryAttempts = 2)
            var callCount = 0
            coEvery {
                networkService.performRequestInternal<AppBskyFeedSendInteractionsOutput>(
                    typeInfo = any(),
                    method = "POST",
                    endpoint = "app.bsky.feed.sendInteractions",
                    queryParams = any(),
                    headers = any(),
                    body = any(),
                    queryItems = any(),
                )
            } coAnswers {
                callCount++
                if (callCount == 1) {
                    throw IOException("temporary network error")
                }
                ATProtoResponse(responseCode = 200, data = AppBskyFeedSendInteractionsOutput())
            }

            val session = manager.sessionFor(info(uri = FeedConstants.DISCOVER_FEED_URI))
            val errors = mutableListOf<FeedFeedbackError>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                session.errors.toList(errors)
            }

            session.send(FeedInteractionEvent.REQUEST_LESS, "at://did:plc:p/app.bsky.feed.post/7", "ctx7", "req7")
            session.flush()
            advanceTimeBy(10_000L)
            advanceUntilIdle()

            assertEquals(2, callCount)
            assertTrue(errors.isEmpty())
        }

    @Test
    fun `queue size is bounded and evicts oldest interactions`() =
        runTest {
            val manager = newManager(maxQueueSize = 2)
            var capturedBody: Any? = null
            coEvery {
                networkService.performRequestInternal<AppBskyFeedSendInteractionsOutput>(
                    typeInfo = any(),
                    method = "POST",
                    endpoint = "app.bsky.feed.sendInteractions",
                    queryParams = any(),
                    headers = any(),
                    body = any(),
                    queryItems = any(),
                )
            } coAnswers {
                capturedBody = arg(5)
                ATProtoResponse(responseCode = 200, data = AppBskyFeedSendInteractionsOutput())
            }

            val session = manager.sessionFor(info(uri = FeedConstants.DISCOVER_FEED_URI))
            session.onItemSeen("at://did:plc:p/app.bsky.feed.post/1", "ctx1", "req1")
            session.onItemSeen("at://did:plc:p/app.bsky.feed.post/2", "ctx2", "req2")
            session.onItemSeen("at://did:plc:p/app.bsky.feed.post/3", "ctx3", "req3")
            session.flush()
            advanceUntilIdle()

            val payload = Json.decodeFromString<AppBskyFeedSendInteractionsInput>(capturedBody as String)
            assertEquals(2, payload.interactions.size)
            assertEquals("at://did:plc:p/app.bsky.feed.post/2", payload.interactions[0].item?.value)
            assertEquals("at://did:plc:p/app.bsky.feed.post/3", payload.interactions[1].item?.value)
        }
}
