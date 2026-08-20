package blue.catbird.mls

import android.app.Application
import androidx.room.Room
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.MLSDatabase
import blue.catbird.data.local.db.dao.MembershipEventDao
import blue.catbird.data.local.db.dao.MessageDao
import blue.catbird.data.local.db.dao.OwnCommitDao
import blue.catbird.data.local.db.dao.RecoveryStateDao
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.mls.chatv2.ChatGatewayClient
import blue.catbird.petrel.client.ATProtoClient
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import javax.inject.Provider

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MLSPlatformLayerFailClosedCallbacksTest {

    private lateinit var db: MLSDatabase
    private lateinit var sessionManager: SessionManager
    private lateinit var atProtoClient: ATProtoClient
    private lateinit var credentialStore: MLSCredentialStore
    private lateinit var androidDeviceRecordPublisher: AndroidDeviceRecordPublisher
    private lateinit var platformLayer: MLSPlatformLayer

    private val userDid = "did:plc:testuser"
    private val deviceUuid = "11111111-2222-4333-8444-555555555555"

    private suspend fun <T> offMain(block: () -> T): T =
        withContext(Dispatchers.Default) { block() }

    private suspend fun apiFailure(block: () -> Unit): OrchestratorBridgeException.Api {
        val error = runCatching { offMain(block) }.exceptionOrNull()
        assertTrue("expected typed Api, got $error", error is OrchestratorBridgeException.Api)
        val apiEx = error as OrchestratorBridgeException.Api
        assertTrue(
            "expected ProtocolUpgradeRequired in errorMessage, got ${apiEx.errorMessage}",
            apiEx.errorMessage.contains("ProtocolUpgradeRequired"),
        )
        return apiEx
    }

    private suspend fun serverFailure(status: Int, block: () -> Unit): OrchestratorBridgeException.ServerException {
        val error = runCatching { offMain(block) }.exceptionOrNull()
        assertTrue("expected typed ServerException, got $error", error is OrchestratorBridgeException.ServerException)
        val serverEx = error as OrchestratorBridgeException.ServerException
        assertEquals(status, serverEx.status.toInt())
        return serverEx
    }

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            MLSDatabase::class.java,
        )
            .allowMainThreadQueries()
            .build()

        sessionManager = mockk()
        every { sessionManager.getSession() } returns SessionData(did = userDid, email = null, handle = null)

        atProtoClient = mockk(relaxed = true)
        credentialStore = mockk(relaxed = true)
        every { credentialStore.getDeviceUuid(userDid) } returns deviceUuid
        androidDeviceRecordPublisher = mockk(relaxed = true)

        platformLayer = MLSPlatformLayer(
            sessionManager = sessionManager,
            conversationDao = db.conversationDao(),
            memberDao = db.memberDao(),
            membershipEventDao = mockk<MembershipEventDao>(relaxed = true),
            messageDao = mockk<MessageDao>(relaxed = true),
            pendingMessageDao = db.pendingMessageDao(),
            ownCommitDao = mockk<OwnCommitDao>(relaxed = true),
            recoveryStateDao = mockk<RecoveryStateDao>(relaxed = true),
            sequencerReceiptDao = db.sequencerReceiptDao(),
            chatGatewayClient = mockk<ChatGatewayClient>(relaxed = true),
            atProtoClient = atProtoClient,
            credentialStore = credentialStore,
            authorizedDeviceKeyResolver = mockk<AuthorizedDeviceKeyResolver>(relaxed = true),
            androidDeviceRecordPublisher = androidDeviceRecordPublisher,
            profileRepository = mockk<ProfileRepository>(relaxed = true),
            groupMetadataResolver = mockk<MLSGroupMetadataResolver>(relaxed = true),
            mlsClientProvider = Provider { mockk<MLSClient>(relaxed = true) },
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `createConversation fails closed with ProtocolUpgradeRequired`() = runTest {
        apiFailure {
            platformLayer.createConversation("convo-1", listOf(userDid), null, null, null, null)
        }
    }

    @Test
    fun `requestWelcomeReissue fails closed with ProtocolUpgradeRequired`() = runTest {
        apiFailure {
            platformLayer.requestWelcomeReissue("convo-1", "did:web:dev", "test")
        }
    }

    @Test
    fun `leaveConversation fails closed with ProtocolUpgradeRequired`() = runTest {
        apiFailure {
            platformLayer.leaveConversation("convo-1")
        }
    }

    @Test
    fun `addMembers and addMembersWithIdempotency fail closed with ProtocolUpgradeRequired`() = runTest {
        apiFailure {
            platformLayer.addMembers("convo-1", listOf(userDid), ByteArray(32), null)
        }
        apiFailure {
            platformLayer.addMembersWithIdempotency("convo-1", listOf(userDid), ByteArray(32), null, "idem-1")
        }
    }

    @Test
    fun `removeMembers fails closed with ProtocolUpgradeRequired`() = runTest {
        apiFailure {
            platformLayer.removeMembers("convo-1", listOf(userDid), ByteArray(32))
        }
    }

    @Test
    fun `sendMessage fails closed with ProtocolUpgradeRequired`() = runTest {
        apiFailure {
            platformLayer.sendMessage("convo-1", ByteArray(32), 1uL, "msg-1")
        }
    }

    @Test
    fun `publishKeyPackage and publishKeyPackages fail closed with ProtocolUpgradeRequired`() = runTest {
        apiFailure {
            platformLayer.publishKeyPackage(ByteArray(32), "cipher", "2026-08-20T00:00:00Z", deviceUuid)
        }
        apiFailure {
            platformLayer.publishKeyPackages(listOf(ByteArray(32)), "cipher", "2026-08-20T00:00:00Z", deviceUuid)
        }
    }

    @Test
    fun `getKeyPackages fails closed with ProtocolUpgradeRequired`() = runTest {
        apiFailure {
            platformLayer.getKeyPackages(deviceUuid, listOf("did:plc:other"))
        }
    }

    @Test
    fun `syncKeyPackages fails closed with ProtocolUpgradeRequired`() = runTest {
        apiFailure {
            platformLayer.syncKeyPackages(listOf("hash-1"), deviceUuid)
        }
    }

    @Test
    fun `removeDevice fails closed with ProtocolUpgradeRequired without deleting local credentials`() = runTest {
        apiFailure {
            platformLayer.removeDevice(deviceUuid)
        }
        coVerify(exactly = 0) { androidDeviceRecordPublisher.revoke(any(), any()) }
        coVerify(exactly = 0) { credentialStore.clearDeviceAuthBinding(any(), any()) }
    }

    @Test
    fun `publishGroupInfo and getGroupInfo fail closed with ProtocolUpgradeRequired`() = runTest {
        apiFailure {
            platformLayer.publishGroupInfo("convo-1", ByteArray(32))
        }
        apiFailure {
            platformLayer.getGroupInfo("convo-1")
        }
    }

    @Test
    fun `getWelcome fails closed with 404 for orchestrator External Commit fallback`() = runTest {
        serverFailure(404) {
            platformLayer.getWelcome("convo-1")
        }
    }

    @Test
    fun `processExternalCommit and reportRecoveryFailure fail closed with ProtocolUpgradeRequired`() = runTest {
        apiFailure {
            platformLayer.processExternalCommit("convo-1", ByteArray(32), null, null)
        }
        apiFailure {
            platformLayer.reportRecoveryFailure("convo-1", "external_commit_exhausted", null, null)
        }
    }
    @Test
    fun `putGroupMetadataBlob and commitGroupChange fail closed with ProtocolUpgradeRequired`() = runTest {
        apiFailure {
            platformLayer.putGroupMetadataBlob("convo-1", "group-hex", "loc-1", ByteArray(32), "metadata", 1uL, null)
        }
        apiFailure {
            platformLayer.commitGroupChange("convo-1", ByteArray(32), "updateMetadata", null)
        }
    }

    @Test
    fun `getGroupMetadataBlob throws Credential exception when device UUID is missing`() = runTest {
        every { credentialStore.getDeviceUuid(userDid) } returns null
        val error = runCatching { offMain { platformLayer.getGroupMetadataBlob("convo-1", "group-hex", "loc-1") } }.exceptionOrNull()
        assertTrue("expected typed Credential, got $error", error is OrchestratorBridgeException.Credential)
        assertTrue((error as OrchestratorBridgeException.Credential).errorMessage.contains("No registered MLS device UUID"))
    }
}
