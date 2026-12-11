package blue.catbird.services.posting

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.InputStream
import java.util.zip.CRC32

/**
 * Pure-JVM tests for the constant-memory video upload: [VideoUploadBody] (bytes, length,
 * progress, cancellation, size mismatch) and [VideoServiceUploader] (auth, URL, decoding, errors).
 */
class VideoStreamingUploadTest {
    /** Deterministic synthetic stream of [size] bytes; never materialized. Tracks reads and close. */
    private class SyntheticStream(
        private val size: Long,
    ) : InputStream() {
        var position = 0L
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

        override fun close() {
            closed = true
        }

        companion object {
            fun byteAt(i: Long): Int = ((i * 31 + (i shr 11)) and 0xFF).toInt()
        }
    }

    private fun expectedCrc(size: Long): Long {
        val crc = CRC32()
        val buf = ByteArray(64 * 1024)
        var pos = 0L
        while (pos < size) {
            val n = minOf(buf.size.toLong(), size - pos).toInt()
            for (i in 0 until n) buf[i] = SyntheticStream.byteAt(pos + i).toByte()
            crc.update(buf, 0, n)
            pos += n
        }
        return crc.value
    }

    @Suppress("ExplicitGarbageCollectionCall") // the heap-bound assertion needs live (post-GC) usage
    private fun usedHeapAfterGc(): Long {
        System.gc()
        val rt = Runtime.getRuntime()
        return rt.totalMemory() - rt.freeMemory()
    }

    @Test
    fun `300 MB body streams exact bytes with fixed length and bounded heap`() =
        runBlocking {
            val size = 300_000_000L
            val streams = mutableListOf<SyntheticStream>()
            val source = VideoUploadSource(size, { SyntheticStream(size).also { streams += it } })
            val progress = mutableListOf<Long>()
            val body =
                VideoUploadBody(source, ContentType.parse("video/mp4")) { sent, total ->
                    assertEquals(size, total)
                    progress += sent
                }
            assertEquals(size, body.contentLength)
            assertEquals(ContentType.parse("video/mp4"), body.contentType)

            val baseline = usedHeapAfterGc()
            var peakDelta = 0L
            val channel = ByteChannel()
            val writer =
                launch(Dispatchers.IO) {
                    body.writeTo(channel)
                    channel.flushAndClose()
                }
            val crc = CRC32()
            var received = 0L
            var nextSample = 32_000_000L
            val buf = ByteArray(64 * 1024)
            withContext(Dispatchers.IO) {
                while (true) {
                    val n = channel.readAvailable(buf)
                    if (n < 0) break
                    crc.update(buf, 0, n)
                    received += n
                    if (received >= nextSample) {
                        peakDelta = maxOf(peakDelta, usedHeapAfterGc() - baseline)
                        nextSample += 32_000_000L
                    }
                }
            }
            writer.join()

            assertEquals(size, received)
            assertEquals(expectedCrc(size), crc.value)
            assertTrue("live heap grew by $peakDelta bytes", peakDelta < 32_000_000L)
            assertEquals(1, streams.size)
            assertTrue(streams.single().closed)
            assertTrue(progress.zipWithNext().all { (a, b) -> b > a })
            assertEquals(size, progress.last())
        }

    @Test
    fun `cancellation mid-stream stops reading and closes the stream`() =
        runBlocking {
            val size = 50_000_000L
            val stream = SyntheticStream(size)
            val started = CompletableDeferred<Unit>()
            val body =
                VideoUploadBody(VideoUploadSource(size, { stream }), ContentType.parse("video/mp4")) { _, _ ->
                    started.complete(Unit)
                }
            val channel = ByteChannel() // nobody reads past the internal buffer: writer suspends
            val job = launch(Dispatchers.IO) { body.writeTo(channel) }
            withTimeout(30_000) {
                started.await()
                job.cancelAndJoin()
            }

            val readAtCancel = stream.position
            assertTrue(stream.closed)
            assertTrue("read $readAtCancel of $size", readAtCancel < size)
        }

    @Test
    fun `short stream is a typed size-mismatch error`() =
        runBlocking {
            val body = VideoUploadBody(VideoUploadSource(1_000, { SyntheticStream(999) }), ContentType.parse("video/mp4"))
            val e = runCatching { drain(body) }.exceptionOrNull()
            assertTrue("got $e", e is VideoChangedDuringUploadException)
        }

    @Test
    fun `over-long stream is a typed size-mismatch error without sending extra bytes`() =
        runBlocking {
            val body = VideoUploadBody(VideoUploadSource(1_000, { SyntheticStream(200_000) }), ContentType.parse("video/mp4"))
            val e = runCatching { drain(body) }.exceptionOrNull()
            assertTrue("got $e", e is VideoChangedDuringUploadException)
        }

    private suspend fun drain(body: OutgoingContent.WriteChannelContent): Long =
        supervisorScope {
            val channel = ByteChannel()
            val reader =
                async(Dispatchers.IO) {
                    val buf = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val n = channel.readAvailable(buf)
                        if (n < 0) break
                        total += n
                    }
                    total
                }
            try {
                withContext(Dispatchers.IO) {
                    body.writeTo(channel)
                    channel.flushAndClose()
                }
            } catch (t: Throwable) {
                reader.cancel()
                channel.cancel(t)
                throw t
            }
            reader.await()
        }

    // ---- VideoServiceUploader against a mock engine ----

    private val json = Json { ignoreUnknownKeys = true }
    private val jobJson = """{"jobId":"job-1","did":"did:plc:alice","state":"JOB_STATE_CREATED"}"""

    private class Minted(
        val aud: String,
        val lxm: String,
        val exp: Long,
    )

    private fun uploader(
        engine: MockEngine,
        minted: MutableList<Minted>,
    ) = VideoServiceUploader(
        serviceAuth = { aud, lxm, exp ->
            minted += Minted(aud, lxm, exp)
            "tok-$lxm"
        },
        currentDid = { "did:plc:alice" },
        pdsUrlForDid = { "https://morel.us-east.host.bsky.network" },
        json = json,
        httpClientFactory = { HttpClient(engine) { expectSuccess = false } },
        nowEpochSeconds = { 1_000L },
    )

    @Test
    fun `upload posts to the video service with PDS-audience uploadBlob token, did, name and length`() =
        runBlocking {
            val payload = ByteArray(200_000) { (it % 97).toByte() }
            var seenBody: ByteArray? = null
            val engine =
                MockEngine { request ->
                    assertEquals(HttpMethod.Post, request.method)
                    assertEquals("video.bsky.app", request.url.host)
                    assertEquals("/xrpc/app.bsky.video.uploadVideo", request.url.encodedPath)
                    assertEquals("did:plc:alice", request.url.parameters["did"])
                    assertTrue(request.url.parameters["name"]!!.endsWith(".mp4"))
                    assertEquals("Bearer tok-com.atproto.repo.uploadBlob", request.headers[HttpHeaders.Authorization])
                    assertEquals(payload.size.toLong(), request.body.contentLength)
                    assertEquals(ContentType.parse("video/mp4"), request.body.contentType)
                    seenBody = request.body.toByteArray()
                    respond(jobJson, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
            val minted = mutableListOf<Minted>()
            val fractions = mutableListOf<Float>()

            val status =
                uploader(engine, minted).upload(
                    VideoUploadSource(payload.size.toLong(), { payload.inputStream() }),
                    "video/mp4",
                ) { fractions += it }

            assertEquals("job-1", status.jobId)
            assertArrayEquals(payload, seenBody)
            assertEquals("did:web:morel.us-east.host.bsky.network", minted.single().aud)
            assertEquals(1_000L + VideoServiceUploader.UPLOAD_TOKEN_TTL_SECONDS, minted.single().exp)
            assertTrue(fractions.zipWithNext().all { (a, b) -> b > a })
            assertEquals(1f, fractions.last(), 0f)
            assertTrue(fractions.size <= 101)
        }

    @Test
    fun `409 with an existing job is accepted and other errors are typed`() =
        runBlocking {
            val existing = MockEngine { respond("""{"jobStatus":$jobJson}""", HttpStatusCode.Conflict) }
            val source = VideoUploadSource(3, { byteArrayOf(1, 2, 3).inputStream() })
            assertEquals("job-1", uploader(existing, mutableListOf()).upload(source, "video/mp4").jobId)

            val refused =
                MockEngine {
                    respond("""{"error":"file_too_large","message":"nope"}""", HttpStatusCode.PayloadTooLarge)
                }
            try {
                uploader(refused, mutableListOf()).upload(source, "video/mp4")
                fail("expected rejection")
            } catch (e: VideoUploadRejectedException) {
                assertEquals(413, e.statusCode)
                assertEquals("file_too_large", e.error)
                assertEquals("nope", e.serverMessage)
            }
        }

    @Test
    fun `limits use a video-service token and refusals are read from non-2xx bodies`() =
        runBlocking {
            val engine =
                MockEngine { request ->
                    assertEquals("/xrpc/app.bsky.video.getUploadLimits", request.url.encodedPath)
                    assertEquals("Bearer tok-app.bsky.video.getUploadLimits", request.headers[HttpHeaders.Authorization])
                    respond("""{"canUpload":false,"message":"confirm your email"}""", HttpStatusCode.Unauthorized)
                }
            val minted = mutableListOf<Minted>()
            val limits = uploader(engine, minted).getUploadLimits()!!
            assertEquals(false, limits.canUpload)
            assertEquals("confirm your email", limits.message)
            assertEquals(VideoServiceUploader.VIDEO_SERVICE_DID, minted.single().aud)

            val broken = MockEngine { respond("<html>", HttpStatusCode.BadGateway) }
            assertNull(uploader(broken, mutableListOf()).getUploadLimits())
        }

    @Test
    fun `job status polls the video service without credentials`() =
        runBlocking {
            val engine =
                MockEngine { request ->
                    assertEquals("/xrpc/app.bsky.video.getJobStatus", request.url.encodedPath)
                    assertEquals("job-1", request.url.parameters["jobId"])
                    assertNull(request.headers[HttpHeaders.Authorization])
                    respond("""{"jobStatus":$jobJson}""", HttpStatusCode.OK)
                }
            val minted = mutableListOf<Minted>()
            assertEquals("JOB_STATE_CREATED", uploader(engine, minted).getJobStatus("job-1").state)
            assertTrue(minted.isEmpty())
        }

    @Test
    fun `cancellation propagates out of the limits call`() {
        val engine = MockEngine { throw CancellationException("stop") }
        val e = runCatching { runBlocking { uploader(engine, mutableListOf()).getUploadLimits() } }.exceptionOrNull()
        assertTrue("got $e", e is CancellationException)
    }
}
