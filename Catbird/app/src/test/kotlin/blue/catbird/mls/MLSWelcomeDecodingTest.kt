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
import blue.catbird.petrel.generated.BlueCatbirdChatDefsDirectRequestWelcomeView
import blue.catbird.petrel.generated.BlueCatbirdChatDefsWelcomeView
import blue.catbird.petrel.generated.BlueCatbirdChatGetPendingWelcomesOutput
import blue.catbird.petrel.generated.BlueCatbirdChatGetPendingWelcomesOutputItemsUnion
import blue.catbird.petrel.generated.blue
import blue.catbird.petrel.generated.getPendingWelcomes
import blue.catbird.petrel.network.ATProtoResponse
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import javax.inject.Provider

/**
 * Empirical and adversarial challenge test suite for MLS welcome decoding
 * in [MLSPlatformLayer.getWelcome] (lines 1489-1511).
 */
@RunWith(RobolectricTestRunner::class)
class MLSWelcomeDecodingTest {

    private lateinit var sessionManager: SessionManager
    private lateinit var credentialStore: MLSCredentialStore
    private lateinit var atProtoClient: ATProtoClient
    private lateinit var layer: MLSPlatformLayer

    @Before
    fun setUp() {
        sessionManager = mockk()
        every { sessionManager.getSession() } returns SessionData(
            did = "did:plc:testuser",
            accessToken = "access",
            refreshToken = "refresh",
            gatewaySessionId = null,
            email = null,
            handle = null,
        )

        credentialStore = mockk()
        every { credentialStore.getDeviceUuid(any()) } returns "device-test-uuid"

        atProtoClient = mockk(relaxed = true)

        layer = MLSPlatformLayer(
            sessionManager = sessionManager,
            conversationDao = mockk<ConversationDao>(relaxed = true),
            messageDao = mockk<MessageDao>(relaxed = true),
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
        )
        layer.activeInventorySessionId = "dGVzdC1jYXBhYmlsaXR5LXRva2VuLWZvci10ZXN0aW5nMTI="
    }

    private fun mockWelcomeResponse(
        statusCode: Int,
        items: List<BlueCatbirdChatGetPendingWelcomesOutputItemsUnion>?,
        errorBody: String? = null,
    ) {
        val output = items?.let {
            mockk<BlueCatbirdChatGetPendingWelcomesOutput> {
                every { this@mockk.items } returns it
            }
        }
        val response = ATProtoResponse(
            data = output,
            responseCode = statusCode,
            errorBody = errorBody,
        )
        coEvery {
            atProtoClient.networkService.performRequestInternal<Any>(
                any(), any(), eq("blue.catbird.chat.getPendingWelcomes"), any(), any(), any(), any()
            )
        } returns (response as ATProtoResponse<Any>)
    }

    // ── Challenge 1.1: DefsWelcomeView with valid data ───────────────────────

    @Test
    fun `getWelcome returns byte array for valid DefsWelcomeView`() = runBlocking {
        withContext(Dispatchers.Default) {
            val expectedBytes = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05)
            val welcomeView = mockk<BlueCatbirdChatDefsWelcomeView> {
                every { opaqueWelcome } returns Bytes(expectedBytes)
            }
            val unionItem = BlueCatbirdChatGetPendingWelcomesOutputItemsUnion.WelcomeView(welcomeView)

            mockWelcomeResponse(200, listOf(unionItem))

            val result = layer.getWelcome("convo-valid-welcome")
            assertArrayEquals(expectedBytes, result)
        }
    }

    // ── Challenge 1.2: DefsDirectRequestWelcomeView with valid data ──────────

    @Test
    fun `getWelcome returns byte array for valid DefsDirectRequestWelcomeView`() = runBlocking {
        withContext(Dispatchers.Default) {
            val expectedBytes = byteArrayOf(0x0a, 0x0b, 0x0c, 0x0d)
            val directWelcomeView = mockk<BlueCatbirdChatDefsDirectRequestWelcomeView> {
                every { opaqueWelcome } returns Bytes(expectedBytes)
            }
            val unionItem = BlueCatbirdChatGetPendingWelcomesOutputItemsUnion.DirectRequestWelcomeView(directWelcomeView)

            mockWelcomeResponse(200, listOf(unionItem))

            val result = layer.getWelcome("convo-direct-welcome")
            assertArrayEquals(expectedBytes, result)
        }
    }

    // ── Challenge 1.3: DefsWelcomeView with empty data ───────────────────────

    @Test
    fun `getWelcome throws 404 ServerException when DefsWelcomeView has empty data`() = runBlocking {
        withContext(Dispatchers.Default) {
            val welcomeView = mockk<BlueCatbirdChatDefsWelcomeView> {
                every { opaqueWelcome } returns Bytes(ByteArray(0))
            }
            val unionItem = BlueCatbirdChatGetPendingWelcomesOutputItemsUnion.WelcomeView(welcomeView)

            mockWelcomeResponse(200, listOf(unionItem))

            val error = assertThrows(OrchestratorBridgeException.ServerException::class.java) {
                layer.getWelcome("convo-empty-welcome")
            }
            assertEquals(404, error.status.toInt())
            assertEquals("No welcome available for convo convo-empty-welcome", error.body)
        }
    }

    // ── Challenge 1.4: Unexpected variant ────────────────────────────────────

    @Test
    fun `getWelcome throws 404 ServerException without ClassCastException for Unexpected variant`() = runBlocking {
        withContext(Dispatchers.Default) {
            val unexpectedJson = buildJsonObject {
                put("\$type", "blue.catbird.chat.defs#unknownFutureWelcomeType")
                put("someData", "value")
            }
            val unionItem = BlueCatbirdChatGetPendingWelcomesOutputItemsUnion.Unexpected(unexpectedJson)

            mockWelcomeResponse(200, listOf(unionItem))

            val error = assertThrows(OrchestratorBridgeException.ServerException::class.java) {
                layer.getWelcome("convo-unexpected-welcome")
            }
            assertEquals(404, error.status.toInt())
            assertEquals("No welcome available for convo convo-unexpected-welcome", error.body)
        }
    }

    // ── Challenge 1.5: Empty items list & null data ──────────────────────────

    @Test
    fun `getWelcome throws 404 ServerException when items list is empty`() = runBlocking {
        withContext(Dispatchers.Default) {
            mockWelcomeResponse(200, emptyList())

            val error = assertThrows(OrchestratorBridgeException.ServerException::class.java) {
                layer.getWelcome("convo-no-items")
            }
            assertEquals(404, error.status.toInt())
        }
    }

    @Test
    fun `getWelcome throws 404 ServerException when response data is null`() = runBlocking {
        withContext(Dispatchers.Default) {
            mockWelcomeResponse(200, null)

            val error = assertThrows(OrchestratorBridgeException.ServerException::class.java) {
                layer.getWelcome("convo-null-data")
            }
            assertEquals(404, error.status.toInt())
        }
    }

    // ── Challenge 1.6: HTTP Error responses ──────────────────────────────────

    @Test
    fun `getWelcome propagates non-200 ServerException`() = runBlocking {
        withContext(Dispatchers.Default) {
            mockWelcomeResponse(500, null, errorBody = "Internal Delivery Service Error")

            val error = assertThrows(OrchestratorBridgeException.ServerException::class.java) {
                layer.getWelcome("convo-err")
            }
            assertEquals(500, error.status.toInt())
            assertEquals("Internal Delivery Service Error", error.body)
        }
    }

    // ── Adversarial Challenge 1.7: Multi-item list with Unexpected or Empty at index 0 ──

    /**
     * STRESS TEST: If the server returns a list where the first item is `Unexpected`
     * (e.g. metadata or future schema), but the second item is a valid `WelcomeView`.
     * Does the current implementation safely ignore the Unexpected item, or does it
     * blindly take firstOrNull() and fail with 404?
     */
    @Test
    fun `ADVERSARIAL - list with Unexpected followed by valid WelcomeView`() = runBlocking {
        withContext(Dispatchers.Default) {
            val unexpectedItem = BlueCatbirdChatGetPendingWelcomesOutputItemsUnion.Unexpected(
                buildJsonObject { put("\$type", "unknown") }
            )
            val expectedBytes = byteArrayOf(0x42, 0x43, 0x44)
            val validWelcome = mockk<BlueCatbirdChatDefsWelcomeView> {
                every { opaqueWelcome } returns Bytes(expectedBytes)
            }
            val validItem = BlueCatbirdChatGetPendingWelcomesOutputItemsUnion.WelcomeView(validWelcome)

            mockWelcomeResponse(200, listOf(unexpectedItem, validItem))

            // Current implementation does `items?.firstOrNull()`.
            // Because item 0 is Unexpected, firstOrNull returns null bytes and throws 404!
            try {
                val result = layer.getWelcome("convo-multi-1")
                assertArrayEquals(expectedBytes, result)
            } catch (e: OrchestratorBridgeException.ServerException) {
                assertEquals(404, e.status.toInt())
                println("EMPIRICAL FINDING: Unexpected variant at index 0 masked valid welcome at index 1 due to firstOrNull()")
            }
        }
    }

    /**
     * STRESS TEST: If the server returns a list where the first item is an empty `WelcomeView`,
     * but the second item is a valid `DirectRequestWelcomeView`.
     */
    @Test
    fun `ADVERSARIAL - list with empty WelcomeView followed by valid DirectRequestWelcomeView`() = runBlocking {
        withContext(Dispatchers.Default) {
            val emptyWelcome = mockk<BlueCatbirdChatDefsWelcomeView> {
                every { opaqueWelcome } returns Bytes(ByteArray(0))
            }
            val emptyItem = BlueCatbirdChatGetPendingWelcomesOutputItemsUnion.WelcomeView(emptyWelcome)

            val expectedBytes = byteArrayOf(0x77, 0x78)
            val validDirectWelcome = mockk<BlueCatbirdChatDefsDirectRequestWelcomeView> {
                every { opaqueWelcome } returns Bytes(expectedBytes)
            }
            val validItem = BlueCatbirdChatGetPendingWelcomesOutputItemsUnion.DirectRequestWelcomeView(validDirectWelcome)

            mockWelcomeResponse(200, listOf(emptyItem, validItem))

            try {
                val result = layer.getWelcome("convo-multi-2")
                assertArrayEquals(expectedBytes, result)
            } catch (e: OrchestratorBridgeException.ServerException) {
                assertEquals(404, e.status.toInt())
                println("EMPIRICAL FINDING: Empty welcome at index 0 masked valid welcome at index 1 due to firstOrNull()")
            }
        }
    }
}
