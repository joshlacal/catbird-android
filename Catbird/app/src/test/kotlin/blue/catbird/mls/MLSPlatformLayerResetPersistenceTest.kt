package blue.catbird.mls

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
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Test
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

    private fun mkLayer(conversationDao: ConversationDao): MLSPlatformLayer =
        MLSPlatformLayer(
            sessionManager = mockk<SessionManager>(relaxed = true),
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
            profileRepository = mockk<ProfileRepository>(relaxed = true),
            groupMetadataResolver = mockk<MLSGroupMetadataResolver>(relaxed = true),
            mlsClientProvider = Provider { mockk<MLSClient>(relaxed = true) },
        )

    @Test
    fun `markResetPending persists reset payload from Rust callback`() = runTest {
        val conversationDao = mockk<ConversationDao>(relaxUnitFun = true)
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
            conversationDao.setResetPending(
                conversationID = "convo-1",
                resetPending = true,
                pendingNewGroupId = newGroupIdHex,
                pendingResetGeneration = 14,
                updatedAt = any<Date>(),
            )
        }
        coVerify {
            conversationDao.setLastKnownResetGeneration(
                conversationID = "convo-1",
                generation = 14,
                updatedAt = any<Date>(),
            )
        }
        coVerify(exactly = 0) {
            conversationDao.setResetPending(
                conversationID = "convo-1",
                resetPending = true,
                updatedAt = any<Date>(),
            )
        }
    }
}
