package blue.catbird.feature.chat

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.domain.model.MessageDeliveryStatus
import blue.catbird.mls.MLSMessageProcessor
import blue.catbird.mls.MlsSdkManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Date

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationDetailOptimisticSendQueueTest {
    private val testDispatcher = StandardTestDispatcher()
    private val mlsSdkManager: MlsSdkManager = mockk(relaxed = true)
    private val sessionManager: SessionManager = mockk(relaxed = true)
    private val messageProcessor: MLSMessageProcessor = mockk(relaxed = true)
    private val entities = MutableStateFlow<List<MessageEntity>>(emptyList())

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { sessionManager.getSession() } returns
            mockk(relaxed = true) {
                every { did } returns "did:plc:me"
            }
        every { mlsSdkManager.observeConversation(any()) } returns emptyFlow()
        every { mlsSdkManager.observeReactions(any()) } returns emptyFlow()
        every { mlsSdkManager.getConversationSnapshot(any()) } returns null
        every { mlsSdkManager.observeMessages(any()) } returns entities
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun entity(
        id: String,
        text: String,
        seq: Long,
        own: Boolean = true,
    ) = MessageEntity(
        messageID = id,
        currentUserDID = "did:plc:me",
        conversationID = "convo-1",
        senderDID = if (own) "did:plc:me" else "did:plc:other",
        plaintext = text,
        sentAt = Date(1_700_000_000_000L + seq * 1_000L),
        epoch = 1L,
        sequenceNumber = seq,
        isSent = own,
        isDelivered = true,
        processingState = "delivered",
    )

    private fun createViewModel() =
        ConversationDetailViewModel(
            savedStateHandle = SavedStateHandle(mapOf("conversationId" to "convo-1")),
            mlsSdkManager = mlsSdkManager,
            sessionManager = sessionManager,
            messageProcessor = messageProcessor,
            mlsClient = mockk(relaxed = true),
            mlsImageSender = mockk(relaxed = true),
            mlsImageCache = mockk(relaxed = true),
            blockCoordinator = mockk(relaxed = true),
            moderationRepository = mockk(relaxed = true),
            ioDispatcher = testDispatcher,
            applicationScope = CoroutineScope(testDispatcher),
        )

    @Test
    fun `sendMessage appends pending bubble immediately and keeps isSending false`() =
        runTest {
            val gate = CompletableDeferred<MessageEntity>()
            coEvery { messageProcessor.sendMessage("convo-1", "hello", null) } coAnswers { gate.await() }

            val vm = createViewModel()
            advanceUntilIdle()

            vm.sendMessage("hello")
            runCurrent()

            assertFalse(vm.uiState.value.isSending)
            assertEquals(1, vm.uiState.value.messages.size)
            val pending =
                vm.uiState.value.messages
                    .single()
            assertEquals("hello", pending.text)
            assertEquals(MessageDeliveryStatus.PENDING, pending.deliveryStatus)
            assertTrue(pending.isOwn)

            gate.complete(entity("srv-1", "hello", seq = 1L))
            advanceUntilIdle()
        }

    @Test
    fun `sending three messages quickly delivers in strict FIFO order without duplicates`() =
        runTest {
            val gates = List(3) { CompletableDeferred<MessageEntity>() }
            val startedTexts = mutableListOf<String>()
            coEvery { messageProcessor.sendMessage("convo-1", any(), null) } coAnswers {
                startedTexts += secondArg<String>()
                gates[startedTexts.lastIndex].await()
            }

            val vm = createViewModel()
            advanceUntilIdle()

            listOf("one", "two", "three").forEach(vm::sendMessage)
            runCurrent()

            val initial = vm.uiState.value.messages
            assertEquals(listOf("one", "two", "three"), initial.map { it.text })
            assertTrue(initial.all { it.deliveryStatus == MessageDeliveryStatus.PENDING })
            assertEquals(listOf("one"), startedTexts)

            val e1 = entity("srv-1", "one", seq = 1L)
            gates[0].complete(e1)
            runCurrent()
            assertEquals(listOf("one", "two"), startedTexts)

            entities.value = listOf(e1)
            runCurrent()
            val afterFirst = vm.uiState.value.messages
            assertEquals(listOf("one", "two", "three"), afterFirst.map { it.text })
            assertEquals(
                listOf(MessageDeliveryStatus.DELIVERED, MessageDeliveryStatus.PENDING, MessageDeliveryStatus.PENDING),
                afterFirst.map { it.deliveryStatus },
            )

            val e2 = entity("srv-2", "two", seq = 2L)
            val e3 = entity("srv-3", "three", seq = 3L)
            gates[1].complete(e2)
            runCurrent()
            assertEquals(listOf("one", "two", "three"), startedTexts)
            gates[2].complete(e3)
            runCurrent()

            entities.value = listOf(e3, e2, e1)
            advanceUntilIdle()

            val finalMessages = vm.uiState.value.messages
            assertEquals(listOf("srv-1", "srv-2", "srv-3"), finalMessages.map { it.id })
            assertEquals(listOf("one", "two", "three"), finalMessages.map { it.text })
            assertTrue(finalMessages.all { it.deliveryStatus == MessageDeliveryStatus.DELIVERED })
        }

    @Test
    fun `reconciles without duplicate even when observeMessages emits before sendMessage returns`() =
        runTest {
            val gate = CompletableDeferred<MessageEntity>()
            val delivered = entity("srv-early", "fast", seq = 1L)
            coEvery { messageProcessor.sendMessage("convo-1", "fast", null) } coAnswers { gate.await() }

            val vm = createViewModel()
            advanceUntilIdle()

            vm.sendMessage("fast")
            runCurrent()

            // Store emits the real entity before sendMessage returns.
            entities.value = listOf(delivered)
            runCurrent()

            gate.complete(delivered)
            advanceUntilIdle()

            assertEquals(
                listOf("srv-early"),
                vm.uiState.value.messages
                    .map { it.id },
            )
            assertEquals(1, vm.uiState.value.messages.size)
        }

    @Test
    fun `failed queued send switches to FAILED_RETRYABLE and retries in place to one delivered message`() =
        runTest {
            var attempt = 0
            val retryGate = CompletableDeferred<MessageEntity>()
            coEvery { messageProcessor.sendMessage("convo-1", "retry me", null) } coAnswers {
                attempt += 1
                if (attempt == 1) {
                    throw IllegalStateException("Network drop")
                } else {
                    retryGate.await()
                }
            }

            val vm = createViewModel()
            advanceUntilIdle()

            vm.sendMessage("retry me")
            advanceUntilIdle()

            assertEquals(1, vm.uiState.value.messages.size)
            val failed =
                vm.uiState.value.messages
                    .single()
            assertEquals("retry me", failed.text)
            assertEquals(MessageDeliveryStatus.FAILED_RETRYABLE, failed.deliveryStatus)

            // Retry updates the same bubble in place to PENDING and ignores double tap.
            vm.retryMessage(failed.id)
            vm.retryMessage(failed.id)
            runCurrent()

            assertEquals(1, vm.uiState.value.messages.size)
            val retrying =
                vm.uiState.value.messages
                    .single()
            assertEquals(failed.id, retrying.id)
            assertEquals(MessageDeliveryStatus.PENDING, retrying.deliveryStatus)

            val delivered = entity("srv-retried", "retry me", seq = 1L)
            retryGate.complete(delivered)
            entities.value = listOf(delivered)
            advanceUntilIdle()

            assertEquals(
                listOf("srv-retried"),
                vm.uiState.value.messages
                    .map { it.id },
            )
            assertEquals(
                MessageDeliveryStatus.DELIVERED,
                vm.uiState.value.messages
                    .single()
                    .deliveryStatus,
            )
            coVerify(exactly = 2) { messageProcessor.sendMessage("convo-1", "retry me", null) }
        }
}
