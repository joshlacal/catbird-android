package blue.catbird.mls

import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.time.Instant

class AndroidAuthorizedDeviceRecordsTest {
    private val did = "did:plc:aaaaaaaaaaaaaaaaaaaaaaaa"
    private val pds = "https://pds.example.com"

    @Test
    fun `resolver binds target DID repo and returns deduplicated compatible keys`() = runTest {
        val key = ByteArray(32) { it.toByte() }
        val transport = ScriptedTransport { url, _ ->
            when (url.host) {
                "plc.directory" -> didDocument(did, pds)
                "pds.example.com" -> listRecords(
                    listOf(
                        deviceRecord(did, "one", "ed25519", key),
                        deviceRecord(did, "two", "ed25519", key),
                        deviceRecord(did, "unsupported", "rsa", ByteArray(32) { 7 }),
                        deviceRecord(did, "wrong-length", "ed25519", ByteArray(31) { 8 }),
                        deviceRecord(did, "bad-prefix", "p256", ByteArray(33) { 1 }),
                    ),
                )
                else -> error("unexpected host ${url.host}")
            }
        }
        val result = AndroidAuthorizedDeviceKeyResolver(transport).resolve(did)
        assertEquals(1, result.size)
        assertArrayEquals(key, result.single())
        val request = transport.requests.single { it.url.host == "pds.example.com" }.url
        assertEquals(did, request.queryParameter("repo"))
        assertEquals(DEVICE_RECORD_COLLECTION, request.queryParameter("collection"))
    }

    @Test
    fun `chat declaration binds requested repo and distinguishes absent from forged`() = runTest {
        val declared = "did:web:peer.example"
        var record = """{"uri":"at://$did/blue.catbird.chat.declaration/self","value":{"${'$'}type":"blue.catbird.chat.declaration","deliveryService":"$declared"}}"""
        val transport = ScriptedTransport { url, _ ->
            if (url.host == "plc.directory") didDocument(did, pds) else record.toByteArray()
        }
        val resolver = AndroidAuthorizedDeviceKeyResolver(transport)
        assertEquals(declared, resolver.getChatDeclarationAuthority(did))
        val request = transport.requests.last().url
        assertEquals(did, request.queryParameter("repo"))
        assertEquals("self", request.queryParameter("rkey"))
        record = record.replace("at://$did/", "at://did:plc:bbbbbbbbbbbbbbbbbbbbbbbb/")
        assertEquals(DeviceRecordFailure.RECORD_BINDING, assertThrows(DeviceRecordSecurityException::class.java) {
            kotlinx.coroutines.runBlocking { resolver.getChatDeclarationAuthority(did) }
        }.failure)
        val missing = ScriptedTransport { url, _ ->
            if (url.host == "plc.directory") didDocument(did, pds) else {
                throw DeviceRecordSecurityException(
                    DeviceRecordFailure.HTTP_STATUS, httpStatus = 404,
                    httpBody = """{"error":"RecordNotFound"}""".toByteArray(),
                )
            }
        }
        assertEquals(null, AndroidAuthorizedDeviceKeyResolver(missing).getChatDeclarationAuthority(did))
    }

    @Test
    fun `chat declaration accepts relative PDS service ID bound to DID document`() = runTest {
        val authority = "did:web:peer.example"
        val transport = ScriptedTransport { url, _ ->
            if (url.host == "plc.directory") {
                didDocument(did, pds).decodeToString()
                    .replace("$did#atproto_pds", "#atproto_pds")
                    .toByteArray()
            } else {
                """{"uri":"at://$did/blue.catbird.chat.declaration/self","value":{"${'$'}type":"blue.catbird.chat.declaration","deliveryService":"$authority"}}""".toByteArray()
            }
        }
        assertEquals(authority, AndroidAuthorizedDeviceKeyResolver(transport).getChatDeclarationAuthority(did))
    }

    @Test
    fun `authoritative empty collection is an empty set not unsupported`() = runTest {
        assertTrue(AndroidAuthorizedDeviceKeyResolver(standardTransport(listRecords(emptyList()))).resolve(did).isEmpty())
    }

    @Test
    fun `resolver rejects record from another repo`() = runTest {
        val other = "did:plc:bbbbbbbbbbbbbbbbbbbbbbbb"
        val error = failureFrom(standardTransport(listRecords(listOf(deviceRecord(other, "forged", "ed25519", ByteArray(32))))))
        assertEquals(DeviceRecordFailure.RECORD_BINDING, error.failure)
    }

    @Test
    fun `resolver rejects a record URI from another collection`() = runTest {
        val record = deviceRecord(did, "forged", "ed25519", ByteArray(32))
            .replace(DEVICE_RECORD_COLLECTION, "blue.catbird.chat.other", ignoreCase = false)
        val error = failureFrom(standardTransport(listRecords(listOf(record))))
        assertEquals(DeviceRecordFailure.RECORD_BINDING, error.failure)
    }

    @Test
    fun `resolver follows bounded pagination and refuses a repeated cursor`() = runTest {
        var pages = 0
        val transport = ScriptedTransport { url, _ ->
            if (url.host == "plc.directory") return@ScriptedTransport didDocument(did, pds)
            pages += 1
            listRecords(emptyList(), "same")
        }
        val error = failureFrom(transport)
        assertEquals(2, pages)
        assertEquals(DeviceRecordFailure.REPEATED_CURSOR, error.failure)
    }

    @Test
    fun `resolver returns compatible keys across successful pages`() = runTest {
        val ed25519 = ByteArray(32) { 3 }
        val p256 = ByteArray(33) { 4 }.also { it[0] = 0x02 }
        val transport = ScriptedTransport { url, _ ->
            when {
                url.host == "plc.directory" -> didDocument(did, pds)
                url.queryParameter("cursor") == null -> listRecords(
                    listOf(deviceRecord(did, "one", "ed25519", ed25519)),
                    "next",
                )
                else -> listRecords(listOf(deviceRecord(did, "two", "p256", p256)))
            }
        }
        val result = AndroidAuthorizedDeviceKeyResolver(transport).resolve(did)
        assertEquals(2, result.size)
        assertArrayEquals(ed25519, result[0])
        assertArrayEquals(p256, result[1])
    }

    @Test
    fun `resolver refuses pagination beyond the fixed page budget`() = runTest {
        var pages = 0
        val transport = ScriptedTransport { url, _ ->
            if (url.host == "plc.directory") return@ScriptedTransport didDocument(did, pds)
            pages += 1
            listRecords(emptyList(), "page-$pages")
        }
        val error = failureFrom(transport)
        assertEquals(4, pages)
        assertEquals(DeviceRecordFailure.PAGE_BUDGET, error.failure)
    }

    @Test
    fun `resolver rejects malformed DID document`() = runTest {
        val error = failureFrom(ScriptedTransport { _, _ -> "{}".toByteArray() })
        assertEquals(DeviceRecordFailure.INVALID_DID_DOCUMENT, error.failure)
    }

    @Test
    fun `resolver requires exactly bound atproto PDS service`() = runTest {
        val body = """{"id":"$did","service":[{"id":"$did#other","type":"AtprotoPersonalDataServer","serviceEndpoint":"$pds"}]}""".toByteArray()
        val error = failureFrom(ScriptedTransport { _, _ -> body })
        assertEquals(DeviceRecordFailure.INVALID_DID_DOCUMENT, error.failure)
    }

    @Test
    fun `resolver rejects noncanonical DID before network access`() = runTest {
        val transport = ScriptedTransport { _, _ -> error("network must not be used") }
        val error = assertThrows(DeviceRecordSecurityException::class.java) {
            kotlinx.coroutines.runBlocking { AndroidAuthorizedDeviceKeyResolver(transport).resolve("did:plc:../../metadata") }
        }
        assertEquals(DeviceRecordFailure.INVALID_DID, error.failure)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun `public network policy rejects mixed public and private DNS answers`() {
        val error = assertThrows(DeviceRecordSecurityException::class.java) {
            PublicEndpointPolicy.resolvePublicAddresses(
                "https://pds.example.com".toHttpUrl(),
                HostAddressResolver { listOf(InetAddress.getByName("8.8.8.8"), InetAddress.getByName("127.0.0.1")) },
            )
        }
        assertEquals(DeviceRecordFailure.NON_PUBLIC_ADDRESS, error.failure)
    }

    @Test
    fun `public network policy rejects private literals and endpoint ambiguity`() {
        listOf(
            "https://127.0.0.1",
            "https://user@pds.example.com",
            "https://pds.example.com:443",
            "https://pds.example.com/#fragment",
            "http://pds.example.com",
        ).forEach { raw ->
            assertThrows("expected rejection for $raw", DeviceRecordSecurityException::class.java) {
                PublicEndpointPolicy.validateAuthoritativeOrigin(raw)
            }
        }
    }

    @Test
    fun `hardened transport sends only credential free application headers and refuses redirects`() = runTest {
        var captured: PublicHttpRequest? = null
        val transport = HardenedDeviceRecordHttpTransport(
            HostAddressResolver { listOf(InetAddress.getByName("8.8.8.8")) },
            PublicHttpExecutor { request ->
                captured = request
                PublicHttpResponse(302, ByteArray(0))
            },
        )
        val error = transportFailure(transport)
        assertEquals(DeviceRecordFailure.REDIRECT, error.failure)
        assertEquals(mapOf("Accept" to "application/json"), captured?.headers)
        assertEquals(listOf("8.8.8.8"), captured?.resolvedAddresses?.map { it.hostAddress })
        assertFalse(captured!!.headers.keys.any { it.equals("Authorization", true) })
        assertFalse(captured!!.headers.keys.any { it.equals("Cookie", true) })
        assertFalse(captured!!.headers.keys.any { it.equals("DPoP", true) })
    }

    @Test
    fun `hardened transport rejects oversized declared or chunked bodies`() = runTest {
        val dns = HostAddressResolver { listOf(InetAddress.getByName("8.8.8.8")) }
        listOf(
            PublicHttpResponse(200, ByteArray(1), 2048),
            PublicHttpResponse(200, ByteArray(2049), null),
        ).forEach { response ->
            assertEquals(
                DeviceRecordFailure.RESPONSE_TOO_LARGE,
                transportFailure(HardenedDeviceRecordHttpTransport(dns, PublicHttpExecutor { response })).failure,
            )
        }
    }

    @Test
    fun `hardened transport preserves typed deadline failures`() = runTest {
        val transport = HardenedDeviceRecordHttpTransport(
            HostAddressResolver { listOf(InetAddress.getByName("8.8.8.8")) },
            PublicHttpExecutor { throw DeviceRecordSecurityException(DeviceRecordFailure.DEADLINE) },
        )
        assertEquals(DeviceRecordFailure.DEADLINE, transportFailure(transport).failure)
    }

    @Test
    fun `publisher uses stable record key and retries converge through putRecord`() = runTest {
        val writes = mutableListOf<DeviceRecordWrite>()
        val writer = writer(put = { writes += it })
        val publisher = AndroidDeviceRecordPublisher(writer) { Instant.parse("2026-07-13T00:00:00Z") }
        val key = ByteArray(32) { 9 }
        publisher.publish(did, "device-uuid", key)
        publisher.publish(did, "device-uuid", key)
        assertEquals(2, writes.size)
        assertEquals(writes[0].recordKey, writes[1].recordKey)
        assertEquals(writes[0].record, writes[1].record)
        assertTrue(writes[0].recordKey.matches(Regex("[234567abcdefghijklmnopqrstuvwxyz]{13}")))
        assertTrue(writes[0].record.contains("\"algorithm\":\"ed25519\""))
    }

    @Test
    fun `publisher failure is typed and cannot look successful`() = runTest {
        val writer = writer(put = { throw IllegalStateException("secret upstream detail") })
        val error = assertThrows(DeviceRecordSecurityException::class.java) {
            kotlinx.coroutines.runBlocking { AndroidDeviceRecordPublisher(writer).publish(did, "device-uuid", ByteArray(32)) }
        }
        assertEquals(DeviceRecordFailure.PUBLICATION_FAILED, error.failure)
        assertFalse(error.message.orEmpty().contains("secret"))
    }

    @Test
    fun `publisher rejects a noncanonical repository DID before writing`() = runTest {
        var writes = 0
        val writer = writer(put = { writes += 1 })
        val error = assertThrows(DeviceRecordSecurityException::class.java) {
            kotlinx.coroutines.runBlocking {
                AndroidDeviceRecordPublisher(writer).publish("did:plc:not-canonical", "device-uuid", ByteArray(32))
            }
        }
        assertEquals(DeviceRecordFailure.PUBLICATION_FAILED, error.failure)
        assertEquals(0, writes)
    }

    @Test
    fun `revocation addresses the same deterministic record as publication`() = runTest {
        var written: String? = null
        var deleted: String? = null
        val writer = writer(put = { written = it.recordKey }, delete = { _, key -> deleted = key })
        val publisher = AndroidDeviceRecordPublisher(writer)
        publisher.publish(did, "device-uuid", ByteArray(32))
        publisher.revoke(did, "device-uuid")
        assertEquals(written, deleted)
    }

    @Test
    fun `FFI resolver returns authoritative empty set instead of null`() {
        val result = resolveAuthorizedDeviceKeysForFfi(
            object : AuthorizedDeviceKeyResolver {
                override suspend fun resolve(rootDid: String): List<ByteArray> = emptyList()
            },
            did,
        )
        assertTrue(result.isEmpty())
    }

    @Test
    fun `FFI resolver maps typed failure without leaking upstream detail`() {
        val error = assertThrows(OrchestratorBridgeException.Credential::class.java) {
            resolveAuthorizedDeviceKeysForFfi(
                object : AuthorizedDeviceKeyResolver {
                    override suspend fun resolve(rootDid: String): List<ByteArray> {
                        throw DeviceRecordSecurityException(DeviceRecordFailure.TRANSPORT, IllegalStateException("secret upstream detail"))
                    }
                },
                did,
            )
        }
        assertTrue(error.errorMessage.contains("TRANSPORT"))
        assertFalse(error.errorMessage.contains("secret"))
    }

    @Test
    fun `FFI resolver collapses a device fragment onto the root DID`() {
        var observed: String? = null
        resolveAuthorizedDeviceKeysForFfi(
            object : AuthorizedDeviceKeyResolver {
                override suspend fun resolve(rootDid: String): List<ByteArray> {
                    observed = rootDid
                    return emptyList()
                }
            },
            "$did#device-uuid",
        )
        assertEquals(did, observed)
    }

    @Test
    fun `FFI resolver leaves a bare root DID untouched`() {
        var observed: String? = null
        resolveAuthorizedDeviceKeysForFfi(
            object : AuthorizedDeviceKeyResolver {
                override suspend fun resolve(rootDid: String): List<ByteArray> {
                    observed = rootDid
                    return emptyList()
                }
            },
            did,
        )
        assertEquals(did, observed)
    }

    private fun failureFrom(transport: DeviceRecordHttpTransport): DeviceRecordSecurityException =
        assertThrows(DeviceRecordSecurityException::class.java) {
            kotlinx.coroutines.runBlocking { AndroidAuthorizedDeviceKeyResolver(transport).resolve(did) }
        }

    private fun transportFailure(transport: HardenedDeviceRecordHttpTransport): DeviceRecordSecurityException =
        assertThrows(DeviceRecordSecurityException::class.java) {
            kotlinx.coroutines.runBlocking { transport.get("https://pds.example.com/xrpc/test".toHttpUrl(), 1024) }
        }

    private fun writer(
        put: suspend (DeviceRecordWrite) -> Unit = {},
        delete: suspend (String, String) -> Unit = { _, _ -> },
    ) = object : DeviceRecordWriter {
        override suspend fun put(write: DeviceRecordWrite) = put(write)
        override suspend fun delete(repoDid: String, recordKey: String) = delete(repoDid, recordKey)
    }

    private fun standardTransport(records: ByteArray) = ScriptedTransport { url, _ ->
        when (url.host) {
            "plc.directory" -> didDocument(did, pds)
            "pds.example.com" -> records
            else -> error("unexpected host ${url.host}")
        }
    }

    private fun didDocument(did: String, pds: String) =
        """{"id":"$did","service":[{"id":"$did#atproto_pds","type":"AtprotoPersonalDataServer","serviceEndpoint":"$pds"}]}""".toByteArray()

    private fun listRecords(records: List<String>, cursor: String? = null): ByteArray {
        val cursorField = cursor?.let { "\"cursor\":\"$it\"," } ?: ""
        return "{$cursorField\"records\":[${records.joinToString(",")}] }".toByteArray()
    }

    private fun deviceRecord(repoDid: String, rkey: String, algorithm: String, key: ByteArray): String {
        val encoded = java.util.Base64.getEncoder().encodeToString(key)
        return """{"uri":"at://$repoDid/$DEVICE_RECORD_COLLECTION/$rkey","cid":"bafy$rkey","value":{"${'$'}type":"$DEVICE_RECORD_COLLECTION","mlsSignaturePublicKey":{"${'$'}bytes":"$encoded"},"algorithm":"$algorithm","createdAt":"2026-07-13T00:00:00Z"}}"""
    }
}

private class ScriptedTransport(
    private val responder: suspend (HttpUrl, Int) -> ByteArray,
) : DeviceRecordHttpTransport {
    val requests = mutableListOf<Request>()
    override suspend fun get(url: HttpUrl, maxBytes: Int): ByteArray {
        requests += Request(url, maxBytes)
        return responder(url, maxBytes)
    }
    data class Request(val url: HttpUrl, val maxBytes: Int)
}
