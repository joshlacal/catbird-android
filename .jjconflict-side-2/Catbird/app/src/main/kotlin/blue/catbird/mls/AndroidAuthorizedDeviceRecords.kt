package blue.catbird.mls

import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATIdentifier
import blue.catbird.petrel.core.types.NSID
import blue.catbird.petrel.generated.ComAtprotoRepoDeleteRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoPutRecordInput
import blue.catbird.petrel.generated.deleteRecord
import blue.catbird.petrel.generated.putRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.IDN
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.UnknownHostException
import java.security.MessageDigest
import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

internal const val DEVICE_RECORD_COLLECTION = "blue.catbird.chat.device"
private val PLC_DEVICE_RECORD_DID = Regex("^did:plc:[a-z2-7]{24}${'$'}")
private val WEB_DEVICE_RECORD_PATH = Regex("^[A-Za-z0-9._~-]+${'$'}")

private fun isCanonicalDeviceRecordDid(did: String): Boolean {
    if (PLC_DEVICE_RECORD_DID.matches(did)) return true
    if (!did.startsWith("did:web:") || did.contains('%')) return false
    val parts = did.split(':')
    if (parts.size < 3) return false
    val host = parts[2]
    if (host != host.lowercase() || host.isBlank() || host.endsWith('.') ||
        host.any { it.code > 0x7f }
    ) return false
    if (parts.drop(3).any {
            it.isBlank() || it == "." || it == ".." || !WEB_DEVICE_RECORD_PATH.matches(it)
        }
    ) return false
    return try {
        HttpUrl.Builder().scheme("https").host(host).build().host == host
    } catch (_: IllegalArgumentException) {
        false
    }
}

internal enum class DeviceRecordFailure {
    INVALID_DID,
    INVALID_DID_DOCUMENT,
    INVALID_ENDPOINT,
    DNS_FAILURE,
    NON_PUBLIC_ADDRESS,
    REDIRECT,
    HTTP_STATUS,
    RESPONSE_TOO_LARGE,
    DEADLINE,
    TRANSPORT,
    INVALID_RESPONSE,
    RECORD_BINDING,
    PAGE_BUDGET,
    RECORD_BUDGET,
    REPEATED_CURSOR,
    PUBLICATION_FAILED,
    REVOCATION_FAILED,
}

internal class DeviceRecordSecurityException(
    val failure: DeviceRecordFailure,
    cause: Throwable? = null,
    val httpStatus: Int? = null,
    val httpBody: ByteArray? = null,
) : Exception("Authorized device record operation failed: ${failure.name}", cause)

interface AuthorizedDeviceKeyResolver {
    suspend fun resolve(rootDid: String): List<ByteArray>
}

// Collapse a DID-rooted device identity (`did:...#device-id`) onto its root
// DID. catbird-mls already strips the fragment (credential_binding.rs
// credential_root_did) before calling, so this is defence in depth: without
// it a fragment would fail the canonical-DID check and resolve as a permanent
// INVALID_DID error rather than against the owner's repo.
internal fun deviceIdentityRootDid(identity: String): String =
    identity.substringBefore('#')

internal fun resolveAuthorizedDeviceKeysForFfi(
    resolver: AuthorizedDeviceKeyResolver,
    rootDid: String,
): List<ByteArray> = try {
    runBlocking { resolver.resolve(deviceIdentityRootDid(rootDid)) }
} catch (error: DeviceRecordSecurityException) {
    throw OrchestratorBridgeException.Credential(
        "Authorized device resolution failed: ${error.failure.name}",
    )
} catch (_: Exception) {
    throw OrchestratorBridgeException.Credential(
        "Authorized device resolution failed: ${DeviceRecordFailure.TRANSPORT.name}",
    )
}

interface DeviceRecordHttpTransport {
    suspend fun get(url: HttpUrl, maxBytes: Int): ByteArray
}

internal fun interface HostAddressResolver {
    fun resolve(host: String): List<InetAddress>
}

internal data class PublicHttpRequest(
    val url: HttpUrl,
    val resolvedAddresses: List<InetAddress>,
    val headers: Map<String, String>,
    val maxResponseBytes: Int,
    val deadlineMillis: Long,
)

internal data class PublicHttpResponse(
    val status: Int,
    val body: ByteArray,
    val declaredLength: Long? = body.size.toLong(),
)

internal fun interface PublicHttpExecutor {
    suspend fun execute(request: PublicHttpRequest): PublicHttpResponse
}

internal object PublicEndpointPolicy {
    fun validateAuthoritativeOrigin(raw: String): HttpUrl {
        val uri = try {
            URI(raw)
        } catch (error: Exception) {
            throw DeviceRecordSecurityException(DeviceRecordFailure.INVALID_ENDPOINT, error)
        }
        if (uri.scheme != "https" || uri.rawUserInfo != null || uri.rawFragment != null ||
            uri.rawQuery != null || uri.port != -1 ||
            (uri.rawPath.isNullOrEmpty().not() && uri.rawPath != "/")
        ) throw DeviceRecordSecurityException(DeviceRecordFailure.INVALID_ENDPOINT)
        val host = uri.host ?: throw DeviceRecordSecurityException(DeviceRecordFailure.INVALID_ENDPOINT)
        if (host != host.lowercase() || host.endsWith('.') || host.any { it.code > 0x7f }) {
            throw DeviceRecordSecurityException(DeviceRecordFailure.INVALID_ENDPOINT)
        }
        val ascii = try {
            IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES)
        } catch (error: IllegalArgumentException) {
            throw DeviceRecordSecurityException(DeviceRecordFailure.INVALID_ENDPOINT, error)
        }
        if (ascii != host) throw DeviceRecordSecurityException(DeviceRecordFailure.INVALID_ENDPOINT)
        val url = raw.toHttpUrlOrNull()
            ?: throw DeviceRecordSecurityException(DeviceRecordFailure.INVALID_ENDPOINT)
        if (host.matches(Regex("^[0-9.]+${'$'}")) || ':' in host) {
            resolvePublicAddresses(url, HostAddressResolver { listOf(InetAddress.getByName(it)) })
        }
        return url
    }

    fun resolvePublicAddresses(url: HttpUrl, resolver: HostAddressResolver): List<InetAddress> {
        val addresses = try {
            resolver.resolve(url.host)
        } catch (error: Exception) {
            throw DeviceRecordSecurityException(DeviceRecordFailure.DNS_FAILURE, error)
        }
        if (addresses.isEmpty()) throw DeviceRecordSecurityException(DeviceRecordFailure.DNS_FAILURE)
        if (addresses.any { !isPublicAddress(it) }) {
            throw DeviceRecordSecurityException(DeviceRecordFailure.NON_PUBLIC_ADDRESS)
        }
        return addresses.distinctBy { it.hostAddress }
    }

    private fun isPublicAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress
        ) return false
        return when (address) {
            is Inet4Address -> isPublicV4(address.address)
            is Inet6Address -> isPublicV6(address.address)
            else -> false
        }
    }

    private fun isPublicV4(bytes: ByteArray): Boolean {
        val a = bytes[0].toInt() and 0xff
        val b = bytes[1].toInt() and 0xff
        val c = bytes[2].toInt() and 0xff
        return when {
            a == 0 || a == 10 || a == 127 || a >= 224 -> false
            a == 100 && b in 64..127 -> false
            a == 169 && b == 254 -> false
            a == 172 && b in 16..31 -> false
            a == 192 && b == 168 -> false
            a == 192 && b == 0 && (c == 0 || c == 2) -> false
            a == 192 && b == 88 && c == 99 -> false
            a == 198 && b in 18..19 -> false
            a == 198 && b == 51 && c == 100 -> false
            a == 203 && b == 0 && c == 113 -> false
            else -> true
        }
    }

    private fun isPublicV6(bytes: ByteArray): Boolean {
        val first = bytes[0].toInt() and 0xff
        val second = bytes[1].toInt() and 0xff
        if (first and 0xfe == 0xfc) return false
        if (first == 0xfe && second and 0xc0 == 0x80) return false
        if (first == 0xff) return false
        if (bytes.copyOfRange(0, 4).contentEquals(byteArrayOf(0x20, 0x01, 0x0d, 0xb8.toByte()))) {
            return false
        }
        val mappedPrefix = ByteArray(10) + byteArrayOf(0xff.toByte(), 0xff.toByte())
        if (bytes.copyOfRange(0, 12).contentEquals(mappedPrefix)) {
            return isPublicV4(bytes.copyOfRange(12, 16))
        }
        return true
    }
}

private class SystemHostAddressResolver : HostAddressResolver {
    override fun resolve(host: String): List<InetAddress> = InetAddress.getAllByName(host).toList()
}

private class OkHttpPinnedExecutor : PublicHttpExecutor {
    override suspend fun execute(request: PublicHttpRequest): PublicHttpResponse =
        withContext(Dispatchers.IO) {
            val pinnedDns = object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    if (!hostname.equals(request.url.host, ignoreCase = true)) {
                        throw UnknownHostException("Unexpected outbound host")
                    }
                    return request.resolvedAddresses
                }
            }
            val client = OkHttpClient.Builder()
                .dns(pinnedDns)
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .callTimeout(request.deadlineMillis, TimeUnit.MILLISECONDS)
                .connectTimeout(request.deadlineMillis, TimeUnit.MILLISECONDS)
                .readTimeout(request.deadlineMillis, TimeUnit.MILLISECONDS)
                .writeTimeout(request.deadlineMillis, TimeUnit.MILLISECONDS)
                .build()
            val builder = Request.Builder().url(request.url).get()
            request.headers.forEach { (name, value) -> builder.header(name, value) }
            try {
                client.newCall(builder.build()).execute().use { response ->
                    val declared = response.body?.contentLength()?.takeIf { it >= 0 }
                    if (declared != null && declared > request.maxResponseBytes) {
                        throw DeviceRecordSecurityException(DeviceRecordFailure.RESPONSE_TOO_LARGE)
                    }
                    val body = response.body?.source()
                        ?.readByteArray(request.maxResponseBytes.toLong() + 1)
                        ?: ByteArray(0)
                    PublicHttpResponse(response.code, body, declared)
                }
            } catch (error: DeviceRecordSecurityException) {
                throw error
            } catch (error: java.net.SocketTimeoutException) {
                throw DeviceRecordSecurityException(DeviceRecordFailure.DEADLINE, error)
            } catch (error: IOException) {
                throw DeviceRecordSecurityException(DeviceRecordFailure.TRANSPORT, error)
            }
        }
}

/** Canonical DID-document URL shared by device-key and request-receipt verification. */
internal fun didDocumentUrl(did: String): HttpUrl {
    if (PLC_DEVICE_RECORD_DID.matches(did)) {
        return HttpUrl.Builder().scheme("https").host("plc.directory").addPathSegment(did).build()
    }
    if (!isCanonicalDeviceRecordDid(did)) {
        throw DeviceRecordSecurityException(DeviceRecordFailure.INVALID_DID)
    }
    val parts = did.split(':')
    return try {
        HttpUrl.Builder().scheme("https").host(parts[2]).apply {
            val path = parts.drop(3)
            if (path.isEmpty()) addPathSegments(".well-known/did.json") else {
                path.forEach(::addPathSegment)
                addPathSegment("did.json")
            }
        }.build()
    } catch (error: IllegalArgumentException) {
        throw DeviceRecordSecurityException(DeviceRecordFailure.INVALID_DID, error)
    }
}

@Singleton
class HardenedDeviceRecordHttpTransport internal constructor(
    private val hostResolver: HostAddressResolver,
    private val executor: PublicHttpExecutor,
) : DeviceRecordHttpTransport {
    @Inject
    constructor() : this(SystemHostAddressResolver(), OkHttpPinnedExecutor())

    override suspend fun get(url: HttpUrl, maxBytes: Int): ByteArray {
        if (url.scheme != "https" || url.username.isNotEmpty() || url.password.isNotEmpty() ||
            url.fragment != null || url.port != 443
        ) throw DeviceRecordSecurityException(DeviceRecordFailure.INVALID_ENDPOINT)
        val addresses = PublicEndpointPolicy.resolvePublicAddresses(url, hostResolver)
        val response = executor.execute(
            PublicHttpRequest(
                url,
                addresses,
                mapOf("Accept" to "application/json"),
                maxBytes,
                REQUEST_DEADLINE_MS,
            ),
        )
        if ((response.declaredLength != null && response.declaredLength > maxBytes) ||
            response.body.size > maxBytes
        ) throw DeviceRecordSecurityException(DeviceRecordFailure.RESPONSE_TOO_LARGE)
        if (response.status in 300..399) throw DeviceRecordSecurityException(DeviceRecordFailure.REDIRECT)
        if (response.status !in 200..299) {
            throw DeviceRecordSecurityException(
                DeviceRecordFailure.HTTP_STATUS,
                httpStatus = response.status,
                httpBody = response.body,
            )
        }
        return response.body
    }

    private companion object { const val REQUEST_DEADLINE_MS = 8_000L }
}

@Singleton
class AndroidAuthorizedDeviceKeyResolver @Inject constructor(
    private val transport: DeviceRecordHttpTransport,
) : AuthorizedDeviceKeyResolver {
    override suspend fun resolve(rootDid: String): List<ByteArray> = try {
        withTimeout(TOTAL_DEADLINE_MS) {
            val document = parseDidDocument(
                transport.get(didDocumentUrl(rootDid), MAX_DID_DOCUMENT_BYTES),
                rootDid,
            )
            fetchDeviceKeys(rootDid, PublicEndpointPolicy.validateAuthoritativeOrigin(document))
        }
    } catch (error: TimeoutCancellationException) {
        throw DeviceRecordSecurityException(DeviceRecordFailure.DEADLINE, error)
    }

    suspend fun getChatDeclarationAuthority(userDid: String): String? =
        withTimeout(TOTAL_DEADLINE_MS) {
            val document = parseDidDocument(
                transport.get(didDocumentUrl(userDid), MAX_DID_DOCUMENT_BYTES),
                userDid,
            )
            val pds = PublicEndpointPolicy.validateAuthoritativeOrigin(document)
            val url = pds.newBuilder()
                .addPathSegments("xrpc/com.atproto.repo.getRecord")
                .addQueryParameter("repo", userDid)
                .addQueryParameter("collection", "blue.catbird.chat.declaration")
                .addQueryParameter("rkey", "self")
                .build()
            val body = try {
                transport.get(url, MAX_PAGE_BYTES)
            } catch (error: DeviceRecordSecurityException) {
                if (error.httpStatus !in listOf(400, 404) ||
                    error.httpBody?.let { parseObject(it, DeviceRecordFailure.INVALID_RESPONSE).string("error") } != "RecordNotFound"
                ) throw error
                return@withTimeout null
            }
            val envelope = parseObject(body, DeviceRecordFailure.INVALID_RESPONSE)
            if (envelope.string("uri") != "at://$userDid/blue.catbird.chat.declaration/self") {
                throw DeviceRecordSecurityException(DeviceRecordFailure.RECORD_BINDING)
            }
            val value = envelope["value"] as? JsonObject
                ?: throw DeviceRecordSecurityException(DeviceRecordFailure.INVALID_RESPONSE)
            val authority = value.string("deliveryService")
                ?: throw DeviceRecordSecurityException(DeviceRecordFailure.INVALID_RESPONSE)
            if (value.string("${'$'}type") != "blue.catbird.chat.declaration" ||
                !isCanonicalDeviceRecordDid(authority)
            ) throw DeviceRecordSecurityException(DeviceRecordFailure.RECORD_BINDING)
            authority
        }

    private suspend fun fetchDeviceKeys(rootDid: String, pdsOrigin: HttpUrl): List<ByteArray> {
        val keys = linkedMapOf<String, ByteArray>()
        val seenCursors = mutableSetOf<String>()
        var cursor: String? = null
        var recordsSeen = 0
        repeat(MAX_PAGES) { pageIndex ->
            val url = pdsOrigin.newBuilder()
                .addPathSegments("xrpc/com.atproto.repo.listRecords")
                .addQueryParameter("repo", rootDid)
                .addQueryParameter("collection", DEVICE_RECORD_COLLECTION)
                .addQueryParameter("limit", PAGE_SIZE.toString())
                .apply { cursor?.let { addQueryParameter("cursor", it) } }
                .build()
            val page = parsePage(transport.get(url, MAX_PAGE_BYTES))
            for (record in page.records) {
                recordsSeen += 1
                if (recordsSeen > MAX_RECORDS) {
                    throw DeviceRecordSecurityException(DeviceRecordFailure.RECORD_BUDGET)
                }
                validateRecordBinding(record.uri, rootDid)
                decodeCompatibleKey(record.value)?.let { key ->
                    keys.putIfAbsent(Base64.getEncoder().encodeToString(key), key)
                }
            }
            val next = page.cursor ?: return keys.values.toList()
            if (next.isBlank() || next.toByteArray().size > MAX_CURSOR_BYTES || !seenCursors.add(next)) {
                throw DeviceRecordSecurityException(DeviceRecordFailure.REPEATED_CURSOR)
            }
            cursor = next
            if (pageIndex == MAX_PAGES - 1) {
                throw DeviceRecordSecurityException(DeviceRecordFailure.PAGE_BUDGET)
            }
        }
        throw DeviceRecordSecurityException(DeviceRecordFailure.PAGE_BUDGET)
    }


    private fun parseDidDocument(data: ByteArray, did: String): String {
        val root = parseObject(data, DeviceRecordFailure.INVALID_DID_DOCUMENT)
        if (root.string("id") != did) {
            throw DeviceRecordSecurityException(DeviceRecordFailure.INVALID_DID_DOCUMENT)
        }
        val services = root["service"] as? JsonArray
            ?: throw DeviceRecordSecurityException(DeviceRecordFailure.INVALID_DID_DOCUMENT)
        val exactId = "$did#atproto_pds"
        val matches = services.mapNotNull { it as? JsonObject }.filter { service ->
            val types = when (val type = service["type"]) {
                is JsonPrimitive -> listOfNotNull(type.contentOrNull)
                is JsonArray -> type.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                else -> emptyList()
            }
            val serviceId = service.string("id")
            (serviceId == exactId || serviceId == "#atproto_pds") && "AtprotoPersonalDataServer" in types
        }
        if (matches.size != 1) {
            throw DeviceRecordSecurityException(DeviceRecordFailure.INVALID_DID_DOCUMENT)
        }
        return matches.single().string("serviceEndpoint")
            ?: throw DeviceRecordSecurityException(DeviceRecordFailure.INVALID_DID_DOCUMENT)
    }

    private fun parsePage(data: ByteArray): DeviceRecordPage {
        val root = parseObject(data, DeviceRecordFailure.INVALID_RESPONSE)
        val records = root["records"] as? JsonArray
            ?: throw DeviceRecordSecurityException(DeviceRecordFailure.INVALID_RESPONSE)
        val parsed = records.map { element ->
            val record = element as? JsonObject
                ?: throw DeviceRecordSecurityException(DeviceRecordFailure.INVALID_RESPONSE)
            DeviceRecordEnvelope(
                record.string("uri")
                    ?: throw DeviceRecordSecurityException(DeviceRecordFailure.INVALID_RESPONSE),
                record["value"] as? JsonObject
                    ?: throw DeviceRecordSecurityException(DeviceRecordFailure.INVALID_RESPONSE),
            )
        }
        val cursor = when (val value = root["cursor"]) {
            null -> null
            is JsonPrimitive -> value.contentOrNull
                ?: throw DeviceRecordSecurityException(DeviceRecordFailure.INVALID_RESPONSE)
            else -> throw DeviceRecordSecurityException(DeviceRecordFailure.INVALID_RESPONSE)
        }
        return DeviceRecordPage(cursor, parsed)
    }

    private fun validateRecordBinding(uri: String, did: String) {
        val prefix = "at://$did/$DEVICE_RECORD_COLLECTION/"
        val recordKey = uri.removePrefix(prefix)
        if (!uri.startsWith(prefix) || recordKey.isBlank() || recordKey.length > 512 ||
            '/' in recordKey || '?' in recordKey || '#' in recordKey
        ) throw DeviceRecordSecurityException(DeviceRecordFailure.RECORD_BINDING)
    }

    private fun decodeCompatibleKey(value: JsonObject): ByteArray? {
        if (value.string("${'$'}type") != DEVICE_RECORD_COLLECTION) return null
        val algorithm = value.string("algorithm") ?: return null
        try {
            Instant.parse(value.string("createdAt") ?: return null)
        } catch (_: DateTimeParseException) {
            return null
        }
        val bytesObject = value["mlsSignaturePublicKey"] as? JsonObject ?: return null
        val key = try {
            Base64.getDecoder().decode(bytesObject.string("${'$'}bytes") ?: return null)
        } catch (_: IllegalArgumentException) {
            return null
        }
        return when (algorithm) {
            "ed25519" -> key.takeIf { it.size == 32 }
            "p256" -> key.takeIf {
                (it.size == 33 && it.firstOrNull() in setOf(0x02.toByte(), 0x03.toByte())) ||
                    (it.size == 65 && it.firstOrNull() == 0x04.toByte())
            }
            else -> null
        }
    }

    private fun parseObject(data: ByteArray, failure: DeviceRecordFailure): JsonObject = try {
        JSON.parseToJsonElement(data.decodeToString()) as? JsonObject
            ?: throw DeviceRecordSecurityException(failure)
    } catch (error: DeviceRecordSecurityException) {
        throw error
    } catch (error: Exception) {
        throw DeviceRecordSecurityException(failure, error)
    }

    private fun JsonObject.string(name: String): String? =
        (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private data class DeviceRecordEnvelope(val uri: String, val value: JsonObject)
    private data class DeviceRecordPage(val cursor: String?, val records: List<DeviceRecordEnvelope>)

    private companion object {
        val JSON = Json { ignoreUnknownKeys = true; explicitNulls = false }
        const val TOTAL_DEADLINE_MS = 20_000L
        const val MAX_DID_DOCUMENT_BYTES = 64 * 1024
        const val MAX_PAGE_BYTES = 256 * 1024
        const val PAGE_SIZE = 50
        const val MAX_PAGES = 4
        const val MAX_RECORDS = 100
        const val MAX_CURSOR_BYTES = 512
    }
}

data class DeviceRecordWrite(val repoDid: String, val recordKey: String, val record: String)

interface DeviceRecordWriter {
    suspend fun put(write: DeviceRecordWrite)
    suspend fun delete(repoDid: String, recordKey: String)
}

@Singleton
class PetrelDeviceRecordWriter @Inject constructor(
    private val atProtoClient: ATProtoClient,
) : DeviceRecordWriter {
    override suspend fun put(write: DeviceRecordWrite) {
        val response = atProtoClient.com.atproto.repo.putRecord(
            ComAtprotoRepoPutRecordInput(
                repo = ATIdentifier.parse(write.repoDid),
                collection = NSID.parse(DEVICE_RECORD_COLLECTION),
                rkey = write.recordKey,
                validate = true,
                record = Json.parseToJsonElement(write.record),
            ),
        )
        if (response.responseCode !in 200..299 || response.data == null) {
            throw DeviceRecordSecurityException(DeviceRecordFailure.PUBLICATION_FAILED)
        }
    }

    override suspend fun delete(repoDid: String, recordKey: String) {
        val response = atProtoClient.com.atproto.repo.deleteRecord(
            ComAtprotoRepoDeleteRecordInput(
                repo = ATIdentifier.parse(repoDid),
                collection = NSID.parse(DEVICE_RECORD_COLLECTION),
                rkey = recordKey,
            ),
        )
        if (response.responseCode !in 200..299) {
            throw DeviceRecordSecurityException(DeviceRecordFailure.REVOCATION_FAILED)
        }
    }
}

@Singleton
class AndroidDeviceRecordPublisher internal constructor(
    private val writer: DeviceRecordWriter,
    private val now: () -> Instant,
) {
    @Inject
    constructor(writer: DeviceRecordWriter) : this(writer, Instant::now)

    suspend fun publish(userDid: String, deviceUuid: String, signatureKey: ByteArray) {
        validateLocalRecord(userDid, deviceUuid, signatureKey)
        val record = buildJsonObject {
            put("${'$'}type", DEVICE_RECORD_COLLECTION)
            put("mlsSignaturePublicKey", buildJsonObject {
                put("${'$'}bytes", Base64.getEncoder().encodeToString(signatureKey))
            })
            put("algorithm", algorithmFor(signatureKey))
            put("createdAt", now().toString())
        }.toString()
        try {
            writer.put(DeviceRecordWrite(userDid, recordKey(deviceUuid), record))
        } catch (error: DeviceRecordSecurityException) {
            throw error
        } catch (error: Exception) {
            throw DeviceRecordSecurityException(DeviceRecordFailure.PUBLICATION_FAILED, error)
        }
    }

    suspend fun revoke(userDid: String, deviceUuid: String) {
        if (deviceUuid.isBlank()) {
            throw DeviceRecordSecurityException(DeviceRecordFailure.REVOCATION_FAILED)
        }
        try {
            writer.delete(userDid, recordKey(deviceUuid))
        } catch (error: DeviceRecordSecurityException) {
            throw error
        } catch (error: Exception) {
            throw DeviceRecordSecurityException(DeviceRecordFailure.REVOCATION_FAILED, error)
        }
    }

    private fun validateLocalRecord(userDid: String, deviceUuid: String, key: ByteArray) {
        if (!isCanonicalDeviceRecordDid(userDid) || deviceUuid.isBlank() ||
            key.size !in setOf(32, 33, 65)
        ) throw DeviceRecordSecurityException(DeviceRecordFailure.PUBLICATION_FAILED)
    }

    private fun algorithmFor(key: ByteArray): String = when {
        key.size == 32 -> "ed25519"
        (key.size == 33 && key.firstOrNull() in setOf(0x02.toByte(), 0x03.toByte())) ||
            (key.size == 65 && key.firstOrNull() == 0x04.toByte()) -> "p256"
        else -> throw DeviceRecordSecurityException(DeviceRecordFailure.PUBLICATION_FAILED)
    }

    internal fun recordKey(deviceUuid: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(deviceUuid.toByteArray())
        return buildString(13) {
            // The lexicon declares a TID record key. Keep the leading TID range
            // plausible and derive the remaining sortable-base32 characters
            // from the stable device UUID so retries overwrite one record.
            append('3')
            repeat(12) { index ->
                append(TID_ALPHABET[digest[index].toInt() and 0x1f])
            }
        }
    }

    private companion object {
        const val TID_ALPHABET = "234567abcdefghijklmnopqrstuvwxyz"
    }
}
