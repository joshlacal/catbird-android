package blue.catbird.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngineBase
import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.engine.callContext
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.client.request.get
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpProtocolVersion
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.util.date.GMTDate
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class RequestThrottlePluginTest {

    private class FakeEngine(
        override val dispatcher: CoroutineDispatcher,
        private val handler: suspend (HttpRequestData) -> FakeResponse,
    ) : HttpClientEngineBase("fake-throttle-engine") {
        override val config: HttpClientEngineConfig = HttpClientEngineConfig()

        @io.ktor.utils.io.InternalAPI
        override suspend fun execute(data: HttpRequestData): HttpResponseData {
            val context = callContext()
            val response = handler(data)
            return HttpResponseData(
                statusCode = response.status,
                requestTime = GMTDate(),
                headers = response.headers,
                version = HttpProtocolVersion.HTTP_1_1,
                body = ByteReadChannel(response.body),
                callContext = context,
            )
        }
    }

    private data class FakeResponse(
        val status: HttpStatusCode = HttpStatusCode.OK,
        val headers: Headers = Headers.Empty,
        val body: ByteArray = ByteArray(0),
    )

    @Test
    fun `default lane classifier routes bulk uploads and chat log polling separately from interactive XRPC`() {
        assertEquals(RequestThrottleLane.BULK, defaultRequestThrottleLane("/xrpc/app.bsky.video.uploadVideo"))
        assertEquals(RequestThrottleLane.BULK, defaultRequestThrottleLane("/xrpc/com.atproto.repo.uploadBlob"))
        assertEquals(RequestThrottleLane.BULK, defaultRequestThrottleLane("/xrpc/app.bsky.video.getJobStatus"))
        assertEquals(RequestThrottleLane.BULK, defaultRequestThrottleLane("/xrpc/chat.bsky.convo.getLog"))

        assertEquals(RequestThrottleLane.INTERACTIVE, defaultRequestThrottleLane("/xrpc/app.bsky.feed.getTimeline"))
        assertEquals(RequestThrottleLane.INTERACTIVE, defaultRequestThrottleLane("/xrpc/app.bsky.actor.searchActorsTypeahead"))
        assertEquals(RequestThrottleLane.INTERACTIVE, defaultRequestThrottleLane("/xrpc/app.bsky.actor.getProfile"))
        assertEquals(RequestThrottleLane.INTERACTIVE, defaultRequestThrottleLane("/xrpc/app.bsky.unspecced.unknownFutureEndpoint"))
    }

    @Test
    fun `cancelling more than maxConcurrent requests in interactive and bulk lanes leaks zero permits`() = runTest(timeout = 10.seconds) {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val started = AtomicInteger(0)
        val hangGate = CompletableDeferred<Unit>()
        lateinit var throttleState: RequestThrottleState

        val client = HttpClient(
            FakeEngine(dispatcher) { req ->
                if (req.url.parameters.contains("hang")) {
                    started.incrementAndGet()
                    hangGate.await()
                }
                FakeResponse(HttpStatusCode.OK)
            }
        ) {
            expectSuccess = false
            install(RequestThrottle) {
                interactiveMaxConcurrent = 4
                bulkMaxConcurrent = 2
                nowMsProvider = { testScheduler.currentTime }
                onStateCreated = { throttleState = it }
            }
        }

        try {
            // Cancel 6 interactive requests (> interactiveMaxConcurrent = 4)
            val interactiveJobs = List(6) {
                launch { client.get("https://bsky.social/xrpc/app.bsky.actor.searchActorsTypeahead?hang=1") }
            }
            testScheduler.runCurrent()
            assertEquals("4 interactive requests should be actively in flight", 4, started.get())
            assertEquals(0, throttleState.interactiveSemaphore.availablePermits)
            interactiveJobs.forEach { it.cancel() }
            testScheduler.runCurrent()

            assertEquals(4, throttleState.interactiveSemaphore.availablePermits)

            // Cancel 4 bulk requests (> bulkMaxConcurrent = 2)
            started.set(0)
            val bulkJobs = List(4) {
                launch {
                    val path = if (it % 2 == 0) "chat.bsky.convo.getLog" else "app.bsky.video.uploadVideo"
                    client.get("https://bsky.social/xrpc/$path?hang=1")
                }
            }
            testScheduler.runCurrent()
            assertEquals("2 bulk requests should be actively in flight", 2, started.get())
            assertEquals(0, throttleState.bulkSemaphore.availablePermits)
            bulkJobs.forEach { it.cancel() }
            testScheduler.runCurrent()
            assertEquals(2, throttleState.bulkSemaphore.availablePermits)

            // Subsequent request succeeds immediately without hanging
            val okResp = client.get("https://bsky.social/xrpc/app.bsky.feed.getTimeline")
            assertEquals(HttpStatusCode.OK, okResp.status)
            assertEquals(4, throttleState.interactiveSemaphore.availablePermits)
            assertEquals(2, throttleState.bulkSemaphore.availablePermits)
        } finally {
            client.close()
        }
    }

    @Test
    fun `repeated IOException and timeout failures release all permits in both lanes`() = runTest(timeout = 10.seconds) {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var failMode = true
        lateinit var throttleState: RequestThrottleState

        val client = HttpClient(
            FakeEngine(dispatcher) { req ->
                if (failMode) {
                    if (req.url.parameters["kind"] == "timeout") {
                        throw HttpRequestTimeoutException(req)
                    } else {
                        throw IOException("Network dropped")
                    }
                }
                FakeResponse(HttpStatusCode.OK)
            }
        ) {
            expectSuccess = false
            install(RequestThrottle) {
                interactiveMaxConcurrent = 4
                bulkMaxConcurrent = 2
                nowMsProvider = { testScheduler.currentTime }
                onStateCreated = { throttleState = it }
            }
        }

        try {
            // Exceed interactiveMaxConcurrent with mixed IOException and HttpRequestTimeoutException
            repeat(10) { idx ->
                val kind = if (idx % 2 == 0) "io" else "timeout"
                val result = runCatching {
                    client.get("https://bsky.social/xrpc/app.bsky.feed.getTimeline?kind=$kind")
                }
                assertTrue(result.isFailure)
            }
            assertEquals(4, throttleState.interactiveSemaphore.availablePermits)

            // Exceed bulkMaxConcurrent with mixed failures
            repeat(6) { idx ->
                val kind = if (idx % 2 == 0) "io" else "timeout"
                val result = runCatching {
                    client.get("https://bsky.social/xrpc/app.bsky.video.uploadVideo?kind=$kind")
                }
                assertTrue(result.isFailure)
            }
            assertEquals(2, throttleState.bulkSemaphore.availablePermits)

            // Next calls succeed cleanly
            failMode = false
            assertEquals(HttpStatusCode.OK, client.get("https://bsky.social/xrpc/app.bsky.feed.getTimeline").status)
            assertEquals(HttpStatusCode.OK, client.get("https://bsky.social/xrpc/com.atproto.repo.uploadBlob").status)
            assertEquals(4, throttleState.interactiveSemaphore.availablePermits)
            assertEquals(2, throttleState.bulkSemaphore.availablePermits)
        } finally {
            client.close()
        }
    }

    @Test
    fun `saturated bulk lane does not block interactive requests`() = runTest(timeout = 10.seconds) {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val bulkRelease = CompletableDeferred<Unit>()
        val bulkInFlight = AtomicInteger(0)
        val interactiveCompleted = AtomicInteger(0)
        lateinit var throttleState: RequestThrottleState

        val client = HttpClient(
            FakeEngine(dispatcher) { req ->
                if (req.url.encodedPath.endsWith("app.bsky.video.uploadVideo")) {
                    bulkInFlight.incrementAndGet()
                    bulkRelease.await()
                    FakeResponse(HttpStatusCode.OK)
                } else {
                    interactiveCompleted.incrementAndGet()
                    FakeResponse(HttpStatusCode.OK)
                }
            }
        ) {
            expectSuccess = false
            install(RequestThrottle) {
                interactiveMaxConcurrent = 8
                bulkMaxConcurrent = 2
                nowMsProvider = { testScheduler.currentTime }
                onStateCreated = { throttleState = it }
            }
        }

        try {
            // Saturate bulk lane (2 permits) plus 1 queued bulk call
            val bulkJobs = List(3) {
                async { client.get("https://bsky.social/xrpc/app.bsky.video.uploadVideo") }
            }
            testScheduler.runCurrent()
            assertEquals("Bulk lane should hold exactly 2 concurrent uploads", 2, bulkInFlight.get())
            assertEquals(0, throttleState.bulkSemaphore.availablePermits)

            // Interactive requests must finish immediately while bulk lane is completely saturated
            val interactiveJobs = listOf(
                async { client.get("https://bsky.social/xrpc/app.bsky.feed.getTimeline") },
                async { client.get("https://bsky.social/xrpc/app.bsky.actor.searchActorsTypeahead") },
                async { client.get("https://bsky.social/xrpc/app.bsky.actor.getProfile") },
            )
            testScheduler.runCurrent()
            val results = interactiveJobs.awaitAll()
            assertTrue(results.all { it.status == HttpStatusCode.OK })
            assertEquals(3, interactiveCompleted.get())
            assertEquals("Interactive lane had zero artificial delay", 0L, currentTime)

            bulkRelease.complete(Unit)
            assertTrue(bulkJobs.awaitAll().all { it.status == HttpStatusCode.OK })
            assertEquals(2, throttleState.bulkSemaphore.availablePermits)
            assertEquals(8, throttleState.interactiveSemaphore.availablePermits)
        } finally {
            client.close()
        }
    }

    @Test
    fun `eight concurrent interactive requests run in parallel with zero 150ms pacing delay`() = runTest(timeout = 10.seconds) {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val releaseAll = CompletableDeferred<Unit>()
        val inFlight = AtomicInteger(0)
        val peakInFlight = AtomicInteger(0)

        val client = HttpClient(
            FakeEngine(dispatcher) {
                val now = inFlight.incrementAndGet()
                peakInFlight.accumulateAndGet(now, ::maxOf)
                releaseAll.await()
                inFlight.decrementAndGet()
                FakeResponse(HttpStatusCode.OK)
            }
        ) {
            expectSuccess = false
            install(RequestThrottle) {
                interactiveMaxConcurrent = 8
                bulkMaxConcurrent = 2
                nowMsProvider = { testScheduler.currentTime }
            }
        }

        try {
            val jobs = List(8) { idx ->
                async { client.get("https://bsky.social/xrpc/app.bsky.feed.getTimeline?p=$idx") }
            }
            testScheduler.runCurrent()
            assertEquals("All 8 interactive requests should be in flight simultaneously", 8, peakInFlight.get())
            assertEquals("Zero pacing delay on healthy burst", 0L, currentTime)

            releaseAll.complete(Unit)
            assertTrue(jobs.awaitAll().all { it.status == HttpStatusCode.OK })
            assertEquals(0L, currentTime)
        } finally {
            client.close()
        }
    }

    @Test
    fun `HTTP 429 with Retry-After suspends subsequent requests until cooldown expires then resumes with zero delay`() = runTest(timeout = 10.seconds) {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val requestTimes = mutableListOf<Long>()
        val callCount = AtomicInteger(0)

        val client = HttpClient(
            FakeEngine(dispatcher) {
                requestTimes.add(testScheduler.currentTime)
                if (callCount.getAndIncrement() == 0) {
                    FakeResponse(
                        status = HttpStatusCode.TooManyRequests,
                        headers = headersOf(HttpHeaders.RetryAfter, "2"),
                    )
                } else {
                    FakeResponse(HttpStatusCode.OK)
                }
            }
        ) {
            expectSuccess = false
            install(RequestThrottle) {
                interactiveMaxConcurrent = 8
                bulkMaxConcurrent = 2
                nowMsProvider = { testScheduler.currentTime }
                wallClockMsProvider = { 1_700_000_000_000L + testScheduler.currentTime }
            }
        }

        try {
            // 1st call returns 429 Retry-After: 2s
            val first = client.get("https://bsky.social/xrpc/app.bsky.feed.getTimeline")
            assertEquals(HttpStatusCode.TooManyRequests, first.status)
            assertEquals(0L, currentTime)

            // 2nd call waits exactly 2000ms before executing
            val second = client.get("https://bsky.social/xrpc/app.bsky.feed.getTimeline")
            assertEquals(HttpStatusCode.OK, second.status)
            assertEquals(2_000L, currentTime)
            assertEquals(listOf(0L, 2_000L), requestTimes)

            // 3rd call executes immediately with zero delay once cooldown has elapsed
            val third = client.get("https://bsky.social/xrpc/app.bsky.feed.getTimeline")
            assertEquals(HttpStatusCode.OK, third.status)
            assertEquals(2_000L, currentTime)
            assertEquals(listOf(0L, 2_000L, 2_000L), requestTimes)
        } finally {
            client.close()
        }
    }

    @Test
    fun `HTTP 429 without Retry-After applies capped exponential backoff and resets on 200`() = runTest(timeout = 10.seconds) {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val requestTimes = mutableListOf<Long>()
        val statuses = ArrayDeque(
            listOf(
                HttpStatusCode.TooManyRequests,
                HttpStatusCode.TooManyRequests,
                HttpStatusCode.OK,
                HttpStatusCode.OK,
            )
        )

        val client = HttpClient(
            FakeEngine(dispatcher) {
                requestTimes.add(testScheduler.currentTime)
                FakeResponse(status = statuses.removeFirst())
            }
        ) {
            expectSuccess = false
            install(RequestThrottle) {
                interactiveMaxConcurrent = 8
                bulkMaxConcurrent = 2
                baseBackoffMs = 500L
                maxCooldownMs = 5_000L
                nowMsProvider = { testScheduler.currentTime }
            }
        }

        try {
            assertEquals(HttpStatusCode.TooManyRequests, client.get("https://bsky.social/xrpc/app.bsky.feed.getTimeline").status)
            assertEquals(HttpStatusCode.TooManyRequests, client.get("https://bsky.social/xrpc/app.bsky.feed.getTimeline").status)
            assertEquals(HttpStatusCode.OK, client.get("https://bsky.social/xrpc/app.bsky.feed.getTimeline").status)
            assertEquals(HttpStatusCode.OK, client.get("https://bsky.social/xrpc/app.bsky.feed.getTimeline").status)

            // Call 0 @ 0ms -> 500ms backoff; Call 1 @ 500ms -> 1000ms backoff; Call 2 @ 1500ms -> 200; Call 3 @ 1500ms -> 200
            assertEquals(listOf(0L, 500L, 1_500L, 1_500L), requestTimes)
        } finally {
            client.close()
        }
    }

    @Test
    fun `parseRetryAfterMs handles delta-seconds, RFC-1123 HTTP-date, clamping, and invalid input`() {
        val nowEpoch = 1_761_031_680_000L // Tue, 21 Oct 2025 07:28:00 GMT
        assertEquals(3_000L, parseRetryAfterMs("3", nowEpoch, 30_000L))
        assertEquals(30_000L, parseRetryAfterMs("9999", nowEpoch, 30_000L))
        assertEquals(0L, parseRetryAfterMs("0", nowEpoch, 30_000L))
        assertEquals(null, parseRetryAfterMs("not-a-header", nowEpoch, 30_000L))
        assertEquals(null, parseRetryAfterMs(null, nowEpoch, 30_000L))
        assertEquals(
            10_000L,
            parseRetryAfterMs("Tue, 21 Oct 2025 07:28:10 GMT", nowEpoch, 30_000L),
        )
    }

    @Test
    fun `negative monotonic clock values never stall healthy requests and still honor 429 Retry-After`() = runTest(timeout = 10.seconds) {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val requestTimes = mutableListOf<Long>()
        val callCount = AtomicInteger(0)

        val client = HttpClient(
            FakeEngine(dispatcher) {
                requestTimes.add(testScheduler.currentTime)
                when (callCount.getAndIncrement()) {
                    0 -> FakeResponse(HttpStatusCode.OK)
                    1 -> FakeResponse(
                        status = HttpStatusCode.TooManyRequests,
                        headers = headersOf(HttpHeaders.RetryAfter, "2"),
                    )
                    else -> FakeResponse(HttpStatusCode.OK)
                }
            }
        ) {
            expectSuccess = false
            install(RequestThrottle) {
                interactiveMaxConcurrent = 8
                bulkMaxConcurrent = 2
                // Simulate negative System.nanoTime() origin
                nowMsProvider = { -50_000L + testScheduler.currentTime }
            }
        }

        try {
            // Healthy initial request must not stall even though clock is negative
            assertEquals(HttpStatusCode.OK, client.get("https://bsky.social/xrpc/app.bsky.feed.getTimeline").status)
            assertEquals(0L, currentTime)

            // 429 sets negative deadline (-50_000 + 2_000 = -48_000); next request waits 2000ms
            assertEquals(HttpStatusCode.TooManyRequests, client.get("https://bsky.social/xrpc/app.bsky.feed.getTimeline").status)
            assertEquals(HttpStatusCode.OK, client.get("https://bsky.social/xrpc/app.bsky.feed.getTimeline").status)
            assertEquals(2_000L, currentTime)
            assertEquals(listOf(0L, 0L, 2_000L), requestTimes)
        } finally {
            client.close()
        }
    }

    @Test
    fun `default lane classifier routes uploadPart to BULK and keeps multipart video control calls in INTERACTIVE`() {
        assertEquals(RequestThrottleLane.BULK, defaultRequestThrottleLane("/xrpc/app.bsky.video.uploadPart"))

        assertEquals(RequestThrottleLane.INTERACTIVE, defaultRequestThrottleLane("/xrpc/app.bsky.video.startUpload"))
        assertEquals(RequestThrottleLane.INTERACTIVE, defaultRequestThrottleLane("/xrpc/app.bsky.video.getUploadStatus"))
        assertEquals(RequestThrottleLane.INTERACTIVE, defaultRequestThrottleLane("/xrpc/app.bsky.video.finishUpload"))
        assertEquals(RequestThrottleLane.INTERACTIVE, defaultRequestThrottleLane("/xrpc/app.bsky.video.abortUpload"))
        assertEquals(RequestThrottleLane.INTERACTIVE, defaultRequestThrottleLane("/xrpc/app.bsky.video.getUploadLimits"))
    }
}
