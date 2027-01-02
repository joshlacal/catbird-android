package blue.catbird.mls

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.chat.ChatEventBus
import blue.catbird.data.chat.CurrentConvoTracker
import blue.catbird.data.chat.UnreadCountsHolder
import blue.catbird.data.local.db.dao.BlueskyConversationDao
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.data.local.db.entity.MembershipEventEntity
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.data.repository.UnifiedChatRepository
import blue.catbird.di.MLSModule
import blue.catbird.domain.model.UnifiedConversation
import blue.catbird.feature.chat.AddMemberViewModel
import blue.catbird.feature.chat.ConversationDetailViewModel
import blue.catbird.feature.chat.MemberHistoryViewModel
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Date
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext

@OptIn(ExperimentalCoroutinesApi::class)
class MlsMemberSnapshotDispatcherTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var mainExecutor: ExecutorService
    private lateinit var ioExecutor: ExecutorService
    private lateinit var mainDispatcher: TimingSingleThreadDispatcher
    private lateinit var ioDispatcher: CoroutineDispatcher

    @Before
    fun setUp() {
        mainExecutor =
            Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, MAIN_THREAD_NAME).apply { isDaemon = true }
            }
        ioExecutor =
            Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, IO_THREAD_NAME).apply { isDaemon = true }
            }
        mainDispatcher = TimingSingleThreadDispatcher(mainExecutor)
        ioDispatcher = ioExecutor.asCoroutineDispatcher()
        Dispatchers.setMain(mainDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        mainExecutor.shutdownNow()
        ioExecutor.shutdownNow()
    }

    @Test
    fun `MlsSdkManager async snapshot methods run client listMembers on ioDispatcher`() =
        runBlocking {
            val filesDir = File(tempFolder.root, "files").apply { mkdirs() }
            val dbDir = File(tempFolder.root, "databases").apply { mkdirs() }
            val mgr =
                MlsSdkManager.forTesting(
                    filesDir = filesDir,
                    databasesDir = dbDir,
                    keyStore = mockk(relaxed = true),
                    transport = mockk(relaxed = true),
                    mlsOptInProvider = { true },
                    ioDispatcher = ioDispatcher,
                )
            val observedThreads = CopyOnWriteArrayList<String>()
            val client = mockk<CatbirdMlsClient>(relaxed = true)
            every { client.listMembers("convo-async") } answers {
                observedThreads.add(Thread.currentThread().name)
                listOf("did:plc:alice", "did:plc:bob")
            }
            mgr.setActiveClientForTesting(client, "did:plc:alice")

            withContext(mainDispatcher) {
                val all = mgr.getMembersSnapshotAsync("convo-async")
                val active = mgr.getActiveMembersSnapshotAsync("convo-async")
                val single = mgr.getMemberSnapshotAsync("convo-async", "did:plc:bob")

                assertEquals(2, all.size)
                assertEquals(2, active.size)
                assertNotNull(single)
                assertEquals("did:plc:bob", single?.did)
            }

            assertEquals(3, observedThreads.size)
            assertTrue(
                "Expected all async snapshot calls on $IO_THREAD_NAME, got $observedThreads",
                observedThreads.all { it.startsWith(IO_THREAD_NAME) },
            )
            assertFalse(observedThreads.any { it.startsWith(MAIN_THREAD_NAME) })
        }

    @Test
    fun `UnifiedChatRepository conversations offloads getActiveMembersSnapshot off main thread`() =
        runBlocking {
            val observedThreads = CopyOnWriteArrayList<String>()
            val mlsSdkManager = mockk<MlsSdkManager>(relaxed = true)
            val blueskyDao = mockk<BlueskyConversationDao>(relaxed = true)
            val chatEventBus = mockk<ChatEventBus>(relaxed = true)
            val convo = sampleConversation("mls-1", "Group Chat", 5000L)
            val members = listOf(sampleMember("mls-1", "did:plc:a"), sampleMember("mls-1", "did:plc:b"), sampleMember("mls-1", "did:plc:c"))

            every { chatEventBus.events } returns MutableSharedFlow()
            every { mlsSdkManager.mlsEnabledFlow } returns MutableStateFlow(true)
            every { mlsSdkManager.workspaceChannelIdsFlow } returns MutableStateFlow(emptySet())
            every { mlsSdkManager.observeConversationsForOwner("did:plc:user") } returns flowOf(listOf(convo))
            every { mlsSdkManager.peekMessagesSnapshot("mls-1") } returns emptyList()
            every { mlsSdkManager.getActiveMembersSnapshot("mls-1") } answers {
                observedThreads.add(Thread.currentThread().name)
                members
            }
            every { blueskyDao.getConversations("did:plc:user", any()) } returns flowOf(emptyList())

            val repo = createUnifiedChatRepository(mlsSdkManager, blueskyDao, chatEventBus)
            val emitted =
                withContext(mainDispatcher) {
                    repo.conversations("did:plc:user").first()
                }

            assertEquals(1, emitted.size)
            val mlsItem = emitted.first() as UnifiedConversation.Mls
            assertEquals(3, mlsItem.memberCount)
            assertTrue(mlsItem.isGroup)
            assertEquals(1, observedThreads.size)
            assertTrue("Expected $IO_THREAD_NAME, got $observedThreads", observedThreads.all { it.startsWith(IO_THREAD_NAME) })
            assertFalse(observedThreads.any { it.startsWith(MAIN_THREAD_NAME) })
        }

    @Test
    fun `ConversationDetailViewModel loadConversationInfo offloads getActiveMembersSnapshot off main thread`() =
        runBlocking {
            val observedThreads = CopyOnWriteArrayList<String>()
            val latch = CountDownLatch(1)
            val mlsSdkManager = mockk<MlsSdkManager>(relaxed = true)
            val sessionManager = mockk<SessionManager>(relaxed = true)
            val convo = sampleConversation("convo-detail", "Project Room", 4000L)
            val members =
                listOf(
                    sampleMember("convo-detail", "did:plc:me", displayName = "Me"),
                    sampleMember("convo-detail", "did:plc:alice", displayName = "Alice"),
                    sampleMember("convo-detail", "did:plc:bob", displayName = "Bob"),
                )

            every { sessionManager.getSession() } returns SessionData(did = "did:plc:me", email = null, handle = null)
            every { mlsSdkManager.observeMessages(any()) } returns emptyFlow()
            every { mlsSdkManager.observeReactions(any()) } returns emptyFlow()
            every { mlsSdkManager.observeMembers(any()) } returns emptyFlow()
            every { mlsSdkManager.observeConversation(any()) } returns flowOf(convo)
            every { mlsSdkManager.observePeerRepinAlerts() } returns emptyFlow()
            every { mlsSdkManager.observeWitnessAnomaly() } returns emptyFlow()
            every { mlsSdkManager.observeConversationSecurityNotices(any()) } returns emptyFlow()
            every { mlsSdkManager.getConversationSnapshot("convo-detail") } returns convo
            every { mlsSdkManager.getActiveMembersSnapshot("convo-detail") } answers {
                observedThreads.add(Thread.currentThread().name)
                latch.countDown()
                members
            }

            val vm =
                withContext(mainDispatcher) {
                    ConversationDetailViewModel(
                        savedStateHandle = SavedStateHandle(mapOf("conversationId" to "convo-detail")),
                        mlsSdkManager = mlsSdkManager,
                        sessionManager = sessionManager,
                        messageProcessor = mockk(relaxed = true),
                        mlsClient = mockk(relaxed = true),
                        mlsImageSender = mockk(relaxed = true),
                        mlsImageCache = mockk(relaxed = true),
                        blockCoordinator = mockk(relaxed = true),
                        moderationRepository = mockk(relaxed = true),
                        ioDispatcher = ioDispatcher,
                        applicationScope = CoroutineScope(ioDispatcher),
                    )
                }

            assertTrue("Timed out waiting for loadConversationInfo", latch.await(5, TimeUnit.SECONDS))
            val state = withTimeout(5_000L) { vm.uiState.first { it.memberCount == 3 } }
            assertTrue(state.isGroup)
            assertEquals(1, observedThreads.size)
            assertTrue("Expected $IO_THREAD_NAME, got $observedThreads", observedThreads.all { it.startsWith(IO_THREAD_NAME) })
            assertFalse(observedThreads.any { it.startsWith(MAIN_THREAD_NAME) })
        }

    @Test
    fun `AddMemberViewModel loadExistingMembers offloads getActiveMembersSnapshot off main thread`() =
        runBlocking {
            val observedThreads = CopyOnWriteArrayList<String>()
            val latch = CountDownLatch(1)
            val mlsSdkManager = mockk<MlsSdkManager>(relaxed = true)
            every { mlsSdkManager.getActiveMembersSnapshot("convo-add") } answers {
                observedThreads.add(Thread.currentThread().name)
                latch.countDown()
                listOf(sampleMember("convo-add", "did:plc:existing"))
            }

            withContext(mainDispatcher) {
                AddMemberViewModel(
                    savedStateHandle = SavedStateHandle(mapOf("conversationId" to "convo-add")),
                    searchRepository = mockk<SearchRepository>(relaxed = true),
                    mlsSdkManager = mlsSdkManager,
                    mlsClient = mockk(relaxed = true),
                    ioDispatcher = ioDispatcher,
                )
            }

            assertTrue("Timed out waiting for loadExistingMembers", latch.await(5, TimeUnit.SECONDS))
            assertEquals(1, observedThreads.size)
            assertTrue("Expected $IO_THREAD_NAME, got $observedThreads", observedThreads.all { it.startsWith(IO_THREAD_NAME) })
            assertFalse(observedThreads.any { it.startsWith(MAIN_THREAD_NAME) })
        }

    @Test
    fun `MemberHistoryViewModel observeEvents offloads getMembersSnapshot off main thread`() =
        runBlocking {
            val observedThreads = CopyOnWriteArrayList<String>()
            val mlsSdkManager = mockk<MlsSdkManager>(relaxed = true)
            val event =
                MembershipEventEntity(
                    id = "evt-1",
                    conversationID = "convo-hist",
                    currentUserDID = "did:plc:me",
                    memberDID = "did:plc:alice",
                    eventType = MembershipEventEntity.EVENT_JOINED,
                    timestamp = Date(1234L),
                    epoch = 2L,
                )
            every { mlsSdkManager.observeMembershipEvents("convo-hist") } returns flowOf(listOf(event))
            every { mlsSdkManager.getMembersSnapshot("convo-hist") } answers {
                observedThreads.add(Thread.currentThread().name)
                listOf(sampleMember("convo-hist", "did:plc:alice", displayName = "Alice"))
            }

            val vm =
                withContext(mainDispatcher) {
                    MemberHistoryViewModel(
                        savedStateHandle = SavedStateHandle(mapOf("conversationId" to "convo-hist")),
                        mlsSdkManager = mlsSdkManager,
                        ioDispatcher = ioDispatcher,
                    )
                }

            val state = withTimeout(5_000L) { vm.uiState.first { !it.isLoading } }
            assertEquals(1, state.events.size)
            assertEquals("Alice", state.events.first().memberDisplay)
            assertEquals(1, observedThreads.size)
            assertTrue("Expected $IO_THREAD_NAME, got $observedThreads", observedThreads.all { it.startsWith(IO_THREAD_NAME) })
            assertFalse(observedThreads.any { it.startsWith(MAIN_THREAD_NAME) })
        }

    @Test
    fun `MLSGroupEnumerator listConversationSnapshots offloads getMembersSnapshot off main thread`() =
        runBlocking {
            val observedThreads = CopyOnWriteArrayList<String>()
            val mlsSdkManager = mockk<MlsSdkManager>(relaxed = true)
            val convos = listOf(sampleConversation("c1", "Chat 1", 1000L), sampleConversation("c2", "Chat 2", 2000L))
            every { mlsSdkManager.conversationsFlow } returns MutableStateFlow(convos)
            every { mlsSdkManager.getMembersSnapshot(any()) } answers {
                observedThreads.add(Thread.currentThread().name)
                val id = firstArg<String>()
                listOf(sampleMember(id, "did:plc:member-$id"))
            }

            val enumerator = MLSModule.provideMLSGroupEnumerator(mlsSdkManager, ioDispatcher)
            val snapshots =
                withContext(mainDispatcher) {
                    enumerator.listConversationSnapshots()
                }

            assertEquals(2, snapshots.size)
            assertEquals(listOf("did:plc:member-c1"), snapshots[0].memberDids)
            assertEquals(listOf("did:plc:member-c2"), snapshots[1].memberDids)
            assertEquals(2, observedThreads.size)
            assertTrue("Expected $IO_THREAD_NAME, got $observedThreads", observedThreads.all { it.startsWith(IO_THREAD_NAME) })
            assertFalse(observedThreads.any { it.startsWith(MAIN_THREAD_NAME) })
        }

    @Test
    fun `benchmark UnifiedChatRepository main-thread stall stays near zero for 50 and 200 conversations`() =
        runBlocking {
            // Warm up Flow/MockK machinery before measuring.
            runConversationBenchmark(conversationCount = 1, simulatedLatencyMs = 0L)
            for (count in listOf(50, 200)) {
                val (mainThreadMs, emitted) = runConversationBenchmark(count, simulatedLatencyMs = 2L)
                println("MLS_BENCHMARK count=$count mainThreadBlockMs=%.3f".format(mainThreadMs))
                assertEquals(count, emitted.size)
                assertEquals("mls-${count - 1}", emitted.first().id)
                assertEquals("mls-0", emitted.last().id)
                assertTrue(
                    "Expected O(1) main-thread blocking well below ${count * 2}ms for $count conversations, " +
                        "was ${"%.3f".format(mainThreadMs)}ms",
                    mainThreadMs < 50.0,
                )
            }
        }

    private suspend fun runConversationBenchmark(
        conversationCount: Int,
        simulatedLatencyMs: Long,
    ): Pair<Double, List<UnifiedConversation>> {
        val mlsSdkManager = mockk<MlsSdkManager>(relaxed = true)
        val blueskyDao = mockk<BlueskyConversationDao>(relaxed = true)
        val chatEventBus = mockk<ChatEventBus>(relaxed = true)
        val conversations =
            (0 until conversationCount).map { idx ->
                sampleConversation("mls-$idx", "Conversation $idx", 10_000L + idx)
            }

        every { chatEventBus.events } returns MutableSharedFlow()
        every { mlsSdkManager.mlsEnabledFlow } returns MutableStateFlow(true)
        every { mlsSdkManager.workspaceChannelIdsFlow } returns MutableStateFlow(emptySet())
        every { mlsSdkManager.observeConversationsForOwner("did:plc:bench") } returns flowOf(conversations)
        every { mlsSdkManager.peekMessagesSnapshot(any()) } returns emptyList()
        every { mlsSdkManager.getActiveMembersSnapshot(any()) } answers {
            Thread.sleep(simulatedLatencyMs)
            val id = firstArg<String>()
            listOf(sampleMember(id, "did:plc:a"), sampleMember(id, "did:plc:b"))
        }
        every { blueskyDao.getConversations("did:plc:bench", any()) } returns flowOf(emptyList())

        val repo = createUnifiedChatRepository(mlsSdkManager, blueskyDao, chatEventBus)
        val conversationsFlow = repo.conversations("did:plc:bench")
        // Warm up single-thread executor before resetting timer.
        withContext(mainDispatcher) { Unit }
        mainDispatcher.resetElapsedNanos()

        val emitted =
            withContext(mainDispatcher) {
                conversationsFlow.first()
            }
        val mainThreadMs = mainDispatcher.elapsedNanos() / 1_000_000.0
        return mainThreadMs to emitted
    }

    private fun createUnifiedChatRepository(
        mlsSdkManager: MlsSdkManager,
        blueskyDao: BlueskyConversationDao,
        chatEventBus: ChatEventBus,
    ): UnifiedChatRepository =
        UnifiedChatRepository(
            mlsSdkManager = mlsSdkManager,
            blueskyConversationDao = blueskyDao,
            blueskyRepo = mockk<BlueskyConversationRepository>(relaxed = true),
            sessionManager = mockk(relaxed = true),
            currentConvoTracker = CurrentConvoTracker(),
            unreadCountsHolder = mockk<UnreadCountsHolder>(relaxed = true),
            chatEventBus = chatEventBus,
            scope = CoroutineScope(ioDispatcher),
            ioDispatcher = ioDispatcher,
        )

    private fun sampleConversation(
        id: String,
        title: String,
        lastMessageMs: Long,
    ): ConversationEntity =
        ConversationEntity(
            conversationID = id,
            currentUserDID = "did:plc:user",
            groupId = byteArrayOf(1, 2, 3),
            epoch = 1L,
            title = title,
            createdAt = Date(1000L),
            updatedAt = Date(lastMessageMs),
            lastMessageAt = Date(lastMessageMs),
            isActive = true,
        )

    private fun sampleMember(
        conversationId: String,
        did: String,
        displayName: String? = null,
    ): MemberEntity =
        MemberEntity(
            memberID = "$conversationId:$did",
            conversationID = conversationId,
            currentUserDID = "did:plc:user",
            did = did,
            displayName = displayName,
            leafIndex = 0,
            addedAt = Date(1000L),
            updatedAt = Date(1000L),
            isActive = true,
        )

    private class TimingSingleThreadDispatcher(
        private val executor: ExecutorService,
    ) : CoroutineDispatcher() {
        private val totalNanos = AtomicLong(0L)

        override fun dispatch(
            context: CoroutineContext,
            block: Runnable,
        ) {
            executor.execute {
                val start = System.nanoTime()
                try {
                    block.run()
                } finally {
                    totalNanos.addAndGet(System.nanoTime() - start)
                }
            }
        }

        fun resetElapsedNanos() {
            totalNanos.set(0L)
        }

        fun elapsedNanos(): Long = totalNanos.get()
    }

    companion object {
        private const val MAIN_THREAD_NAME = "mls-test-main"
        private const val IO_THREAD_NAME = "mls-test-io"
    }
}
