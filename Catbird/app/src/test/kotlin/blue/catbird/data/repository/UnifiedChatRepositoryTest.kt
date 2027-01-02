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
import blue.catbird.domain.model.BlueskyProfile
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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Date
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class UnifiedChatRepositoryTest {
    private val mlsSdkManager: MlsSdkManager = mockk(relaxed = true)
    private val mlsEnabledFlow = MutableStateFlow(true)
    private val workspaceChannelIdsFlow = MutableStateFlow<Set<String>>(emptySet())
    private val blueskyRepo: BlueskyConversationRepository = mockk(relaxed = true)
    private val sessionManager: SessionManager = mockk(relaxed = true)
    private val currentConvoTracker = CurrentConvoTracker()

    /**
     * In-memory fake for the Bluesky cache DAO with call and emission counters
     * to verify coalesced batch transactions and catch regressions.
     */
    private class FakeBlueskyConversationDao : BlueskyConversationDao {
        val rows = MutableStateFlow<List<BlueskyConversationEntity>>(emptyList())
        var failure: Throwable? = null

        var getByConvoIdsCalls = 0
        var getByConvoIdCalls = 0
        var applyLogBatchCalls = 0
        var singleUpsertCalls = 0
        var singleDeleteCalls = 0
        var singleMarkReadCalls = 0
        var singleSetMutedCalls = 0

        override fun getConversations(
            ownerDid: String,
            limit: Int,
        ): Flow<List<BlueskyConversationEntity>> =
            rows.map { list ->
                list
                    .filter { it.ownerDid == ownerDid }
                    .sortedByDescending { it.lastActivityAt }
                    .take(limit)
            }

        override suspend fun getByConvoId(
            ownerDid: String,
            convoId: String,
        ): BlueskyConversationEntity? {
            failure?.let { throw it }
            getByConvoIdCalls++
            return rows.value.find { it.ownerDid == ownerDid && it.convoId == convoId }
        }

        override suspend fun getByConvoIds(
            ownerDid: String,
            convoIds: List<String>,
        ): List<BlueskyConversationEntity> {
            failure?.let { throw it }
            getByConvoIdsCalls++
            val wanted = convoIds.toSet()
            return rows.value.filter { it.ownerDid == ownerDid && it.convoId in wanted }
        }

        override suspend fun upsert(item: BlueskyConversationEntity) {
            failure?.let { throw it }
            singleUpsertCalls++
            val updated = rows.value.filter { it.convoId != item.convoId } + item
            rows.value = updated.sortedByDescending { it.lastActivityAt }
        }

        override suspend fun upsertAll(items: List<BlueskyConversationEntity>) {
            failure?.let { throw it }
            val merged = (rows.value.filter { existing -> items.none { it.convoId == existing.convoId } } + items)
            rows.value = merged.sortedByDescending { it.lastActivityAt }
        }

        override suspend fun deleteByConvoId(
            ownerDid: String,
            convoId: String,
        ) {
            failure?.let { throw it }
            singleDeleteCalls++
            rows.value = rows.value.filterNot { it.ownerDid == ownerDid && it.convoId == convoId }
        }

        override suspend fun deleteByConvoIds(
            ownerDid: String,
            convoIds: List<String>,
        ) {
            failure?.let { throw it }
            val toDelete = convoIds.toSet()
            rows.value = rows.value.filterNot { it.ownerDid == ownerDid && it.convoId in toDelete }
        }

        override suspend fun markAsRead(
            ownerDid: String,
            convoId: String,
        ) {
            failure?.let { throw it }
            singleMarkReadCalls++
            rows.value =
                rows.value.map {
                    if (it.ownerDid == ownerDid && it.convoId == convoId) it.copy(unreadCount = 0) else it
                }
        }

        override suspend fun setMuted(
            ownerDid: String,
            convoId: String,
            muted: Boolean,
        ) {
            failure?.let { throw it }
            singleSetMutedCalls++
            rows.value =
                rows.value.map {
                    if (it.ownerDid == ownerDid && it.convoId == convoId) it.copy(isMuted = muted) else it
                }
        }

        override suspend fun deleteAllForOwner(ownerDid: String) {
            failure?.let { throw it }
            rows.value = rows.value.filter { it.ownerDid != ownerDid }
        }

        override suspend fun applyLogBatch(
            ownerDid: String,
            upserts: List<BlueskyConversationEntity>,
            deleteConvoIds: List<String>,
        ) {
            failure?.let { throw it }
            applyLogBatchCalls++
            val deleteSet = deleteConvoIds.toSet()
            val upsertIds = upserts.map { it.convoId }.toSet()
            val kept =
                rows.value.filterNot {
                    it.ownerDid == ownerDid && (it.convoId in deleteSet || it.convoId in upsertIds)
                }
            rows.value = (kept + upserts).sortedByDescending { it.lastActivityAt }
        }
    }

    private val chatEventBus: ChatEventBus = mockk(relaxed = true)
    private val unreadCountsHolder: UnreadCountsHolder = mockk(relaxed = true)
    private lateinit var blueskyDao: FakeBlueskyConversationDao

    private fun createRepo(scope: CoroutineScope = CoroutineScope(Dispatchers.Unconfined)): UnifiedChatRepository {
        every { chatEventBus.events } returns MutableSharedFlow<ChatEventBus.BusEvent>()
        every { mlsSdkManager.mlsEnabledFlow } returns mlsEnabledFlow
        every { mlsSdkManager.workspaceChannelIdsFlow } returns workspaceChannelIdsFlow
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
        workspaceChannelIdsFlow.value = emptySet()
        every { mlsSdkManager.mlsEnabledFlow } returns mlsEnabledFlow
        every { mlsSdkManager.workspaceChannelIdsFlow } returns workspaceChannelIdsFlow
        every { mlsSdkManager.observeConversationsForOwner(any()) } returns flowOf(emptyList())
        every { mlsSdkManager.peekMessagesSnapshot(any()) } returns emptyList()
        every { mlsSdkManager.getActiveMembersSnapshot(any()) } returns emptyList()
        every { sessionManager.getSession() } returns SessionData(did = "did:plc:user", email = null, handle = null)
    }

    @Test
    fun `cold flow emits cached bluesky rows before any refresh`() =
        runTest {
            val unifiedChatRepository = createRepo()
            val userDid = "did:plc:user"
            every { sessionManager.getSession() } returns SessionData(did = userDid, email = null, handle = null)
            every { mlsSdkManager.observeConversationsForOwner(userDid) } returns flowOf(emptyList())

            // Seed the cache as if a previous session persisted a row.
            blueskyDao.rows.value =
                listOf(
                    cachedEntity(userDid, "bsky1", "Cached Chat", lastActivityAt = 2000L),
                )

            // No refreshBluesky() call — the list must still surface the cached row.
            val combined = unifiedChatRepository.conversations(userDid).first()
            assertEquals(1, combined.size)
            assertEquals("bsky1", combined[0].id)
            assertTrue(combined[0] is UnifiedConversation.Bluesky)
            assertEquals("Cached Chat", combined[0].title)
        }

    @Test
    fun `bluesky DMs remain active when mlsEnabled is false (I15 and ctl #2)`() =
        runTest {
            mlsEnabledFlow.value = false
            val unifiedChatRepository = createRepo()
            val userDid = "did:plc:user"
            blueskyDao.rows.value =
                listOf(
                    cachedEntity(userDid, "bsky-dm-1", "Standard Bluesky DM", lastActivityAt = 3000L),
                )

            val combined = unifiedChatRepository.conversations(userDid).first()
            assertEquals(1, combined.size)
            assertEquals("bsky-dm-1", combined[0].id)
            assertTrue(combined[0] is UnifiedConversation.Bluesky)
        }

    @Test
    fun `merge sorts by lastActivityAt desc across sources`() =
        runTest {
            val unifiedChatRepository = createRepo()
            val userDid = "did:plc:user"
            every { sessionManager.getSession() } returns SessionData(did = userDid, email = null, handle = null)

            val mls1 = createMlsConvo("mls1", "MLS Chat 1", 1000L)
            val mls2 = createMlsConvo("mls2", "MLS Chat 2", 3000L)
            every { mlsSdkManager.observeConversationsForOwner(userDid) } returns flowOf(listOf(mls1, mls2))

            val bsky1 = createBlueskyConvo("bsky1", "BSky Chat 1", 2000L)
            val bsky2 = createBlueskyConvo("bsky2", "BSky Chat 2", 4000L)
            coEvery { blueskyRepo.listConversations(cursor = null, status = "accepted") } returns
                Result.success(
                    ConvoPage(conversations = listOf(bsky1, bsky2), cursor = null),
                )

            val refreshResult = unifiedChatRepository.refreshBluesky()
            assertTrue(refreshResult.isSuccess)

            val combined = unifiedChatRepository.conversations(userDid).first()
            assertEquals(4, combined.size)
            assertEquals("bsky2", combined[0].id) // 4000L
            assertEquals("mls2", combined[1].id) // 3000L
            assertEquals("bsky1", combined[2].id) // 2000L
            assertEquals("mls1", combined[3].id) // 1000L
        }

    @Test
    fun `workspace channels are excluded from unified DMs list`() =
        runTest {
            val unifiedChatRepository = createRepo()
            val userDid = "did:plc:user"
            every { sessionManager.getSession() } returns SessionData(did = userDid, email = null, handle = null)

            val dmConvo = createMlsConvo("convo-dm-1", "Alice DM", 2000L)
            val channelConvo = createMlsConvo("convo-ch-general", "#general", 3000L)
            every { mlsSdkManager.observeConversationsForOwner(userDid) } returns flowOf(listOf(dmConvo, channelConvo))
            workspaceChannelIdsFlow.value = setOf("convo-ch-general")

            val combined = unifiedChatRepository.conversations(userDid).first()
            assertEquals(1, combined.size)
            assertEquals("convo-dm-1", combined.first().id)
        }

    @Test
    fun `refreshBluesky writes through to the room cache`() =
        runTest {
            val unifiedChatRepository = createRepo()
            val userDid = "did:plc:user"
            every { sessionManager.getSession() } returns SessionData(did = userDid, email = null, handle = null)
            every { mlsSdkManager.observeConversationsForOwner(userDid) } returns flowOf(emptyList())

            val bsky1 = createBlueskyConvo("bsky1", "BSky Chat 1", 2000L)
            coEvery { blueskyRepo.listConversations(cursor = null, status = "accepted") } returns
                Result.success(
                    ConvoPage(conversations = listOf(bsky1), cursor = null),
                )

            assertTrue(unifiedChatRepository.refreshBluesky().isSuccess)
            assertEquals(1, blueskyDao.rows.value.size)
            assertEquals(
                "bsky1",
                blueskyDao.rows.value
                    .first()
                    .convoId,
            )
        }

    @Test
    fun `onLogBatch updates room cache on message created and read`() =
        runTest {
            val unifiedChatRepository = createRepo()
            val userDid = "did:plc:user"
            every { sessionManager.getSession() } returns SessionData(did = userDid, email = null, handle = null)

            blueskyDao.rows.value =
                listOf(
                    cachedEntity(userDid, "bsky1", "Chat 1", lastActivityAt = 1000L),
                )

            val msg =
                BlueskyMessage(
                    id = "m1",
                    rev = "rev-m1",
                    senderDid = "did:plc:other",
                    text = "New message arrived",
                    sentAt = Date(5000L),
                )

            unifiedChatRepository.onLogBatch(
                listOf(ChatLogEntry.MessageCreated("3b", "bsky1", msg)),
            )
            advanceUntilIdle()

            val updated = blueskyDao.getByConvoId(userDid, "bsky1")
            assertEquals("New message arrived", updated?.lastMessagePreview)
            assertEquals(5000L, updated?.lastActivityAt)
            assertEquals(1, updated?.unreadCount)

            unifiedChatRepository.onLogBatch(
                listOf(ChatLogEntry.ConvoRead("3c", "bsky1")),
            )
            advanceUntilIdle()

            val afterRead = blueskyDao.getByConvoId(userDid, "bsky1")
            assertEquals(0, afterRead?.unreadCount)
        }

    @Test
    fun `onLogBatch handles storage failure gracefully without crashing and subsequent batch succeeds after recovery`() =
        runTest {
            val userDid = "did:plc:user"
            every { sessionManager.getSession() } returns SessionData(did = userDid, email = null, handle = null)

            val uncaughtExceptions = mutableListOf<Throwable>()
            val exceptionHandler =
                CoroutineExceptionHandler { _, throwable ->
                    uncaughtExceptions.add(throwable)
                }
            val testDispatcher = StandardTestDispatcher(testScheduler)
            val appScope = CoroutineScope(testDispatcher + SupervisorJob() + exceptionHandler)
            val unifiedChatRepository = createRepo(scope = appScope)

            blueskyDao.rows.value =
                listOf(
                    cachedEntity(userDid, "bsky1", "Chat 1", lastActivityAt = 1000L),
                )

            // Simulate transient storage failure (e.g. SQLite database locked or open error)
            blueskyDao.failure = IllegalStateException("Database storage open failure")

            val failingEntry =
                ChatLogEntry.MessageCreated(
                    rev = "2b",
                    convoId = "bsky1",
                    message =
                        BlueskyMessage(
                            id = "m1",
                            rev = "rev",
                            senderDid = "did:plc:other",
                            text = "Failed message",
                            sentAt = Date(5000L),
                        ),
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

            val recoveryEntry =
                ChatLogEntry.MessageCreated(
                    rev = "2c",
                    convoId = "bsky1",
                    message =
                        BlueskyMessage(
                            id = "m2",
                            rev = "rev",
                            senderDid = "did:plc:other",
                            text = "Recovered message",
                            sentAt = Date(6000L),
                        ),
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

    @Test
    fun `onLogBatch coalesces 20 mixed entries across 10 conversations into one batch read, one transaction, and one flow emission`() =
        runTest {
            val userDid = "did:plc:user"
            every { sessionManager.getSession() } returns SessionData(did = userDid, email = null, handle = null)

            val testDispatcher = StandardTestDispatcher(testScheduler)
            val appScope = CoroutineScope(testDispatcher + SupervisorJob())
            val repo = createRepo(scope = appScope)

            blueskyDao.rows.value =
                (1..10).map { idx ->
                    cachedEntity(userDid, "c$idx", "Chat $idx", lastActivityAt = 1000L + idx)
                }
            // Suppress unread increments on c2 as currently open conversation
            currentConvoTracker.enter("c2")

            val emissions = mutableListOf<List<BlueskyConversationEntity>>()
            val collectorJob =
                launch(testDispatcher) {
                    blueskyDao.getConversations(userDid).collect { emissions.add(it) }
                }
            advanceUntilIdle()
            val baselineEmissions = emissions.size

            val batch =
                listOf(
                    // c1: two messages -> unreadCount 2, preview from second message
                    ChatLogEntry.MessageCreated("r1", "c1", BlueskyMessage("m1", "r1", "did:plc:a", "first", Date(2000L))),
                    ChatLogEntry.MessageCreated("r2", "c1", BlueskyMessage("m2", "r2", "did:plc:a", "second", Date(3000L))),
                    // c2 (currently open): two messages -> unreadCount stays 0
                    ChatLogEntry.MessageCreated("r3", "c2", BlueskyMessage("m3", "r3", "did:plc:b", "open1", Date(3100L))),
                    ChatLogEntry.MessageCreated("r4", "c2", BlueskyMessage("m4", "r4", "did:plc:b", "open2", Date(3200L))),
                    // c3: message then read -> unreadCount 0
                    ChatLogEntry.MessageCreated("r5", "c3", BlueskyMessage("m5", "r5", "did:plc:c", "read me", Date(3300L))),
                    ChatLogEntry.ConvoRead("r6", "c3"),
                    // c4: mute on
                    ChatLogEntry.ConvoMuteChanged("r7", "c4", muted = true),
                    // c5: mute on then off
                    ChatLogEntry.ConvoMuteChanged("r8", "c5", muted = true),
                    ChatLogEntry.ConvoMuteChanged("r9", "c5", muted = false),
                    // c6: message then leave -> deleted
                    ChatLogEntry.MessageCreated("r10", "c6", BlueskyMessage("m10", "r10", "did:plc:f", "bye", Date(3400L))),
                    ChatLogEntry.ConvoLeft("r11", "c6"),
                    // c7..c10: single messages + no-op entries
                    ChatLogEntry.MessageCreated("r12", "c7", BlueskyMessage("m12", "r12", "did:plc:g", "msg7", Date(3500L))),
                    ChatLogEntry.MessageCreated("r13", "c8", BlueskyMessage("m13", "r13", "did:plc:h", "msg8", Date(3600L))),
                    ChatLogEntry.MessageCreated("r14", "c9", BlueskyMessage("m14", "r14", "did:plc:i", "msg9", Date(3700L))),
                    ChatLogEntry.MessageCreated("r15", "c10", BlueskyMessage("m15", "r15", "did:plc:j", "msg10", Date(3800L))),
                    ChatLogEntry.MessageDeleted("r16", "c7", "m12"),
                    ChatLogEntry.ReactionChanged("r17", "c8", BlueskyMessage("m13", "r13", "did:plc:h", "msg8", Date(3600L))),
                    ChatLogEntry.Ignored("r18", "c9"),
                    ChatLogEntry.ConvoRead("r19", "c7"),
                    ChatLogEntry.ConvoMuteChanged("r20", "c8", muted = true),
                )

            repo.onLogBatch(batch)
            advanceUntilIdle()
            collectorJob.cancel()

            assertEquals("Expected exactly one batch prefetch read", 1, blueskyDao.getByConvoIdsCalls)
            assertEquals("Expected zero single-row reads", 0, blueskyDao.getByConvoIdCalls)
            assertEquals("Expected exactly one atomic batch transaction", 1, blueskyDao.applyLogBatchCalls)
            assertEquals("Expected zero unbatched single upserts", 0, blueskyDao.singleUpsertCalls)
            assertEquals("Expected zero unbatched single deletes", 0, blueskyDao.singleDeleteCalls)
            assertEquals("Expected zero unbatched markAsRead calls", 0, blueskyDao.singleMarkReadCalls)
            assertEquals("Expected zero unbatched setMuted calls", 0, blueskyDao.singleSetMutedCalls)
            assertEquals("Expected exactly one downstream Flow emission for the whole batch", 1, emissions.size - baselineEmissions)

            val byId = blueskyDao.rows.value.associateBy { it.convoId }
            assertEquals("second", byId["c1"]?.lastMessagePreview)
            assertEquals(2, byId["c1"]?.unreadCount)
            assertEquals("open2", byId["c2"]?.lastMessagePreview)
            assertEquals(0, byId["c2"]?.unreadCount)
            assertEquals(0, byId["c3"]?.unreadCount)
            assertTrue(byId["c4"]?.isMuted == true)
            assertFalse(byId["c5"]?.isMuted == true)
            assertNull("Left conversation c6 must be deleted", byId["c6"])
            assertEquals(0, byId["c7"]?.unreadCount)
            assertTrue(byId["c8"]?.isMuted == true)
        }

    @Test
    fun `onLogBatch deduplicates unknown conversation fetches and bounds concurrency to 4 while isolating individual RPC errors`() =
        runTest {
            val userDid = "did:plc:user"
            every { sessionManager.getSession() } returns SessionData(did = userDid, email = null, handle = null)

            val testDispatcher = StandardTestDispatcher(testScheduler)
            val appScope = CoroutineScope(testDispatcher + SupervisorJob())
            val repo = createRepo(scope = appScope)

            val inFlight = AtomicInteger(0)
            val peakInFlight = AtomicInteger(0)
            val totalRpcCalls = AtomicInteger(0)

            coEvery { blueskyRepo.getConversation(any()) } coAnswers {
                val id = firstArg<String>()
                val current = inFlight.incrementAndGet()
                peakInFlight.accumulateAndGet(current, ::maxOf)
                totalRpcCalls.incrementAndGet()
                try {
                    delay(50L)
                    when (id) {
                        "u3" -> Result.failure(RuntimeException("Transient 500 for u3"))
                        "u9" -> throw IllegalStateException("Unexpected exception for u9")
                        "u8" -> Result.success(createBlueskyConvo(id, "req msg", 4000L).copy(status = "request"))
                        else -> Result.success(createBlueskyConvo(id, "hello $id", 5000L))
                    }
                } finally {
                    inFlight.decrementAndGet()
                }
            }

            // 9 distinct unknown convos, with duplicates for u1 and u2 to prove deduplication
            val batch =
                listOf(
                    ChatLogEntry.MessageCreated("r1", "u1", BlueskyMessage("m1", "r1", "did:plc:1", "hi", Date(5000L))),
                    ChatLogEntry.ConvoAccepted("r2", "u1"),
                    ChatLogEntry.ConvoBegan("r3", "u2"),
                    ChatLogEntry.MessageCreated("r4", "u2", BlueskyMessage("m4", "r4", "did:plc:2", "hi2", Date(5001L))),
                    ChatLogEntry.ConvoAccepted("r5", "u3"),
                    ChatLogEntry.ConvoAccepted("r6", "u4"),
                    ChatLogEntry.ConvoBegan("r7", "u5"),
                    ChatLogEntry.MessageCreated("r8", "u6", BlueskyMessage("m8", "r8", "did:plc:6", "hi6", Date(5002L))),
                    ChatLogEntry.ConvoAccepted("r9", "u7"),
                    ChatLogEntry.ConvoBegan("r10", "u8"),
                    ChatLogEntry.ConvoAccepted("r11", "u9"),
                )

            repo.onLogBatch(batch)
            advanceUntilIdle()

            assertEquals("Repeated convoIds must be deduplicated to 9 distinct RPCs", 9, totalRpcCalls.get())
            assertTrue(
                "RPCs must execute concurrently (>1 in flight), observed peak=${peakInFlight.get()}",
                peakInFlight.get() > 1,
            )
            assertTrue(
                "RPC concurrency must be capped at ${UnifiedChatRepository.MAX_CONCURRENT_CONVO_FETCHES}, " +
                    "observed peak=${peakInFlight.get()}",
                peakInFlight.get() <= UnifiedChatRepository.MAX_CONCURRENT_CONVO_FETCHES,
            )
            assertEquals("All fetched convos commit in one batch transaction", 1, blueskyDao.applyLogBatchCalls)

            val storedIds = blueskyDao.rows.value.mapTo(mutableSetOf()) { it.convoId }
            // u3 returned Result.failure, u9 threw directly, u8 had status="request"; remaining 6 persisted
            assertEquals(setOf("u1", "u2", "u4", "u5", "u6", "u7"), storedIds)
        }

    private fun cachedEntity(
        ownerDid: String,
        id: String,
        title: String,
        lastActivityAt: Long,
        members: List<BlueskyProfile> = emptyList(),
    ): BlueskyConversationEntity {
        val convo =
            BlueskyConvo(
                id = id,
                rev = "rev-$id",
                members = members,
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

    @Test
    fun `conversations resolves otherMemberDid to partner regardless of member order`() =
        runTest {
            val unifiedChatRepository = createRepo()
            val userDid = "did:plc:user"
            val viewer = BlueskyProfile(userDid, "user.bsky.social", "User", null)
            val partner = BlueskyProfile("did:plc:partner", "partner.bsky.social", "Partner", null)

            blueskyDao.rows.value =
                listOf(
                    cachedEntity(
                        ownerDid = userDid,
                        id = "viewer-first",
                        title = "Partner",
                        lastActivityAt = 3000L,
                        members = listOf(viewer, partner),
                    ),
                    cachedEntity(
                        ownerDid = userDid,
                        id = "partner-first",
                        title = "Partner",
                        lastActivityAt = 2000L,
                        members = listOf(partner, viewer),
                    ),
                    cachedEntity(
                        ownerDid = userDid,
                        id = "viewer-only",
                        title = "You",
                        lastActivityAt = 1000L,
                        members = listOf(viewer),
                    ),
                )

            val conversations =
                unifiedChatRepository
                    .conversations(userDid)
                    .first()
                    .filterIsInstance<UnifiedConversation.Bluesky>()
                    .associateBy { it.id }

            assertEquals("did:plc:partner", conversations["viewer-first"]?.otherMemberDid)
            assertEquals("did:plc:partner", conversations["partner-first"]?.otherMemberDid)
            assertNull(conversations["viewer-only"]?.otherMemberDid)
        }

    private fun createMlsConvo(
        id: String,
        title: String,
        lastMessageAt: Long,
        unreadCount: Int = 0,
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
        muted: Boolean = false,
    ): BlueskyConvo {
        return BlueskyConvo(
            id = id,
            rev = "rev-$id",
            members = emptyList(),
            lastMessage =
                BlueskyMessage(
                    id = "msg-$id",
                    rev = "rev",
                    senderDid = "did:plc:other",
                    text = lastMessageText,
                    sentAt = Date(lastMessageTime),
                ),
            unreadCount = unreadCount,
            muted = muted,
            status = "accepted",
        )
    }

    @Test
    fun `MLS conversation lastMessagePreview summarizes structured JSON payloads instead of showing raw JSON`() =
        runTest {
            val unifiedChatRepository = createRepo()
            val userDid = "did:plc:user"
            val mlsConvo = createMlsConvo("convo-embed", "Maya", 5000L)
            val postPayloadJson =
                """{"version":1,"messageType":"text","text":"",""" +
                    """"embed":{"type":"post","data":{"uri":"at://did:plc:maya1234567/app.bsky.feed.post/3k1",""" +
                    """"author_did":"did:plc:maya1234567","author_handle":"maya.bsky.social"}}}"""
            val msgEntity =
                blue.catbird.data.local.db.entity.MessageEntity(
                    messageID = "m-post",
                    currentUserDID = userDid,
                    conversationID = "convo-embed",
                    senderDID = "did:plc:maya1234567",
                    plaintext = postPayloadJson,
                    sentAt = Date(5000L),
                    epoch = 1L,
                    sequenceNumber = 1L,
                )
            every { mlsSdkManager.observeConversationsForOwner(userDid) } returns flowOf(listOf(mlsConvo))
            every { mlsSdkManager.peekMessagesSnapshot("convo-embed") } returns listOf(msgEntity)

            val combined = unifiedChatRepository.conversations(userDid).first()
            assertEquals(1, combined.size)
            assertEquals("Shared a post by @maya.bsky.social", combined.single().lastMessagePreview)
        }
}
