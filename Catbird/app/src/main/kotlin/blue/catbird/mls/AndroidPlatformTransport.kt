package blue.catbird.mls

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.CacheControl
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import timber.log.Timber
import java.io.IOException
import java.net.InetAddress
import java.net.URLEncoder
import java.net.UnknownHostException
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.Locale
import java.util.UUID

/**
 * Clean-slate OkHttp [PlatformTransport] and [PushFetchTransport] implementation.
 *
 * Preserves all request and response HTTP headers verbatim (including
 * `Atproto-Space-Mac` and `Atproto-Space-Credential`), scopes gateway/PDS bearer
 * tokens strictly to the configured PDS/gateway origin (`D1`), mints short-lived
 * `com.atproto.server.getServiceAuth` tokens for home-`mls-ds` `blue.catbird.chat.*`
 * calls, manages a single home-`mls-ds` realtime WebSocket subscription, and
 * supports bounded FCM catch-up fetches (`G1`, `I10`, `ADR-009`).
 */
class AndroidPlatformTransport(
    private val okHttpClient: OkHttpClient,
    private val authHeaderProvider: () -> String?,
    private val defaultHomeDsEndpoint: String = "https://chat.catbird.blue",
    private val pdsEndpointProvider: (() -> String?)? = null,
    private val homeDsDidProvider: (() -> String)? = null,
    private val onRealtimeFrame: ((ByteArray) -> Unit)? = null,
    private val accountDid: String? = null,
    private val accountPdsEndpoint: String? = null,
    private val cachePushReadToken: ((String, Long) -> Unit)? = null,
) : PlatformTransport,
    PushFetchTransport {
    private val signedReadClient = okHttpClient.newBuilder().followRedirects(false).build()
    private val peerFetchClient =
        okHttpClient
            .newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .dns(PublicIpOnlyDns(okHttpClient.dns))
            .build()
    private val wsLock = Any()

    internal class PublicIpOnlyDns(
        private val delegate: Dns,
    ) : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            if (!isValidPublicDomainHostname(hostname)) {
                throw UnknownHostException("Refused non-public peer hostname: $hostname")
            }
            val resolved = delegate.lookup(hostname)
            if (resolved.isEmpty() || resolved.any { !isPublicIpAddress(it) }) {
                throw UnknownHostException("Refused non-public resolved IP for peer hostname: $hostname")
            }
            return resolved
        }
    }

    private var activeWebSocket: WebSocket? = null

    override fun executeHttp(request: PlatformHttpRequest): PlatformHttpResponse {
        val method = request.method.trim().uppercase()
        val contentTypeHeader =
            request.headers
                .firstOrNull {
                    it.name.equals("Content-Type", ignoreCase = true)
                }?.value
        val requestBody =
            when {
                request.body != null -> request.body!!.toRequestBody(contentTypeHeader?.toMediaTypeOrNull())
                method == "POST" || method == "PUT" || method == "PATCH" -> ByteArray(0).toRequestBody(null)
                else -> null
            }

        val spaceCredential =
            request.headers.any {
                it.name.equals("Authorization", ignoreCase = true) &&
                    it.value.startsWith("Atproto-Space-Credential ", ignoreCase = true)
            }
        val isDelegationTokenRequest = extractXrpcNsid(request.url) == GET_DELEGATION_TOKEN_NSID
        val target = if (spaceCredential) personalSpaceReadUrl(request, method) else request.url
        val builder =
            Request
                .Builder()
                .url(target)
                .method(method, requestBody)

        val hasAuthHeader = applyPlatformRequestHeaders(builder, request.headers, isDelegationTokenRequest)
        if (!hasAuthHeader) {
            resolveOutboundAuthorizationHeader(request.url)?.let { authValue ->
                builder.addHeader("Authorization", authValue)
            }
        }

        val hasChatReadProof = request.headers.any { it.name.equals("catbird-chat-read", true) }
        val client = if (spaceCredential || hasChatReadProof || isDelegationTokenRequest) signedReadClient else okHttpClient
        return executeOkHttpCall(client, builder.build())
    }

    // Nest accepts the signed-in session for OAuth requests. A signed personal Space read
    // instead authenticates directly to the account PDS with a proof-bound credential.
    private fun personalSpaceReadUrl(
        request: PlatformHttpRequest,
        method: String,
    ): String {
        val pds = accountPdsEndpoint?.toHttpUrlOrNull()
        val url = request.url.toHttpUrlOrNull()
        val gateway = pdsEndpointProvider?.invoke()
        val audience = request.headers.singleOrNull { it.name.equals("Atproto-Space-Audience", true) }?.value
        check(
            method == "GET" &&
                pds != null &&
                pds.isHttps &&
                url != null &&
                accountDid != null &&
                audience == accountDid &&
                extractXrpcNsid(request.url)?.startsWith("com.atproto.space.") == true &&
                (sameOrigin(request.url, pds.toString()) || (gateway != null && sameOrigin(request.url, gateway))),
        ) {
            "The signed personal Space read did not match this account's verified PDS."
        }
        return pds
            .newBuilder()
            .encodedPath(pds.encodedPath.trimEnd('/') + url.encodedPath)
            .encodedQuery(url.encodedQuery)
            .build()
            .toString()
    }

    override fun connectRealtimeStream(
        homeDsEndpoint: String,
        cursorSeq: Long?,
    ) {
        val wsUrl = buildRealtimeWsUrl(homeDsEndpoint, cursorSeq)
        val reqBuilder = Request.Builder().url(wsUrl)
        val httpEquivUrl = "${homeDsEndpoint.trim().trimEnd('/')}/xrpc/blue.catbird.chat.subscribeEvents"
        resolveOutboundAuthorizationHeader(httpEquivUrl)?.let { authValue ->
            reqBuilder.addHeader("Authorization", authValue)
        }

        synchronized(wsLock) {
            activeWebSocket?.close(1000, "reconnecting")
            activeWebSocket =
                okHttpClient.newWebSocket(
                    reqBuilder.build(),
                    object : WebSocketListener() {
                        override fun onMessage(
                            webSocket: WebSocket,
                            text: String,
                        ) {
                            onRealtimeFrame?.invoke(text.toByteArray(Charsets.UTF_8))
                        }

                        override fun onMessage(
                            webSocket: WebSocket,
                            bytes: ByteString,
                        ) {
                            onRealtimeFrame?.invoke(bytes.toByteArray())
                        }

                        override fun onFailure(
                            webSocket: WebSocket,
                            t: Throwable,
                            response: Response?,
                        ) {
                            Timber.w(t, "MLS realtime stream disconnected (code=%s)", response?.code)
                        }
                    },
                )
        }
    }

    override fun disconnectRealtimeStream() {
        synchronized(wsLock) {
            activeWebSocket?.close(1000, "client_disconnect")
            activeWebSocket = null
        }
    }

    override fun fetchMissingEntries(
        canonicalQuery: String,
        readHeaders: List<PlatformHttpHeader>,
        chatDpopToken: String,
    ): PushFetchBundle {
        val base = defaultHomeDsEndpoint.trimEnd('/')
        if (canonicalQuery.isEmpty() ||
            canonicalQuery.contains('#') ||
            canonicalQuery.any { it.isWhitespace() }
        ) {
            throw MlsException.InvalidInput("Malformed signed getEntries query")
        }
        val url = "$base/xrpc/blue.catbird.chat.getEntries?$canonicalQuery"
        if (url.toHttpUrlOrNull()?.encodedQuery != canonicalQuery) {
            throw MlsException.InvalidInput("Push catch-up requires the exact signed query.")
        }
        val expectedReadHeaders = setOf("catbird-chat-read", "catbird-chat-read-signature")
        val headerNames = readHeaders.map { it.name.lowercase() }.toSet()
        val hasValidReadProof =
            readHeaders.size == expectedReadHeaders.size &&
                headerNames == expectedReadHeaders &&
                readHeaders.all { it.value.isNotBlank() }
        if (!hasValidReadProof || chatDpopToken.isBlank()) {
            throw MlsException.InvalidInput("Push catch-up requires the device read proof and cached service token.")
        }
        val headers = readHeaders + PlatformHttpHeader("Authorization", formatBearerOrDpop(chatDpopToken))
        val resp =
            executeHttp(
                PlatformHttpRequest(
                    method = "GET",
                    url = url,
                    headers = headers,
                    body = null,
                ),
            )
        if (resp.status.toInt() !in 200..299) {
            throw MlsException.Internal("Push catch-up getEntries HTTP ${resp.status}")
        }
        return decodePushGetEntriesBundle(resp.body.toString(Charsets.UTF_8))
    }

    /**
     * `ADR-009`: Peer device authorization keys live in public `blue.catbird.chat.device`
     * records on the peer's hosting PDS (`com.atproto.repo.listRecords`), never on `mls-ds`.
     */
    override fun getAuthorizedDeviceKeys(
        did: String,
        chatDpopToken: String?,
    ): List<AuthorizedPeerDeviceKey> {
        val normalizedDid = did.trim()
        if (normalizedDid.isEmpty() || normalizedDid.contains('#')) return emptyList()
        val pdsUrl = resolvePeerPdsEndpoint(normalizedDid) ?: return emptyList()
        val listUrl =
            pdsUrl
                .newBuilder()
                .addPathSegment("xrpc")
                .addPathSegment("com.atproto.repo.listRecords")
                .addQueryParameter("repo", normalizedDid)
                .addQueryParameter("collection", "blue.catbird.chat.device")
                .addQueryParameter("limit", "100")
                .build()
        val req =
            Request
                .Builder()
                .url(listUrl)
                .get()
                .header("Accept", "application/json")
                .build()
        val bodyStr =
            runCatching {
                peerFetchClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return emptyList()
                    resp.body?.string()
                }
            }.getOrNull() ?: return emptyList()

        return decodeAuthorizedDeviceRecordsFromListRecordsJson(normalizedDid, bodyStr)
    }

    private fun resolveOutboundAuthorizationHeader(targetUrl: String): String? {
        if (pdsEndpointProvider == null) {
            return authHeaderProvider()?.takeIf { it.isNotBlank() }
        }
        val sessionAuth = authHeaderProvider()?.takeIf { it.isNotBlank() } ?: return null
        val pdsEndpoint = pdsEndpointProvider.invoke()?.takeIf { it.isNotBlank() }
        if ((pdsEndpoint != null && sameOrigin(targetUrl, pdsEndpoint)) ||
            (pdsEndpoint == null && sameOrigin(targetUrl, DEFAULT_NEST_GATEWAY_ORIGIN))
        ) {
            return sessionAuth
        }
        if (pdsEndpoint != null &&
            !sameOrigin(pdsEndpoint, DEFAULT_NEST_GATEWAY_ORIGIN) &&
            sameOrigin(targetUrl, DEFAULT_NEST_GATEWAY_ORIGIN)
        ) {
            val nsid = extractXrpcNsid(targetUrl)
            if (nsid != null &&
                (
                    nsid.startsWith("blue.catbird.push.") ||
                        nsid == MlsWorkspaceBridge.REQUEST_WORKSPACE_ADMISSION_NSID
                )
            ) {
                val aud =
                    if (nsid == MlsWorkspaceBridge.REQUEST_WORKSPACE_ADMISSION_NSID) {
                        "$DEFAULT_NEST_GATEWAY_DID#atproto_gateway"
                    } else {
                        DEFAULT_NEST_GATEWAY_DID
                    }
                return mintChatServiceAuthHeader(
                    pdsEndpoint = pdsEndpoint,
                    sessionAuthHeader = sessionAuth,
                    aud = aud,
                    lxm = nsid,
                )
            }
        }
        if (sameOrigin(targetUrl, defaultHomeDsEndpoint) && pdsEndpoint != null) {
            val nsid = extractXrpcNsid(targetUrl)
            if (nsid != null && (nsid.startsWith("blue.catbird.chat.") || nsid.startsWith("blue.catbird.partridge."))) {
                return mintChatServiceAuthHeader(
                    pdsEndpoint = pdsEndpoint,
                    sessionAuthHeader = sessionAuth,
                    aud = chatServiceAuthAudience(),
                    lxm = nsid,
                )
            }
        }
        return null
    }

    /** Warm the method-bound getEntries credential during an authenticated foreground session. */
    internal fun warmPushReadToken() {
        val cache = cachePushReadToken
        val pds = pdsEndpointProvider?.invoke()?.takeIf { it.isNotBlank() }
        val auth = authHeaderProvider()?.takeIf { it.isNotBlank() }
        if (cache != null && pds != null && auth != null) {
            val aud = chatServiceAuthAudience()
            val lxm = "blue.catbird.chat.getEntries"
            // A service token can be spent once. Reserve a separate issuance for the push process.
            val token = mintChatServiceAuthHeader(pds, auth, aud, lxm)?.removePrefix("Bearer ")
            if (token != null) {
                pushReadExpiry(token, accountDid, aud, lxm)?.let { cache(token, it) }
            }
        }
    }

    /**
     * The `getServiceAuth` audience for chat calls. An OAuth `rpc` permission can only name a service
     * as `did#service`, and the PDS compares the two as whole strings, so a plain DID is refused for
     * anyone who signed in with the narrow chat permission. The delivery service accepts both forms.
     */
    private fun chatServiceAuthAudience(): String = "${stripDidFragment(homeDsDidProvider?.invoke() ?: DEFAULT_HOME_DS_DID)}#atproto_mls"

    private fun mintChatServiceAuthHeader(
        pdsEndpoint: String,
        sessionAuthHeader: String,
        aud: String,
        lxm: String,
    ): String? {
        val encodedAud = URLEncoder.encode(aud, StandardCharsets.UTF_8.name())
        val encodedLxm = URLEncoder.encode(lxm, StandardCharsets.UTF_8.name())
        val url = "${pdsEndpoint.trimEnd('/')}/xrpc/com.atproto.server.getServiceAuth?aud=$encodedAud&lxm=$encodedLxm"
        val req =
            Request
                .Builder()
                .url(url)
                .get()
                .header("Authorization", sessionAuthHeader)
                .header("Accept", "application/json")
                .build()
        return runCatching {
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val raw = resp.body?.string().orEmpty()
                val token =
                    lenientJson
                        .parseToJsonElement(raw)
                        .jsonObject["token"]
                        ?.jsonPrimitive
                        ?.contentOrNull
                token?.takeIf { it.isNotBlank() }?.let { "Bearer $it" }
            }
        }.getOrNull()
    }

    private fun resolvePeerPdsEndpoint(did: String): HttpUrl? {
        val docUrl = buildPeerDidDocumentUrl(did) ?: return null
        val req =
            Request
                .Builder()
                .url(docUrl)
                .get()
                .header("Accept", "application/json")
                .build()
        val rawDoc =
            runCatching {
                peerFetchClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    resp.body?.string()
                }
            }.getOrNull() ?: return null

        return runCatching {
            val docObj = lenientJson.parseToJsonElement(rawDoc).jsonObject
            val docId = docObj["id"]?.jsonPrimitive?.contentOrNull?.trim()
            if (docId.isNullOrEmpty() || docId.contains('#') || !MlsSdkManager.canonicalDidEquals(docId, did)) {
                return@runCatching null
            }
            val services = docObj["service"]?.jsonArray ?: return@runCatching null
            services.firstNotNullOfOrNull { elem ->
                val svc = elem.jsonObject
                val id = svc["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val type = svc["type"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if ((id == "#atproto_pds" || id == "$docId#atproto_pds" || id == "$did#atproto_pds") &&
                    type == "AtprotoPersonalDataServer"
                ) {
                    validatePeerPdsEndpointUrl(svc["serviceEndpoint"]?.jsonPrimitive?.contentOrNull)
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    companion object {
        private const val DEFAULT_NEST_GATEWAY_ORIGIN = "https://api.catbird.blue"
        private const val DEFAULT_NEST_GATEWAY_DID = "did:web:api.catbird.blue"
        private const val DEFAULT_HOME_DS_DID = "did:web:chat.catbird.blue"
        internal const val GET_DELEGATION_TOKEN_NSID = "com.atproto.space.getDelegationToken"
        internal const val OD1C_NO_DEDUP_HEADER = "x-catbird-no-dedup"
        internal const val OD1C_NO_STORE_CACHE_CONTROL = "no-store, no-cache, max-age=0"
        private val DID_PLC_SUFFIX_REGEX = Regex("^[a-z2-7]{24}$")
        private val DNS_LABEL_REGEX = Regex("^[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?$")
        private val RESERVED_LOCAL_SUFFIXES = listOf(".localhost", ".local", ".internal", ".home.arpa", ".lan", ".arpa")
        private val lenientJson = Json { ignoreUnknownKeys = true }

        private fun executeOkHttpCall(
            client: OkHttpClient,
            request: Request,
        ): PlatformHttpResponse =
            try {
                client.newCall(request).execute().use { response ->
                    val headers =
                        List(response.headers.size) { index ->
                            PlatformHttpHeader(response.headers.name(index), response.headers.value(index))
                        }
                    PlatformHttpResponse(
                        status = response.code.toUShort(),
                        headers = headers,
                        body = response.body.bytes(),
                    )
                }
            } catch (_: IOException) {
                // A lost response leaves the request outcome unknown. UniFFI cannot lift thrown flat MLSErrors.
                PlatformHttpResponse(
                    status = 503u,
                    headers = listOf(PlatformHttpHeader("Content-Type", "application/json")),
                    body =
                        (
                            """{"error":"ServiceUnavailable",""" +
                                """"message":"No response was received. Retry to confirm the result."}"""
                        ).encodeToByteArray(),
                )
            }

        private fun pushReadExpiry(
            token: String,
            accountDid: String?,
            aud: String,
            lxm: String,
        ): Long? =
            runCatching {
                val parts = token.split('.')
                val claims =
                    if (parts.size == 3) {
                        lenientJson.parseToJsonElement(Base64.getUrlDecoder().decode(parts[1]).decodeToString()).jsonObject
                    } else {
                        null
                    }
                val matchesClaims =
                    claims != null &&
                        claims["iss"]?.jsonPrimitive?.contentOrNull == accountDid &&
                        claims["aud"]?.jsonPrimitive?.contentOrNull == aud &&
                        claims["lxm"]?.jsonPrimitive?.contentOrNull == lxm
                val exp = if (matchesClaims) claims["exp"]?.jsonPrimitive?.longOrNull else null
                exp?.let { Math.multiplyExact(it, 1000L) }?.takeIf { it > System.currentTimeMillis() }
            }.getOrNull()

        private fun formatBearerOrDpop(token: String): String {
            val trimmed = token.trim()
            return if (trimmed.startsWith("DPoP ", ignoreCase = true) || trimmed.startsWith("Bearer ", ignoreCase = true)) {
                trimmed
            } else {
                "Bearer $trimmed"
            }
        }

        private fun buildRealtimeWsUrl(
            homeDsEndpoint: String,
            cursorSeq: Long?,
        ): String {
            val normalized = homeDsEndpoint.trim().trimEnd('/')
            val wsBase =
                when {
                    normalized.startsWith("https://", ignoreCase = true) -> "wss://" + normalized.substring(8)
                    normalized.startsWith("http://", ignoreCase = true) -> "ws://" + normalized.substring(7)
                    normalized.startsWith("wss://", ignoreCase = true) || normalized.startsWith("ws://", ignoreCase = true) -> normalized
                    else -> "wss://$normalized"
                }
            val query = cursorSeq?.let { "?cursor=$it" } ?: ""
            return "$wsBase/xrpc/blue.catbird.chat.subscribeEvents$query"
        }

        internal fun buildPeerDidDocumentUrl(did: String): HttpUrl? {
            if (did.isEmpty() || did != did.trim() || did.contains('#')) return null
            return when {
                did.startsWith("did:plc:") -> {
                    val suffix = did.removePrefix("did:plc:")
                    if (!DID_PLC_SUFFIX_REGEX.matches(suffix)) return null
                    HttpUrl
                        .Builder()
                        .scheme("https")
                        .host("plc.directory")
                        .addPathSegment(did)
                        .build()
                }
                did.startsWith("did:web:") -> {
                    val rawHost = did.removePrefix("did:web:")
                    if (!isValidPublicDomainHostname(rawHost)) return null
                    HttpUrl
                        .Builder()
                        .scheme("https")
                        .host(rawHost.lowercase(Locale.ROOT))
                        .addPathSegment(".well-known")
                        .addPathSegment("did.json")
                        .build()
                }
                else -> null
            }
        }

        internal fun validatePeerPdsEndpointUrl(rawEndpoint: String?): HttpUrl? {
            val trimmed = rawEndpoint?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            if (trimmed.contains('\\') || trimmed.any { it.isWhitespace() || it.isISOControl() }) return null
            val withoutTrailingSlash = trimmed.trimEnd('/')
            val afterScheme = withoutTrailingSlash.substringAfter("://", "")
            val rawPath = afterScheme.substringAfter('/', "")
            if (rawPath.isNotEmpty()) {
                val rawSegments = rawPath.split('/')
                if (rawSegments.any { seg ->
                        val lower = seg.lowercase(Locale.ROOT)
                        seg.isEmpty() ||
                            seg == "." ||
                            seg == ".." ||
                            lower.contains("%2e") ||
                            lower.contains("%2f") ||
                            lower.contains("%5c")
                    }
                ) {
                    return null
                }
            }
            val parsed = withoutTrailingSlash.toHttpUrlOrNull() ?: return null
            if (!parsed.isHttps) return null
            if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return null
            if (parsed.encodedQuery != null || parsed.fragment != null) return null
            if (!isValidPublicDomainHostname(parsed.host)) return null
            if (parsed.pathSegments.any { it == "." || it == ".." }) return null
            return parsed
        }

        internal fun isValidPublicDomainHostname(rawHost: String): Boolean {
            if (rawHost.isEmpty() || rawHost.length > 253) return false
            if (rawHost.any {
                    it.isWhitespace() ||
                        it.isISOControl() ||
                        it == ':' ||
                        it == '/' ||
                        it == '?' ||
                        it == '#' ||
                        it == '@' ||
                        it == '%' ||
                        it == '\\' ||
                        it == '[' ||
                        it == ']'
                }
            ) {
                return false
            }
            val lower = rawHost.lowercase(Locale.ROOT)
            if (lower == "localhost" || RESERVED_LOCAL_SUFFIXES.any { lower.endsWith(it) }) {
                return false
            }
            val labels = lower.split('.')
            if (labels.size < 2) return false
            if (labels.any { !DNS_LABEL_REGEX.matches(it) }) return false
            val tld = labels.last()
            // Reject numeric/hex/octal IPv4 literals: valid public DNS TLDs are alphabetic or punycode.
            val isValidTld =
                (tld.length >= 2 && tld.all { it in 'a'..'z' }) ||
                    (tld.startsWith("xn--") && tld.length > 4)
            return isValidTld
        }

        internal fun isPublicIpAddress(address: InetAddress): Boolean {
            if (address.isAnyLocalAddress ||
                address.isLoopbackAddress ||
                address.isLinkLocalAddress ||
                address.isSiteLocalAddress ||
                address.isMulticastAddress
            ) {
                return false
            }
            val bytes = address.address
            return when (bytes.size) {
                4 -> isPublicIpv4Bytes(bytes)
                16 -> isPublicIpv6Bytes(bytes)
                else -> false
            }
        }

        private fun isPublicIpv4Bytes(bytes: ByteArray): Boolean {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            val b2 = bytes[2].toInt() and 0xFF
            return when {
                b0 == 0 -> false // 0.0.0.0/8 "this network"
                b0 == 10 -> false // 10.0.0.0/8 RFC 1918
                b0 == 100 && (b1 and 0xC0) == 64 -> false // 100.64.0.0/10 CGNAT RFC 6598
                b0 == 127 -> false // 127.0.0.0/8 loopback
                b0 == 169 && b1 == 254 -> false // 169.254.0.0/16 link-local / metadata
                b0 == 172 && (b1 and 0xF0) == 16 -> false // 172.16.0.0/12 RFC 1918
                b0 == 192 && b1 == 0 && b2 == 0 -> false // 192.0.0.0/24 IETF protocol
                b0 == 192 && b1 == 0 && b2 == 2 -> false // 192.0.2.0/24 TEST-NET-1
                b0 == 192 && b1 == 168 -> false // 192.168.0.0/16 RFC 1918
                b0 == 198 && (b1 and 0xFE) == 18 -> false // 198.18.0.0/15 benchmarking
                b0 == 198 && b1 == 51 && b2 == 100 -> false // 198.51.100.0/24 TEST-NET-2
                b0 == 203 && b1 == 0 && b2 == 113 -> false // 203.0.113.0/24 TEST-NET-3
                b0 >= 224 -> false // multicast (224/4), reserved (240/4), broadcast
                else -> true
            }
        }

        private fun isPublicIpv6Bytes(bytes: ByteArray): Boolean {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            val b2 = bytes[2].toInt() and 0xFF
            val b3 = bytes[3].toInt() and 0xFF
            val b4 = bytes[4].toInt() and 0xFF
            val b5 = bytes[5].toInt() and 0xFF
            // IPv4-mapped ::ffff:0:0/96 -> delegate to IPv4 public-address policy.
            val isIpv4Mapped =
                (0..9).all { bytes[it] == 0.toByte() } &&
                    bytes[10] == 0xFF.toByte() &&
                    bytes[11] == 0xFF.toByte()
            if (isIpv4Mapped) {
                return isPublicIpv4Bytes(bytes.copyOfRange(12, 16))
            }
            // NAT64 well-known prefix 64:ff9b::/96 -> delegate to IPv4 public-address policy.
            val isNat64WellKnown =
                b0 == 0x00 &&
                    b1 == 0x64 &&
                    b2 == 0xFF &&
                    b3 == 0x9B &&
                    (4..11).all { bytes[it] == 0.toByte() }
            if (isNat64WellKnown) {
                return isPublicIpv4Bytes(bytes.copyOfRange(12, 16))
            }
            // Fail closed: permit only IANA global unicast 2000::/3, excluding special-purpose prefixes.
            if ((b0 and 0xE0) != 0x20) {
                return false
            }
            // 2001::/32 Teredo
            if (b0 == 0x20 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00) return false
            // 2001:2::/48 Benchmarking
            if (b0 == 0x20 && b1 == 0x01 && b2 == 0x00 && b3 == 0x02 && b4 == 0x00 && b5 == 0x00) return false
            // 2001:10::/28 ORCHID and 2001:20::/28 ORCHIDv2
            if (b0 == 0x20 && b1 == 0x01 && b2 == 0x00 && ((b3 and 0xF0) == 0x10 || (b3 and 0xF0) == 0x20)) return false
            // 2001:db8::/32 Documentation
            if (b0 == 0x20 && b1 == 0x01 && b2 == 0x0D && b3 == 0xB8) return false
            // 2002::/16 6to4 (deprecated; can embed arbitrary private IPv4 targets)
            if (b0 == 0x20 && b1 == 0x02) return false
            return true
        }

        internal fun decodePushGetEntriesBundle(rawJson: String): PushFetchBundle {
            val root =
                runCatching {
                    lenientJson.parseToJsonElement(rawJson).jsonObject
                }.getOrElse { err ->
                    throw MlsException.Internal("Malformed getEntries push response: ${err.message}")
                }
            val rawEntries = root["entries"]?.jsonArray ?: emptyList()
            var latestSnapshot: FetchedMetadataSnapshot? =
                (root["metadataSnapshot"] as? JsonObject)?.let(::decodeMetadataSnapshot)

            val entries =
                rawEntries.mapNotNull { elem ->
                    val obj = elem as? JsonObject ?: return@mapNotNull null
                    val seq = obj["seq"]?.jsonPrimitive?.longOrNull ?: 0L
                    val rawType = obj["\$type"]?.jsonPrimitive?.contentOrNull
                    val signedBody = (obj["signedRequest"] as? JsonObject)?.get("body") as? JsonObject
                    val entryKind = resolveEntryKind(obj, rawType)

                    val priorEpoch =
                        (signedBody?.get("prior") as? JsonObject)
                            ?.get("epoch")
                            ?.jsonPrimitive
                            ?.longOrNull
                    val nextEpoch =
                        (signedBody?.get("next") as? JsonObject)
                            ?.get("epoch")
                            ?.jsonPrimitive
                            ?.longOrNull
                    val epoch =
                        obj["epoch"]?.jsonPrimitive?.longOrNull
                            ?: signedBody?.get("epoch")?.jsonPrimitive?.longOrNull
                            ?: priorEpoch
                            ?: nextEpoch
                            ?: 0L

                    val senderDid =
                        obj["senderDid"]?.jsonPrimitive?.contentOrNull
                            ?: obj["sender_did"]?.jsonPrimitive?.contentOrNull
                            ?: signedBody?.get("actorDid")?.jsonPrimitive?.contentOrNull
                            ?: ""

                    val entryId =
                        obj["entryId"]?.jsonPrimitive?.contentOrNull
                            ?: obj["messageId"]?.jsonPrimitive?.contentOrNull
                            ?: obj["message_id"]?.jsonPrimitive?.contentOrNull
                            ?: signedBody?.get("messageId")?.jsonPrimitive?.contentOrNull
                            ?: "entry-$seq"

                    val payloadPruned = obj["payloadPruned"]?.jsonPrimitive?.booleanOrNull == true
                    val mlsBytes =
                        if (payloadPruned) {
                            ByteArray(0)
                        } else {
                            val appMsg = signedBody?.get("applicationMessage") as? JsonObject
                            val commitObj = signedBody?.get("commit") as? JsonObject
                            decodeBytesElement(appMsg?.get("bytes"))
                                ?: decodeBytesElement(commitObj?.get("bytes"))
                                ?: decodeBytesElement(signedBody?.get("ciphertext"))
                                ?: decodeBytesElement(obj["mlsBytes"])
                                ?: decodeBytesElement(obj["ciphertext"])
                                ?: ByteArray(0)
                        }

                    (signedBody?.get("metadataSnapshot") as? JsonObject)
                        ?.let(::decodeMetadataSnapshot)
                        ?.let { latestSnapshot = it }

                    val signedRequestBytes =
                        (obj["signedRequest"] as? JsonObject)
                            ?.toString()
                            ?.toByteArray(Charsets.UTF_8)
                    val sequencerReceiptBytes =
                        (obj["sequencerReceipt"] as? JsonObject)
                            ?.toString()
                            ?.toByteArray(Charsets.UTF_8)

                    FetchedPushEntry(
                        entryId = entryId,
                        seq = seq,
                        epoch = epoch,
                        entryKind = entryKind,
                        senderDid = senderDid,
                        mlsBytes = mlsBytes,
                        signedRequest = signedRequestBytes,
                        sequencerReceipt = sequencerReceiptBytes,
                    )
                }

            return PushFetchBundle(
                entries = entries,
                metadataSnapshot = latestSnapshot,
                authorizedDeviceKeys = emptyList(),
            )
        }

        internal fun decodeAuthorizedDeviceRecordsFromListRecordsJson(
            did: String,
            rawJson: String,
        ): List<AuthorizedPeerDeviceKey> {
            val root =
                runCatching { lenientJson.parseToJsonElement(rawJson).jsonObject }.getOrNull()
                    ?: return emptyList()
            val rows = root["records"]?.jsonArray ?: return emptyList()
            val expectedPrefix = "at://$did/blue.catbird.chat.device/"
            return rows.mapNotNull { elem ->
                val row = elem as? JsonObject ?: return@mapNotNull null
                val uri = row["uri"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                if (!uri.startsWith(expectedPrefix)) return@mapNotNull null
                val deviceId = uri.removePrefix(expectedPrefix).takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val value = row["value"] as? JsonObject ?: return@mapNotNull null
                val alg = value["algorithm"]?.jsonPrimitive?.contentOrNull?.lowercase() ?: "ed25519"
                if (alg != "ed25519") return@mapNotNull null
                val pubKey = decodeBytesElement(value["mlsSignaturePublicKey"]) ?: return@mapNotNull null
                if (pubKey.size != 32) return@mapNotNull null
                AuthorizedPeerDeviceKey(
                    did = did,
                    deviceId = deviceId,
                    signaturePublicKey = pubKey,
                )
            }
        }

        private fun resolveEntryKind(
            obj: JsonObject,
            rawType: String?,
        ): String {
            val explicit = (obj["entryKind"] ?: obj["entry_kind"])?.jsonPrimitive?.contentOrNull
            if (!explicit.isNullOrBlank()) return explicit
            val fragment = rawType?.substringAfterLast('#') ?: return "application"
            return when (fragment) {
                "applicationEntry" -> "application"
                "commitEntry", "leafRecoveryFulfillmentEntry", "leaveCommitFulfillmentEntry" -> "commit"
                "metadataEntry" -> "metadata"
                else -> fragment.removeSuffix("Entry")
            }
        }

        private fun decodeMetadataSnapshot(obj: JsonObject): FetchedMetadataSnapshot? {
            val metadataVersion = obj["metadataVersion"]?.jsonPrimitive?.longOrNull ?: return null
            val ciphertext = decodeBytesElement(obj["ciphertext"]) ?: return null
            val epoch =
                obj["epoch"]?.jsonPrimitive?.longOrNull
                    ?: (obj["coordinate"] as? JsonObject)?.get("epoch")?.jsonPrimitive?.longOrNull
                    ?: 0L
            val nonce = decodeBytesElement(obj["nonce"]) ?: ByteArray(12)
            return FetchedMetadataSnapshot(
                epoch = epoch,
                metadataVersion = metadataVersion,
                nonce = nonce,
                ciphertext = ciphertext,
            )
        }

        private fun decodeBytesElement(element: JsonElement?): ByteArray? {
            if (element == null) return null
            if (element is JsonObject) {
                val b64 = element["\$bytes"]?.jsonPrimitive?.contentOrNull ?: return null
                return decodeFlexibleBytes(b64).takeIf { it.isNotEmpty() || b64.isEmpty() }
            }
            val raw = runCatching { element.jsonPrimitive.contentOrNull }.getOrNull() ?: return null
            return decodeFlexibleBytes(raw).takeIf { it.isNotEmpty() || raw.isEmpty() }
        }

        private fun decodeFlexibleBytes(encoded: String): ByteArray {
            val trimmed = encoded.trim()
            if (trimmed.isEmpty()) return ByteArray(0)
            return runCatching { Base64.getDecoder().decode(trimmed) }
                .recoverCatching { Base64.getUrlDecoder().decode(trimmed) }
                .recoverCatching { MLSBlobCrypto.hexToBytes(trimmed) }
                .getOrDefault(ByteArray(0))
        }

        private fun sameOrigin(
            lhs: String,
            rhs: String,
        ): Boolean {
            val l = lhs.toHttpUrlOrNull() ?: return false
            val r = rhs.toHttpUrlOrNull() ?: return false
            return l.scheme == r.scheme && l.host == r.host && l.port == r.port
        }

        private fun extractXrpcNsid(url: String): String? {
            val parsed = url.toHttpUrlOrNull() ?: return null
            val path = parsed.encodedPath
            if (!path.startsWith("/xrpc/")) return null
            return path.removePrefix("/xrpc/").takeIf { it.isNotBlank() && !it.contains('/') }
        }

        private fun stripDidFragment(did: String): String = did.trim().substringBefore('#')
    }
}

private fun applyPlatformRequestHeaders(
    builder: Request.Builder,
    headers: List<PlatformHttpHeader>,
    isDelegationTokenRequest: Boolean,
): Boolean {
    if (isDelegationTokenRequest) {
        // Single-use OD-1C delegation tokens (`Spec §5.2`, `Task W4-2`) MUST NEVER be cached,
        // coalesced, or deduplicated across concurrent or retried calls.
        builder.cacheControl(CacheControl.FORCE_NETWORK)
    }
    var hasAuthHeader = false
    var hasCacheControl = false
    var hasPragma = false
    var hasNoDedup = false
    for (header in headers) {
        when {
            header.name.equals("Authorization", ignoreCase = true) -> {
                hasAuthHeader = true
                builder.addHeader(header.name, header.value)
            }
            header.name.equals("Cache-Control", ignoreCase = true) -> {
                hasCacheControl = true
                if (isDelegationTokenRequest) {
                    builder.header(header.name, header.value)
                } else {
                    builder.addHeader(header.name, header.value)
                }
            }
            header.name.equals("Pragma", ignoreCase = true) -> {
                hasPragma = true
                builder.addHeader(header.name, header.value)
            }
            header.name.equals(AndroidPlatformTransport.OD1C_NO_DEDUP_HEADER, ignoreCase = true) -> {
                hasNoDedup = true
                builder.addHeader(header.name, header.value)
            }
            else -> builder.addHeader(header.name, header.value)
        }
    }
    if (isDelegationTokenRequest) {
        if (!hasCacheControl) builder.header("Cache-Control", AndroidPlatformTransport.OD1C_NO_STORE_CACHE_CONTROL)
        if (!hasPragma) builder.addHeader("Pragma", "no-cache")
        if (!hasNoDedup) builder.addHeader(AndroidPlatformTransport.OD1C_NO_DEDUP_HEADER, UUID.randomUUID().toString())
    }
    return hasAuthHeader
}
