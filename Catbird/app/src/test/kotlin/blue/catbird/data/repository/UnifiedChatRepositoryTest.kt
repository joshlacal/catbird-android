package blue.catbird.data.repository

import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.chat.ChatEventBus
import blue.catbird.data.chat.CurrentConvoTracker
import blue.catbird.data.chat.UnreadCountsHolder
import blue.catbird.data.local.db.dao.BlueskyConversationDao
import blue.catbird.data.local.db.entity.BlueskyConversationEntity
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.ChatLogEntry
import blue.catbird.domain.model.ConvoPage
import blue.catbird.domain.model.UnifiedConversation
import blue.catbird.mls.MlsSdkManager
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Date

@OptIn(ExperimentalCoroutinesApi::class)
class UnifiedChatRepositoryTest {

    private val mlsSdkManager: MlsSdkManager = mockk(relaxed = true)
    private val mlsEnabledFlow = MutableStateFlow(true)
    private val blueskyRepo: BlueskyConversationRepository = mockk(relaxed = true)
    private val sessionManager: SessionManager = mockk(relaxed = true)
    private val currentConvoTracker = CurrentConvoTracker()

    /**
     * In-memory fake for the Bluesky cache DAO.
     */
    private class FakeBlueskyConversationDao : BlueskyConversationDao {
        val rows = MutableStateFlow<List<BlueskyConversationEntity>>(emptyList())
        var failure: Throwable? = null

        override fun getConversations(ownerDid: String): Flow<List<BlueskyConversationEntity>> = rows

        override suspend fun getByConvoId(ownerDid: String, convoId: String): BlueskyConversationEntity? {
            failure?.let { throw it }
            return rows.value.find { it.ownerDid == ownerDid && it.convoId == convoId }
        }

        override suspend fun upsert(item: BlueskyConversationEntity) {
            failure?.let { throw it }
            val updated = rows.value.filter { it.convoId != item.convoId } + item
            rows.value = updated.sortedByDescending { it.lastActivityAt }
        }

        override suspend fun upsertAll(items: List<BlueskyConversationEntity>) {
            failure?.let { throw it }
            val merged = (rows.value.filter { existing -> items.none { it.convoId == existing.convoId } } + items)
            rows.value = merged.sortedByDescending { it.lastActivityAt }
        }

        override suspend fun deleteByConvoId(ownerDid: String, convoId: String) {
            failure?.let { throw it }
            rows.value = rows.value.filterNot { it.ownerDid == ownerDid && it.convoId == convoId }
        }

        override suspend fun markAsRead(ownerDid: String, convoId: String) {
            failure?.let { throw it }
            rows.value = rows.value.map {
                if (it.ownerDid == ownerDid && it.convoId == convoId) it.copy(unreadCount = 0) else it
            }
        }

        override suspend fun setMuted(ownerDid: String, convoId: String, muted: Boolean) {
            failure?.let { throw it }
            rows.value = rows.value.map {
                if (it.ownerDid == ownerDid && it.convoId == convoId) it.copy(isMuted = muted) else it
            }
        }

        override suspend fun deleteAllForOwner(ownerDid: String) {
            failure?.let { throw it }
            rows.value = rows.value.filter { it.ownerDid != ownerDid }
        }
    }

    private val chatEventBus: ChatEventBus = mockk(relaxed = true)
    private val unreadCountsHolder: UnreadCountsHolder = mockk(relaxed = true)
    private lateinit var blueskyDao: FakeBlueskyConversationDao

    private fun createRepo(
        scope: CoroutineScope = CoroutineScope(Dispatchers.Unconfined)
    ): UnifiedChatRepository {
        every { chatEventBus.events } returns MutableSharedFlow<ChatEventBus.BusEvent>()
        every { mlsSdkManager.mlsEnabledFlow } returns mlsEnabledFlow
        return UnifiedChatRepository(
            mlsSdkManager = mlsSdkManager,
            blueskyConversationDao = blueskyDao,
            blueskyRepo = blueskyRepo,
            sessionManager = sessionManager,
            currentConvoTracker = currentConvoTracker,
            unreadCountsHolder = unreadCountsHolder,
            chatEventBus = chatEventBus,
            scope = scope,
        )
    }


    @Before
    fun setUp() {
        blueskyDao = FakeBlueskyConversationDao()
        mlsEnabledFlow.value = true
        every { mlsSdkManager.mlsEnabledFlow } returns mlsEnabledFlow
        every { mlsSdkManager.observeConversationsForOwner(any()) } returns flowOf(emptyList())
        every { mlsSdkManager.peekMessagesSnapshot(any()) } returns emptyList()
        every { mlsSdkManager.getActiveMembersSnapshot(any()) } returns emptyList()
        every { sessionManager.getSession() } returns SessionData(did = "did:plc:user", email = null, handle = null)
    }

    @Test
    fun `cold flow emits cached bluesky rows before any refresh`() = runTest {
        val unifiedChatRepository = createRepo()
        val userDid = "did:plc:user"
        every { sessionManager.getSession() } returns SessionData(did = userDid, email = null, handle = null)
        every { mlsSdkManager.observeConversationsForOwner(userDid) } returns flowOf(emptyList())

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
    fun `bluesky DMs remain active when mlsEnabled is false (I15 and ctl #2)`() = runTest {
        mlsEnabledFlow.value = false
        val unifiedChatRepository = createRepo()
        val userDid = "did:plc:user"
        blueskyDao.rows.value = listOf(
            cachedEntity(userDid, "bsky-dm-1", "Standard Bluesky DM", lastActivityAt = 3000L)
        )

        val combined = unifiedChatRepository.conversations(userDid).first()
        assertEquals(1, combined.size)
        assertEquals("bsky-dm-1", combined[0].id)
        assertTrue(combined[0] is UnifiedConversation.Bluesky)
    }

    @Test
    fun `merge sorts by lastActivityAt desc across sources`() = runTest {
        val unifiedChatRepository = createRepo()
        val userDid = "did:plc:user"
        every { sessionManager.getSession() } returns SessionData(did = userDid, email = null, handle = null)

        val mls1 = createMlsConvo("mls1", "MLS Chat 1", 1000L)
        val mls2 = createMlsConvo("mls2", "MLS Chat 2", 3000L)
        every { mlsSdkManager.observeConversationsForOwner(userDid) } returns flowOf(listOf(mls1, mls2))

        val bsky1 = createBlueskyConvo("bsky1", "BSky Chat 1", 2000L)
        val bsky2 = createBlueskyConvo("bsky2", "BSky Chat 2", 4000L)
        coEvery { blueskyRepo.listConversations(cursor = null, status = "accepted") } returns Result.success(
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
        val unifiedChatRepository = createRepo()
        val userDid = "did:plc:user"
        every { sessionManager.getSession() } returns SessionData(did = userDid, email = null, handle = null)
        every { mlsSdkManager.observeConversationsForOwner(userDid) } returns flowOf(emptyList())

        val bsky1 = createBlueskyConvo("bsky1", "BSky Chat 1", 2000L)
        coEvery { blueskyRepo.listConversations(cursor = null, status = "accepted") } returns Result.success(
            ConvoPage(conversations = listOf(bsky1), cursor = null)
        )

        assertTrue(unifiedChatRepository.refreshBluesky().isSuccess)
        assertEquals(1, blueskyDao.rows.value.size)
        assertEquals("bsky1", blueskyDao.rows.value.first().convoId)
    }

    @Test
    fun `onLogBatch updates room cache on message created and read`() = runTest {
        val unifiedChatRepository = createRepo()
        val userDid = "did:plc:user"
        every { sessionManager.getSession() } returns SessionData(did = userDid, email = null, handle = null)

        blueskyDao.rows.value = listOf(
            cachedEntity(userDid, "bsky1", "Chat 1", lastActivityAt = 1000L)
        )

        val msg = BlueskyMessage(
            id = "m1",
            rev = "rev-m1",
            senderDid = "did:plc:other",
            text = "New message arrived",
            sentAt = Date(5000L),
        )

        unifiedChatRepository.onLogBatch(
            listOf(ChatLogEntry.MessageCreated("3b", "bsky1", msg))
        )
        advanceUntilIdle()

        val updated = blueskyDao.getByConvoId(userDid, "bsky1")
        assertEquals("New message arrived", updated?.lastMessagePreview)
        assertEquals(5000L, updated?.lastActivityAt)
        assertEquals(1, updated?.unreadCount)

        unifiedChatRepository.onLogBatch(
            listOf(ChatLogEntry.ConvoRead("3c", "bsky1"))
        )
        advanceUntilIdle()

        val afterRead = blueskyDao.getByConvoId(userDid, "bsky1")
        assertEquals(0, afterRead?.unreadCount)
    }

    @Test
    fun `onLogBatch handles storage failure gracefully without crashing and subsequent batch succeeds after recovery`() = runTest {
        val userDid = "did:plc:user"
        every { sessionManager.getSession() } returns SessionData(did = userDid, email = null, handle = null)

        val uncaughtExceptions = mutableListOf<Throwable>()
        val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
            uncaughtExceptions.add(throwable)
        }
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val appScope = CoroutineScope(testDispatcher + SupervisorJob() + exceptionHandler)
        val unifiedChatRepository = createRepo(scope = appScope)

        blueskyDao.rows.value = listOf(
            cachedEntity(userDid, "bsky1", "Chat 1", lastActivityAt = 1000L)
        )

        // Simulate transient storage failure (e.g. SQLite database locked or open error)
        blueskyDao.failure = IllegalStateException("Database storage open failure")

        val failingEntry = ChatLogEntry.MessageCreated(
            rev = "2b",
            convoId = "bsky1",
            message = BlueskyMessage(
                id = "m1",
                rev = "rev",
                senderDid = "did:plc:other",
                text = "Failed message",
                sentAt = Date(5000L)
            )
        )

        // onLogBatch launches in appScope; raw DAO read/write failure must be caught safely
        unifiedChatRepository.onLogBatch(listOf(failingEntry))
        advanceUntilIdle()

        // Verify no uncaught exceptions reached the scope/dispatcher handler
        assertTrue("No uncaught exceptions should escape onLogBatch", uncaughtExceptions.isEmpty())

        // Verify existing state was not corrupted or faked
        val unmodified = blueskyDao.rows.value.find { it.ownerDid == userDid && it.convoId == "bsky1" }
        assertEquals("preview", unmodified?.lastMessagePreview)
        assertEquals(1000L, unmodified?.lastActivityAt)

        // Transient storage failure recovers
        blueskyDao.failure = null

        val recoveryEntry = ChatLogEntry.MessageCreated(
            rev = "2c",
            convoId = "bsky1",
            message = BlueskyMessage(
                id = "m2",
                rev = "rev",
                senderDid = "did:plc:other",
                text = "Recovered message",
                sentAt = Date(6000L)
            )
        )

        unifiedChatRepository.onLogBatch(listOf(recoveryEntry))
        advanceUntilIdle()

        // Subsequent batch successfully applies cache update
        val updated = blueskyDao.getByConvoId(userDid, "bsky1")
        assertEquals("Recovered message", updated?.lastMessagePreview)
        assertEquals(6000L, updated?.lastActivityAt)
        assertEquals(1, updated?.unreadCount)
        assertTrue("Scope handler still has no uncaught exceptions", uncaughtExceptions.isEmpty())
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
    ): ConversationEntity {
        return ConversationEntity(
            conversationID = id,
            currentUserDID = "did:plc:user",
            groupId = byteArrayOf(1, 2, 3),
            epoch = 1L,
            title = title,
            avatarURL = null,
            createdAt = Date(lastMessageAt),
            updatedAt = Date(lastMessageAt),
            lastMessageAt = Date(lastMessageAt),
            isActive = true,
            unreadCount = unreadCount,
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
