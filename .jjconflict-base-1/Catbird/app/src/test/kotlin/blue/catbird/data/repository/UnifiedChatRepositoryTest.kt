package blue.catbird.data.repository

import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.BlueskyConversationDao
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.entity.BlueskyConversationEntity
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.local.db.model.ConversationWithUnreadCount
import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.ConvoPage
import blue.catbird.domain.model.UnifiedConversation
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Date

@OptIn(ExperimentalCoroutinesApi::class)
class UnifiedChatRepositoryTest {

    private val conversationDao: ConversationDao = mockk(relaxed = true)
    private val blueskyRepo: BlueskyConversationRepository = mockk(relaxed = true)
    private val sessionManager: SessionManager = mockk(relaxed = true)

    /**
     * In-memory fake for the Bluesky cache DAO. `replaceAll` writes through to
     * [rows] which backs the reactive [getConversations] flow, mirroring Room's
     * cache-first contract.
     */
    private class FakeBlueskyConversationDao : BlueskyConversationDao {
        val rows = MutableStateFlow<List<BlueskyConversationEntity>>(emptyList())

        override fun getConversations(ownerDid: String): Flow<List<BlueskyConversationEntity>> = rows

        override suspend fun upsertAll(items: List<BlueskyConversationEntity>) {
            val merged = (rows.value.filter { existing -> items.none { it.convoId == existing.convoId } } + items)
            rows.value = merged.sortedByDescending { it.lastActivityAt }
        }

        override suspend fun deleteAllForOwner(ownerDid: String) {
            rows.value = rows.value.filter { it.ownerDid != ownerDid }
        }
    }

    private lateinit var blueskyDao: FakeBlueskyConversationDao
    private lateinit var unifiedChatRepository: UnifiedChatRepository

    @Before
    fun setUp() {
        blueskyDao = FakeBlueskyConversationDao()
        unifiedChatRepository = UnifiedChatRepository(
            conversationDao = conversationDao,
            blueskyConversationDao = blueskyDao,
            blueskyRepo = blueskyRepo,
            sessionManager = sessionManager
        )
    }

    @Test
    fun `cold flow emits cached bluesky rows before any refresh`() = runTest {
        val userDid = "did:plc:user"
        every { sessionManager.getSession() } returns SessionData(did = userDid, email = null, handle = null)
        every { conversationDao.getConversationsWithDetails(userDid) } returns flowOf(emptyList())

        // Seed the cache as if a previous session persisted a row.
        blueskyDao.rows.value = listOf(
            cachedEntity(userDid, "bsky1", "Cached Chat", lastActivityAt = 2000L)
        )

        // No refreshBluesky() call — the list must still surface the cached row.
        val combined = unifiedChatRepository.conversations(userDid).first()
        assertEquals(1, combined.size)
        assertEquals("bsky1", combined[0].id)
        assertTrue(combined[0] is UnifiedConversation.Bluesky)
        assertEquals("Cached Chat", combined[0].title)
    }

    @Test
    fun `merge sorts by lastActivityAt desc across sources`() = runTest {
        val userDid = "did:plc:user"
        every { sessionManager.getSession() } returns SessionData(did = userDid, email = null, handle = null)

        val mls1 = createMlsConvo("mls1", "MLS Chat 1", 1000L)
        val mls2 = createMlsConvo("mls2", "MLS Chat 2", 3000L)
        every { conversationDao.getConversationsWithDetails(userDid) } returns flowOf(listOf(mls1, mls2))

        val bsky1 = createBlueskyConvo("bsky1", "BSky Chat 1", 2000L)
        val bsky2 = createBlueskyConvo("bsky2", "BSky Chat 2", 4000L)
        coEvery { blueskyRepo.listConversations(cursor = null) } returns Result.success(
            ConvoPage(conversations = listOf(bsky1, bsky2), cursor = null)
        )

        val refreshResult = unifiedChatRepository.refreshBluesky()
        assertTrue(refreshResult.isSuccess)

        val combined = unifiedChatRepository.conversations(userDid).first()
        assertEquals(4, combined.size)
        assertEquals("bsky2", combined[0].id) // 4000L
        assertEquals("mls2", combined[1].id)  // 3000L
        assertEquals("bsky1", combined[2].id) // 2000L
        assertEquals("mls1", combined[3].id)  // 1000L
    }

    @Test
    fun `refreshBluesky writes through to the room cache`() = runTest {
        val userDid = "did:plc:user"
        every { sessionManager.getSession() } returns SessionData(did = userDid, email = null, handle = null)
        every { conversationDao.getConversationsWithDetails(userDid) } returns flowOf(emptyList())

        val bsky1 = createBlueskyConvo("bsky1", "BSky Chat 1", 2000L)
        coEvery { blueskyRepo.listConversations(cursor = null) } returns Result.success(
            ConvoPage(conversations = listOf(bsky1), cursor = null)
        )

        assertTrue(unifiedChatRepository.refreshBluesky().isSuccess)
        assertEquals(1, blueskyDao.rows.value.size)
        assertEquals("bsky1", blueskyDao.rows.value.first().convoId)
    }

    @Test
    fun `empty bluesky source yields MLS-only list`() = runTest {
        val userDid = "did:plc:user"
        every { sessionManager.getSession() } returns SessionData(did = userDid, email = null, handle = null)

        val mls1 = createMlsConvo("mls1", "MLS Chat 1", 1000L)
        every { conversationDao.getConversationsWithDetails(userDid) } returns flowOf(listOf(mls1))

        val combined = unifiedChatRepository.conversations(userDid).first()
        assertEquals(1, combined.size)
        assertEquals("mls1", combined[0].id)
        assertTrue(combined[0] is UnifiedConversation.Mls)
    }

    @Test
    fun `bluesky refresh failure preserves previously cached items`() = runTest {
        val userDid = "did:plc:user"
        every { sessionManager.getSession() } returns SessionData(did = userDid, email = null, handle = null)
        every { conversationDao.getConversationsWithDetails(userDid) } returns flowOf(emptyList())

        val bsky1 = createBlueskyConvo("bsky1", "BSky Chat 1", 2000L)
        coEvery { blueskyRepo.listConversations(cursor = null) } returns Result.success(
            ConvoPage(conversations = listOf(bsky1), cursor = null)
        )

        // First refresh succeeds and caches the row.
        assertTrue(unifiedChatRepository.refreshBluesky().isSuccess)
        assertEquals(1, blueskyDao.rows.value.size)

        // Network then fails — the cached row must survive untouched.
        coEvery { blueskyRepo.listConversations(cursor = null) } returns Result.failure(
            RuntimeException("Network error")
        )
        assertTrue(unifiedChatRepository.refreshBluesky().isFailure)
        assertEquals(1, blueskyDao.rows.value.size)
        assertEquals("bsky1", blueskyDao.rows.value.first().convoId)

        val combined = unifiedChatRepository.conversations(userDid).first()
        assertEquals(1, combined.size)
        assertEquals("bsky1", combined[0].id)
    }

    private fun cachedEntity(
        ownerDid: String,
        id: String,
        title: String,
        lastActivityAt: Long,
    ): BlueskyConversationEntity {
        val convo = BlueskyConvo(
            id = id,
            rev = "rev-$id",
            members = emptyList(),
            lastMessage = null,
            unreadCount = 0,
            muted = false,
            status = "accepted",
        )
        return BlueskyConversationEntity(
            convoId = id,
            ownerDid = ownerDid,
            title = title,
            lastMessagePreview = "preview",
            lastActivityAt = lastActivityAt,
            unreadCount = 0,
            avatarUrl = null,
            isMuted = false,
            convoJson = BlueskyConvoCache.encode(convo),
            updatedAt = 0L,
        )
    }

    private fun createMlsConvo(
        id: String,
        title: String,
        lastMessageAt: Long,
        unreadCount: Int = 0
    ): ConversationWithUnreadCount {
        return ConversationWithUnreadCount(
            conversation = ConversationEntity(
                conversationID = id,
                currentUserDID = "did:plc:user",
                groupId = byteArrayOf(1, 2, 3),
                epoch = 1L,
                title = title,
                avatarURL = null,
                createdAt = Date(lastMessageAt),
                updatedAt = Date(lastMessageAt),
                lastMessageAt = Date(lastMessageAt),
                isActive = true
            ),
            unreadCount = unreadCount,
            lastMessagePreview = "MLS Preview $id",
            members = emptyList()
        )
    }

    private fun createBlueskyConvo(
        id: String,
        lastMessageText: String,
        lastMessageTime: Long,
        unreadCount: Int = 0,
        muted: Boolean = false
    ): BlueskyConvo {
        return BlueskyConvo(
            id = id,
            rev = "rev-$id",
            members = emptyList(),
            lastMessage = BlueskyMessage(
                id = "msg-$id",
                rev = "rev",
                senderDid = "did:plc:other",
                text = lastMessageText,
                sentAt = Date(lastMessageTime)
            ),
            unreadCount = unreadCount,
            muted = muted,
            status = "accepted"
        )
    }
}
