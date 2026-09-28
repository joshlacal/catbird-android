package blue.catbird.mls

import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.mls.chatv2.CanonicalChatClient
import blue.catbird.mls.chatv2.ChatDeviceIdentityStore
import blue.catbird.mls.chatv2.ChatDeviceSession
import blue.catbird.mls.chatv2.ChatGatewayClient
import blue.catbird.mls.chatv2.ChatGatewayRequest
import blue.catbird.mls.chatv2.ChatGatewayResponse
import blue.catbird.mls.chatv2.CleanChatGate
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CanonicalBlobUploaderTest {

    private val userDid = "did:plc:blobtestuser12345678"
    private val deviceId = "33333333-3333-4333-8333-333333333333"

    private class FakeGateway(
        private val responses: MutableList<ChatGatewayResponse>,
    ) : ChatGatewayClient {
        val calls = mutableListOf<ChatGatewayRequest>()

        override suspend fun call(request: ChatGatewayRequest): ChatGatewayResponse {
            calls += request
            return responses.removeAt(0)
        }
    }

    private class FakeStore(private val devId: String) : ChatDeviceIdentityStore {
        override fun deviceIdFor(did: String): String = devId
        override fun saveDeviceId(did: String, deviceId: String) = Unit
    }

    private fun mkCanonicalClient(gateway: FakeGateway): CanonicalChatClient {
        val gate = CleanChatGate().apply { markCapable(deviceId) }
        val session = ChatDeviceSession(
            identityStore = FakeStore(deviceId),
            gateway = gateway,
            gate = gate,
            serverEnrollmentEvidence = {
                DeviceAuthBindingStatus(deviceId, 1, "2026-08-23T00:00:00Z")
            },
            authGenerationFor = { 1L },
        )
        return CanonicalChatClient(
            session = session,
            signedRequestPreparer = { binding, operation, bodyJson ->
                CleanChatPreparedRequestFfi(
                    operation = operation,
                    method = "POST",
                    path = "/xrpc/blue.catbird.chat.prepareBlobUpload",
                    body = bodyJson,
                )
            },
        )
    }

    @Test
    fun `two-step blob upload prepares signed request and posts binary ciphertext with ticket`() = runTest {
        val rawCiphertext = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05)
        val sha256Hex = "abc123def456"

        val prepareResponse = ChatGatewayResponse(
            status = 200,
            headers = emptyMap(),
            body = """
                {
                    "upload": {
                        "blobId": "blob-uuid-1234",
                        "uploadTicket": "upload-ticket-xyz",
                        "ciphertextSha256": "$sha256Hex",
                        "ciphertextSize": ${rawCiphertext.size},
                        "purpose": "attachment",
                        "expiresAt": "2026-08-23T12:05:00.000Z"
                    }
                }
            """.trimIndent(),
        )

        val uploadResponse = ChatGatewayResponse(
            status = 200,
            headers = emptyMap(),
            body = "{}",
        )

        val gateway = FakeGateway(mutableListOf(prepareResponse, uploadResponse))
        val canonicalClient = mkCanonicalClient(gateway)

        val sessionManager = mockk<SessionManager>().also {
            every { it.getSession() } returns SessionData(did = userDid, email = null, handle = null)
        }
        val credentialStore = mockk<MLSCredentialStore>().also {
            every { it.getServerDeviceId(userDid) } returns deviceId
            every { it.getDeviceUuid(userDid) } returns deviceId
        }

        val uploader = PetrelCanonicalBlobUploader(
            canonicalClient = canonicalClient,
            sessionManager = sessionManager,
            credentialStore = credentialStore,
        )

        val blobId = uploader.upload(
            CanonicalBlobUploadRequest(
                conversationId = "convo-100",
                ciphertext = rawCiphertext,
                ciphertextSha256Hex = sha256Hex,
                ciphertextSize = rawCiphertext.size,
            ),
        )

        assertNotNull(blobId)
        assertEquals(2, gateway.calls.size)

        // Verify Step 1: prepareBlobUpload signed mutation
        val prepCall = gateway.calls[0]
        assertEquals("blue.catbird.chat.prepareBlobUpload", prepCall.nsid)
        assertEquals("POST", prepCall.method)
        val prepBody = prepCall.body?.decodeToString().orEmpty()
        assertTrue(prepBody.contains("convo-100"))
        assertTrue(prepBody.contains(sha256Hex))
        assertTrue(prepBody.contains("\"purpose\":\"attachment\""))

        // Verify Step 2: uploadBlob binary POST
        val uploadCall = gateway.calls[1]
        assertEquals("blue.catbird.chat.uploadBlob", uploadCall.nsid)
        assertEquals("POST", uploadCall.method)
        assertArrayEquals(rawCiphertext, uploadCall.body)
        assertEquals(
            listOf("actorDeviceId" to deviceId, "uploadTicket" to "upload-ticket-xyz"),
            uploadCall.queryItems,
        )
    }

    @Test
    fun `upload fails if user is not authenticated`() = runTest {
        val gateway = FakeGateway(mutableListOf())
        val canonicalClient = mkCanonicalClient(gateway)
        val sessionManager = mockk<SessionManager>().also {
            every { it.getSession() } returns null
        }
        val credentialStore = mockk<MLSCredentialStore>()

        val uploader = PetrelCanonicalBlobUploader(
            canonicalClient = canonicalClient,
            sessionManager = sessionManager,
            credentialStore = credentialStore,
        )

        val error = runCatching {
            uploader.upload(
                CanonicalBlobUploadRequest("convo-1", byteArrayOf(1), "hash", 1),
            )
        }.exceptionOrNull()

        assertTrue(error is IllegalStateException)
        assertTrue(error!!.message!!.contains("Not authenticated"))
    }
}
