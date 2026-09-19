package blue.catbird.data.local.db

import blue.catbird.data.auth.AccountManager
import blue.catbird.data.local.db.dao.*
import blue.catbird.di.CurrentMlsDatabase
import blue.catbird.di.DatabaseModule
import blue.catbird.di.DatabaseProvider
import blue.catbird.di.createDaoProxy
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class DynamicDaoDelegationTest {

    @Test
    fun `dao proxy dynamically delegates to active account database across account switch`() = runTest {
        val didAlice = "did:plc:alice"
        val didBob = "did:plc:bob"

        val currentDidFlow = MutableStateFlow<String?>(didAlice)
        val accountManager = mockk<AccountManager>(relaxed = true) {
            every { currentDid } returns currentDidFlow
        }

        val aliceDao = mockk<ConversationDao>(relaxed = true)
        val bobDao = mockk<ConversationDao>(relaxed = true)

        val dbAlice = mockk<MLSDatabase>(relaxed = true) {
            every { conversationDao() } returns aliceDao
        }
        val dbBob = mockk<MLSDatabase>(relaxed = true) {
            every { conversationDao() } returns bobDao
        }

        val provider = mockk<DatabaseProvider>(relaxed = true) {
            every { getDatabase(didAlice) } returns dbAlice
            every { getDatabase(didBob) } returns dbBob
        }

        val currentDb = CurrentMlsDatabase(provider, accountManager)
        val delegatingDao = DatabaseModule.provideConversationDao(currentDb)

        // 1. Invocations while Alice is active route to dbAlice
        delegatingDao.getConversation("convo_1")
        coVerify(exactly = 1) { aliceDao.getConversation("convo_1") }
        coVerify(exactly = 0) { bobDao.getConversation(any()) }

        // 2. Switch account to Bob
        currentDidFlow.value = didBob

        // 3. Invocations on the SAME delegatingDao instance now route to dbBob
        delegatingDao.getConversation("convo_2")
        coVerify(exactly = 1) { bobDao.getConversation("convo_2") }
        coVerify(exactly = 0) { aliceDao.getConversation("convo_2") }
    }

    @Test
    fun `all 12 DAO providers in DatabaseModule return functional dynamic proxies`() = runTest {
        val didAlice = "did:plc:alice"
        val currentDidFlow = MutableStateFlow<String?>(didAlice)
        val accountManager = mockk<AccountManager>(relaxed = true) {
            every { currentDid } returns currentDidFlow
        }

        val convoDao = mockk<ConversationDao>(relaxed = true)
        val aliasDao = mockk<ConversationAliasDao>(relaxed = true)
        val msgDao = mockk<MessageDao>(relaxed = true)
        val memberDao = mockk<MemberDao>(relaxed = true)
        val epochKeyDao = mockk<EpochKeyDao>(relaxed = true)
        val pendingMsgDao = mockk<PendingMessageDao>(relaxed = true)
        val reactionDao = mockk<ReactionDao>(relaxed = true)
        val ownCommitDao = mockk<OwnCommitDao>(relaxed = true)
        val membershipEventDao = mockk<MembershipEventDao>(relaxed = true)
        val recoveryStateDao = mockk<RecoveryStateDao>(relaxed = true)
        val bskyConvoDao = mockk<BlueskyConversationDao>(relaxed = true)
        val seqReceiptDao = mockk<SequencerReceiptDao>(relaxed = true)

        val dbAlice = mockk<MLSDatabase>(relaxed = true) {
            every { conversationDao() } returns convoDao
            every { conversationAliasDao() } returns aliasDao
            every { messageDao() } returns msgDao
            every { memberDao() } returns memberDao
            every { epochKeyDao() } returns epochKeyDao
            every { pendingMessageDao() } returns pendingMsgDao
            every { reactionDao() } returns reactionDao
            every { ownCommitDao() } returns ownCommitDao
            every { membershipEventDao() } returns membershipEventDao
            every { recoveryStateDao() } returns recoveryStateDao
            every { blueskyConversationDao() } returns bskyConvoDao
            every { sequencerReceiptDao() } returns seqReceiptDao
        }

        val provider = mockk<DatabaseProvider>(relaxed = true) {
            every { getDatabase(didAlice) } returns dbAlice
        }
        val currentDb = CurrentMlsDatabase(provider, accountManager)

        // 1. ConversationDao
        DatabaseModule.provideConversationDao(currentDb).getConversation("c1")
        coVerify(exactly = 1) { convoDao.getConversation("c1") }

        // 2. ConversationAliasDao
        DatabaseModule.provideConversationAliasDao(currentDb).findByAliasID("did:plc:alice", "alias1")
        coVerify(exactly = 1) { aliasDao.findByAliasID("did:plc:alice", "alias1") }

        // 3. MessageDao
        DatabaseModule.provideMessageDao(currentDb).getMessage("m1")
        coVerify(exactly = 1) { msgDao.getMessage("m1") }

        // 4. MemberDao
        DatabaseModule.provideMemberDao(currentDb).getMember("m1")
        coVerify(exactly = 1) { memberDao.getMember("m1") }

        // 5. EpochKeyDao
        DatabaseModule.provideEpochKeyDao(currentDb).getEpochKeysList("c1")
        coVerify(exactly = 1) { epochKeyDao.getEpochKeysList("c1") }

        // 6. PendingMessageDao
        DatabaseModule.providePendingMessageDao(currentDb).exists("msg1")
        coVerify(exactly = 1) { pendingMsgDao.exists("msg1") }

        // 7. ReactionDao
        DatabaseModule.provideReactionDao(currentDb).getReactionsForMessage("m1")
        coVerify(exactly = 1) { reactionDao.getReactionsForMessage("m1") }

        // 8. OwnCommitDao
        DatabaseModule.provideOwnCommitDao(currentDb).exists("hash1")
        coVerify(exactly = 1) { ownCommitDao.exists("hash1") }

        // 9. MembershipEventDao
        DatabaseModule.provideMembershipEventDao(currentDb).deleteAllForConversation("c1")
        coVerify(exactly = 1) { membershipEventDao.deleteAllForConversation("c1") }

        // 10. RecoveryStateDao
        DatabaseModule.provideRecoveryStateDao(currentDb).getBackoff("did:plc:alice", "c1")
        coVerify(exactly = 1) { recoveryStateDao.getBackoff("did:plc:alice", "c1") }

        // 11. BlueskyConversationDao
        DatabaseModule.provideBlueskyConversationDao(currentDb).getByConvoId("did:plc:alice", "b1")
        coVerify(exactly = 1) { bskyConvoDao.getByConvoId("did:plc:alice", "b1") }

        // 12. SequencerReceiptDao
        DatabaseModule.provideSequencerReceiptDao(currentDb).getByConvo("tenant1", "c1", 10)
        coVerify(exactly = 1) { seqReceiptDao.getByConvo("tenant1", "c1", 10) }
    }

    @Test
    fun `proxy object methods equals hashCode toString behave correctly`() {
        val accountManager = mockk<AccountManager>(relaxed = true)
        val provider = mockk<DatabaseProvider>(relaxed = true)
        val currentDb = CurrentMlsDatabase(provider, accountManager)

        val proxy1 = DatabaseModule.provideConversationDao(currentDb)
        val proxy2 = DatabaseModule.provideConversationDao(currentDb)

        assertEquals(proxy1, proxy1)
        assertNotEquals(proxy1, proxy2)
        assertEquals("DynamicDaoProxy<ConversationDao>", proxy1.toString())
        assertEquals(System.identityHashCode(proxy1), proxy1.hashCode())
    }

    @Test
    fun `proxy unwraps InvocationTargetException and throws original cause`() = runTest {
        val didAlice = "did:plc:alice"
        val currentDidFlow = MutableStateFlow<String?>(didAlice)
        val accountManager = mockk<AccountManager>(relaxed = true) {
            every { currentDid } returns currentDidFlow
        }

        val aliceDao = mockk<ConversationDao> {
            coEvery { getConversation(any()) } throws IllegalStateException("Database query failed")
        }
        val dbAlice = mockk<MLSDatabase> {
            every { conversationDao() } returns aliceDao
        }
        val provider = mockk<DatabaseProvider> {
            every { getDatabase(didAlice) } returns dbAlice
        }
        val currentDb = CurrentMlsDatabase(provider, accountManager)
        val delegatingDao = DatabaseModule.provideConversationDao(currentDb)

        try {
            delegatingDao.getConversation("c1")
            fail("Expected IllegalStateException")
        } catch (e: IllegalStateException) {
            assertEquals("Database query failed", e.message)
        }
    }
}

