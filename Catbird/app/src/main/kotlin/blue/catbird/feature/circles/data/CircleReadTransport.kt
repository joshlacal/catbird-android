package blue.catbird.feature.circles.data

import blue.catbird.BuildConfig
import blue.catbird.data.auth.SessionManager
import blue.catbird.mls.AndroidPlatformTransport
import blue.catbird.mls.MlsSdkManager
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.client.AuthMode
import blue.catbird.petrel.identity.DidDocument
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resumeWithException

internal class CircleHttpResult(
    val status: Int,
    val bytes: ByteArray,
) {
    fun requireSuccess(message: String = "The Circle service is unavailable.") {
        check(status in 200..299) { message }
    }

    fun requireObject(): CircleRawJson {
        check(status == 200) { "The Circle service is unavailable." }
        return CircleRawJson.parse(bytes)
    }
}

internal class CircleBoundSession(
    val did: String,
    val checkActive: () -> Unit,
    private val apply: suspend (String) -> CircleHttpResult = { error("Space writes are unavailable.") },
    private val postProcedure: suspend (String, String) -> CircleHttpResult = { _, _ -> error("Space procedures are unavailable.") },
    private val upload: suspend (ByteArray, String) -> CircleHttpResult = { _, _ -> error("Blob uploads are unavailable.") },
    private val get: suspend (String, Map<String, String>) -> CircleHttpResult,
) {
    suspend fun request(
        method: String,
        params: Map<String, String> = emptyMap(),
    ): CircleHttpResult {
        checkActive()
        return checked(get(method, params))
    }

    suspend fun applyWrites(body: String): CircleHttpResult {
        checkActive()
        return checked(apply(body))
    }

    suspend fun post(
        method: String,
        body: String,
    ): CircleHttpResult {
        checkActive()
        return checked(postProcedure(method, body))
    }

    suspend fun uploadBlob(
        bytes: ByteArray,
        mimeType: String,
    ): CircleHttpResult {
        checkActive()
        return checked(upload(bytes, mimeType))
    }

    private fun checked(result: CircleHttpResult): CircleHttpResult {
        checkActive()
        if (result.status == 401 || result.status == 403) {
            throw CircleAccessRequiredException(statusCode = result.status, errorCode = result.errorName())
        }
        return result
    }
}

@Singleton
internal class CircleReadTransport
    internal constructor(
        private val sessions: SessionManager,
        private val client: ATProtoClient,
        http: OkHttpClient,
        clockMs: () -> Long,
    ) {
        @Inject
        constructor(
            sessions: SessionManager,
            client: ATProtoClient,
            http: OkHttpClient,
        ) : this(sessions, client, http, { System.nanoTime() / 1_000_000L })

        private val gateway = BuildConfig.CATBIRD_GATEWAY_URL.toHttpUrl()
        private val privateHttp =
            http
                .newBuilder()
                .retryOnConnectionFailure(false)
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
        private val publicHttp = privateHttp.newBuilder().dns(AndroidPlatformTransport.PublicIpOnlyDns(http.dns)).build()
        private val capabilitiesCache =
            CoalescingLruTtlCache<Unit, CircleRawJson>(
                maxEntries = 1,
                ttlMs = CAPABILITIES_TTL_MS,
                clockMs = clockMs,
            )
        private val authorPdsCache =
            CoalescingLruTtlCache<String, HttpUrl>(
                maxEntries = AUTHOR_PDS_MAX_ENTRIES,
                ttlMs = AUTHOR_PDS_TTL_MS,
                clockMs = clockMs,
            )
        private val historicalMailboxCache =
            CoalescingLruTtlCache<Triple<String, String, String>, CircleRawJson?>(
                maxEntries = HISTORICAL_MAILBOX_MAX_ENTRIES,
                ttlMs = HISTORICAL_MAILBOX_TTL_MS,
                clockMs = clockMs,
            )
        private val selfMailboxCache =
            CoalescingLruTtlCache<Triple<String, String, String>, CircleRawJson?>(
                maxEntries = SELF_MAILBOX_MAX_ENTRIES,
                ttlMs = SELF_MAILBOX_TTL_MS,
                cacheNulls = false,
                clockMs = clockMs,
            )
        private val accountLock = Any()
        private var lastBoundDid: String? = null

        fun clearPdsCache() {
            authorPdsCache.clear()
        }

        fun bind(did: String): CircleBoundSession {
            val canonicalDid = MlsSdkManager.stripDidFragment(did)
            synchronized(accountLock) {
                if (lastBoundDid != null && lastBoundDid != canonicalDid) {
                    authorPdsCache.clear()
                }
                lastBoundDid = canonicalDid
            }
            if (client.getAuthMode() == AuthMode.OAuth) return bindDirect(did)
            val initial = sessions.getGatewaySession()
            val sessionId = initial?.gatewaySessionId
            check(initial?.did == did && !sessionId.isNullOrBlank() && client.getDid() == did) {
                "An active Circle account is required."
            }
            val checkActive = {
                val current = sessions.getGatewaySession()
                check(current?.did == did && current.gatewaySessionId == sessionId && client.getDid() == did) {
                    "The active account changed."
                }
            }
            val buildPost = { method: String, body: String ->
                Request
                    .Builder()
                    .url(
                        gateway
                            .newBuilder()
                            .addPathSegment("xrpc")
                            .addPathSegment(method)
                            .build(),
                    ).header("Authorization", "Bearer $sessionId")
                    .apply {
                        requestHeaders(method).forEach { (name, value) -> header(name, value) }
                    }.post(body.toRequestBody("application/json".toMediaType()))
                    .build()
            }
            return CircleBoundSession(
                did = did,
                checkActive = checkActive,
                apply = { read(privateHttp, buildPost(SPACE_APPLY_WRITES, it)) },
                postProcedure = { method, body -> read(privateHttp, buildPost(method, body)) },
                upload = { bytes, mimeType -> read(privateHttp, buildUploadRequest(sessionId, bytes, mimeType)) },
            ) { method, params ->
                val url =
                    gateway
                        .newBuilder()
                        .addPathSegment("xrpc")
                        .addPathSegment(method)
                        .apply {
                            params.forEach { (k, v) -> addQueryParameter(k, v) }
                        }.build()
                val request =
                    Request
                        .Builder()
                        .url(url)
                        .header("Authorization", "Bearer $sessionId")
                requestHeaders(method).forEach { (name, value) -> request.header(name, value) }
                read(privateHttp, request.build())
            }
        }

        private fun buildUploadRequest(
            sessionId: String,
            bytes: ByteArray,
            mimeType: String,
        ): Request =
            Request
                .Builder()
                .url(
                    gateway
                        .newBuilder()
                        .addPathSegment("xrpc")
                        .addPathSegment("com.atproto.repo.uploadBlob")
                        .build(),
                ).header("Authorization", "Bearer $sessionId")
                .header("Accept", "application/json")
                .post(bytes.toRequestBody(mimeType.toMediaType()))
                .build()

        private fun bindDirect(did: String): CircleBoundSession {
            val checkActive = {
                check(client.getAuthMode() == AuthMode.OAuth && client.getActiveDid() == did) { "The active account changed." }
            }
            checkActive()
            val postProc: suspend (String, String) -> CircleHttpResult = { method, body ->
                client.networkService.withDirectOAuthAccount(did) {
                    val response =
                        client.networkService.performRequest<ByteArray>(
                            method = "POST",
                            endpoint = method,
                            headers = requestHeaders(method) + ("Content-Type" to "application/json"),
                            body = body,
                        )
                    CircleHttpResult(response.responseCode, response.data ?: response.errorBody.orEmpty().encodeToByteArray())
                }
            }
            return CircleBoundSession(
                did = did,
                checkActive = checkActive,
                apply = { body -> postProc(SPACE_APPLY_WRITES, body) },
                postProcedure = postProc,
                upload = { bytes, mimeType ->
                    client.networkService.withDirectOAuthAccount(did) {
                        val response =
                            client.networkService.performRequest<ByteArray>(
                                method = "POST",
                                endpoint = "com.atproto.repo.uploadBlob",
                                headers = mapOf("Content-Type" to mimeType, "Accept" to "application/json"),
                                body = bytes,
                            )
                        CircleHttpResult(response.responseCode, response.data ?: response.errorBody.orEmpty().encodeToByteArray())
                    }
                },
            ) { method, params ->
                client.networkService.withDirectOAuthAccount(did) {
                    val response =
                        client.networkService.performRequest<ByteArray>(
                            method = "GET",
                            endpoint = method,
                            queryParams = params,
                            headers = requestHeaders(method),
                        )
                    CircleHttpResult(response.responseCode, response.data ?: response.errorBody.orEmpty().encodeToByteArray())
                }
            }
        }

        fun clearVolatileCaches() {
            capabilitiesCache.clear()
            selfMailboxCache.clear()
        }

        suspend fun publicCapabilities(): CircleRawJson =
            capabilitiesCache.getOrFetch(Unit) {
                publicGet(
                    "https://circles.catbird.blue/xrpc/blue.catbird.circle.getCapabilities".toHttpUrl(),
                ).requireObject()
            }

        suspend fun authorPds(did: String): HttpUrl {
            val canonicalDid = MlsSdkManager.stripDidFragment(did)
            return authorPdsCache.getOrFetch(canonicalDid) {
                val url = checkNotNull(AndroidPlatformTransport.buildPeerDidDocumentUrl(canonicalDid))
                val doc = DidDocument.parseBytes(publicGet(url).requireObject().raw().encodeToByteArray())
                check(doc.id.value == canonicalDid)
                checkNotNull(AndroidPlatformTransport.validatePeerPdsEndpointUrl(doc.pdsEndpointOrNull()))
            }
        }

        suspend fun mailboxRecord(
            did: String,
            pds: HttpUrl,
            key: String,
        ): CircleRawJson? {
            val cache = if (key == SELF_MAILBOX_KEY) selfMailboxCache else historicalMailboxCache
            val cacheKey = Triple(did, pds.toString(), key)
            return cache.getOrFetch(cacheKey) {
                val collection = "blue.catbird.partridge.mailboxKeys"
                val url =
                    pds
                        .newBuilder()
                        .addPathSegment("xrpc")
                        .addPathSegment("com.atproto.repo.getRecord")
                        .addQueryParameter("repo", did)
                        .addQueryParameter("collection", collection)
                        .addQueryParameter("rkey", key)
                        .build()
                val response = publicGet(url)
                if (response.status == 404 || (response.status == 400 && response.errorName() == "RecordNotFound")) {
                    null
                } else {
                    val body = response.requireObject()
                    check(body.requireField("uri").string == "at://$did/$collection/$key")
                    body.requireField("value")
                }
            }
        }

        suspend fun hasPublishedCollectionRecords(
            did: String,
            pds: HttpUrl,
            collection: String,
        ): Boolean {
            val url =
                pds
                    .newBuilder()
                    .addPathSegment("xrpc")
                    .addPathSegment("com.atproto.repo.listRecords")
                    .addQueryParameter("repo", did)
                    .addQueryParameter("collection", collection)
                    .addQueryParameter("limit", "1")
                    .build()
            val response = publicGet(url)
            if (response.status != 200) return false
            val records = runCatching { response.requireObject()["records"]?.array() }.getOrNull()
            return !records.isNullOrEmpty()
        }

        private suspend fun publicGet(url: HttpUrl): CircleHttpResult =
            read(
                publicHttp,
                Request
                    .Builder()
                    .url(url)
                    .header("Accept", "application/json")
                    .build(),
            )

        private suspend fun read(
            http: OkHttpClient,
            request: Request,
        ): CircleHttpResult =
            suspendCancellableCoroutine { continuation ->
                val call = http.newCall(request)
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(
                    object : Callback {
                        override fun onFailure(
                            call: Call,
                            e: IOException,
                        ) {
                            continuation.resumeWithException(IOException("The Circle service is unavailable."))
                        }

                        override fun onResponse(
                            call: Call,
                            response: Response,
                        ) {
                            val result =
                                runCatching {
                                    response.use {
                                        val source = it.body.source()
                                        val maxBytes =
                                            if (!it.isSuccessful) {
                                                8192L
                                            } else if (request.url.pathSegments.last() ==
                                                "$CIRCLE.getMedia"
                                            ) {
                                                20_000_000L
                                            } else {
                                                10L * 1024 * 1024
                                            }
                                        check(!source.request(maxBytes + 1)) { "The Circle response is too large." }
                                        CircleHttpResult(it.code, source.readByteArray())
                                    }
                                }
                            continuation.resumeWith(result)
                        }
                    },
                )
            }
    }

private fun requestHeaders(method: String): Map<String, String> =
    buildMap {
        put("Accept", if (method == "$CIRCLE.getMedia") "*/*" else "application/json")
        if (method.startsWith("$CIRCLE.")) put("atproto-proxy", "did:web:circles.catbird.blue#atproto_circles")
    }

internal fun CircleHttpResult.errorName(): String? = runCatching { CircleRawJson.parse(bytes)["error"]?.string }.getOrNull()

private const val SELF_MAILBOX_KEY = "self"
private const val CAPABILITIES_TTL_MS = 5L * 60 * 1000
private const val AUTHOR_PDS_TTL_MS = 10L * 60 * 1000
private const val HISTORICAL_MAILBOX_TTL_MS = 60L * 60 * 1000
private const val SELF_MAILBOX_TTL_MS = 30L * 1000
private const val AUTHOR_PDS_MAX_ENTRIES = 256
private const val HISTORICAL_MAILBOX_MAX_ENTRIES = 512
private const val SELF_MAILBOX_MAX_ENTRIES = 256
