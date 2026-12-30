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
import java.util.concurrent.atomic.AtomicInteger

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
            assertEquals("plaintextExpired changes rawText and must invalidate cache entry", 2, parseCount.get())
            item =
                vm.uiState.value.messages
                    .single()
            assertEquals("🔒 Message expired (forward secrecy)", item.text)
            assertEquals(ParsedMlsMessage.PlainText("🔒 Message expired (forward secrecy)"), item.parsedMessage)
            assertNull(item.replyTo)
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
        }
}
