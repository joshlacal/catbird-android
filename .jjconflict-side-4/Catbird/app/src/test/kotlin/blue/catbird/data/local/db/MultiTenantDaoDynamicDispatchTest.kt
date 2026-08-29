package blue.catbird.data.local.db

import blue.catbird.data.auth.AccountManager
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.di.CurrentMlsDatabase
import blue.catbird.di.DatabaseModule
import blue.catbird.di.DatabaseProvider
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.util.Date

/**
 * Verifies that DAOs dynamically dispatch all queries through CurrentMlsDatabase
 * across multi-account switches, preventing stale singleton DAO caching and data leakage.
 */
class MultiTenantDaoDynamicDispatchTest {

    private val accountManager = mockk<AccountManager>(relaxed = true)
    private val currentDidFlow = MutableStateFlow<String?>("did:plc:alice")
    private val provider = mockk<DatabaseProvider>(relaxed = true)

    private val aliceDb = mockk<MLSDatabase>(relaxed = true)
    private val bobDb = mockk<MLSDatabase>(relaxed = true)

    private val aliceConvoDao = mockk<ConversationDao>(relaxed = true)
    private val bobConvoDao = mockk<ConversationDao>(relaxed = true)

    private lateinit var currentMlsDatabase: CurrentMlsDatabase
    private lateinit var dynamicConversationDao: ConversationDao

    @Before
    fun setUp() {
        every { accountManager.currentDid } returns currentDidFlow

        every { provider.getDatabase("did:plc:alice") } returns aliceDb
        every { provider.getDatabase("did:plc:bob") } returns bobDb

        every { aliceDb.conversationDao() } returns aliceConvoDao
        every { bobDb.conversationDao() } returns bobConvoDao

        currentMlsDatabase = CurrentMlsDatabase(provider, accountManager)
        dynamicConversationDao = DatabaseModule.provideConversationDao(currentMlsDatabase)
    }

    @Test
    fun `dynamic DAO routes queries to active user database and isolates data across switches`() = runTest {
        val aliceConvo = ConversationEntity(
            conversationID = "convo-alice-1",
            currentUserDID = "did:plc:alice",
            groupId = byteArrayOf(1, 2, 3),
            epoch = 1L,
            title = "Alice Team Chat",
            createdAt = Date(1000L),
            updatedAt = Date(1000L),
        )
        val bobConvo = ConversationEntity(
            conversationID = "convo-bob-1",
            currentUserDID = "did:plc:bob",
            groupId = byteArrayOf(4, 5, 6),
            epoch = 2L,
            title = "Bob Private Chat",
            createdAt = Date(2000L),
            updatedAt = Date(2000L),
        )

        coEvery { aliceConvoDao.getConversation("convo-alice-1") } returns aliceConvo
        coEvery { aliceConvoDao.getConversation("convo-bob-1") } returns null
        coEvery { bobConvoDao.getConversation("convo-bob-1") } returns bobConvo
        coEvery { bobConvoDao.getConversation("convo-alice-1") } returns null

        // 1. In Alice's session: queries Alice's DAO
        currentDidFlow.value = "did:plc:alice"
        val res1 = dynamicConversationDao.getConversation("convo-alice-1")
        assertEquals(aliceConvo, res1)
        assertNull(dynamicConversationDao.getConversation("convo-bob-1"))
        coVerify(exactly = 1) { aliceConvoDao.getConversation("convo-alice-1") }
        coVerify(exactly = 0) { bobConvoDao.getConversation("convo-alice-1") }

        // 2. Switch account to Bob: same DAO instance now routes to Bob's DAO
        currentDidFlow.value = "did:plc:bob"
        val res2 = dynamicConversationDao.getConversation("convo-bob-1")
        assertEquals(bobConvo, res2)
        assertNull(dynamicConversationDao.getConversation("convo-alice-1"))
        coVerify(exactly = 1) { bobConvoDao.getConversation("convo-bob-1") }

        // 3. Switch back to Alice: restores Alice's isolated context
        currentDidFlow.value = "did:plc:alice"
        val res3 = dynamicConversationDao.getConversation("convo-alice-1")
        assertEquals(aliceConvo, res3)
        assertNull(dynamicConversationDao.getConversation("convo-bob-1"))
    }
}
