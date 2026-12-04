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
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Base64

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
) : PlatformTransport, PushFetchTransport {

    private val signedReadClient = okHttpClient.newBuilder().followRedirects(false).build()
    private val wsLock = Any()
    private var activeWebSocket: WebSocket? = null

    override fun executeHttp(request: PlatformHttpRequest): PlatformHttpResponse {
        val method = request.method.trim().uppercase()
        val contentTypeHeader = request.headers.firstOrNull {
            it.name.equals("Content-Type", ignoreCase = true)
        }?.value
        val requestBody = when {
            request.body != null -> request.body!!.toRequestBody(contentTypeHeader?.toMediaTypeOrNull())
            method == "POST" || method == "PUT" || method == "PATCH" -> ByteArray(0).toRequestBody(null)
            else -> null
        }

        val spaceCredential = request.headers.any {
            it.name.equals("Authorization", ignoreCase = true) &&
                it.value.startsWith("Atproto-Space-Credential ", ignoreCase = true)
        }
        val target = if (spaceCredential) personalSpaceReadUrl(request, method) else request.url
        val builder = Request.Builder()
            .url(target)
            .method(method, requestBody)

        var hasAuthHeader = false
        for (header in request.headers) {
            if (header.name.equals("Authorization", ignoreCase = true)) {
                hasAuthHeader = true
            }
            builder.addHeader(header.name, header.value)
        }
        if (!hasAuthHeader) {
            resolveOutboundAuthorizationHeader(request.url)?.let { authValue ->
                builder.addHeader("Authorization", authValue)
            }
        }

        val hasChatReadProof = request.headers.any { it.name.equals("catbird-chat-read", true) }
        val client = if (spaceCredential || hasChatReadProof) signedReadClient else okHttpClient
        return try {
            client.newCall(builder.build()).execute().use { response ->
                val headers = List(response.headers.size) { index ->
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
                body = """{"error":"ServiceUnavailable","message":"No response was received. Retry to confirm the result."}""".encodeToByteArray(),
            )
        }
    }

    // Nest accepts the signed-in session for OAuth requests. A signed personal Space read
    // instead authenticates directly to the account PDS with a proof-bound credential.
    private fun personalSpaceReadUrl(request: PlatformHttpRequest, method: String): String {
        val pds = accountPdsEndpoint?.toHttpUrlOrNull()
        val url = request.url.toHttpUrlOrNull()
        val gateway = pdsEndpointProvider?.invoke()
        val audience = request.headers.singleOrNull { it.name.equals("Atproto-Space-Audience", true) }?.value
        check(method == "GET" && pds != null && pds.isHttps && url != null &&
            accountDid != null && audience == accountDid &&
            extractXrpcNsid(request.url)?.startsWith("com.atproto.space.") == true &&
            (sameOrigin(request.url, pds.toString()) || (gateway != null && sameOrigin(request.url, gateway)))) {
            "The signed personal Space read did not match this account's verified PDS."
        }
        return pds.newBuilder()
            .encodedPath(pds.encodedPath.trimEnd('/') + url.encodedPath)
            .encodedQuery(url.encodedQuery)
            .build().toString()
    }

    override fun connectRealtimeStream(homeDsEndpoint: String, cursorSeq: Long?) {
        val wsUrl = buildRealtimeWsUrl(homeDsEndpoint, cursorSeq)
        val reqBuilder = Request.Builder().url(wsUrl)
        val httpEquivUrl = "${homeDsEndpoint.trim().trimEnd('/')}/xrpc/blue.catbird.chat.subscribeEvents"
        resolveOutboundAuthorizationHeader(httpEquivUrl)?.let { authValue ->
            reqBuilder.addHeader("Authorization", authValue)
        }

        synchronized(wsLock) {
            activeWebSocket?.close(1000, "reconnecting")
            activeWebSocket = okHttpClient.newWebSocket(
                reqBuilder.build(),
                object : WebSocketListener() {
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        onRealtimeFrame?.invoke(text.toByteArray(Charsets.UTF_8))
                    }

                    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                        onRealtimeFrame?.invoke(bytes.toByteArray())
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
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
        val url = "$base/xrpc/blue.catbird.chat.getEntries?$canonicalQuery"
        require(url.toHttpUrlOrNull()?.encodedQuery == canonicalQuery && '#' !in canonicalQuery) {
            "Push catch-up requires the exact signed query."
        }
        val proofNames = setOf("catbird-chat-read", "catbird-chat-read-signature")
        require(readHeaders.size == proofNames.size &&
            readHeaders.map { it.name.lowercase() }.toSet() == proofNames &&
            readHeaders.all { it.value.isNotBlank() } && chatDpopToken.isNotBlank()) {
            "Push catch-up requires the device read proof and cached service token."
        }
        val resp = executeHttp(
            PlatformHttpRequest(
                method = "GET",
                url = url,
                headers = readHeaders + PlatformHttpHeader("Authorization", formatBearerOrDpop(chatDpopToken)),
                body = null,
            )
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
        val pdsBase = resolvePeerPdsEndpoint(normalizedDid)?.trimEnd('/') ?: return emptyList()
        val encodedDid = URLEncoder.encode(normalizedDid, StandardCharsets.UTF_8.name())
        val listUrl = "$pdsBase/xrpc/com.atproto.repo.listRecords?repo=$encodedDid&collection=blue.catbird.chat.device&limit=100"
        val req = Request.Builder()
            .url(listUrl)
            .get()
            .header("Accept", "application/json")
            .build()
        val bodyStr = runCatching {
            okHttpClient.newCall(req).execute().use { resp ->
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
            if (nsid != null && nsid.startsWith("blue.catbird.push.")) {
                return mintChatServiceAuthHeader(
                    pdsEndpoint = pdsEndpoint,
                    sessionAuthHeader = sessionAuth,
                    aud = DEFAULT_NEST_GATEWAY_DID,
                    lxm = nsid,
                )
            }
        }
        if (sameOrigin(targetUrl, defaultHomeDsEndpoint) && pdsEndpoint != null) {
            val nsid = extractXrpcNsid(targetUrl)
            if (nsid != null && (nsid.startsWith("blue.catbird.chat.") || nsid.startsWith("blue.catbird.labyrinth."))) {
                val bareHomeDsDid = stripDidFragment(homeDsDidProvider?.invoke() ?: DEFAULT_HOME_DS_DID)
                return mintChatServiceAuthHeader(
                    pdsEndpoint = pdsEndpoint,
                    sessionAuthHeader = sessionAuth,
                    aud = bareHomeDsDid,
                    lxm = nsid,
                )
            }
        }
        return null
    }

    /** Warm the method-bound getEntries credential during an authenticated foreground session. */
    internal fun warmPushReadToken() {
        val cache = cachePushReadToken ?: return
        val pds = pdsEndpointProvider?.invoke()?.takeIf { it.isNotBlank() } ?: return
        val auth = authHeaderProvider()?.takeIf { it.isNotBlank() } ?: return
        val aud = stripDidFragment(homeDsDidProvider?.invoke() ?: DEFAULT_HOME_DS_DID)
        val lxm = "blue.catbird.chat.getEntries"
        // A service token can be spent once. Reserve a separate issuance for the push process.
        val token = mintChatServiceAuthHeader(pds, auth, aud, lxm)?.removePrefix("Bearer ") ?: return
        pushReadExpiry(token, aud, lxm)?.let { cache(token, it) }
    }

    private fun pushReadExpiry(token: String, aud: String, lxm: String): Long? = runCatching {
        val parts = token.split('.')
        if (parts.size != 3) return@runCatching null
        val claims = lenientJson.parseToJsonElement(Base64.getUrlDecoder().decode(parts[1]).decodeToString()).jsonObject
        if (claims["iss"]?.jsonPrimitive?.contentOrNull != accountDid ||
            claims["aud"]?.jsonPrimitive?.contentOrNull != aud ||
            claims["lxm"]?.jsonPrimitive?.contentOrNull != lxm) return@runCatching null
        val exp = claims["exp"]?.jsonPrimitive?.longOrNull ?: return@runCatching null
        Math.multiplyExact(exp, 1000L).takeIf { it > System.currentTimeMillis() }
    }.getOrNull()

    private fun mintChatServiceAuthHeader(
        pdsEndpoint: String,
        sessionAuthHeader: String,
        aud: String,
        lxm: String,
    ): String? {
        val encodedAud = URLEncoder.encode(aud, StandardCharsets.UTF_8.name())
        val encodedLxm = URLEncoder.encode(lxm, StandardCharsets.UTF_8.name())
        val url = "${pdsEndpoint.trimEnd('/')}/xrpc/com.atproto.server.getServiceAuth?aud=$encodedAud&lxm=$encodedLxm"
        val req = Request.Builder()
            .url(url)
            .get()
            .header("Authorization", sessionAuthHeader)
            .header("Accept", "application/json")
            .build()
        return runCatching {
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val raw = resp.body?.string().orEmpty()
                val token = lenientJson.parseToJsonElement(raw)
                    .jsonObject["token"]?.jsonPrimitive?.contentOrNull
                token?.takeIf { it.isNotBlank() }?.let { "Bearer $it" }
            }
        }.getOrNull()
    }

    private fun resolvePeerPdsEndpoint(did: String): String? {
        val docUrl = when {
            did.startsWith("did:plc:") -> "https://plc.directory/$did"
            did.startsWith("did:web:") -> {
                val host = did.removePrefix("did:web:")
                    .replace("%3A", ":")
                    .replace("%3a", ":")
                "https://$host/.well-known/did.json"
            }
            else -> return null
        }
        val req = Request.Builder()
            .url(docUrl)
            .get()
            .header("Accept", "application/json")
            .build()
        val rawDoc = runCatching {
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                resp.body?.string()
            }
        }.getOrNull() ?: return null

        return runCatching {
            val docObj = lenientJson.parseToJsonElement(rawDoc).jsonObject
            val services = docObj["service"]?.jsonArray ?: return@runCatching null
            services.firstNotNullOfOrNull { elem ->
                val svc = elem.jsonObject
                val id = svc["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val type = svc["type"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if ((id == "#atproto_pds" || id == "$did#atproto_pds") && type == "AtprotoPersonalDataServer") {
                    svc["serviceEndpoint"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("https://") }
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    private fun formatBearerOrDpop(token: String): String {
        val trimmed = token.trim()
        return if (trimmed.startsWith("DPoP ", ignoreCase = true) || trimmed.startsWith("Bearer ", ignoreCase = true)) {
            trimmed
        } else {
            "Bearer $trimmed"
        }
    }

    private fun buildRealtimeWsUrl(homeDsEndpoint: String, cursorSeq: Long?): String {
        val normalized = homeDsEndpoint.trim().trimEnd('/')
        val wsBase = when {
            normalized.startsWith("https://", ignoreCase = true) -> "wss://" + normalized.substring(8)
            normalized.startsWith("http://", ignoreCase = true) -> "ws://" + normalized.substring(7)
            normalized.startsWith("wss://", ignoreCase = true) || normalized.startsWith("ws://", ignoreCase = true) -> normalized
            else -> "wss://$normalized"
        }
        val query = cursorSeq?.let { "?cursor=$it" } ?: ""
        return "$wsBase/xrpc/blue.catbird.chat.subscribeEvents$query"
    }

    companion object {
        private const val DEFAULT_NEST_GATEWAY_ORIGIN = "https://api.catbird.blue"
        private const val DEFAULT_NEST_GATEWAY_DID = "did:web:api.catbird.blue"
        private const val DEFAULT_HOME_DS_DID = "did:web:chat.catbird.blue"
        private val lenientJson = Json { ignoreUnknownKeys = true }

        internal fun decodePushGetEntriesBundle(rawJson: String): PushFetchBundle {
            val root = runCatching {
                lenientJson.parseToJsonElement(rawJson).jsonObject
            }.getOrElse { err ->
                throw MlsException.Internal("Malformed getEntries push response: ${err.message}")
            }
            val rawEntries = root["entries"]?.jsonArray ?: emptyList()
            var latestSnapshot: FetchedMetadataSnapshot? =
                (root["metadataSnapshot"] as? JsonObject)?.let(::decodeMetadataSnapshot)

            val entries = rawEntries.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val seq = obj["seq"]?.jsonPrimitive?.longOrNull ?: 0L
                val rawType = obj["\$type"]?.jsonPrimitive?.contentOrNull
                val signedBody = (obj["signedRequest"] as? JsonObject)?.get("body") as? JsonObject
                val entryKind = resolveEntryKind(obj, rawType)

                val priorEpoch = (signedBody?.get("prior") as? JsonObject)
                    ?.get("epoch")?.jsonPrimitive?.longOrNull
                val nextEpoch = (signedBody?.get("next") as? JsonObject)
                    ?.get("epoch")?.jsonPrimitive?.longOrNull
                val epoch = obj["epoch"]?.jsonPrimitive?.longOrNull
                    ?: signedBody?.get("epoch")?.jsonPrimitive?.longOrNull
                    ?: priorEpoch
                    ?: nextEpoch
                    ?: 0L

                val senderDid = obj["senderDid"]?.jsonPrimitive?.contentOrNull
                    ?: obj["sender_did"]?.jsonPrimitive?.contentOrNull
                    ?: signedBody?.get("actorDid")?.jsonPrimitive?.contentOrNull
                    ?: ""

                val entryId = obj["entryId"]?.jsonPrimitive?.contentOrNull
                    ?: obj["messageId"]?.jsonPrimitive?.contentOrNull
                    ?: obj["message_id"]?.jsonPrimitive?.contentOrNull
                    ?: signedBody?.get("messageId")?.jsonPrimitive?.contentOrNull
                    ?: "entry-$seq"

                val payloadPruned = obj["payloadPruned"]?.jsonPrimitive?.booleanOrNull == true
                val mlsBytes = if (payloadPruned) {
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

                val signedRequestBytes = (obj["signedRequest"] as? JsonObject)
                    ?.toString()
                    ?.toByteArray(Charsets.UTF_8)
                val sequencerReceiptBytes = (obj["sequencerReceipt"] as? JsonObject)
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
            val root = runCatching { lenientJson.parseToJsonElement(rawJson).jsonObject }.getOrNull()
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

        private fun resolveEntryKind(obj: JsonObject, rawType: String?): String {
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
            val epoch = obj["epoch"]?.jsonPrimitive?.longOrNull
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

        private fun sameOrigin(lhs: String, rhs: String): Boolean {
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

        private fun stripDidFragment(did: String): String =
            did.trim().substringBefore('#')
    }
}
