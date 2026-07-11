package blue.catbird.data.repository

import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ConversationDao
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

    private lateinit var unifiedChatRepository: UnifiedChatRepository

    @Before
    fun setUp() {
        unifiedChatRepository = UnifiedChatRepository(
            conversationDao = conversationDao,
            blueskyRepo = blueskyRepo,
            sessionManager = sessionManager
        )
    }

    @Test
    fun `merge sorts by lastActivityAt desc across sources`() = runTest {
        val userDid = "did:plc:user"
        val sessionData = SessionData(did = userDid, email = null, handle = null)
        every { sessionManager.getSession() } returns sessionData

        // MLS conversations
        val mls1 = createMlsConvo("mls1", "MLS Chat 1", 1000L)
        val mls2 = createMlsConvo("mls2", "MLS Chat 2", 3000L)
        every { conversationDao.getConversationsWithDetails(userDid) } returns flowOf(listOf(mls1, mls2))

        // Bluesky conversations
        val bsky1 = createBlueskyConvo("bsky1", "BSky Chat 1", 2000L)
        val bsky2 = createBlueskyConvo("bsky2", "BSky Chat 2", 4000L)
        coEvery { blueskyRepo.listConversations(cursor = null) } returns Result.success(
            ConvoPage(conversations = listOf(bsky1, bsky2), cursor = null)
        )

        // Populate Bluesky conversations
        val refreshResult = unifiedChatRepository.refreshBluesky()
        assertTrue(refreshResult.isSuccess)

        // Verify sorted order
        val combined = unifiedChatRepository.conversations(userDid).first()
        assertEquals(4, combined.size)
        assertEquals("bsky2", combined[0].id) // 4000L
        assertEquals("mls2", combined[1].id)  // 3000L
        assertEquals("bsky1", combined[2].id) // 2000L
        assertEquals("mls1", combined[3].id)  // 1000L
    }

    @Test
    fun `empty bluesky source yields MLS-only list`() = runTest {
        val userDid = "did:plc:user"
        val sessionData = SessionData(did = userDid, email = null, handle = null)
        every { sessionManager.getSession() } returns sessionData

        val mls1 = createMlsConvo("mls1", "MLS Chat 1", 1000L)
        every { conversationDao.getConversationsWithDetails(userDid) } returns flowOf(listOf(mls1))

        // Empty Bluesky conversations (default empty list in StateFlow)
        val combined = unifiedChatRepository.conversations(userDid).first()
        assertEquals(1, combined.size)
        assertEquals("mls1", combined[0].id)
        assertTrue(combined[0] is UnifiedConversation.Mls)
    }

    @Test
    fun `bluesky refresh failure preserves previous bluesky items and returns failure`() = runTest {
        val userDid = "did:plc:user"
        val sessionData = SessionData(did = userDid, email = null, handle = null)
        every { sessionManager.getSession() } returns sessionData

        val bsky1 = createBlueskyConvo("bsky1", "BSky Chat 1", 2000L)
        coEvery { blueskyRepo.listConversations(cursor = null) } returns Result.success(
            ConvoPage(conversations = listOf(bsky1), cursor = null)
        )

        // First refresh succeeds
        val refreshResult1 = unifiedChatRepository.refreshBluesky()
        assertTrue(refreshResult1.isSuccess)
        assertEquals(1, unifiedChatRepository.blueskyConversations.value.size)
        assertEquals("bsky1", unifiedChatRepository.blueskyConversations.value.first().id)

        // Mock failure
        coEvery { blueskyRepo.listConversations(cursor = null) } returns Result.failure(
            RuntimeException("Network error")
        )

        // Second refresh fails but preserves previous items
        val refreshResult2 = unifiedChatRepository.refreshBluesky()
        assertTrue(refreshResult2.isFailure)
        assertEquals(1, unifiedChatRepository.blueskyConversations.value.size)
        assertEquals("bsky1", unifiedChatRepository.blueskyConversations.value.first().id)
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
