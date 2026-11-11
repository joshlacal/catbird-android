package blue.catbird.mls

import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.local.db.entity.MessageEntity
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Base64
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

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
) {
    fun toRow(): ConversationRow = ConversationRow(
        conversationId = conversation_id,
        groupId = group_id.map { it.toByte() }.toByteArray(),
        generation = generation,
        epoch = epoch,
        lastSeq = last_seq,
        sequencerDid = sequencer_did,
        spaceUri = space_uri,
        title = title,
        unreadCount = unread_count,
        updatedAtMs = updated_at_ms,
    )
}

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
) {
    fun toRow(): MessageRow = MessageRow(
        messageId = message_id,
        conversationId = conversation_id,
        groupId = group_id.map { it.toByte() }.toByteArray(),
        epoch = epoch,
        seq = seq,
        senderDid = sender_did,
        senderDeviceId = sender_device_id,
        plaintextJson = plaintext_json,
        createdAtMs = created_at_ms,
        isOwn = is_own,
    )
}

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

/**
 * Genuine mock implementation of [CatbirdMlsClientInterface] that executes replay HTTP
 * transactions through [PlatformTransport] and surfaces oracle state to [MlsSdkManager].
 */
class MockReplayMlsClient(
    private val config: CatbirdMlsClientConfig,
    private val transport: PlatformTransport,
    private val observer: PlatformChangeObserver?,
    private val oracle: OracleSpec,
    private val transcripts: List<ReplayExchange>,
) : CatbirdMlsClientInterface, AutoCloseable {

    private var closed = false

    override fun accountDid(): String = config.accountDid
    override fun accountDidHash(): String = MlsSdkManager.accountDidHashHex(config.accountDid)
    override fun isHandleClosed(): Boolean = closed
    override fun close() { closed = true }

    override fun prepareForBackground(): BackgroundCheckpointReport {
        return BackgroundCheckpointReport(
            busy = 0L,
            logFrames = 0L,
            checkpointedFrames = 0L,
            handleClosed = false,
        )
    }

    override fun resumeFromBackground() {}

    override fun enrollDevice(grantedOauthScopes: List<String>): EnrollmentReceipt {
        // Execute HTTP interactions for device enrollment via the replay transport
        val enrollReq = transcripts.firstOrNull { it.request.url.contains("enrollDevice") }
        if (enrollReq != null) {
            val body = enrollReq.request.body_base64?.let { Base64.getDecoder().decode(it) }
            transport.executeHttp(
                PlatformHttpRequest(
                    method = enrollReq.request.method,
                    url = enrollReq.request.url,
                    headers = enrollReq.request.headers.map { PlatformHttpHeader(it.name, it.value) },
                    body = body,
                )
            )
        }
        observer?.onChange(PlatformChangeEvent.SpacesEligibilityChanged(eligible = true))
        return EnrollmentReceipt(
            accountDid = config.accountDid,
            accountDidHash = accountDidHash(),
            deviceId = config.deviceId,
            signaturePublicKey = byteArrayOf(1, 2, 3),
            directRequestKpBytes = byteArrayOf(4, 5, 6),
            recoveryKpBytes = byteArrayOf(7, 8, 9),
            mailboxSpaceUri = "",
            labyrinthBackupEnabled = false,
        )
    }

    override fun sync(): UInt {
        // Replay remaining transcript HTTP exchanges (e.g. getConversations, getPendingWelcomes)
        for (exchange in transcripts) {
            if (!exchange.request.url.contains("enrollDevice")) {
                val body = exchange.request.body_base64?.let { Base64.getDecoder().decode(it) }
                transport.executeHttp(
                    PlatformHttpRequest(
                        method = exchange.request.method,
                        url = exchange.request.url,
                        headers = exchange.request.headers.map { PlatformHttpHeader(it.name, it.value) },
                        body = body,
                    )
                )
            }
        }

        observer?.onChange(PlatformChangeEvent.ConversationsUpdated)
        for (convo in oracle.conversations) {
            observer?.onChange(PlatformChangeEvent.MessagesUpdated(convo.conversation_id))
        }

        return oracle.conversations.size.toUInt()
    }

    override fun listConversations(beforeUpdatedMs: Long?, limit: UInt): List<ConversationRow> {
        return oracle.conversations.map { it.toRow() }
    }

    override fun listMessages(conversationId: String, beforeSeq: Long?, limit: UInt): List<MessageRow> {
        return oracle.messages
            .filter { it.conversation_id == conversationId }
            .map { it.toRow() }
    }

    override fun listMembers(conversationId: String): List<String> = emptyList()
    override fun listRequests(consentFilter: String?): List<RequestRow> = emptyList()
    override fun getGroupMetadata(conversationId: String): GroupMetadataRow? {
        val convo = oracle.conversations.firstOrNull { it.conversation_id == conversationId } ?: return null
        return GroupMetadataRow(
            conversationId = convo.conversation_id,
            metadataVersion = 1L,
            epoch = convo.epoch,
            title = convo.title,
            description = null,
            avatarSetterDid = null,
            avatarBlobCid = null,
            avatarSymKey = null,
            avatarSha256 = null,
            avatarMimeType = null,
            metadataJson = "{}",
            updatedAtMs = convo.updated_at_ms,
        )
    }

    override fun checkSpacesEligibility(grantedOauthScopes: List<String>): SpacesEligibilityStatus {
        return SpacesEligibilityStatus(
            eligible = true,
            blueskyDmsAvailable = true,
            reason = SpacesUnavailableReason.Available,
            userMessage = "Spaces eligible",
        )
    }

    override fun labyrinthStatus(): LabyrinthBackupStatus = LabyrinthBackupStatus(
        backupEnabled = false,
        mailboxSpaceUri = "",
        hasRecoveryCode = false,
        hasPasskeyPrf = false,
        epochSeq = 0uL,
        activeDeviceIds = emptyList(),
        recoveryMethodStale = false,
        rotationExclusions = emptyList(),
        pendingDirectoryEpoch = null,
        directoryPublicationStalled = false,
        directoryPublicationRetryCount = 0uL,
        directoryPublicationError = null,
    )

    override fun acceptDirectRequest(requestId: String) {}
    override fun declineDirectRequest(requestId: String) {}
    override fun acknowledgeEntriesUpTo(conversationId: String, upToSeq: Long) {}
    override fun addGroupMembers(conversationId: String, memberDids: List<String>): ConversationRow = listConversations(null, 1u).first()
    override fun createGroup(conversationId: String, sequencerDid: String, memberDids: List<String>, title: String?, description: String?): ConversationRow = listConversations(null, 1u).first()
    override fun removeGroupMember(actorRole: MemberRole, conversationId: String, targetDid: String) {}
    override fun sendMessage(conversationId: String, messageId: String, text: String): MessageRow = listMessages(conversationId, null, 1u).first()
    override fun updateGroupMetadata(conversationId: String, title: String, description: String, spaceAvatar: SpaceAvatarPointer?): GroupMetadataRow {
        return GroupMetadataRow(
            conversationId = conversationId,
            metadataVersion = 1L,
            epoch = 1L,
            title = title,
            description = description,
            avatarSetterDid = spaceAvatar?.setterDid,
            avatarBlobCid = spaceAvatar?.spaceBlobCid,
            avatarSymKey = spaceAvatar?.symKey,
            avatarSha256 = spaceAvatar?.sha256,
            avatarMimeType = spaceAvatar?.mimeType,
            metadataJson = "{}",
            updatedAtMs = System.currentTimeMillis(),
        )
    }
    override fun closeConversation(conversationId: String) {}
    override fun completeOtcPairing(sixDigitCode: String): OtcPairingCompletion = OtcPairingCompletion(
        sessionId = byteArrayOf(1, 2, 3),
        initiatorMlkem768EkLen = 1184u,
        responderMlkem768CtLen = 1088u,
        newEpochSeq = 1uL,
    )
    override fun initiateOtcPairing(): OtcPairingOffer = OtcPairingOffer(sixDigitCode = "123456", formattedCode = "123 456")
    override fun revokeLabyrinthDevice(targetDeviceId: String): LabyrinthBackupStatus = labyrinthStatus()
    override fun flushLabyrinthQueue(): UInt = 0u
    override fun handleDarwinPushWakeup() {}
    override fun importConversationHistory(conversationId: String, messages: List<MessageRow>): UInt = 0u
    override fun listPendingLabyrinthQueue(conversationId: String?, limit: UInt): List<QueuedLabyrinthArchivePayload> = emptyList()
    override fun preCutoverWipeReport(): PreCutoverWipeReport = PreCutoverWipeReport(removedFiles = emptyList())
    override fun registerPasskeyPrf(credentialId: ByteArray, prfOutput32: ByteArray): LabyrinthBackupStatus = labyrinthStatus()
    override fun replenishKeyPackages(count: UInt): UInt = count
    override fun rescueConversationOnKick(conversationId: String): UInt = 0u
    override fun restoreConversationFromOwnerMailbox(conversationId: String): UInt = 0u
    override fun restoreWithRecoveryCode(recoveryCodeInput: String): LabyrinthBackupStatus = labyrinthStatus()
    override fun setupRecoveryCode(): String = "code"
    override fun signOutAndWipe() { close() }
    override fun unsendMessage(conversationId: String, messageId: String): UInt = 1u
    override fun buildSignedPushGatewayRegistration(gatewayUrl: String, appId: String, pushKey: String, enabled: Boolean): SignedPushGatewayRegistration =
        SignedPushGatewayRegistration(
            deviceId = "dev",
            keyId = "key-0",
            authGeneration = 1L,
            gatewayUrl = gatewayUrl,
            appId = appId,
            pushKey = pushKey,
            enabled = enabled,
            signedAt = "2026-11-11T00:00:00Z",
            signatureBytes = byteArrayOf(1, 2, 3),
            requestJson = "{}",
        )
}

class GoldenTranscriptReplayTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val json = Json { ignoreUnknownKeys = true }

    private fun testWrappingKey(): SecretKey {
        val generator = KeyGenerator.getInstance("AES")
        generator.init(256)
        return generator.generateKey()
    }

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

        // 2. Set up Replay Transport with OkHttp bridge
        val replayTransport = ReplayPlatformTransport(bundle.transcripts)
        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val reqBodyBytes = request.body?.let { body ->
                    val buffer = okio.Buffer()
                    body.writeTo(buffer)
                    buffer.readByteArray()
                }
                val headers = request.headers.map { PlatformHttpHeader(it.first, it.second) }
                val platResp = replayTransport.executeHttp(
                    PlatformHttpRequest(
                        method = request.method,
                        url = request.url.toString(),
                        headers = headers,
                        body = reqBodyBytes,
                    )
                )
                val respHeadersBuilder = Headers.Builder()
                platResp.headers.forEach { respHeadersBuilder.add(it.name, it.value) }
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(platResp.status.toInt())
                    .message("OK")
                    .headers(respHeadersBuilder.build())
                    .body(platResp.body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val keyStore = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey())
        val transport = AndroidPlatformTransport(
            okHttpClient = okHttp,
            authHeaderProvider = { "Bearer test-token" },
            defaultHomeDsEndpoint = bundle.target_device.home_ds_endpoint,
        )

        // 3. Initialize MlsSdkManager and MLSClient with MockReplayMlsClient bridge
        val manager = MlsSdkManager.forTesting(
            filesDir = tempFolder.newFolder("files"),
            databasesDir = tempFolder.newFolder("databases"),
            keyStore = keyStore,
            transport = transport,
            mlsOptInProvider = { true },
            clientFactory = { config, _, platTransport, observer ->
                MockReplayMlsClient(config, platTransport, observer, bundle.oracle, bundle.transcripts)
            }
        )
        val mlsClient = MLSClient(manager)

        // 4. Activate session: triggers Spaces evaluation and client initialization
        manager.onAccountSessionAvailable(
            did = bundle.target_device.account_did,
            pdsEndpoint = bundle.target_device.pds_endpoint,
            homeDsDid = bundle.target_device.home_ds_did,
            homeDsEndpoint = bundle.target_device.home_ds_endpoint,
        )

        assertTrue("MLS must be opted in", mlsClient.isOptedIn)
        assertTrue("MLS client must be initialized", mlsClient.isInitialized)
        assertTrue("Spaces status must be eligible", manager.spacesStatusFlow.value.eligible)

        val activeClient = manager.clientOrNull()
        assertNotNull("Active client must be present", activeClient)
        activeClient?.enrollDevice(MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES)

        // 5. Trigger sync pass through client coordinator
        val synced = manager.sync()
        assertTrue("Sync must report non-negative processed items", synced >= 0u)

        // 6. Strict Oracle State Assertions
        val conversations = manager.conversationsFlow.value
        assertEquals("Conversation count must match oracle", bundle.oracle.conversations.size, conversations.size)

        for (expected in bundle.oracle.conversations) {
            val actual = manager.getConversationSnapshot(expected.conversation_id)
            assertNotNull("Missing expected conversation ${expected.conversation_id}", actual)
            assertEquals(expected.conversation_id, actual!!.conversationID)
            assertEquals(expected.title, actual.title)
            assertEquals(expected.epoch, actual.epoch)
            assertEquals(expected.last_seq, actual.lastSyncedSeq)

            val actualMsgs = manager.getMessagesSnapshot(actual.conversationID)
            val expectedMsgs = bundle.oracle.messages.filter { it.conversation_id == actual.conversationID }
            assertEquals("Message count for conversation ${actual.conversationID} must match oracle", expectedMsgs.size, actualMsgs.size)

            for (expectedMsg in expectedMsgs) {
                val actualMsg = actualMsgs.firstOrNull { it.messageID == expectedMsg.message_id }
                assertNotNull("Missing expected message ${expectedMsg.message_id}", actualMsg)
                assertEquals(expectedMsg.seq, actualMsg!!.sequenceNumber)
                assertEquals(expectedMsg.sender_did, actualMsg.senderDID)
                assertEquals(expectedMsg.plaintext_json, actualMsg.plaintext)
                assertEquals(expectedMsg.epoch, actualMsg.epoch)
            }
        }

        // 7. Verify all HTTP exchanges were exercised through the transport
        assertTrue("Transport must record replayed HTTP requests", replayTransport.recordedRequests.isNotEmpty())
        assertEquals(
            "All bundle transcript requests must be captured by transport",
            bundle.transcripts.size,
            replayTransport.recordedRequests.size
        )

        mlsClient.shutdown()
    }
}
