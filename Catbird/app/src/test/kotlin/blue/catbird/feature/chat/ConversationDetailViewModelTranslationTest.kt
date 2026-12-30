package blue.catbird.feature.chat

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.mls.MLSBlockCoordinator
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MLSImageCache
import blue.catbird.mls.MLSImageSender
import blue.catbird.mls.MLSMessageProcessor
import blue.catbird.mls.MlsSdkManager
import blue.catbird.services.translation.TranslationService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationDetailViewModelTranslationTest {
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
        every { mlsSdkManager.observeMessages(any()) } returns emptyFlow()
        every { mlsSdkManager.observeReactions(any()) } returns emptyFlow()
        every { mlsSdkManager.getConversationSnapshot(any()) } returns null
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(
        conversationId: String = "mls-convo-42",
        translationService: TranslationService? = null,
    ): ConversationDetailViewModel {
        val savedState = SavedStateHandle(mapOf("conversationId" to conversationId))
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
            translationService = translationService,
        )
    }

    @Test
    fun `translateMessage delegates with namespaced mls_dm key and empty sourceLangHints`() =
        runTest {
            val translationService = mockk<TranslationService>(relaxed = true)
            coEvery { translationService.translate(any(), any(), any(), any()) } returns Unit
            val vm = createViewModel(conversationId = "group-9", translationService = translationService)

            vm.translateMessage("msg-123", "Hola mundo")
            advanceUntilIdle()

            coVerify(exactly = 1) {
                translationService.translate(
                    key = "mls_dm:group-9:msg-123",
                    text = "Hola mundo",
                    targetLang = any(),
                    sourceLangHints = emptyList(),
                )
            }
        }

    @Test
    fun `translateMessage ignores blank text`() =
        runTest {
            val translationService = mockk<TranslationService>(relaxed = true)
            val vm = createViewModel(conversationId = "group-9", translationService = translationService)

            vm.translateMessage("msg-123", "   ")
            advanceUntilIdle()

            coVerify(exactly = 0) {
                translationService.translate(any(), any(), any(), any())
            }
        }

    @Test
    fun `clearMessageTranslation delegates with namespaced mls_dm key`() =
        runTest {
            val translationService = mockk<TranslationService>(relaxed = true)
            val vm = createViewModel(conversationId = "group-9", translationService = translationService)

            vm.clearMessageTranslation("msg-123")

            verify(exactly = 1) {
                translationService.clear("mls_dm:group-9:msg-123")
            }
        }

    @Test
    fun `observeMessageTranslation uses namespaced key and falls back to Idle without service`() =
        runTest {
            val expected = TranslationService.TranslationState.Success("Hello world", "es")
            val translationService = mockk<TranslationService>()
            every { translationService.observeState("mls_dm:group-9:msg-123") } returns flowOf(expected)

            val vmWithService = createViewModel(conversationId = "group-9", translationService = translationService)
            assertEquals(expected, vmWithService.observeMessageTranslation("msg-123").first())

            val vmWithoutService = createViewModel(conversationId = "group-9", translationService = null)
            assertEquals(
                TranslationService.TranslationState.Idle,
                vmWithoutService.observeMessageTranslation("msg-123").first(),
            )
        }
}
