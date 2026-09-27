package blue.catbird.mls

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.auth.SessionData
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.dao.MemberDao
import blue.catbird.data.local.db.dao.MembershipEventDao
import blue.catbird.data.local.db.dao.MessageDao
import blue.catbird.data.local.db.dao.OwnCommitDao
import blue.catbird.data.local.db.dao.PendingMessageDao
import blue.catbird.data.local.db.dao.RecoveryStateDao
import blue.catbird.data.local.db.dao.SequencerReceiptDao
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.petrel.client.ATProtoClient
import io.mockk.coVerify
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Test
import org.junit.Assert.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Date
import javax.inject.Provider

// application = Application::class keeps Robolectric from instantiating the
// real Hilt CatbirdApplication, whose onCreate now reaches SessionManager →
// AndroidKeyStore (unavailable on the JVM) since the MLS lifecycle reconnect.
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class MLSPlatformLayerResetPersistenceTest {

    private fun mkLayer(conversationDao: ConversationDao): MLSPlatformLayer {
        val sessionManager = mockk<SessionManager>()
        every { sessionManager.getSession() } returns SessionData(
            did = "did:plc:test",
            accessToken = "access",
            refreshToken = "refresh",
            gatewaySessionId = null,
            email = null,
            handle = null,
        )
        return MLSPlatformLayer(
            sessionManager = sessionManager,
            conversationDao = conversationDao,
            messageDao = mockk<MessageDao>(relaxed = true),
            memberDao = mockk<MemberDao>(relaxed = true),
            membershipEventDao = mockk<MembershipEventDao>(relaxed = true),
            pendingMessageDao = mockk<PendingMessageDao>(relaxed = true),
            ownCommitDao = mockk<OwnCommitDao>(relaxed = true),
            recoveryStateDao = mockk<RecoveryStateDao>(relaxed = true),
            sequencerReceiptDao = mockk<SequencerReceiptDao>(relaxed = true),
            atProtoClient = mockk<ATProtoClient>(relaxed = true),
            credentialStore = mockk<MLSCredentialStore>(relaxed = true),
            authorizedDeviceKeyResolver = mockk<AuthorizedDeviceKeyResolver>(relaxed = true),
            chatDeclarationResolver = mockk(relaxed = true),
            androidDeviceRecordPublisher = mockk<AndroidDeviceRecordPublisher>(relaxed = true),
            profileRepository = mockk<ProfileRepository>(relaxed = true),
            groupMetadataResolver = mockk<MLSGroupMetadataResolver>(relaxed = true),
            mlsClientProvider = Provider { mockk<MLSClient>(relaxed = true) },
            requestReceiptResolver = mockk(relaxed = true),
            gatewaySessionStore = mockk(relaxed = true),
            nativeProjectionStore = mockk(relaxed = true),
        )
    }

    @Test
    fun `markResetPending persists reset payload from Rust callback`() = runTest {
        val conversationDao = mockk<ConversationDao>(relaxUnitFun = true)
        coEvery {
            conversationDao.setResetPendingForUser(any(), any(), any(), any(), any(), any())
        } returns 1
        coEvery {
            conversationDao.getConversationForUser("convo-1", "did:plc:test")
        } returns ConversationEntity(
            conversationID = "convo-1",
            currentUserDID = "did:plc:test",
            groupId = byteArrayOf(1),
            epoch = 1,
            createdAt = Date(100L),
            updatedAt = Date(100L),
        )
        val layer = mkLayer(conversationDao)
        val newGroupIdHex = "cafebabe".repeat(8)

        // Real Rust callbacks arrive on FFI background threads; the debug
        // main-thread guard (assertMlsCallbackNotMainThread, c11ef8c) throws
        // if we invoke from the Robolectric main thread, so hop off it.
        withContext(Dispatchers.Default) {
            layer.markResetPending(
                conversationId = "convo-1",
                newGroupIdHex = newGroupIdHex,
                resetGeneration = 14,
                notifiedAtMs = 1234L,
            )
        }

        coVerify {
            conversationDao.setResetPendingForUser(
                conversationID = "convo-1",
                userDID = "did:plc:test",
                resetPendingTargetGroupId = newGroupIdHex,
                resetPendingGeneration = 14,
                pendingResetNotifiedAtMs = 1234L,
                updatedAt = any<Date>(),
            )
        }
    }

    @Test
    fun `payload-free clearResetPending callback refuses to retire reset authority`() = runTest {
        val conversationDao = mockk<ConversationDao>(relaxUnitFun = true)
        val pending = ConversationEntity(
            conversationID = "convo-1",
            currentUserDID = "did:plc:test",
            groupId = byteArrayOf(1),
            epoch = 1,
            createdAt = Date(100L),
            updatedAt = Date(100L),
            resetPending = true,
            resetPendingTargetGroupId = "cafebabe".repeat(8),
            resetPendingGeneration = 14,
            pendingResetNotifiedAtMs = 1234L,
        )
        coEvery { conversationDao.getConversationForUser("convo-1", "did:plc:test") } returns pending
        val layer = mkLayer(conversationDao)

        val failure = runCatching {
            withContext(Dispatchers.Default) {
                layer.clearResetPending("convo-1")
            }
        }.exceptionOrNull()
        assertTrue(failure is OrchestratorBridgeException.Storage)
        coVerify(exactly = 0) {
            conversationDao.completeResetPendingForUser(any(), any(), any(), any(), any(), any(), any())
        }
    }
}
