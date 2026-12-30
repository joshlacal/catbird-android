package blue.catbird.services.posting

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.cancel
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.InputStream
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.CRC32

/**
 * Pure-JVM tests for the multipart video upload ([VideoMultipartUpload] over
 * [VideoMultipartTransport]) against a fake `app.bsky.video` multipart service.
 */
class VideoMultipartUploadTest {
    /** Deterministic synthetic bytes; never materialized. Tracks close. */
    private class SyntheticStream(
        private val size: Long,
    ) : InputStream() {
        var position = 0L

        @Volatile
        var closed = false

        override fun read(): Int = if (position >= size) -1 else byteAt(position++)

        override fun read(
            b: ByteArray,
            off: Int,
            len: Int,
        ): Int {
            if (position >= size) return -1
            val n = minOf(len.toLong(), size - position).toInt()
            for (i in 0 until n) b[off + i] = byteAt(position + i).toByte()
            position += n
            return n
        }

        override fun skip(n: Long): Long {
            val skipped = minOf(n, size - position).coerceAtLeast(0)
            position += skipped
            return skipped
        }

        override fun close() {
            closed = true
        }

        companion object {
            fun byteAt(i: Long): Int = ((i * 31 + (i shr 11)) and 0xFF).toInt()
        }
    }

    private class SentPart(
        val number: Long,
        val bytes: Long,
        val crc: Long,
        val authorization: String?,
    )

    /** Minimal stateful `app.bsky.video` multipart service. */
    private class FakeService(
        val partSize: Long,
    ) {
        val json = Json { ignoreUnknownKeys = true }
        val calls: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val parts: MutableList<SentPart> = Collections.synchronizedList(mutableListOf())
        val received: MutableSet<Long> = ConcurrentHashMap.newKeySet()
        val attempts = ConcurrentHashMap<Long, AtomicInteger>()
        var startBody: String? = null
        var finishBody: String? = null
        var finishAuthorization: String? = null
        var size = 0L
        var finished = false
        var startStatus: HttpStatusCode = HttpStatusCode.OK
        var abortState = "aborted"
        var partFailure: (part: Long, attempt: Int) -> HttpStatusCode? = { _, _ -> null }
        var finishFailure: (attempt: Int) -> Pair<HttpStatusCode, String?>? = { null }
        val finishCalls = AtomicInteger()
        var onPartBody: suspend (part: Long, body: OutgoingContent.WriteChannelContent) -> Unit = { _, _ -> }
        val abortSeen = CompletableDeferred<String>()
        var heapProbe: ((Long) -> Unit)? = null

        val partCount get() = 1 + (size - 1) / partSize

        suspend fun handle(
            scope: MockRequestHandleScope,
            request: HttpRequestData,
        ): HttpResponseData {
            val method = request.url.encodedPath.removePrefix("/xrpc/app.bsky.video.")
            calls += method
            return when (method) {
                "startUpload" -> start(scope, request)
                "uploadPart" -> part(scope, request)
                "getUploadStatus" -> scope.ok(statusJson())
                "finishUpload" -> {
                    finishBody = String(request.body.toByteArray())
                    finishAuthorization = request.headers[HttpHeaders.Authorization]
                    val attempt = finishCalls.getAndIncrement()
                    val failure = finishFailure(attempt)
                    if (failure != null) {
                        val (status, retryAfter) = failure
                        val headers =
                            if (retryAfter != null) {
                                headersOf(
                                    HttpHeaders.ContentType to listOf("application/json"),
                                    HttpHeaders.RetryAfter to listOf(retryAfter),
                                )
                            } else {
                                headersOf(HttpHeaders.ContentType, "application/json")
                            }
                        scope.respond(errorBody(status), status, headers)
                    } else {
                        finished = true
                        scope.ok("""{"completedJobId":"job-1","jobStatus":$JOB}""")
                    }
                }
                "abortUpload" -> {
                    abortSeen.complete(String(request.body.toByteArray()))
                    scope.ok("""{"state":"$abortState","completedJobId":"job-1"}""")
                }
                "getJobStatus" -> scope.ok("""{"jobStatus":$JOB}""")
                else -> scope.respond("""{"error":"MethodNotFound"}""", HttpStatusCode.NotFound)
            }
        }

        private suspend fun start(
            scope: MockRequestHandleScope,
            request: HttpRequestData,
        ): HttpResponseData {
            val body = String(request.body.toByteArray())
            startBody = body
            if (startStatus != HttpStatusCode.OK) return scope.respond(errorBody(startStatus), startStatus)
            size =
                json
                    .parseToJsonElement(body)
                    .jsonObject
                    .getValue("sizeBytes")
                    .jsonPrimitive.content
                    .toLong()
            return scope.ok(
                """{"jobId":"job-1","partSizeBytes":$partSize,"partCount":$partCount,"expiresAt":"2099-01-01T00:00:00.000Z"}""",
            )
        }

        private suspend fun part(
            scope: MockRequestHandleScope,
            request: HttpRequestData,
        ): HttpResponseData {
            val number = request.url.parameters["partNumber"]!!.toLong()
            assertEquals("job-1", request.url.parameters["jobId"])
            val attempt = attempts.getOrPut(number) { AtomicInteger() }.getAndIncrement()
            partFailure(number, attempt)?.let { return scope.respond(errorBody(it), it) }
            val body = request.body as OutgoingContent.WriteChannelContent
            assertEquals(ContentType.Application.OctetStream, body.contentType)
            onPartBody(number, body)
            val (bytes, crc) = drain(body, heapProbe)
            assertEquals(body.contentLength, bytes)
            parts += SentPart(number, bytes, crc, request.headers[HttpHeaders.Authorization])
            received += number
            return scope.ok("""{"partNumber":$number,"sizeBytes":$bytes}""")
        }

        private fun statusJson(): String {
            val state = if (finished) "completed" else "created"
            val completed = if (finished) ""","completedJobId":"job-1","jobStatus":$JOB""" else ""
            return """{"jobId":"job-1","partSizeBytes":$partSize,"partCount":$partCount,""" +
                """"receivedParts":[${received.sorted().joinToString(",")}],""" +
                """"expiresAt":"2099-01-01T00:00:00.000Z","state":"$state"$completed}"""
        }

        private fun errorBody(status: HttpStatusCode): String =
            when {
                status == HttpStatusCode.NotFound -> """{"error":"MethodNotFound"}"""
                status.value >= 500 -> """{"error":"InternalServerError"}"""
                else -> """{"error":"PartSizeMismatch"}"""
            }

        private fun MockRequestHandleScope.ok(body: String) =
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
    }

    private val streams: MutableList<SyntheticStream> = Collections.synchronizedList(mutableListOf())
    private val minted = AtomicInteger()
    private val abortScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun source(size: Long) = VideoUploadSource(size, { SyntheticStream(size).also { streams += it } })

    private fun uploader(
        service: FakeService,
        config: VideoMultipartConfig = VideoMultipartConfig(sleep = {}),
        httpClientFactory: () -> HttpClient = { HttpClient(MockEngine { service.handle(this, it) }) { expectSuccess = false } },
    ) = VideoServiceUploader(
        serviceAuth = { aud, lxm, _ ->
            assertEquals("did:web:pds.example.com", aud)
            assertEquals("com.atproto.repo.uploadBlob", lxm)
            "tok-${minted.incrementAndGet()}"
        },
        currentDid = { "did:plc:alice" },
        pdsUrlForDid = { "https://pds.example.com" },
        json = service.json,
        httpClientFactory = httpClientFactory,
        nowEpochSeconds = { 1_000L },
        multipartFactory = { VideoMultipartUpload(it, config, abortScope) },
    )

    private fun expectedCrc(
        offset: Long,
        size: Long,
    ): Long {
        val crc = CRC32()
        val buf = ByteArray(64 * 1024)
        var pos = 0L
        while (pos < size) {
            val n = minOf(buf.size.toLong(), size - pos).toInt()
            for (i in 0 until n) buf[i] = SyntheticStream.byteAt(offset + pos + i).toByte()
            crc.update(buf, 0, n)
            pos += n
        }
        return crc.value
    }

    private fun assertPartsExact(
        service: FakeService,
        size: Long,
    ) {
        val byNumber = service.parts.associateBy { it.number }
        assertEquals(service.parts.size, byNumber.size)
        assertEquals((1..service.partCount).toSet(), byNumber.keys)
        for ((number, part) in byNumber) {
            val offset = (number - 1) * service.partSize
            val expectedSize = minOf(service.partSize, size - offset)
            assertEquals("part $number size", expectedSize, part.bytes)
            assertEquals("part $number bytes", expectedCrc(offset, expectedSize), part.crc)
        }
    }

    @Test
    fun `parts cover sizes around multiples of the part size with exact bytes`() =
        runBlocking {
            for (size in listOf(1L, 999L, 1_000L, 1_001L, 2_999L, 3_000L, 3_001L, 10_000L)) {
                val service = FakeService(partSize = 1_000)
                val status = uploader(service).uploadMultipart(source(size), "video/mp4", 4_000L)
                assertEquals("job-1", status.jobId)
                assertEquals((size + 999) / 1_000, service.partCount)
                assertPartsExact(service, size)
                assertEquals(1, service.calls.count { it == "startUpload" })
                assertEquals(1, service.calls.count { it == "finishUpload" })
                assertFalse(service.calls.contains("abortUpload"))
                assertFalse(service.calls.contains("uploadVideo"))
            }
            assertTrue(streams.all { it.closed })
        }

    @Test
    fun `start and finish payloads match the lexicon and finish uses a fresh token`() =
        runBlocking {
            val service = FakeService(partSize = 1_000)
            uploader(service).uploadMultipart(source(2_500), "video/mp4", 4_000L)

            val start = service.json.parseToJsonElement(service.startBody!!).jsonObject
            assertEquals("2500", start.getValue("sizeBytes").jsonPrimitive.content)
            assertEquals("video/mp4", start.getValue("mimeType").jsonPrimitive.content)
            assertEquals("4000", start.getValue("durationMs").jsonPrimitive.content)
            assertTrue(
                start
                    .getValue("name")
                    .jsonPrimitive.content
                    .endsWith(".mp4"),
            )
            assertEquals("""{"jobId":"job-1"}""", service.finishBody)
            // Parts share the first token; finishUpload mints a fresh one (iOS forceFreshToken).
            assertTrue(service.parts.all { it.authorization == "Bearer tok-1" })
            assertEquals("Bearer tok-2", service.finishAuthorization)
            assertEquals(listOf("startUpload", "getUploadStatus"), service.calls.take(2))
            assertEquals("finishUpload", service.calls.last())
        }

    @Test
    fun `a failed part is retried alone and the others are sent once`() =
        runBlocking {
            val service =
                FakeService(partSize = 1_000).apply {
                    partFailure = { part, attempt -> if (part == 2L && attempt < 2) HttpStatusCode.ServiceUnavailable else null }
                }
            uploader(service).uploadMultipart(source(4_500), "video/mp4", null)

            assertEquals(3, service.attempts.getValue(2L).get())
            for (part in listOf(1L, 3L, 4L, 5L)) assertEquals("part $part", 1, service.attempts.getValue(part).get())
            assertPartsExact(service, 4_500)
            assertFalse(service.calls.contains("abortUpload"))
        }

    @Test
    fun `a non-transient part failure aborts the session and surfaces the error`() =
        runBlocking {
            val service =
                FakeService(partSize = 1_000).apply {
                    partFailure = { part, _ -> if (part == 2L) HttpStatusCode.BadRequest else null }
                }
            try {
                uploader(service).uploadMultipart(source(3_000), "video/mp4", null)
                fail("expected failure")
            } catch (e: VideoMultipartTransportException) {
                assertEquals(400, e.statusCode)
            }
            assertEquals(1, service.attempts.getValue(2L).get())
            assertEquals("""{"jobId":"job-1"}""", withTimeout(5_000) { service.abortSeen.await() })
        }

    @Test
    fun `an abort that lost a race with completion resolves with the job`() =
        runBlocking {
            val service =
                FakeService(partSize = 1_000).apply {
                    abortState = "completed"
                    partFailure = { part, _ -> if (part == 1L) HttpStatusCode.BadRequest else null }
                }
            val status = uploader(service).uploadMultipart(source(2_000), "video/mp4", null)
            assertEquals("job-1", status.jobId)
            assertTrue(service.calls.contains("getJobStatus"))
        }

    @Test
    fun `cancelling mid-part aborts the session and closes the stream`() =
        runBlocking {
            val inPart = CompletableDeferred<Unit>()
            val writers = Collections.synchronizedList(mutableListOf<Job>())
            val service =
                FakeService(partSize = 4L * 1024 * 1024).apply {
                    onPartBody = { _, body ->
                        // Read one chunk, then stall so the part is in flight when the caller cancels.
                        coroutineScope {
                            val channel = ByteChannel(autoFlush = true)
                            val writer = launch(Dispatchers.IO, start = CoroutineStart.LAZY) { body.writeTo(channel) }
                            writers += writer
                            writer.start()
                            try {
                                channel.readAvailable(ByteArray(8_192))
                                inPart.complete(Unit)
                                awaitCancellation()
                            } finally {
                                channel.cancel()
                            }
                        }
                    }
                }
            val upload = async(Dispatchers.IO) { uploader(service).uploadMultipart(source(12L * 1024 * 1024), "video/mp4", null) }
            withTimeout(5_000) { inPart.await() }
            upload.cancelAndJoin()

            assertEquals("""{"jobId":"job-1"}""", withTimeout(5_000) { service.abortSeen.await() })
            withTimeout(5_000) { writers.toList().forEach { it.join() } }
            assertFalse(service.calls.contains("finishUpload"))
            assertTrue(streams.isNotEmpty())
            assertTrue("every opened part stream is closed", streams.all { it.closed })
        }

    @Test
    fun `an unsupported start is surfaced, not replayed and never falls back to the single POST`() =
        runBlocking {
            val service = FakeService(partSize = 1_000).apply { startStatus = HttpStatusCode.NotFound }
            try {
                uploader(service).uploadMultipart(source(2_000), "video/mp4", null)
                fail("expected failure")
            } catch (e: VideoMultipartTransportException) {
                assertTrue(e.isUnsupportedEndpoint)
            }
            assertEquals(listOf("startUpload"), service.calls.toList())
        }

    @Test
    fun `a start whose answer is lost is reported uncertain and not replayed`() =
        runBlocking {
            val service = FakeService(partSize = 1_000).apply { startStatus = HttpStatusCode.BadGateway }
            try {
                uploader(service).uploadMultipart(source(2_000), "video/mp4", null)
                fail("expected failure")
            } catch (e: VideoMultipartException.StartUncertain) {
                assertTrue(e.cause is VideoMultipartTransportException)
            }
            assertEquals(listOf("startUpload"), service.calls.toList())
        }

    @Test
    fun `progress is monotonic over confirmed parts and ends at 1`() =
        runBlocking {
            val service = FakeService(partSize = 1_000)
            val fractions = Collections.synchronizedList(mutableListOf<Float>())
            uploader(service).uploadMultipart(source(9_500), "video/mp4", null) { fractions += it }

            assertTrue(fractions.toString(), fractions.zipWithNext().all { (a, b) -> b > a })
            assertEquals(0f, fractions.first(), 0f)
            assertEquals(1f, fractions.last(), 0f)
            assertTrue(fractions.size <= 11)
        }

    @Test
    fun `retry-after is honoured and http dates parse`() {
        assertEquals(3.0, VideoMultipartTransportException.parseRetryAfter("3")!!, 0.0)
        val now = java.time.ZonedDateTime.parse("2026-12-10T00:00:00Z")
        assertEquals(10.0, VideoMultipartTransportException.parseRetryAfter("Thu, 10 Dec 2026 00:00:10 GMT", now)!!, 0.0)
        assertEquals(null, VideoMultipartTransportException.parseRetryAfter("soon"))
    }

    @Test
    fun `plan rejects a part count that does not match the size`() {
        try {
            VideoUploadPartPlan(sizeBytes = 3_000, partSizeBytes = 1_000, partCount = 4)
            fail("expected invalid plan")
        } catch (_: VideoMultipartException.InvalidPlan) {
        }
        val plan = VideoUploadPartPlan(sizeBytes = 3_001, partSizeBytes = 1_000, partCount = 4)
        assertEquals(3_000L, plan.offset(4))
        assertEquals(1L, plan.size(4))
    }

    @Test
    fun `transient finish failure backs off honoring retry-after when status remains created`() =
        runBlocking {
            val sleeps = Collections.synchronizedList(mutableListOf<Long>())
            val service =
                FakeService(partSize = 1_000).apply {
                    finishFailure = { attempt ->
                        when (attempt) {
                            0 -> HttpStatusCode.ServiceUnavailable to "3"
                            1 -> HttpStatusCode.ServiceUnavailable to null
                            else -> null
                        }
                    }
                }
            val status =
                uploader(service, VideoMultipartConfig(sleep = { sleeps += it }))
                    .uploadMultipart(source(2_000), "video/mp4", null)

            assertEquals("job-1", status.jobId)
            assertEquals(3, service.finishCalls.get())
            assertEquals(listOf(3_000L, 2_000L), sleeps)
            assertEquals(2, service.parts.size)
            assertFalse(service.calls.contains("abortUpload"))
        }

    @Test
    fun `exhausted transient finish failures back off and surface the transport error`() =
        runBlocking {
            val sleeps = Collections.synchronizedList(mutableListOf<Long>())
            val service =
                FakeService(partSize = 1_000).apply {
                    finishFailure = { HttpStatusCode.ServiceUnavailable to null }
                }
            try {
                uploader(service, VideoMultipartConfig(sleep = { sleeps += it }))
                    .uploadMultipart(source(1_000), "video/mp4", null)
                fail("expected failure")
            } catch (e: VideoMultipartTransportException) {
                assertEquals(503, e.statusCode)
            }
            assertEquals(3, service.finishCalls.get())
            assertEquals(listOf(1_000L, 2_000L), sleeps)
            assertEquals("""{"jobId":"job-1"}""", withTimeout(5_000) { service.abortSeen.await() })
        }

    @Test
    fun `video throttle allows four concurrent uploadPart calls while abortUpload completes immediately`() =
        runBlocking {
            val inFlightParts = AtomicInteger(0)
            val peakInFlightParts = AtomicInteger(0)
            val allFourInFlight = CompletableDeferred<Unit>()
            val releaseParts = CompletableDeferred<Unit>()
            val service =
                FakeService(partSize = 1_000).apply {
                    onPartBody = { _, _ ->
                        val current = inFlightParts.incrementAndGet()
                        peakInFlightParts.accumulateAndGet(current, ::maxOf)
                        if (current == 4) {
                            allFourInFlight.complete(Unit)
                        }
                        try {
                            releaseParts.await()
                        } finally {
                            inFlightParts.decrementAndGet()
                        }
                    }
                }
            val client =
                HttpClient(MockEngine { service.handle(this, it) }) {
                    expectSuccess = false
                    installVideoServiceRequestThrottle()
                }
            try {
                val upload =
                    async(Dispatchers.IO) {
                        uploader(service, httpClientFactory = { client })
                            .uploadMultipart(source(4_000), "video/mp4", null)
                    }
                withTimeout(5_000) { allFourInFlight.await() }
                assertEquals(4, inFlightParts.get())
                assertEquals(4, peakInFlightParts.get())

                val tokens = VideoServiceTokenCache(mint = { "tok-abort" }, nowEpochSeconds = { 1_000L })
                val abortTransport = VideoMultipartTransport(client, service.json, VideoServiceUploader.VIDEO_SERVICE_URL, tokens)
                val abortOutput = withTimeout(5_000) { abortTransport.abort("job-1") }
                assertEquals("aborted", abortOutput.state)
                assertEquals(4, inFlightParts.get())

                releaseParts.complete(Unit)
                val status = withTimeout(5_000) { upload.await() }
                assertEquals("job-1", status.jobId)
                assertPartsExact(service, 4_000)
            } finally {
                releaseParts.complete(Unit)
                client.close()
            }
        }

    @Test
    fun `300 MB upload sends exact parts with bounded heap`() =
        runBlocking {
            val size = 300_000_000L
            val baseline = usedHeapAfterGc()
            var peakDelta = 0L
            val sampled = AtomicInteger()
            val service =
                FakeService(partSize = 8L * 1024 * 1024).apply {
                    heapProbe = { total ->
                        if (total > 4_000_000 && sampled.incrementAndGet() % 512 == 0) {
                            synchronized(this) { peakDelta = maxOf(peakDelta, usedHeapAfterGc() - baseline) }
                        }
                    }
                }
            uploader(service).uploadMultipart(source(size), "video/mp4", null)

            assertPartsExact(service, size)
            assertEquals(size, service.parts.sumOf { it.bytes })
            assertTrue("sampled heap ${sampled.get()} times", sampled.get() > 0)
            assertTrue("live heap grew by $peakDelta bytes", peakDelta < 32_000_000L)
            assertTrue(streams.all { it.closed })
        }

    private companion object {
        /**
         * Live heap after a full collection, via the host JVM memory bean. Reflection because
         * unit tests compile against android.jar, which has no java.lang.management.
         */
        fun usedHeapAfterGc(): Long {
            val factory = Class.forName("java.lang.management.ManagementFactory")
            val bean = factory.getMethod("getMemoryMXBean").invoke(null)
            val beanType = Class.forName("java.lang.management.MemoryMXBean")
            beanType.getMethod("gc").invoke(bean)
            val usage = beanType.getMethod("getHeapMemoryUsage").invoke(bean)
            return Class.forName("java.lang.management.MemoryUsage").getMethod("getUsed").invoke(usage) as Long
        }

        const val JOB = """{"jobId":"job-1","did":"did:plc:alice","state":"JOB_STATE_CREATED"}"""

        /** Reads a part in 64 KiB chunks (never whole) and returns its length and CRC32. */
        suspend fun drain(
            body: OutgoingContent.WriteChannelContent,
            heapProbe: ((Long) -> Unit)?,
        ): Pair<Long, Long> =
            supervisorScope {
                val channel = ByteChannel()
                val reader =
                    async(Dispatchers.IO) {
                        val crc = CRC32()
                        val buf = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val n = channel.readAvailable(buf)
                            if (n < 0) break
                            crc.update(buf, 0, n)
                            total += n
                            heapProbe?.invoke(total)
                        }
                        total to crc.value
                    }
                try {
                    withContext(Dispatchers.IO) {
                        body.writeTo(channel)
                        channel.flushAndClose()
                    }
                } catch (e: CancellationException) {
                    reader.cancel()
                    channel.cancel(e)
                    throw e
                }
                reader.await()
            }
    }
}
