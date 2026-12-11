package blue.catbird.feature.chat

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.feature.chat.components.CHAT_QUICK_REACTIONS
import blue.catbird.mls.MLSMessageProcessor
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.ParsedMlsMessage
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Date

/** Stitch insight 8ed547af: in-place retry and long-press menu parity for encrypted chats. */
@OptIn(ExperimentalCoroutinesApi::class)
class ConversationDetailRetryAndCopyTest {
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
        own: Boolean,
        state: String = "delivered",
    ) = MessageEntity(
        messageID = id,
        currentUserDID = "did:plc:me",
        conversationID = "convo-1",
        senderDID = if (own) "did:plc:me" else "did:plc:other",
        plaintext = text,
        sentAt = Date(),
        epoch = 1L,
        sequenceNumber = id.removePrefix("m").toLong(),
        isSent = own,
        isDelivered = state == "delivered",
        processingState = state,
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
    fun `retrying a failed message hides the failed row and resends once`() =
        runTest {
            // Rust store order: newest first.
            entities.value =
                listOf(
                    entity("m2", "did you get this", own = true, state = "failed_retryable"),
                    entity("m1", "hi", own = false),
                )
            val vm = createViewModel()
            advanceUntilIdle()
            assertTrue(
                vm.uiState.value.messages
                    .any { it.id == "m2" },
            )

            vm.retryMessage("m2")
            vm.retryMessage("m2") // double tap
            advanceUntilIdle()

            assertEquals(
                listOf("m1"),
                vm.uiState.value.messages
                    .map { it.id },
            )
            coVerify(exactly = 1) { messageProcessor.sendMessage("convo-1", "did you get this", any()) }

            // The store re-emits (e.g. the resend lands as m3); the retried failure stays hidden.
            entities.value =
                listOf(
                    entity("m3", "did you get this", own = true),
                    entity("m2", "did you get this", own = true, state = "failed_retryable"),
                    entity("m1", "hi", own = false),
                )
            advanceUntilIdle()
            assertEquals(
                listOf("m1", "m3"),
                vm.uiState.value.messages
                    .map { it.id },
            )
        }

    @Test
    fun `failed retry restores the row and cannot consume a different draft or reply`() =
        runTest {
            val original = """{"version":1,"messageType":"text","text":"original","replyTo":{"messageId":"parent"}}"""
            entities.value =
                listOf(
                    entity("m2", original, own = true, state = "failed_retryable"),
                    entity("m1", "next parent", own = false),
                )
            coEvery { messageProcessor.sendMessage(any(), any(), any()) } throws IllegalStateException("Offline")
            val vm = createViewModel()
            advanceUntilIdle()
            vm.onComposerTextChanged("next draft")
            vm.setReplyTarget("m1")

            vm.retryMessage("m2")
            advanceUntilIdle()

            coVerify { messageProcessor.sendMessage("convo-1", "original", blue.catbird.mls.MLSReplyRef("parent")) }
            assertTrue(
                vm.uiState.value.messages
                    .any { it.id == "m2" },
            )
            assertEquals("next draft", vm.getDraft())
            assertEquals(
                "m1",
                vm.uiState.value.replyTarget
                    ?.messageId,
            )
        }

    @Test
    fun `retry ignores messages that did not fail`() =
        runTest {
            entities.value = listOf(entity("m1", "hi", own = true))
            val vm = createViewModel()
            advanceUntilIdle()

            vm.retryMessage("m1")
            advanceUntilIdle()

            assertEquals(
                listOf("m1"),
                vm.uiState.value.messages
                    .map { it.id },
            )
            coVerify(exactly = 0) { messageProcessor.sendMessage(any(), any(), any()) }
        }

    @Test
    fun `quick reactions match the Bluesky DM sheet - seven, same order`() {
        assertEquals(listOf("👍", "😆", "❤️", "😢", "😮", "🔥", "🎉"), CHAT_QUICK_REACTIONS)
    }

    @Test
    fun `copy text offers message text and hides the action for blank text`() {
        assertEquals("hello", mlsCopyableText(ParsedMlsMessage.PlainText("hello")))
        assertNull(mlsCopyableText(ParsedMlsMessage.PlainText("   ")))
    }
}
