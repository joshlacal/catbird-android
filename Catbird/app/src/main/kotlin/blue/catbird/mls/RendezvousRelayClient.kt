package blue.catbird.mls

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import timber.log.Timber
import java.io.IOException
import java.net.URI
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Result of `POST /rendezvous` creating an ephemeral 180-second stateless channel (`seq = 1`).
 */
data class RelayRendezvousChannelCreated(
    val id: String,
    val channelUrl: String,
    val etag: String,
    val expiresInSeconds: Long,
)

/**
 * Result of conditional `GET /rendezvous/{id}` with optional `If-None-Match`.
 */
sealed interface RendezvousPollResult {
    data object NotModified : RendezvousPollResult

    data class Payload(
        val bytes: ByteArray,
        val etag: String,
        val expiresInSeconds: Long,
    ) : RendezvousPollResult {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Payload) return false
            return bytes.contentEquals(other.bytes) &&
                etag == other.etag &&
                expiresInSeconds == other.expiresInSeconds
        }

        override fun hashCode(): Int {
            var result = bytes.contentHashCode()
            result = 31 * result + etag.hashCode()
            result = 31 * result + expiresInSeconds.hashCode()
            return result
        }
    }

    data object NotFound : RendezvousPollResult
}

/**
 * Result of `PUT /rendezvous/{id}` advancing a channel (`seq = 1 -> 2` or `2 -> 3`).
 */
data class RendezvousUpdateResult(
    val etag: String,
    val expiresInSeconds: Long,
)

class RendezvousRelayException(
    val statusCode: Int,
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

/**
 * Transport contract for Draft Spec §3 stateless untrusted rendezvous relay
 * (`POST /rendezvous`, `GET/PUT/DELETE /rendezvous/{id}`).
 */
interface RendezvousRelayTransport {
    suspend fun createChannel(
        relayBaseUrl: String,
        offerBytes: ByteArray,
    ): RelayRendezvousChannelCreated

    suspend fun getChannel(
        channelUrl: String,
        ifNoneMatch: String? = null,
    ): RendezvousPollResult

    suspend fun updateChannel(
        channelUrl: String,
        payloadBytes: ByteArray,
        ifMatch: String,
    ): RendezvousUpdateResult

    suspend fun deleteChannel(channelUrl: String): Boolean
}

/**
 * Unauthenticated HTTP client for the stateless rendezvous relay (`Draft Spec §3`).
 *
 * Security guarantees:
 * - Never sends OAuth bearer tokens, DPoP headers, cookies, DIDs, or handles.
 * - Enforces `1..=16_384` byte payload bounds on both upload and download.
 * - Requires HTTPS (or loopback HTTP only when [allowLoopback] is explicitly enabled for tests).
 * - Never logs channel IDs or opaque payload bytes.
 */
@Singleton
class OkHttpRendezvousRelayClient internal constructor(
    private val httpClient: OkHttpClient,
    private val allowLoopback: Boolean,
) : RendezvousRelayTransport {
    @Inject
    constructor(httpClient: OkHttpClient) : this(httpClient = httpClient, allowLoopback = false)

    private val json =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

    companion object {
        const val MAX_PAYLOAD_BYTES: Int = 16 * 1024
        private const val RENDEZVOUS_PATH = "/rendezvous"
        private const val HEADER_EXPIRES_IN = "X-Rendezvous-Expires-In"
        private val OCTET_STREAM = "application/octet-stream".toMediaType()

        fun validateBaseUrl(
            raw: String,
            allowLoopback: Boolean = false,
        ): String {
            val trimmed = raw.trim().trimEnd('/')
            val uri =
                runCatching { URI(trimmed) }.getOrNull()
                    ?: throw IllegalArgumentException("Invalid rendezvous relay base URL")
            val scheme = uri.scheme?.lowercase().orEmpty()
            val host = uri.host?.lowercase().orEmpty()
            val isLoopback = host == "127.0.0.1" || host == "localhost" || host == "[::1]" || host == "::1"
            val schemeOk = scheme == "https" || (allowLoopback && scheme == "http" && isLoopback)
            require(schemeOk && host.isNotBlank()) { "Rendezvous relay must use HTTPS" }
            require(uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null) {
                "Rendezvous relay URL must not contain userinfo, query, or fragment"
            }
            return trimmed
        }

        fun validateChannelUrl(
            raw: String,
            allowLoopback: Boolean = false,
        ): String {
            val trimmed = raw.trim()
            val uri =
                runCatching { URI(trimmed) }.getOrNull()
                    ?: throw IllegalArgumentException("Invalid rendezvous channel URL")
            val scheme = uri.scheme?.lowercase().orEmpty()
            val host = uri.host?.lowercase().orEmpty()
            val isLoopback = host == "127.0.0.1" || host == "localhost" || host == "[::1]" || host == "::1"
            val schemeOk = scheme == "https" || (allowLoopback && scheme == "http" && isLoopback)
            require(schemeOk && host.isNotBlank()) { "Rendezvous channel must use HTTPS" }
            require(uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null) {
                "Rendezvous channel URL must not contain userinfo, query, or fragment"
            }
            val path = uri.rawPath.orEmpty()
            require(path.startsWith("$RENDEZVOUS_PATH/") && path.length > "$RENDEZVOUS_PATH/".length) {
                "Rendezvous channel URL must target /rendezvous/<id>"
            }
            return trimmed
        }

        fun normalizeEtag(raw: String?): String {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return "\"1\""
            return if (trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
                trimmed
            } else {
                "\"${trimmed.trim('"')}\""
            }
        }
    }

    override suspend fun createChannel(
        relayBaseUrl: String,
        offerBytes: ByteArray,
    ): RelayRendezvousChannelCreated =
        withContext(Dispatchers.IO) {
            require(offerBytes.isNotEmpty() && offerBytes.size <= MAX_PAYLOAD_BYTES) {
                "Rendezvous offer must be 1..=$MAX_PAYLOAD_BYTES bytes"
            }
            val base = validateBaseUrl(relayBaseUrl, allowLoopback)
            val request =
                Request
                    .Builder()
                    .url("$base$RENDEZVOUS_PATH")
                    .post(offerBytes.toRequestBody(OCTET_STREAM))
                    .header("Accept", "application/json")
                    .header("Cache-Control", "no-store")
                    .header("Referrer-Policy", "no-referrer")
                    .build()

            httpClient.newCall(request).execute().use { response ->
                val code = response.code
                val bodyString = readBoundedBodyBytes(response).toString(Charsets.UTF_8)
                if (code !in 200..299) {
                    Timber.w("Rendezvous create channel failed: HTTP %d", code)
                    throw RendezvousRelayException(code, "Rendezvous relay returned HTTP $code")
                }
                val parsed =
                    runCatching { json.decodeFromString(CreateChannelResponse.serializer(), bodyString) }
                        .getOrElse { err ->
                            throw RendezvousRelayException(code, "Malformed rendezvous create response", err)
                        }
                val resolvedUrl = resolveChannelUrl(base, parsed.url, parsed.id, response.header("Location"))
                val etag = normalizeEtag(response.header("ETag") ?: parsed.etag)
                val expiresIn =
                    response.header(HEADER_EXPIRES_IN)?.toLongOrNull()
                        ?: parsed.expiresIn
                        ?: 180L
                RelayRendezvousChannelCreated(
                    id = parsed.id,
                    channelUrl = validateChannelUrl(resolvedUrl, allowLoopback),
                    etag = etag,
                    expiresInSeconds = expiresIn,
                )
            }
        }

    override suspend fun getChannel(
        channelUrl: String,
        ifNoneMatch: String?,
    ): RendezvousPollResult =
        withContext(Dispatchers.IO) {
            val validated = validateChannelUrl(channelUrl, allowLoopback)
            val reqBuilder =
                Request
                    .Builder()
                    .url(validated)
                    .get()
                    .header("Accept", "application/octet-stream")
                    .header("Cache-Control", "no-store")
                    .header("Referrer-Policy", "no-referrer")
            if (!ifNoneMatch.isNullOrBlank()) {
                reqBuilder.header("If-None-Match", normalizeEtag(ifNoneMatch))
            }
            httpClient.newCall(reqBuilder.build()).execute().use { response ->
                when (val code = response.code) {
                    304 -> RendezvousPollResult.NotModified
                    404, 410 -> RendezvousPollResult.NotFound
                    in 200..299 -> {
                        val bytes = readBoundedBodyBytes(response)
                        if (bytes.isEmpty()) {
                            throw RendezvousRelayException(code, "Rendezvous channel payload was empty")
                        }
                        val etag = normalizeEtag(response.header("ETag"))
                        val expiresIn = response.header(HEADER_EXPIRES_IN)?.toLongOrNull() ?: 180L
                        RendezvousPollResult.Payload(
                            bytes = bytes,
                            etag = etag,
                            expiresInSeconds = expiresIn,
                        )
                    }
                    else -> {
                        Timber.w("Rendezvous GET /rendezvous/<redacted> failed: HTTP %d", code)
                        throw RendezvousRelayException(code, "Rendezvous poll failed with HTTP $code")
                    }
                }
            }
        }

    override suspend fun updateChannel(
        channelUrl: String,
        payloadBytes: ByteArray,
        ifMatch: String,
    ): RendezvousUpdateResult =
        withContext(Dispatchers.IO) {
            require(payloadBytes.isNotEmpty() && payloadBytes.size <= MAX_PAYLOAD_BYTES) {
                "Rendezvous payload must be 1..=$MAX_PAYLOAD_BYTES bytes"
            }
            val validated = validateChannelUrl(channelUrl, allowLoopback)
            val request =
                Request
                    .Builder()
                    .url(validated)
                    .put(payloadBytes.toRequestBody(OCTET_STREAM))
                    .header("Accept", "application/json")
                    .header("If-Match", normalizeEtag(ifMatch))
                    .header("Cache-Control", "no-store")
                    .header("Referrer-Policy", "no-referrer")
                    .build()

            httpClient.newCall(request).execute().use { response ->
                val code = response.code
                val bodyString = readBoundedBodyBytes(response).toString(Charsets.UTF_8)
                if (code !in 200..299) {
                    Timber.w("Rendezvous PUT /rendezvous/<redacted> failed: HTTP %d", code)
                    throw RendezvousRelayException(code, "Rendezvous update failed with HTTP $code")
                }
                val parsed =
                    runCatching { json.decodeFromString(UpdateChannelResponse.serializer(), bodyString) }
                        .getOrNull()
                val etag = normalizeEtag(response.header("ETag") ?: parsed?.etag)
                val expiresIn =
                    response.header(HEADER_EXPIRES_IN)?.toLongOrNull()
                        ?: parsed?.expiresIn
                        ?: 180L
                RendezvousUpdateResult(etag = etag, expiresInSeconds = expiresIn)
            }
        }

    override suspend fun deleteChannel(channelUrl: String): Boolean =
        withContext(Dispatchers.IO) {
            val validated = validateChannelUrl(channelUrl, allowLoopback)
            val request =
                Request
                    .Builder()
                    .url(validated)
                    .delete()
                    .header("Cache-Control", "no-store")
                    .header("Referrer-Policy", "no-referrer")
                    .build()
            runCatching {
                httpClient.newCall(request).execute().use { response ->
                    response.code == 204 || response.code == 200
                }
            }.getOrDefault(false)
        }

    private fun resolveChannelUrl(
        base: String,
        bodyUrl: String?,
        id: String,
        locationHeader: String?,
    ): String {
        val candidate = bodyUrl?.trim().takeIf { !it.isNullOrEmpty() } ?: locationHeader?.trim()
        return when {
            candidate == null -> "$base$RENDEZVOUS_PATH/$id"
            candidate.startsWith("https://") || candidate.startsWith("http://") -> candidate
            candidate.startsWith("/") -> "$base$candidate"
            else -> "$base/$candidate"
        }
    }

    private fun readBoundedBodyBytes(response: okhttp3.Response): ByteArray {
        val body = response.body ?: return ByteArray(0)
        val source = body.byteStream()
        val buffer = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(4096)
        var total = 0
        while (true) {
            val read = source.read(chunk)
            if (read <= 0) break
            total += read
            if (total > MAX_PAYLOAD_BYTES) {
                throw RendezvousRelayException(
                    response.code,
                    "Rendezvous response exceeded $MAX_PAYLOAD_BYTES byte safety bound",
                )
            }
            buffer.write(chunk, 0, read)
        }
        return buffer.toByteArray()
    }

    @Serializable
    private data class CreateChannelResponse(
        val id: String,
        val url: String? = null,
        @SerialName("expires_in")
        val expiresIn: Long? = null,
        val etag: String? = null,
    )

    @Serializable
    private data class UpdateChannelResponse(
        val etag: String? = null,
        @SerialName("expires_in")
        val expiresIn: Long? = null,
    )
}
