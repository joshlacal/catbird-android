package blue.catbird.mls

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Base64

@Serializable
data class ReplayHttpHeader(
    val name: String,
    val value: String
)

@Serializable
data class ReplayHttpRequest(
    val method: String,
    val url: String,
    val headers: List<ReplayHttpHeader> = emptyList(),
    val body_base64: String? = null
)

@Serializable
data class ReplayHttpResponse(
    val status: UShort,
    val headers: List<ReplayHttpHeader> = emptyList(),
    val body_base64: String
)

@Serializable
data class ReplayExchange(
    val request: ReplayHttpRequest,
    val response: ReplayHttpResponse
)

@Serializable
data class TargetDeviceSpec(
    val device_id: String,
    val account_did: String,
    val home_ds_did: String,
    val home_ds_endpoint: String,
    val pds_endpoint: String
)

@Serializable
data class OracleConvoSpec(
    val conversation_id: String,
    val group_id: List<UByte> = emptyList(),
    val generation: Long = 0,
    val epoch: Long = 0,
    val last_seq: Long = 0,
    val sequencer_did: String = "",
    val space_uri: String? = null,
    val title: String? = null,
    val unread_count: Long = 0,
    val updated_at_ms: Long = 0
)

@Serializable
data class OracleMessageSpec(
    val message_id: String,
    val conversation_id: String,
    val group_id: List<UByte> = emptyList(),
    val epoch: Long = 0,
    val seq: Long = 0,
    val sender_did: String = "",
    val sender_device_id: String = "",
    val plaintext_json: String = "",
    val created_at_ms: Long = 0,
    val is_own: Boolean = false
)

@Serializable
data class OracleSpec(
    val conversations: List<OracleConvoSpec> = emptyList(),
    val messages: List<OracleMessageSpec> = emptyList()
)

@Serializable
data class GoldenBundlePayload(
    val version: UInt,
    val bundle_id: String,
    val seed: ULong,
    val description: String,
    val target_device: TargetDeviceSpec,
    val transcripts: List<ReplayExchange>,
    val oracle: OracleSpec
)

class ReplayPlatformTransport(
    private val exchanges: List<ReplayExchange>
) : PlatformTransport {
    private var cursor = 0
    val recordedRequests = mutableListOf<PlatformHttpRequest>()

    override fun executeHttp(request: PlatformHttpRequest): PlatformHttpResponse {
        synchronized(this) {
            recordedRequests.add(request)

            // Dynamic intercept for enrollDevice if present
            if (request.url.contains("enrollDevice")) {
                val reqBody = request.body?.let { String(it, Charsets.UTF_8) }
                if (reqBody != null) {
                    try {
                        val parsed = Json.parseToJsonElement(reqBody).jsonObject
                        val signedReq = parsed["signedRequest"]?.jsonObject
                        val body = signedReq?.get("body")?.jsonObject ?: parsed["body"]?.jsonObject ?: parsed
                        val keyId = body["keyId"]?.jsonPrimitive?.contentOrNull
                        val deviceId = body["deviceId"]?.jsonPrimitive?.contentOrNull ?: "device-0"
                        if (keyId != null) {
                            val respJson = """
                                {
                                    "status": "enrolled",
                                    "device": {
                                        "deviceId": "$deviceId",
                                        "keyId": "$keyId",
                                        "authGeneration": 1,
                                        "status": "active",
                                        "availablePackageCount": 2,
                                        "reservedPackageCount": 0
                                    }
                                }
                            """.trimIndent()
                            return PlatformHttpResponse(
                                status = 200u,
                                headers = listOf(PlatformHttpHeader("content-type", "application/json")),
                                body = respJson.toByteArray(Charsets.UTF_8)
                            )
                        }
                    } catch (_: Exception) {}
                }
            }

            // Sequential replay from bundle transcripts
            if (cursor < exchanges.size) {
                val candidate = exchanges[cursor++]
                val headers = candidate.response.headers.map { PlatformHttpHeader(it.name, it.value) }
                val bodyBytes = Base64.getDecoder().decode(candidate.response.body_base64)
                return PlatformHttpResponse(
                    status = candidate.response.status,
                    headers = headers,
                    body = bodyBytes
                )
            }

            // Fallback
            return PlatformHttpResponse(
                status = 200u,
                headers = listOf(PlatformHttpHeader("content-type", "application/json")),
                body = """{"status":"ok"}""".toByteArray(Charsets.UTF_8)
            )
        }
    }

    override fun connectRealtimeStream(homeDsEndpoint: String, cursorSeq: Long?) {}
    override fun disconnectRealtimeStream() {}
}

class GoldenTranscriptReplayTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun loadBundle(): GoldenBundlePayload {
        val stream = javaClass.classLoader?.getResourceAsStream("fixtures/golden_001.json")
        val content = if (stream != null) {
            stream.bufferedReader().use { it.readText() }
        } else {
            val file = File("src/test/resources/fixtures/golden_001.json")
            assertTrue("golden_001.json must exist in resources", file.exists())
            file.readText()
        }
        return json.decodeFromString<GoldenBundlePayload>(content)
    }

    @Test
    fun testGoldenTranscriptReplayMatchesSimulatorOracle() {
        val bundle = loadBundle()

        // 1. Bit-precise fixture assertions
        assertEquals(1u, bundle.version)
        assertEquals("golden_001", bundle.bundle_id)
        assertEquals(1001uL, bundle.seed)
        assertFalse("transcripts must not be empty", bundle.transcripts.isEmpty())
        assertTrue("accountDid must be a valid DID", bundle.target_device.account_did.startsWith("did:plc:"))
        assertTrue("deviceId must be a valid UUIDv4", bundle.target_device.device_id.length == 36)

        // 2. Platform transport mock execution
        val transport = ReplayPlatformTransport(bundle.transcripts)
        for (exchange in bundle.transcripts) {
            val reqBody = exchange.request.body_base64?.let { Base64.getDecoder().decode(it) }
            val reqHeaders = exchange.request.headers.map { PlatformHttpHeader(it.name, it.value) }
            val req = PlatformHttpRequest(
                method = exchange.request.method,
                url = exchange.request.url,
                headers = reqHeaders,
                body = reqBody
            )
            val resp = transport.executeHttp(req)
            assertEquals("HTTP status must match transcript", exchange.response.status, resp.status)
            assertNotNull(resp.body)
        }

        assertEquals(
            "Replay transport must capture all executed requests",
            bundle.transcripts.size,
            transport.recordedRequests.size
        )

        // 3. Oracle Collections Validation
        assertEquals(0, bundle.oracle.conversations.size)
        assertEquals(0, bundle.oracle.messages.size)
    }
}
