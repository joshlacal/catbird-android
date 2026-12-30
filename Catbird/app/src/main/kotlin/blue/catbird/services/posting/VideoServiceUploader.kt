package blue.catbird.services.posting

import blue.catbird.network.RequestThrottle
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.NSID
import blue.catbird.petrel.generated.AppBskyVideoDefsJobStatus
import blue.catbird.petrel.generated.AppBskyVideoGetUploadLimitsOutput
import blue.catbird.petrel.generated.ComAtprotoServerGetServiceAuthParameters
import blue.catbird.petrel.generated.getServiceAuth
import blue.catbird.petrel.identity.IdentityResolver
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.DefaultRequest
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** The video service refused the upload (non-2xx). [error] / [serverMessage] are the XRPC error fields. */
class VideoUploadRejectedException(
    val statusCode: Int,
    val error: String?,
    val serverMessage: String?,
) : Exception("Video upload failed: HTTP $statusCode ${error ?: ""} ${serverMessage ?: ""}".trimEnd())

/**
 * Talks to the Bluesky video service directly, as upstream social-app and Catbird iOS do:
 *  - multipart upload ([uploadMultipart], the primary route; see [VideoUploadTransportMode]);
 *  - `getUploadLimits` with a service-auth token (aud = video service, lxm = getUploadLimits);
 *  - `uploadVideo` as one streaming POST with a service-auth token (aud = the account's PDS
 *    `did:web`, lxm = `com.atproto.repo.uploadBlob`) — the gateway's XRPC proxy caps bodies at
 *    11 MiB and routes `app.bsky.*` to the AppView, so uploads cannot go through it;
 *  - `getJobStatus` unauthenticated.
 * Tokens are minted through the signed-in [ATProtoClient] (`com.atproto.server.getServiceAuth`,
 * which the gateway allows for exactly these audience/lxm pairs).
 *
 * Uses its own HTTP client: the shared client strips `Authorization` on any origin other than
 * the gateway. It still installs [RequestThrottle] (upload and polling stay in the BULK lane with
 * 429 cooldowns) and has no whole-request timeout, only connect/socket idle timeouts, so a
 * 300 MB upload on a slow link is not killed at 60 s.
 */
@Singleton
class VideoServiceUploader internal constructor(
    private val serviceAuth: suspend (aud: String, lxm: String, exp: Long) -> String,
    private val currentDid: () -> String?,
    private val pdsUrlForDid: suspend (did: String) -> String,
    private val json: Json,
    httpClientFactory: () -> HttpClient = ::createVideoServiceHttpClient,
    private val videoServiceUrl: String = VIDEO_SERVICE_URL,
    private val nowEpochSeconds: () -> Long = { System.currentTimeMillis() / 1000 },
    private val multipartFactory: (VideoMultipartTransport) -> VideoMultipartUpload = { VideoMultipartUpload(it) },
) {
    @Inject
    constructor(atProtoClient: ATProtoClient, json: Json) : this(
        serviceAuth = { aud, lxm, exp -> mintServiceAuth(atProtoClient, aud, lxm, exp) },
        currentDid = { atProtoClient.networkService.getDid() },
        pdsUrlForDid = { did -> identityResolver.resolveDidToPdsUrl(did) },
        json = json,
    )

    private val client by lazy(httpClientFactory)

    /** The service's limits answer, or null when it could not be fetched or read (upload proceeds). */
    suspend fun getUploadLimits(): AppBskyVideoGetUploadLimitsOutput? =
        runCatching {
            val token = serviceAuth(VIDEO_SERVICE_DID, LXM_GET_UPLOAD_LIMITS, nowEpochSeconds() + LIMITS_TOKEN_TTL_SECONDS)
            val response =
                client.get("$videoServiceUrl/xrpc/$LXM_GET_UPLOAD_LIMITS") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    header(HttpHeaders.Accept, "application/json")
                }
            // A refusal (e.g. unconfirmed email) arrives as a non-2xx carrying canUpload=false.
            json.decodeFromString(AppBskyVideoGetUploadLimitsOutput.serializer(), response.bodyAsText())
        }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrNull()

    /**
     * Legacy route, used only when [VideoUploadTransportMode.LEGACY] is chosen explicitly.
     * Streams [source] to `app.bsky.video.uploadVideo` and returns the job status. [onProgress]
     * gets the sent fraction (0..1), monotonic, at most once per whole percent.
     */
    suspend fun upload(
        source: VideoUploadSource,
        mimeType: String,
        onProgress: (Float) -> Unit = {},
    ): AppBskyVideoDefsJobStatus {
        val did = checkNotNull(currentDid()) { "Video upload needs a signed-in account" }
        val pdsHost = Url(pdsUrlForDid(did)).host
        val token = serviceAuth("did:web:$pdsHost", LXM_UPLOAD_BLOB, nowEpochSeconds() + UPLOAD_TOKEN_TTL_SECONDS)
        var lastPercent = -1
        val body =
            VideoUploadBody(source, ContentType.parse(mimeType)) { sent, total ->
                val percent = if (total <= 0) 100 else (sent * 100 / total).toInt()
                if (percent > lastPercent) {
                    lastPercent = percent
                    onProgress(percent / 100f)
                }
            }
        val response =
            client.post("$videoServiceUrl/xrpc/$LXM_UPLOAD_VIDEO") {
                parameter("did", did)
                parameter("name", "${UUID.randomUUID()}.mp4")
                header(HttpHeaders.Authorization, "Bearer $token")
                header(HttpHeaders.Accept, "application/json")
                setBody(body)
            }
        val status = response.status.value
        // 409: a re-sent identical video reports its existing job (sometimes already complete).
        val jobStatus =
            when {
                status in 200..299 -> decodeJobStatus(response.bodyAsText())
                status == 409 -> runCatching { decodeJobStatus(response.bodyAsText()) }.getOrNull()
                else -> null
            }
        return jobStatus ?: throw rejected(response)
    }

    /**
     * The primary route: `app.bsky.video` multipart upload (start, parts, finish) via
     * [VideoMultipartUpload]. Same token pair as [upload] (aud = account PDS `did:web`, lxm =
     * `com.atproto.repo.uploadBlob`). [onProgress] gets confirmed part bytes as 0..1, monotonic.
     */
    suspend fun uploadMultipart(
        source: VideoUploadSource,
        mimeType: String,
        durationMs: Long?,
        onProgress: (Float) -> Unit = {},
    ): AppBskyVideoDefsJobStatus {
        val did = checkNotNull(currentDid()) { "Video upload needs a signed-in account" }
        val pdsAudience = "did:web:${Url(pdsUrlForDid(did)).host}"
        val tokens =
            VideoServiceTokenCache(
                mint = { exp -> serviceAuth(pdsAudience, LXM_UPLOAD_BLOB, exp) },
                nowEpochSeconds = nowEpochSeconds,
            )
        val transport = VideoMultipartTransport(client, json, videoServiceUrl, tokens)
        return multipartFactory(transport).run(source, mimeType, did, durationMs, onProgress)
    }

    suspend fun getJobStatus(jobId: String): AppBskyVideoDefsJobStatus {
        val response =
            client.get("$videoServiceUrl/xrpc/$LXM_GET_JOB_STATUS") {
                parameter("jobId", jobId)
                header(HttpHeaders.Accept, "application/json")
            }
        if (response.status.value !in 200..299) throw rejected(response)
        return decodeJobStatus(response.bodyAsText())
    }

    /** Accepts both `{"jobStatus": {...}}` (lexicon output) and a bare job status object. */
    internal fun decodeJobStatus(text: String): AppBskyVideoDefsJobStatus {
        val root = json.parseToJsonElement(text).jsonObject
        val status = (root["jobStatus"] as? JsonObject) ?: root
        return json.decodeFromJsonElement(AppBskyVideoDefsJobStatus.serializer(), status)
    }

    private suspend fun rejected(response: HttpResponse): VideoUploadRejectedException {
        val fields = runCatching { json.parseToJsonElement(response.bodyAsText()).jsonObject }.getOrNull()
        return VideoUploadRejectedException(
            statusCode = response.status.value,
            error = fields?.get("error")?.jsonPrimitive?.contentOrNull,
            serverMessage = fields?.get("message")?.jsonPrimitive?.contentOrNull,
        )
    }

    companion object {
        const val VIDEO_SERVICE_URL = "https://video.bsky.app"
        const val VIDEO_SERVICE_DID = "did:web:video.bsky.app"
        const val LXM_UPLOAD_BLOB = "com.atproto.repo.uploadBlob"
        const val LXM_UPLOAD_VIDEO = "app.bsky.video.uploadVideo"
        const val LXM_GET_UPLOAD_LIMITS = "app.bsky.video.getUploadLimits"
        const val LXM_GET_JOB_STATUS = "app.bsky.video.getJobStatus"

        /** Upstream social-app mints the upload token for 30 minutes. */
        const val UPLOAD_TOKEN_TTL_SECONDS = 30 * 60L
        const val LIMITS_TOKEN_TTL_SECONDS = 5 * 60L

        private val identityResolver by lazy { IdentityResolver() }

        private suspend fun mintServiceAuth(
            client: ATProtoClient,
            aud: String,
            lxm: String,
            exp: Long,
        ): String {
            val response =
                client.com.atproto.server.getServiceAuth(
                    ComAtprotoServerGetServiceAuthParameters(aud = aud, exp = exp, lxm = NSID.parse(lxm)),
                )
            return response.data?.token
                ?: throw VideoUploadRejectedException(response.responseCode, "service_auth_failed", response.errorBody)
        }
    }
}

private const val VIDEO_INTERACTIVE_MAX_CONCURRENT = 2
private const val VIDEO_BULK_MAX_CONCURRENT = 4

internal fun HttpClientConfig<*>.installVideoServiceRequestThrottle() {
    install(RequestThrottle) {
        interactiveMaxConcurrent = VIDEO_INTERACTIVE_MAX_CONCURRENT
        bulkMaxConcurrent = VIDEO_BULK_MAX_CONCURRENT
    }
}

internal fun createVideoServiceHttpClient(): HttpClient =
    HttpClient(Android) {
        installVideoServiceRequestThrottle()
        install(DefaultRequest) {
            header("User-Agent", "Catbird/${blue.catbird.BuildConfig.VERSION_NAME} (Android)")
        }
        install(HttpTimeout) {
            connectTimeoutMillis = 30_000
            socketTimeoutMillis = 60_000
        }
        engine {
            connectTimeout = 30_000
            socketTimeout = 60_000
        }
        followRedirects = false
        expectSuccess = false
    }

/**
 * Multipart is the only route the app selects, as in Catbird iOS (MediaUploadManager.swift:347,
 * default `.multipart`; `.legacy` is an explicit rollback no caller passes) and upstream
 * social-app (a9c502c). Nothing falls back to [LEGACY] automatically: an uncertain or refused
 * multipart start is surfaced, never replayed through the single POST.
 */
enum class VideoUploadTransportMode { MULTIPART, LEGACY }
