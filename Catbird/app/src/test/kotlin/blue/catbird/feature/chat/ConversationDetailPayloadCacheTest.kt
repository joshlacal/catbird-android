package blue.catbird.feature.chat

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.domain.model.MessageDeliveryStatus
import blue.catbird.mls.MLSReplyRef
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.ParsedMlsMessage
import blue.catbird.mls.parseMlsPayload
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Date
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationDetailPayloadCacheTest {
    private val testDispatcher = StandardTestDispatcher()
    private val mlsSdkManager: MlsSdkManager = mockk(relaxed = true)
    private val sessionManager: SessionManager = mockk(relaxed = true)
    private val entitiesFlow = MutableSharedFlow<List<MessageEntity>>(replay = 1)

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { sessionManager.getSession() } returns
            mockk(relaxed = true) {
                every { did } returns "did:plc:me"
            }
        every { mlsSdkManager.observeConversation(any()) } returns emptyFlow()
        every { mlsSdkManager.observeMembers(any()) } returns emptyFlow()
        every { mlsSdkManager.observeReactions(any()) } returns emptyFlow()
        every { mlsSdkManager.observeConversationSecurityNotices(any()) } returns emptyFlow()
        every { mlsSdkManager.observePeerRepinAlerts() } returns emptyFlow()
        every { mlsSdkManager.observeWitnessAnomaly() } returns emptyFlow()
        every { mlsSdkManager.getConversationSnapshot(any()) } returns null
        every { mlsSdkManager.getActiveMembersSnapshot(any()) } returns emptyList()
        every { mlsSdkManager.observeMessages(any()) } returns entitiesFlow
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun jsonMessageEntity(
        id: String,
        seq: Long,
        text: String = "Message $seq",
        senderDid: String = "did:plc:other#dev1",
        isOwn: Boolean = false,
        isDelivered: Boolean = true,
        processingState: String = "delivered",
        error: String? = null,
        plaintextExpired: Boolean = false,
        replyToId: String? = null,
    ): MessageEntity {
        val replyPart = replyToId?.let { ""","replyTo":{"messageId":"$it"}""" }.orEmpty()
        return MessageEntity(
            messageID = id,
            currentUserDID = "did:plc:me",
            conversationID = "convo-1",
            senderDID = senderDid,
            plaintext = """{"version":1,"messageType":"text","text":"$text"$replyPart}""",
            sentAt = Date(1_700_000_000_000L + seq * 1000L),
            epoch = 1L,
            sequenceNumber = seq,
            isDelivered = isDelivered,
            isSent = isOwn,
            error = error,
            processingState = processingState,
            plaintextExpired = plaintextExpired,
        )
    }

    private fun createViewModel(): ConversationDetailViewModel =
        ConversationDetailViewModel(
            savedStateHandle = SavedStateHandle(mapOf("conversationId" to "convo-1")),
            mlsSdkManager = mlsSdkManager,
            sessionManager = sessionManager,
            messageProcessor = mockk(relaxed = true),
            mlsClient = mockk(relaxed = true),
            mlsImageSender = mockk(relaxed = true),
            mlsImageCache = mockk(relaxed = true),
            blockCoordinator = mockk(relaxed = true),
            moderationRepository = mockk(relaxed = true),
            ioDispatcher = testDispatcher,
            applicationScope = CoroutineScope(testDispatcher),
        )

    private fun countingCache(parseCount: AtomicInteger): MlsPayloadParseCache =
        MlsPayloadParseCache(
            parser = { raw ->
                parseCount.incrementAndGet()
                parseMlsPayload(raw)
            },
        )

    private fun memberEntity(
        did: String,
        displayName: String,
        leafIndex: Int,
        now: Date,
    ): MemberEntity =
        MemberEntity(
            memberID = "convo-1:$did",
            conversationID = "convo-1",
            currentUserDID = "did:plc:me",
            did = did,
            displayName = displayName,
            leafIndex = leafIndex,
            addedAt = now,
            updatedAt = now,
        )

    @Test
    fun `status, error, isDelivered, and plaintextExpired transitions reflect immediately while unchanged text hits cache`() =
        runTest {
            val parseCount = AtomicInteger(0)
            val initial =
                jsonMessageEntity(
                    id = "m1",
                    seq = 1L,
                    text = "Hello world",
                    senderDid = "did:plc:me",
                    isOwn = true,
                    isDelivered = false,
                    processingState = "pending",
                    replyToId = "m0",
                )
            entitiesFlow.tryEmit(listOf(initial))

            val vm = createViewModel()
            vm.payloadParseCache = countingCache(parseCount)
            advanceUntilIdle()

            assertEquals(1, parseCount.get())
            assertEquals(1, vm.payloadParseCache.size())
            assertEquals(initial.displayText, vm.payloadParseCache.cachedRawText("m1"))
            var item =
                vm.uiState.value.messages
                    .single()
            assertEquals(MessageDeliveryStatus.PENDING, item.deliveryStatus)
            assertFalse(item.isDelivered)
            assertNull(item.errorMessage)
            assertEquals(ParsedMlsMessage.PlainText("Hello world"), item.parsedMessage)
            assertEquals(MLSReplyRef("m0"), item.replyTo)

            entitiesFlow.tryEmit(listOf(initial.copy(processingState = "failed_retryable", error = "Network timeout", isDelivered = false)))
            advanceUntilIdle()
            assertEquals("Unchanged message text must hit parse cache", 1, parseCount.get())
            item =
                vm.uiState.value.messages
                    .single()
            assertEquals(MessageDeliveryStatus.FAILED_RETRYABLE, item.deliveryStatus)
            assertEquals("Network timeout", item.errorMessage)
            assertFalse(item.isDelivered)

            entitiesFlow.tryEmit(listOf(initial.copy(processingState = "delivered", error = null, isDelivered = true)))
            advanceUntilIdle()
            assertEquals("Delivery transition with unchanged text must hit parse cache", 1, parseCount.get())
            item =
                vm.uiState.value.messages
                    .single()
            assertEquals(MessageDeliveryStatus.DELIVERED, item.deliveryStatus)
            assertNull(item.errorMessage)
            assertTrue(item.isDelivered)

            entitiesFlow.tryEmit(listOf(initial.copy(processingState = "delivered", isDelivered = true, plaintextExpired = true)))
            advanceUntilIdle()
            assertEquals("Expired message must not re-parse or re-cache placeholder", 1, parseCount.get())
            assertFalse("Expired message entry must be evicted from cache", vm.payloadParseCache.containsMessage("m1"))
            assertNull("Expired message rawText must be discarded from cache", vm.payloadParseCache.cachedRawText("m1"))
            assertEquals(0, vm.payloadParseCache.size())
            item =
                vm.uiState.value.messages
                    .single()
            assertEquals("🔒 Message expired (forward secrecy)", item.text)
            assertEquals(ParsedMlsMessage.PlainText("🔒 Message expired (forward secrecy)"), item.parsedMessage)
            assertNull(item.replyTo)
        }

    @Test
    fun `discards prior entries for changed, expired, and removed messages while unchanged delivery updates hit cache`() =
        runTest {
            val parseCount = AtomicInteger(0)
            val m1Original = jsonMessageEntity(id = "m1", seq = 1L, text = "Top secret v1", isOwn = true)
            val m2 = jsonMessageEntity(id = "m2", seq = 2L, text = "Message to be deleted")
            val m3 =
                jsonMessageEntity(
                    id = "m3",
                    seq = 3L,
                    text = "Unchanged message",
                    senderDid = "did:plc:me",
                    isOwn = true,
                    isDelivered = false,
                    processingState = "pending",
                )
            entitiesFlow.tryEmit(listOf(m3, m2, m1Original))

            val vm = createViewModel()
            vm.payloadParseCache = countingCache(parseCount)
            advanceUntilIdle()

            assertEquals(3, parseCount.get())
            assertEquals(3, vm.payloadParseCache.size())
            assertEquals(m1Original.displayText, vm.payloadParseCache.cachedRawText("m1"))
            assertEquals(m2.displayText, vm.payloadParseCache.cachedRawText("m2"))
            assertEquals(m3.displayText, vm.payloadParseCache.cachedRawText("m3"))

            // Change m1 text while updating only delivery state on m3: m1 replaces prior entry in place, m3 hits cache.
            val m1Updated = jsonMessageEntity(id = "m1", seq = 1L, text = "Updated body v2", isOwn = true)
            val m3Delivered = m3.copy(isDelivered = true, processingState = "delivered")
            entitiesFlow.tryEmit(listOf(m3Delivered, m2, m1Updated))
            advanceUntilIdle()

            assertEquals("Only changed m1 should parse; unchanged m2 and delivery-updated m3 must hit cache", 4, parseCount.get())
            assertEquals("Changed message must replace prior entry rather than retaining both", 3, vm.payloadParseCache.size())
            assertEquals(m1Updated.displayText, vm.payloadParseCache.cachedRawText("m1"))
            assertEquals(m3Delivered.displayText, vm.payloadParseCache.cachedRawText("m3"))
            assertEquals(
                MessageDeliveryStatus.DELIVERED,
                vm.uiState.value.messages
                    .first { it.id == "m3" }
                    .deliveryStatus,
            )

            // Expire m1, remove m2, and update delivery state on m3: prior m1 and m2 entries are gone while m3 hits cache.
            val m1Expired = m1Updated.copy(plaintextExpired = true)
            val m3Failed = m3Delivered.copy(isDelivered = false, processingState = "failed_retryable", error = "Retry")
            entitiesFlow.tryEmit(listOf(m3Failed, m1Expired))
            advanceUntilIdle()

            assertEquals("Expired m1, removed m2, and delivery-updated m3 must incur 0 new parses", 4, parseCount.get())
            assertFalse("Expired m1 must be evicted from cache", vm.payloadParseCache.containsMessage("m1"))
            assertNull(vm.payloadParseCache.cachedRawText("m1"))
            assertFalse("Removed m2 must be evicted from cache", vm.payloadParseCache.containsMessage("m2"))
            assertNull(vm.payloadParseCache.cachedRawText("m2"))
            assertEquals(1, vm.payloadParseCache.size())
            assertTrue(vm.payloadParseCache.containsMessage("m3"))
            assertEquals(
                MessageDeliveryStatus.FAILED_RETRYABLE,
                vm.uiState.value.messages
                    .first { it.id == "m3" }
                    .deliveryStatus,
            )

            // Re-parsing m1's old plaintext on the cache must be a cache miss, confirming the old entry was truly evicted.
            vm.payloadParseCache.getOrParse("m1", m1Original.displayText)
            assertEquals(5, parseCount.get())
        }

    @Test
    fun `late parses finishing after remove, retainOnly, clear, or close do not resurrect evicted entries`() {
        fun assertCleanupBlocksLateParse(cleanup: (MlsPayloadParseCache) -> Unit) {
            val parseStarted = CountDownLatch(1)
            val allowFinish = CountDownLatch(1)
            val cache =
                MlsPayloadParseCache(
                    parser = { raw ->
                        parseStarted.countDown()
                        assertTrue(allowFinish.await(5, TimeUnit.SECONDS))
                        parseMlsPayload(raw)
                    },
                )
            val worker =
                thread {
                    cache.getOrParse("m1", """{"version":1,"messageType":"text","text":"secret"}""")
                }
            assertTrue(parseStarted.await(5, TimeUnit.SECONDS))
            cleanup(cache)
            allowFinish.countDown()
            worker.join(5_000)

            assertFalse("Late parse must not resurrect evicted entry", cache.containsMessage("m1"))
            assertNull(cache.cachedRawText("m1"))
            assertEquals(0, cache.size())
        }

        assertCleanupBlocksLateParse { it.remove("m1") }
        assertCleanupBlocksLateParse { it.retainOnly(setOf("m-other")) }
        assertCleanupBlocksLateParse { it.clear() }
        assertCleanupBlocksLateParse { it.close() }
    }

    @Test
    fun `late parse for older rawText does not overwrite newer cached entry for the same messageId`() {
        val oldText = """{"version":1,"messageType":"text","text":"old secret"}"""
        val newText = """{"version":1,"messageType":"text","text":"new replacement"}"""
        val oldParseStarted = CountDownLatch(1)
        val allowOldFinish = CountDownLatch(1)
        val cache =
            MlsPayloadParseCache(
                parser = { raw ->
                    if (raw == oldText) {
                        oldParseStarted.countDown()
                        assertTrue(allowOldFinish.await(5, TimeUnit.SECONDS))
                    }
                    parseMlsPayload(raw)
                },
            )

        val worker = thread { cache.getOrParse("m1", oldText) }
        assertTrue(oldParseStarted.await(5, TimeUnit.SECONDS))

        // Newer text parses and caches first while the older parse is still in flight.
        val newer = cache.getOrParse("m1", newText)
        assertEquals(ParsedMlsMessage.PlainText("new replacement"), newer.message)
        assertEquals(newText, cache.cachedRawText("m1"))

        allowOldFinish.countDown()
        worker.join(5_000)

        assertEquals(1, cache.size())
        assertEquals("Late parse of old text must not overwrite newer entry", newText, cache.cachedRawText("m1"))
    }

    @Test
    fun `senderNames updates reflect immediately without reparsing cached message payload`() {
        val parseCount = AtomicInteger(0)
        val cache =
            MlsPayloadParseCache(
                parser = { raw ->
                    parseCount.incrementAndGet()
                    parseMlsPayload(raw)
                },
            )
        val entity = jsonMessageEntity(id = "m1", seq = 1L, text = "Hey team", senderDid = "did:plc:bob#dev2")

        val first = entity.toChatItem("did:plc:me", emptyMap(), cache)
        assertNull(first.senderName)
        assertEquals(1, parseCount.get())

        val second = entity.toChatItem("did:plc:me", mapOf("did:plc:bob" to "Bob"), cache)
        assertEquals("Bob", second.senderName)
        assertEquals(ParsedMlsMessage.PlainText("Hey team"), second.parsedMessage)
        assertEquals("Updated senderNames must not trigger payload reparse", 1, parseCount.get())

        val third = entity.toChatItem("did:plc:me", mapOf("did:plc:bob" to "Robert"), cache)
        assertEquals("Robert", third.senderName)
        assertEquals(1, parseCount.get())
    }

    @Test
    fun `ViewModel reflects group senderNames populated from conversation info while hitting parse cache`() =
        runTest {
            val parseCount = AtomicInteger(0)
            val now = Date()
            val convo =
                ConversationEntity(
                    conversationID = "convo-1",
                    currentUserDID = "did:plc:me",
                    groupId = byteArrayOf(1),
                    epoch = 1L,
                    title = "Group",
                    createdAt = now,
                    updatedAt = now,
                )
            val members =
                listOf(
                    memberEntity("did:plc:me", "Me", 0, now),
                    memberEntity("did:plc:bob", "Bob", 1, now),
                    memberEntity("did:plc:carol", "Carol", 2, now),
                )
            every { mlsSdkManager.getConversationSnapshot("convo-1") } returns convo
            every { mlsSdkManager.getActiveMembersSnapshot("convo-1") } returns members

            val msg = jsonMessageEntity(id = "m1", seq = 1L, text = "Hello group", senderDid = "did:plc:bob#dev1")
            entitiesFlow.tryEmit(listOf(msg))

            val vm = createViewModel()
            vm.payloadParseCache = countingCache(parseCount)
            advanceUntilIdle()

            assertEquals(
                "Bob",
                vm.uiState.value.messages
                    .single()
                    .senderName,
            )
            assertEquals(1, parseCount.get())
        }

    @Test
    fun `regression guard - 200-message window with 1 new message invokes parseMlsPayload O(1) times`() =
        runTest {
            val parseCount = AtomicInteger(0)
            // Rust store order: newest first
            val initial200 =
                (200L downTo 1L).map { seq ->
                    jsonMessageEntity(id = "m-$seq", seq = seq, text = "Message body $seq")
                }
            entitiesFlow.tryEmit(initial200)

            val vm = createViewModel()
            vm.payloadParseCache =
                MlsPayloadParseCache(
                    parser = { raw ->
                        parseCount.incrementAndGet()
                        parseMlsPayload(raw)
                    },
                )
            advanceUntilIdle()

            // Expand window from 50 -> 100 -> 150 -> 200
            repeat(3) {
                vm.loadOlderMessages()
                advanceUntilIdle()
            }
            assertEquals(200, vm.uiState.value.messages.size)
            assertEquals(200, parseCount.get())

            // Incremental emission: 1 new message arrives at head of 200-message window
            val beforeIncremental = parseCount.get()
            val withNewMessage =
                listOf(jsonMessageEntity(id = "m-201", seq = 201L, text = "Brand new message")) + initial200
            entitiesFlow.tryEmit(withNewMessage)
            advanceUntilIdle()

            val incrementalParses = parseCount.get() - beforeIncremental
            assertEquals(200, vm.uiState.value.messages.size)
            assertEquals(
                "m-201",
                vm.uiState.value.messages
                    .last()
                    .id,
            )
            assertTrue(
                "Expected O(1) parseMlsPayload calls for 1 new message in 200-message window, got $incrementalParses",
                incrementalParses <= 1,
            )

            // Repeated emission of identical list with a status-only update incurs 0 parses
            val beforeStatusOnly = parseCount.get()
            entitiesFlow.tryEmit(
                withNewMessage.mapIndexed { idx, entity ->
                    if (idx == 0) entity.copy(isDelivered = false, processingState = "pending") else entity
                },
            )
            advanceUntilIdle()
            assertEquals(0, parseCount.get() - beforeStatusOnly)
        }

    @Test
    fun `cache respects LRU bound, handles malformed JSON tolerantly, and clears on ViewModel onCleared`() =
        runTest {
            val parseCount = AtomicInteger(0)
            val cache =
                MlsPayloadParseCache(
                    maxEntries = 3,
                    parser = { raw ->
                        parseCount.incrementAndGet()
                        parseMlsPayload(raw)
                    },
                )

            // Tolerant decode: malformed JSON & unknown replyTo degrade to PlainText without throwing
            val malformed = cache.getOrParse("m1", "{not valid json")
            assertEquals(ParsedMlsMessage.PlainText("{not valid json"), malformed.message)
            assertNull(malformed.replyTo)

            cache.getOrParse("m2", """{"version":1,"messageType":"text","text":"ok","replyTo":"bad"}""")
            cache.getOrParse("m3", "plain text")
            assertEquals(3, cache.size())

            // Touch m1 so m2 becomes least-recently-used
            cache.getOrParse("m1", "{not valid json")
            assertEquals(3, parseCount.get())

            // Inserting m4 evicts m2 (LRU)
            cache.getOrParse("m4", "fourth")
            assertEquals(3, cache.size())
            assertEquals(4, parseCount.get())

            // m1 is still cached (0 new parses); m2 was evicted (1 new parse)
            cache.getOrParse("m1", "{not valid json")
            assertEquals(4, parseCount.get())
            cache.getOrParse("m2", """{"version":1,"messageType":"text","text":"ok","replyTo":"bad"}""")
            assertEquals(5, parseCount.get())

            // Verify ViewModel.onCleared() clears payloadParseCache
            entitiesFlow.tryEmit(listOf(jsonMessageEntity(id = "m1", seq = 1L)))
            val vm = createViewModel()
            advanceUntilIdle()
            assertEquals(1, vm.payloadParseCache.size())

            val onClearedMethod = ConversationDetailViewModel::class.java.getDeclaredMethod("onCleared")
            onClearedMethod.isAccessible = true
            onClearedMethod.invoke(vm)
            assertEquals(0, vm.payloadParseCache.size())

            // Closed cache must ignore any post-teardown parses rather than repopulating memory.
            vm.payloadParseCache.getOrParse("m-late", """{"version":1,"messageType":"text","text":"late"}""")
            assertEquals(0, vm.payloadParseCache.size())
        }
}
