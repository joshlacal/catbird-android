package blue.catbird.mls

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import timber.log.Timber
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * Clean-slate OkHttp [PlatformTransport] and [PushFetchTransport] implementation.
 *
 * Preserves all request and response HTTP headers verbatim (including
 * `Atproto-Space-Mac` and `Atproto-Space-Credential`), manages a single
 * home-`mls-ds` realtime WebSocket subscription, and supports bounded FCM
 * catch-up fetches (`G1`).
 */
class AndroidPlatformTransport(
    private val okHttpClient: OkHttpClient,
    private val authHeaderProvider: () -> String?,
    private val defaultHomeDsEndpoint: String = "https://chat.catbird.blue",
    private val onRealtimeFrame: ((ByteArray) -> Unit)? = null,
) : PlatformTransport, PushFetchTransport {

    private val wsLock = Any()
    private var activeWebSocket: WebSocket? = null
    private val lenientJson = Json { ignoreUnknownKeys = true }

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

        val builder = Request.Builder()
            .url(request.url)
            .method(method, requestBody)

        var hasAuthHeader = false
        for (header in request.headers) {
            if (header.name.equals("Authorization", ignoreCase = true)) {
                hasAuthHeader = true
            }
            builder.addHeader(header.name, header.value)
        }
        if (!hasAuthHeader) {
            authHeaderProvider()?.takeIf { it.isNotBlank() }?.let { authValue ->
                builder.addHeader("Authorization", authValue)
            }
        }

        val response = runCatching { okHttpClient.newCall(builder.build()).execute() }
            .getOrElse { err ->
                throw MlsException.Internal("OkHttp transport error for ${request.url}: ${err.message}")
            }

        response.use { resp ->
            val headers = ArrayList<PlatformHttpHeader>(resp.headers.size)
            for (index in 0 until resp.headers.size) {
                headers.add(
                    PlatformHttpHeader(
                        name = resp.headers.name(index),
                        value = resp.headers.value(index),
                    )
                )
            }
            val bodyBytes = resp.body?.bytes() ?: ByteArray(0)
            return PlatformHttpResponse(
                status = resp.code.coerceIn(0, UShort.MAX_VALUE.toInt()).toUShort(),
                headers = headers,
                body = bodyBytes,
            )
        }
    }

    override fun connectRealtimeStream(homeDsEndpoint: String, cursorSeq: Long?) {
        val wsUrl = buildRealtimeWsUrl(homeDsEndpoint, cursorSeq)
        val reqBuilder = Request.Builder().url(wsUrl)
        authHeaderProvider()?.takeIf { it.isNotBlank() }?.let { authValue ->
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
        conversationId: String,
        afterSeq: Long,
        chatDpopToken: String,
    ): PushFetchBundle {
        val base = defaultHomeDsEndpoint.trimEnd('/')
        val encodedConvo = URLEncoder.encode(conversationId, StandardCharsets.UTF_8.name())
        val url = "$base/xrpc/blue.catbird.chat.getEntries?conversationId=$encodedConvo&afterSeq=$afterSeq&limit=25"
        val resp = executeHttp(
            PlatformHttpRequest(
                method = "GET",
                url = url,
                headers = listOf(PlatformHttpHeader("Authorization", formatBearerOrDpop(chatDpopToken))),
                body = null,
            )
        )
        if (resp.status.toInt() !in 200..299) {
            throw MlsException.Internal("Push catch-up getEntries HTTP ${resp.status}")
        }
        val wire = runCatching {
            lenientJson.decodeFromString<WirePushEntriesResponse>(resp.body.toString(Charsets.UTF_8))
        }.getOrElse { err ->
            throw MlsException.Internal("Malformed getEntries push response: ${err.message}")
        }
        return PushFetchBundle(
            entries = wire.entries.map { entry ->
                FetchedPushEntry(
                    entryId = entry.messageId,
                    seq = entry.seq,
                    epoch = entry.epoch,
                    entryKind = entry.entryKind,
                    senderDid = entry.senderDid ?: "",
                    mlsBytes = decodeFlexibleBytes(entry.ciphertext),
                )
            },
            metadataSnapshot = null,
            authorizedDeviceKeys = emptyList(),
        )
    }

    override fun getAuthorizedDeviceKeys(
        did: String,
        chatDpopToken: String?,
    ): List<AuthorizedPeerDeviceKey> {
        val base = defaultHomeDsEndpoint.trimEnd('/')
        val encodedDid = URLEncoder.encode(did, StandardCharsets.UTF_8.name())
        val headers = buildList {
            chatDpopToken?.takeIf { it.isNotBlank() }?.let {
                add(PlatformHttpHeader("Authorization", formatBearerOrDpop(it)))
            }
        }
        val resp = executeHttp(
            PlatformHttpRequest(
                method = "GET",
                url = "$base/xrpc/blue.catbird.chat.getPeerDevices?did=$encodedDid",
                headers = headers,
                body = null,
            )
        )
        if (resp.status.toInt() !in 200..299) {
            return emptyList()
        }
        val wire = runCatching {
            lenientJson.decodeFromString<WirePeerDevicesResponse>(resp.body.toString(Charsets.UTF_8))
        }.getOrNull() ?: return emptyList()
        return wire.devices.map { dev ->
            AuthorizedPeerDeviceKey(
                did = did,
                deviceId = dev.deviceId,
                signaturePublicKey = decodeFlexibleBytes(dev.mlsSignaturePubKey),
            )
        }
    }

    private fun formatBearerOrDpop(token: String): String {
        val trimmed = token.trim()
        return if (trimmed.startsWith("DPoP ", ignoreCase = true) || trimmed.startsWith("Bearer ", ignoreCase = true)) {
            trimmed
        } else {
            "DPoP $trimmed"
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

    private fun decodeFlexibleBytes(encoded: String): ByteArray {
        val trimmed = encoded.trim()
        if (trimmed.isEmpty()) return ByteArray(0)
        return runCatching { Base64.getDecoder().decode(trimmed) }
            .recoverCatching { Base64.getUrlDecoder().decode(trimmed) }
            .recoverCatching { MLSBlobCrypto.hexToBytes(trimmed) }
            .getOrDefault(ByteArray(0))
    }

    @Serializable
    private data class WirePushEntriesResponse(
        val entries: List<WireHistoryEntry> = emptyList(),
        val receipts: List<WireReceiptEntry> = emptyList(),
    )

    @Serializable
    private data class WireHistoryEntry(
        val seq: Long = 0L,
        val epoch: Long = 0L,
        @SerialName("message_id") val messageId: String = "",
        @SerialName("entry_kind") val entryKind: String = "application",
        @SerialName("sender_did") val senderDid: String? = null,
        val ciphertext: String = "",
        @SerialName("created_at_ms") val createdAtMs: Long = 0L,
    )

    @Serializable
    private data class WireReceiptEntry(
        @SerialName("conversation_id") val conversationId: String? = null,
        val epoch: Long = 0L,
        val seq: Long = 0L,
        @SerialName("commit_hash") val commitHash: String = "",
        @SerialName("sequencer_did") val sequencerDid: String = "",
        @SerialName("issued_at_s") val issuedAtS: Long = 0L,
        val signature: String = "",
    )

    @Serializable
    private data class WirePeerDevicesResponse(
        val devices: List<WirePeerDevice> = emptyList(),
    )

    @Serializable
    private data class WirePeerDevice(
        @SerialName("device_id") val deviceId: String = "",
        @SerialName("mls_signature_pub_key") val mlsSignaturePubKey: String = "",
    )
}
