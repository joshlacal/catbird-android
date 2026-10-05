package blue.catbird.mls

import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.dao.MemberDao
import blue.catbird.data.local.db.dao.MembershipEventDao
import blue.catbird.data.local.db.dao.MessageDao
import blue.catbird.data.local.db.dao.OwnCommitDao
import blue.catbird.data.local.db.dao.PendingMessageDao
import blue.catbird.data.local.db.dao.RecoveryStateDao
import blue.catbird.data.local.db.dao.SequencerReceiptDao
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.Bytes
import blue.catbird.petrel.generated.BlueCatbirdChatDefsWelcomeView
import blue.catbird.petrel.generated.BlueCatbirdChatGetPendingWelcomesOutput
import blue.catbird.petrel.generated.BlueCatbirdChatGetPendingWelcomesOutputItemsUnion
import blue.catbird.petrel.network.ATProtoResponse
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant
import javax.inject.Provider

@RunWith(RobolectricTestRunner::class)
class MLSPlatformLayerTest {

    private lateinit var sessionManager: SessionManager
    private lateinit var credentialStore: MLSCredentialStore
    private lateinit var atProtoClient: ATProtoClient
    private lateinit var subscriptionClient: CanonicalSubscriptionClient

    private val testCapabilityToken = "YWJjZGVmZ2hpamtsbW5vcHFyc3R1dnd4eXoxMjM0NTY3ODk="
    private val testConvoUuid = "1478aff7-9d4e-4f51-b844-39f280a96f12"
    private val welcomeBytes = byteArrayOf(0x01, 0x02, 0x03, 0x04)

    @Before
    fun setUp() {
        sessionManager = mockk {
            every { getSession() } returns SessionData(
                did = "did:plc:testuser",
                accessToken = "access",
                refreshToken = "refresh",
                gatewaySessionId = null,
                email = null,
                handle = null,
            )
        }
        credentialStore = mockk {
            every { getDeviceUuid(any()) } returns "device-uuid-123"
        }
        atProtoClient = mockk(relaxed = true)
        subscriptionClient = mockk(relaxed = true)
    }

    private fun createLayer(
        subClientProvider: Provider<CanonicalSubscriptionClient>? = Provider { subscriptionClient },
        messageDao: MessageDao = mockk(relaxed = true),
        conversationDao: ConversationDao = mockk(relaxed = true),
    ): MLSPlatformLayer = MLSPlatformLayer(
        sessionManager = sessionManager,
        conversationDao = conversationDao,
        messageDao = messageDao,
        memberDao = mockk<MemberDao>(relaxed = true),
        membershipEventDao = mockk<MembershipEventDao>(relaxed = true),
        pendingMessageDao = mockk<PendingMessageDao>(relaxed = true),
        ownCommitDao = mockk<OwnCommitDao>(relaxed = true),
        recoveryStateDao = mockk<RecoveryStateDao>(relaxed = true),
        sequencerReceiptDao = mockk<SequencerReceiptDao>(relaxed = true),
        atProtoClient = atProtoClient,
        credentialStore = credentialStore,
        authorizedDeviceKeyResolver = mockk<AuthorizedDeviceKeyResolver>(relaxed = true),
        androidDeviceRecordPublisher = mockk<AndroidDeviceRecordPublisher>(relaxed = true),
        profileRepository = mockk<ProfileRepository>(relaxed = true),
        groupMetadataResolver = mockk<MLSGroupMetadataResolver>(relaxed = true),
        mlsClientProvider = Provider { mockk<MLSClient>(relaxed = true) },
        subscriptionClientProvider = subClientProvider,
    )

    @Suppress("UNCHECKED_CAST")
    @Test
    fun `getWelcome does not pass convoId as inventorySessionId but uses valid capability string`() = runBlocking {
        withContext(Dispatchers.Default) {
            val layer = createLayer()
            layer.activeInventorySessionId = testCapabilityToken

            val capturedQueryItems = slot<Any?>()
            val welcomeView = mockk<BlueCatbirdChatDefsWelcomeView> {
                every { opaqueWelcome } returns Bytes(welcomeBytes)
            }
            val welcomeOutput = mockk<BlueCatbirdChatGetPendingWelcomesOutput> {
                every { items } returns listOf(
                    BlueCatbirdChatGetPendingWelcomesOutputItemsUnion.WelcomeView(welcomeView),
                )
            }

            val mockResponse = ATProtoResponse(responseCode = 200, data = welcomeOutput)
            coEvery {
                atProtoClient.networkService.performRequestInternal<Any>(
                    any(), any(), eq("blue.catbird.chat.getPendingWelcomes"), any(), any(), any(), captureNullable(capturedQueryItems),
                )
            } returns (mockResponse as ATProtoResponse<Any>)

            val result = layer.getWelcome(testConvoUuid)

            assertArrayEquals(welcomeBytes, result)
            val queryList = capturedQueryItems.captured as List<Pair<String, String>>
            val queryMap = queryList.toMap()
            assertEquals(testCapabilityToken, queryMap["inventorySessionId"])
            assertNotEquals("inventorySessionId must not be convoId UUID", testConvoUuid, queryMap["inventorySessionId"])
            assertEquals("device-uuid-123", queryMap["actorDeviceId"])
        }
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun `getWelcome resolves active session from subscriptionClientProvider`() = runBlocking {
        withContext(Dispatchers.Default) {
            every { subscriptionClient.currentSessionId } returns testCapabilityToken
            val layer = createLayer()

            val capturedQueryItems = slot<Any?>()
            val welcomeView = mockk<BlueCatbirdChatDefsWelcomeView> {
                every { opaqueWelcome } returns Bytes(welcomeBytes)
            }
            val welcomeOutput = mockk<BlueCatbirdChatGetPendingWelcomesOutput> {
                every { items } returns listOf(
                    BlueCatbirdChatGetPendingWelcomesOutputItemsUnion.WelcomeView(welcomeView),
                )
            }

            val mockResponse = ATProtoResponse(responseCode = 200, data = welcomeOutput)
            coEvery {
                atProtoClient.networkService.performRequestInternal<Any>(
                    any(), any(), eq("blue.catbird.chat.getPendingWelcomes"), any(), any(), any(), captureNullable(capturedQueryItems),
                )
            } returns (mockResponse as ATProtoResponse<Any>)

            val result = layer.getWelcome(testConvoUuid)

            assertArrayEquals(welcomeBytes, result)
            val queryList = capturedQueryItems.captured as List<Pair<String, String>>
            val queryMap = queryList.toMap()
            assertEquals(testCapabilityToken, queryMap["inventorySessionId"])
            assertNotEquals(testConvoUuid, queryMap["inventorySessionId"])
        }
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun `getWelcome acquires inventory session via subscriptionClient single owner`() = runBlocking {
        withContext(Dispatchers.Default) {
            every { subscriptionClient.currentSessionId } returns null
            coEvery { subscriptionClient.getOrAcquireInventorySessionId() } returns testCapabilityToken

            val layer = createLayer()

            val capturedQueryItems = slot<Any?>()
            val welcomeView = mockk<BlueCatbirdChatDefsWelcomeView> {
                every { opaqueWelcome } returns Bytes(welcomeBytes)
            }
            val welcomeOutput = mockk<BlueCatbirdChatGetPendingWelcomesOutput> {
                every { items } returns listOf(
                    BlueCatbirdChatGetPendingWelcomesOutputItemsUnion.WelcomeView(welcomeView),
                )
            }

            val mockResponse = ATProtoResponse(responseCode = 200, data = welcomeOutput)
            coEvery {
                atProtoClient.networkService.performRequestInternal<Any>(
                    any(), any(), eq("blue.catbird.chat.getPendingWelcomes"), any(), any(), any(), captureNullable(capturedQueryItems),
                )
            } returns (mockResponse as ATProtoResponse<Any>)

            val result = layer.getWelcome(testConvoUuid)

            assertArrayEquals(welcomeBytes, result)
            val queryList = capturedQueryItems.captured as List<Pair<String, String>>
            val queryMap = queryList.toMap()
            assertEquals(testCapabilityToken, queryMap["inventorySessionId"])
            assertNotEquals(testConvoUuid, queryMap["inventorySessionId"])
        }
    }

    @Test
    fun `getWelcome throws 404 ServerException when no inventory session is available`() = runBlocking {
        withContext(Dispatchers.Default) {
            every { subscriptionClient.currentSessionId } returns null
            coEvery { subscriptionClient.getOrAcquireInventorySessionId() } throws RuntimeException("not available")

            val layer = createLayer()

            val ex = assertThrows(OrchestratorBridgeException.ServerException::class.java) {
                layer.getWelcome(testConvoUuid)
            }

            assertEquals(404, ex.status.toInt())
        }
    }

    @Test
    fun `storeMessage parses ISO-8601 timestamp and sets sentAt on MessageEntity`() = runBlocking {
        withContext(Dispatchers.Default) {
            val mockMessageDao = mockk<MessageDao>(relaxed = true)
            val capturedEntity = slot<blue.catbird.data.local.db.entity.MessageEntity>()
            coEvery { mockMessageDao.insertMessage(capture(capturedEntity)) } returns Unit

            val layer = createLayer(messageDao = mockMessageDao)
            val ffiMsg = FfiMessage(
                id = "msg-123",
                conversationId = "convo-456",
                senderDid = "did:plc:peer",
                text = "Hello world",
                timestamp = "2026-10-04T20:41:00Z",
                epoch = 1u,
                sequenceNumber = 2u,
                isOwn = false,
                deliveryStatus = null,
                payloadJson = null,
            )

            layer.storeMessage(ffiMsg)

            assertEquals("msg-123", capturedEntity.captured.messageID)
            assertEquals(Instant.parse("2026-10-04T20:41:00Z").toEpochMilli(), capturedEntity.captured.sentAt.time)
        }
    }

    @Test
    fun `storeMessage parses epoch millis timestamp fallback`() = runBlocking {
        withContext(Dispatchers.Default) {
            val mockMessageDao = mockk<MessageDao>(relaxed = true)
            val capturedEntity = slot<blue.catbird.data.local.db.entity.MessageEntity>()
            coEvery { mockMessageDao.insertMessage(capture(capturedEntity)) } returns Unit

            val layer = createLayer(messageDao = mockMessageDao)
            val millis = 1728074460000L
            val ffiMsg = FfiMessage(
                id = "msg-124",
                conversationId = "convo-456",
                senderDid = "did:plc:peer",
                text = "Hello again",
                timestamp = millis.toString(),
                epoch = 1u,
                sequenceNumber = 3u,
                isOwn = false,
                deliveryStatus = null,
                payloadJson = null,
            )

            layer.storeMessage(ffiMsg)

            assertEquals(millis, capturedEntity.captured.sentAt.time)
        }
    }
}
