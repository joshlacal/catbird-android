package blue.catbird.feature.chat

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.mls.MLSBlockCoordinator
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MLSImageCache
import blue.catbird.mls.MLSImageSender
import blue.catbird.mls.MLSMessageProcessor
import blue.catbird.mls.MLSReplyRef
import blue.catbird.mls.MlsSdkManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.util.Date

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationDetailViewModelReplyTest {
    private val testDispatcher = StandardTestDispatcher()

    private val mlsSdkManager: MlsSdkManager = mockk(relaxed = true)
    private val sessionManager: SessionManager = mockk(relaxed = true)
    private val messageProcessor: MLSMessageProcessor = mockk(relaxed = true)
    private val mlsClient: MLSClient = mockk(relaxed = true)
    private val mlsImageSender: MLSImageSender = mockk(relaxed = true)
    private val mlsImageCache: MLSImageCache = mockk(relaxed = true)
    private val blockCoordinator: MLSBlockCoordinator = mockk(relaxed = true)
    private val moderationRepository: ModerationRepository = mockk(relaxed = true)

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
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun parentEntity() =
        MessageEntity(
            messageID = "m1",
            currentUserDID = "did:plc:me",
            conversationID = "convo-1",
            senderDID = "did:plc:other",
            plaintext = "Original message",
            sentAt = Date(),
            epoch = 1L,
            sequenceNumber = 1L,
        )

    private fun createViewModel(): ConversationDetailViewModel {
        every { mlsSdkManager.observeMessages(any()) } returns flowOf(listOf(parentEntity()))
        val savedState = SavedStateHandle(mapOf("conversationId" to "convo-1"))
        return ConversationDetailViewModel(
            savedStateHandle = savedState,
            mlsSdkManager = mlsSdkManager,
            sessionManager = sessionManager,
            messageProcessor = messageProcessor,
            mlsClient = mlsClient,
            mlsImageSender = mlsImageSender,
            mlsImageCache = mlsImageCache,
            blockCoordinator = blockCoordinator,
            moderationRepository = moderationRepository,
            ioDispatcher = testDispatcher,
            applicationScope = CoroutineScope(testDispatcher),
        )
    }

    @Test
    fun `setReplyTarget resolves sender and preview from loaded messages`() =
        runTest {
            val vm = createViewModel()
            advanceUntilIdle()

            vm.setReplyTarget("m1")

            val target = vm.uiState.value.replyTarget
            assertNotNull(target)
            assertEquals("m1", target!!.messageId)
            assertEquals("Original message", target.textPreview)
        }

    @Test
    fun `clearReplyTarget removes an active reply target`() =
        runTest {
            val vm = createViewModel()
            advanceUntilIdle()

            vm.setReplyTarget("m1")
            assertNotNull(vm.uiState.value.replyTarget)

            vm.clearReplyTarget()
            assertNull(vm.uiState.value.replyTarget)
        }

    @Test
    fun `sendMessage with an active reply target passes replyTo and clears the target`() =
        runTest {
            val vm = createViewModel()
            advanceUntilIdle()

            vm.setReplyTarget("m1")
            vm.sendMessage("My reply")
            advanceUntilIdle()

            coVerify(exactly = 1) {
                messageProcessor.sendMessage("convo-1", "My reply", MLSReplyRef("m1"))
            }
            assertNull(vm.uiState.value.replyTarget)
        }

    @Test
    fun `successful send preserves the next draft and reply target`() =
        runTest {
            val sent = CompletableDeferred<MessageEntity>()
            coEvery { messageProcessor.sendMessage(any(), any(), any()) } coAnswers { sent.await() }
            val vm = createViewModel()
            advanceUntilIdle()
            vm.sendMessage("first")
            runCurrent()

            vm.onComposerTextChanged("next draft")
            vm.setReplyTarget("m1")
            sent.complete(parentEntity())
            advanceUntilIdle()

            assertEquals("next draft", vm.getDraft())
            assertEquals(
                "m1",
                vm.uiState.value.replyTarget
                    ?.messageId,
            )
        }

    @Test
    fun `failed send marks queued bubble failed without overwriting newer typing`() =
        runTest {
            val sent = CompletableDeferred<MessageEntity>()
            coEvery { messageProcessor.sendMessage(any(), any(), any()) } coAnswers { sent.await() }
            val vm = createViewModel()
            advanceUntilIdle()
            vm.sendMessage("first")
            runCurrent()

            vm.onComposerTextChanged("next draft")
            sent.completeExceptionally(IllegalStateException("Offline"))
            advanceUntilIdle()

            assertEquals("next draft", vm.getDraft())
            val failed =
                vm.uiState.value.messages
                    .last()
            assertEquals("first", failed.text)
            assertEquals(blue.catbird.domain.model.MessageDeliveryStatus.FAILED_RETRYABLE, failed.deliveryStatus)
        }

    @Test
    fun `sendMessage without a reply target passes null replyTo`() =
        runTest {
            val vm = createViewModel()
            advanceUntilIdle()

            vm.sendMessage("plain message")
            advanceUntilIdle()

            coVerify(exactly = 1) {
                messageProcessor.sendMessage("convo-1", "plain message", null)
            }
        }

    private fun selection(did: String = "did:plc:me") = ChatPhotoSelection.Bluemoji(did, byteArrayOf(1, 2, 3), 128, 96, "Wave")

    @Test
    fun `Bluemoji needs confirmation and sends only reviewed PNG while preserving the text draft`() =
        runTest {
            val vm = createViewModel()
            advanceUntilIdle()
            vm.onComposerTextChanged("Draft stays here")
            val photo = selection()
            vm.reviewPhoto(photo)
            assertEquals(photo, vm.uiState.value.photoForReview)
            coVerify(exactly = 0) {
                mlsImageSender.sendImage(any(), any<ByteArray>(), any(), any(), any(), any(), any(), any())
            }
            vm.sendReviewedPhoto(mockk(), "Edited alt", "A wave")
            vm.sendReviewedPhoto(mockk(), "Duplicate", "No")
            advanceUntilIdle()
            coVerify(exactly = 1) {
                mlsImageSender.sendImage(
                    conversationId = "convo-1",
                    imageBytes = photo.png,
                    width = 128,
                    height = 96,
                    altText = "Edited alt",
                    caption = "A wave",
                    contentType = "image/png",
                )
            }
            assertNull(vm.uiState.value.photoForReview)
            assertEquals("Draft stays here", vm.getDraft())
        }

    @Test
    fun `cancel and account changes discard Bluemoji before sending`() =
        runTest {
            val vm = createViewModel()
            advanceUntilIdle()
            vm.reviewPhoto(selection("did:plc:other"))
            assertNull(vm.uiState.value.photoForReview)
            vm.reviewPhoto(selection())
            vm.reviewPhoto(null)
            vm.sendReviewedPhoto(mockk(), "Cancelled", "")
            vm.reviewPhoto(selection())
            every { sessionManager.getSession() } returns null
            vm.sendReviewedPhoto(mockk(), "Stale", "")
            advanceUntilIdle()
            assertNull(vm.uiState.value.photoForReview)
            coVerify(exactly = 0) {
                mlsImageSender.sendImage(any(), any<ByteArray>(), any(), any(), any(), any(), any(), any())
            }
        }

    @Test
    fun `failed encrypted send keeps the same reviewed selection for retry`() =
        runTest {
            val vm = createViewModel()
            advanceUntilIdle()
            val photo = selection()
            vm.reviewPhoto(photo)
            coEvery { mlsImageSender.sendImage("convo-1", photo.png, 128, 96, "Wave", "", "image/png") } throws
                IllegalStateException("offline")
            vm.sendReviewedPhoto(mockk(), "Wave", "")
            advanceUntilIdle()
            assertEquals(photo, vm.uiState.value.photoForReview)
            assertNotNull(vm.uiState.value.photoSendError)
            assertEquals(false, vm.uiState.value.isSending)
        }
}
