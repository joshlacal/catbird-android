package blue.catbird.services.posting

import blue.catbird.petrel.generated.AppBskyVideoAbortUploadInput
import blue.catbird.petrel.generated.AppBskyVideoAbortUploadOutput
import blue.catbird.petrel.generated.AppBskyVideoDefsJobStatus
import blue.catbird.petrel.generated.AppBskyVideoFinishUploadInput
import blue.catbird.petrel.generated.AppBskyVideoFinishUploadOutput
import blue.catbird.petrel.generated.AppBskyVideoGetUploadStatusOutput
import blue.catbird.petrel.generated.AppBskyVideoStartUploadInput
import blue.catbird.petrel.generated.AppBskyVideoStartUploadOutput
import blue.catbird.petrel.generated.AppBskyVideoUploadPartOutput
import io.ktor.client.HttpClient
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.content.OutgoingContent
import io.ktor.http.content.TextContent
import io.ktor.http.contentLength
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.InputStream
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.Duration
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/**
 * A multipart video-service request failed. Keeps the XRPC code (including unknown future codes),
 * the HTTP status and any `Retry-After`, as Catbird iOS `VideoMultipartTransportError` does.
 */
class VideoMultipartTransportException(
    val statusCode: Int?,
    val code: String?,
    val serverMessage: String?,
    val retryAfterSeconds: Double? = null,
    val retryable: Boolean = false,
    cause: Throwable? = null,
) : Exception("Video service request failed: ${statusCode ?: "-"} ${code.orEmpty()} ${serverMessage.orEmpty()}".trimEnd(), cause) {
    val isAuthenticationFailure: Boolean get() = statusCode == HTTP_UNAUTHORIZED || code in AUTH_CODES

    /** Only a definite unsupported-method answer; nothing here switches to the single-POST route. */
    val isUnsupportedEndpoint: Boolean get() = statusCode in UNSUPPORTED_STATUSES || code in UNSUPPORTED_CODES

    /** The service answered and refused, so it did not allocate a session (4xx other than 408). */
    val isDefiniteRejection: Boolean
        get() = isUnsupportedEndpoint || (statusCode != null && statusCode in CLIENT_ERRORS && statusCode != HTTP_TIMEOUT)

    companion object {
        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_TIMEOUT = 408
        private const val HTTP_TOO_MANY = 429
        private val CLIENT_ERRORS = 400..499
        private val SERVER_ERRORS = 500..599
        private val AUTH_CODES = setOf("AuthRequired", "ExpiredToken", "InvalidToken")
        private val UNSUPPORTED_STATUSES = setOf(404, 405, 501)
        private val UNSUPPORTED_CODES = setOf("MethodNotFound", "UnsupportedMethod")

        /** 408 / 429 / 5xx / `ServiceOverloaded` are retryable (iOS VideoMultipartTransport.swift:213). */
        fun fromResponse(
            status: Int,
            body: String,
            retryAfterHeader: String?,
            json: Json,
        ): VideoMultipartTransportException {
            val fields = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            val code = fields?.field("error")
            val retryable = status == HTTP_TIMEOUT || status == HTTP_TOO_MANY || status in SERVER_ERRORS || code == "ServiceOverloaded"
            return VideoMultipartTransportException(
                statusCode = status,
                code = code,
                serverMessage = fields?.field("message"),
                retryAfterSeconds = parseRetryAfter(retryAfterHeader),
                retryable = retryable,
            )
        }

        /** Delta-seconds or an HTTP date; null when absent or unreadable. */
        fun parseRetryAfter(
            raw: String?,
            now: ZonedDateTime = ZonedDateTime.now(),
        ): Double? {
            val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return value.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
                ?: try {
                    val date = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME)
                    Duration.between(now, date).toMillis().coerceAtLeast(0) / MILLIS_PER_SECOND
                } catch (_: DateTimeParseException) {
                    null
                }
        }

        /**
         * Transport failures worth retrying: retryable service answers and connection-level faults
         * (iOS VideoMultipartTransport.swift:55-62). A file that changed while being read is not.
         */
        fun isTransient(error: Throwable): Boolean =
            when (error) {
                is VideoMultipartTransportException -> error.retryable
                is SocketTimeoutException, is SocketException, is UnknownHostException -> true
                is HttpRequestTimeoutException, is ConnectTimeoutException -> true
                else -> false
            }

        private const val MILLIS_PER_SECOND = 1000.0

        private fun JsonObject.field(name: String): String? = runCatching { this[name]?.jsonPrimitive?.contentOrNull }.getOrNull()
    }
}

/** startUpload stopped before any request was sent (token minting failed or was cancelled). */
class VideoMultipartStartNotSentException(
    cause: Throwable,
) : Exception(cause.message, cause)

/**
 * Service-auth tokens for the multipart methods: aud = the account PDS `did:web`, lxm =
 * `com.atproto.repo.uploadBlob`, 30-minute expiry (iOS MediaUploadManager.swift:511-517,
 * VideoServiceTokenProvider.swift:68). Reused until 60 s before expiry; concurrent 401s that
 * rejected the same token share one refresh.
 */
internal class VideoServiceTokenCache(
    private val mint: suspend (exp: Long) -> String,
    private val nowEpochSeconds: () -> Long,
    private val retryDelayMs: suspend (Long) -> Unit = { delay(it) },
) {
    private val mutex = Mutex()
    private var cached: String? = null
    private var cachedExpiry = 0L

    suspend fun token(
        forceRefresh: Boolean = false,
        replacing: String? = null,
    ): String =
        mutex.withLock {
            val current = cached
            val fresh = current != null && cachedExpiry - nowEpochSeconds() > MIN_REMAINING_SECONDS
            val someoneRefreshed = replacing != null && replacing != current
            val reusable = fresh && (!forceRefresh || someoneRefreshed)
            if (current != null && reusable) {
                current
            } else {
                val exp = nowEpochSeconds() + TOKEN_TTL_SECONDS
                mintWithRetry(exp).also {
                    cached = it
                    cachedExpiry = exp
                }
            }
        }

    private suspend fun mintWithRetry(exp: Long): String {
        repeat(MINT_ATTEMPTS - 1) { attempt ->
            val outcome = runCatching { mint(exp) }
            outcome.onSuccess { return it }
            val error = checkNotNull(outcome.exceptionOrNull())
            if (error is CancellationException || !VideoMultipartTransportException.isTransient(error)) throw error
            retryDelayMs(MINT_BACKOFF_MS shl attempt)
        }
        return mint(exp)
    }

    private companion object {
        const val TOKEN_TTL_SECONDS = 30 * 60L
        const val MIN_REMAINING_SECONDS = 60L
        const val MINT_ATTEMPTS = 3
        const val MINT_BACKOFF_MS = 500L
    }
}

/**
 * Direct requests to the video service's multipart methods (`app.bsky.video.startUpload`,
 * `uploadPart`, `getUploadStatus`, `finishUpload`, `abortUpload`, `getJobStatus`), mirroring
 * Catbird iOS `VideoMultipartTransport`: bearer service-auth token, one refresh-and-retry after
 * a 401 (never for startUpload, so it is never replayed), a fresh token for finishUpload,
 * per-request deadlines (30 s, 120 s for parts, 10 s for abort), responses capped at 4 MiB.
 */
internal class VideoMultipartTransport(
    private val client: HttpClient,
    private val json: Json,
    private val baseUrl: String,
    private val tokens: VideoServiceTokenCache,
) {
    suspend fun start(input: AppBskyVideoStartUploadInput): AppBskyVideoStartUploadOutput {
        // A failure here sent nothing, so the caller may report it as-is rather than "uncertain".
        val token =
            runCatching {
                currentCoroutineContext().ensureActive()
                tokens.token()
            }.getOrElse { if (it is CancellationException) throw it else throw VideoMultipartStartNotSentException(it) }
        val request = Call("startUpload", body = { json.content(AppBskyVideoStartUploadInput.serializer(), input) })
        return json.decodeOrInvalid(execute(request, token).successBody(json), AppBskyVideoStartUploadOutput.serializer())
    }

    suspend fun uploadPart(
        jobId: String,
        partNumber: Long,
        body: () -> OutgoingContent,
    ): AppBskyVideoUploadPartOutput {
        val request =
            Call(
                "uploadPart",
                query = listOf("jobId" to jobId, "partNumber" to partNumber.toString()),
                body = body,
                timeoutMs = PART_TIMEOUT_MS,
            )
        return send(request, AppBskyVideoUploadPartOutput.serializer())
    }

    suspend fun status(jobId: String): AppBskyVideoGetUploadStatusOutput =
        send(Call("getUploadStatus", HttpMethod.Get, listOf("jobId" to jobId)), AppBskyVideoGetUploadStatusOutput.serializer())

    suspend fun finish(jobId: String): AppBskyVideoFinishUploadOutput {
        val input = AppBskyVideoFinishUploadInput(jobId)
        val request = Call("finishUpload", body = { json.content(AppBskyVideoFinishUploadInput.serializer(), input) })
        return send(request, AppBskyVideoFinishUploadOutput.serializer(), forceFreshToken = true)
    }

    suspend fun abort(jobId: String): AppBskyVideoAbortUploadOutput {
        val request =
            Call(
                "abortUpload",
                body = { json.content(AppBskyVideoAbortUploadInput.serializer(), AppBskyVideoAbortUploadInput(jobId)) },
                timeoutMs = ABORT_TIMEOUT_MS,
            )
        return send(request, AppBskyVideoAbortUploadOutput.serializer())
    }

    /** Unauthenticated; accepts `{"jobStatus": {...}}` or a bare job status. */
    suspend fun jobStatus(jobId: String): AppBskyVideoDefsJobStatus {
        val text = execute(Call("getJobStatus", HttpMethod.Get, listOf("jobId" to jobId)), token = null).successBody(json)
        val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: throw invalidVideoResponse()
        return json.decodeOrInvalid((root["jobStatus"] as? JsonObject) ?: root, AppBskyVideoDefsJobStatus.serializer())
    }

    private class Call(
        val name: String,
        val method: HttpMethod = HttpMethod.Post,
        val query: List<Pair<String, String>> = emptyList(),
        val body: (() -> OutgoingContent)? = null,
        val timeoutMs: Long = REQUEST_TIMEOUT_MS,
    )

    private suspend fun <T> send(
        call: Call,
        serializer: KSerializer<T>,
        forceFreshToken: Boolean = false,
    ): T {
        var token = tokens.token(forceRefresh = forceFreshToken)
        var raw = execute(call, token)
        if (!raw.isSuccess && raw.toError(json).isAuthenticationFailure) {
            token = tokens.token(forceRefresh = true, replacing = token)
            raw = execute(call, token)
        }
        return json.decodeOrInvalid(raw.successBody(json), serializer)
    }

    private suspend fun execute(
        call: Call,
        token: String?,
    ): VideoServiceResponse {
        currentCoroutineContext().ensureActive()
        return withTimeoutOrNull(call.timeoutMs) {
            val response =
                client.request("$baseUrl/xrpc/app.bsky.video.${call.name}") {
                    method = call.method
                    call.query.forEach { (key, value) -> parameter(key, value) }
                    header(HttpHeaders.Accept, "application/json")
                    if (token != null) header(HttpHeaders.Authorization, "Bearer $token")
                    call.body?.let { setBody(it()) }
                }
            if ((response.contentLength() ?: 0L) > MAX_RESPONSE_BYTES) throw invalidVideoResponse()
            VideoServiceResponse(response.status.value, response.bodyAsText(), response.headers[HttpHeaders.RetryAfter])
        } ?: throw VideoMultipartTransportException(null, "Timeout", "${call.name} timed out", retryable = true)
    }

    companion object {
        const val REQUEST_TIMEOUT_MS = 30_000L
        const val PART_TIMEOUT_MS = 120_000L
        const val ABORT_TIMEOUT_MS = 10_000L
        const val MAX_RESPONSE_BYTES = 4L * 1024 * 1024
    }
}

private class VideoServiceResponse(
    val status: Int,
    val body: String,
    val retryAfter: String?,
) {
    val isSuccess: Boolean get() = status in 200..299

    fun toError(json: Json) = VideoMultipartTransportException.fromResponse(status, body, retryAfter, json)

    fun successBody(json: Json): String = if (isSuccess) body else throw toError(json)
}

private fun <T> Json.decodeOrInvalid(
    text: String,
    serializer: KSerializer<T>,
): T =
    try {
        decodeFromString(serializer, text)
    } catch (e: SerializationException) {
        throw invalidVideoResponse(e)
    } catch (e: IllegalArgumentException) {
        throw invalidVideoResponse(e)
    }

private fun <T> Json.decodeOrInvalid(
    element: JsonObject,
    serializer: KSerializer<T>,
): T =
    try {
        decodeFromJsonElement(serializer, element)
    } catch (e: SerializationException) {
        throw invalidVideoResponse(e)
    } catch (e: IllegalArgumentException) {
        throw invalidVideoResponse(e)
    }

private fun <T> Json.content(
    serializer: KSerializer<T>,
    value: T,
): OutgoingContent = TextContent(encodeToString(serializer, value), ContentType.Application.Json)

private fun invalidVideoResponse(cause: Throwable? = null) =
    VideoMultipartTransportException(null, "InvalidResponse", "The video service returned an unreadable response", cause = cause)

/**
 * One part's bytes, `[offset, offset + count)` of [source], streamed from a fresh stream in
 * 64 KiB chunks with a fixed `Content-Length` (application/octet-stream). Holds one 64 KiB
 * buffer, never the part. Fails with [VideoChangedDuringUploadException] if the file ends early.
 */
class VideoUploadPartBody(
    private val source: VideoUploadSource,
    private val offset: Long,
    private val count: Long,
    private val onBytesSent: (sent: Long) -> Unit = {},
) : OutgoingContent.WriteChannelContent() {
    override val contentLength: Long get() = count
    override val contentType: ContentType get() = ContentType.Application.OctetStream

    override suspend fun writeTo(channel: ByteWriteChannel) {
        source.openStream().use { input ->
            skipFully(input, offset)
            val buffer = ByteArray(BUFFER_BYTES)
            var sent = 0L
            while (sent < count) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer, 0, minOf(buffer.size.toLong(), count - sent).toInt())
                if (read < 0) throw VideoChangedDuringUploadException(source.length, offset + sent)
                channel.writeFully(buffer, 0, read)
                sent += read
                onBytesSent(sent)
            }
        }
    }

    private fun skipFully(
        input: InputStream,
        bytes: Long,
    ) {
        var remaining = bytes
        while (remaining > 0) {
            val skipped = input.skip(remaining)
            remaining -=
                when {
                    skipped > 0 -> skipped
                    input.read() >= 0 -> 1
                    else -> throw VideoChangedDuringUploadException(source.length, bytes - remaining)
                }
        }
    }

    companion object {
        const val BUFFER_BYTES = 64 * 1024
    }
}
