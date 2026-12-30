package blue.catbird.feature.chat

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.feature.composer.LanguageIdentifierProvider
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
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Date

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

    private fun createRealService(
        languageIdentifierProvider: LanguageIdentifierProvider? = null,
        targetLang: String = "en",
    ): TranslationService {
        val settings = mockk<SettingsRepository> { every { primaryLanguage } returns targetLang }
        return TranslationService(
            context = mockk<Context>(relaxed = true),
            languageIdentifierProvider = languageIdentifierProvider,
            settingsRepository = settings,
        )
    }

    private fun createInStore(
        store: ViewModelStore,
        conversationId: String = "mls-convo-42",
        translationService: TranslationService? = null,
    ): ConversationDetailViewModel {
        val factory =
            object : androidx.lifecycle.ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T =
                    createViewModel(conversationId = conversationId, translationService = translationService) as T
            }
        return androidx.lifecycle.ViewModelProvider(store, factory)[ConversationDetailViewModel::class.java]
    }

    private fun mlsMessageEntity(
        id: String,
        seq: Long = 1L,
        text: String? = "Hola mundo",
        plaintextExpired: Boolean = false,
        statusLine: String? = null,
    ): MessageEntity =
        MessageEntity(
            messageID = id,
            currentUserDID = "did:plc:me",
            conversationID = "group-9",
            senderDID = "did:plc:other",
            plaintext = text?.let { """{"version":1,"messageType":"text","text":"$it"}""" },
            sentAt = Date(1_700_000_000_000L + seq * 1000L),
            epoch = 1L,
            sequenceNumber = seq,
            isDelivered = true,
            isSent = false,
            plaintextExpired = plaintextExpired,
            statusLine = statusLine,
        )

    @Test
    fun `translateMessage delegates with account- and session-scoped mls_dm key and empty sourceLangHints`() =
        runTest {
            val keySlot = slot<String>()
            val translationService = mockk<TranslationService>(relaxed = true)
            coEvery { translationService.translate(capture(keySlot), any(), any(), any()) } returns Unit
            val vm = createViewModel(conversationId = "group-9", translationService = translationService)

            vm.translateMessage("msg-123", "Hola mundo")
            advanceUntilIdle()

            coVerify(exactly = 1) {
                translationService.translate(
                    key = any(),
                    text = "Hola mundo",
                    targetLang = any(),
                    sourceLangHints = emptyList(),
                )
            }
            assertTrue(
                "Expected key scoped to protocol, account, convo, instance, and message; got ${keySlot.captured}",
                Regex("^mls_dm:did:plc:me:group-9:\\d+:msg-123$").matches(keySlot.captured),
            )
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
    fun `clearMessageTranslation delegates with scoped mls_dm key`() =
        runTest {
            val keySlot = slot<String>()
            val translationService = mockk<TranslationService>(relaxed = true)
            every { translationService.clear(capture(keySlot)) } returns Unit
            val vm = createViewModel(conversationId = "group-9", translationService = translationService)

            vm.clearMessageTranslation("msg-123")

            verify(exactly = 1) {
                translationService.clear(any())
            }
            assertTrue(Regex("^mls_dm:did:plc:me:group-9:\\d+:msg-123$").matches(keySlot.captured))
        }

    @Test
    fun `observeMessageTranslation uses scoped key and falls back to Idle without service`() =
        runTest {
            val expected = TranslationService.TranslationState.Success("Hello world", "es")
            val keySlot = slot<String>()
            val translationService = mockk<TranslationService>()
            every { translationService.observeState(capture(keySlot)) } returns flowOf(expected)

            val vmWithService = createViewModel(conversationId = "group-9", translationService = translationService)
            assertEquals(expected, vmWithService.observeMessageTranslation("msg-123").first())
            assertTrue(Regex("^mls_dm:did:plc:me:group-9:\\d+:msg-123$").matches(keySlot.captured))

            val vmWithoutService = createViewModel(conversationId = "group-9", translationService = null)
            assertEquals(
                TranslationService.TranslationState.Idle,
                vmWithoutService.observeMessageTranslation("msg-123").first(),
            )
        }

    @Test
    fun `clearing ViewModel disposes translations and ignores late completion for a new ViewModel sharing service`() =
        runTest {
            val gate = CompletableDeferred<Pair<String, Float>?>()
            val identifier =
                mockk<LanguageIdentifierProvider> {
                    coEvery { identifyLanguage(any()) } coAnswers {
                        withContext(NonCancellable) { gate.await() }
                    }
                }
            val service = createRealService(languageIdentifierProvider = identifier)
            val firstStore = ViewModelStore()
            val firstVm = createInStore(firstStore, conversationId = "group-9", translationService = service)

            firstVm.translateMessage("msg-123", "Encrypted MLS message")
            advanceUntilIdle()
            assertEquals(
                TranslationService.TranslationState.Loading,
                firstVm.observeMessageTranslation("msg-123").first(),
            )

            // Leaving the chat or switching accounts clears the ViewModelStore and triggers onCleared().
            firstStore.clear()
            assertTrue("onCleared must evict translation state", service.states.value.isEmpty())

            // Re-opening the same conversation under another account shares the singleton service.
            every { sessionManager.getSession() } returns
                mockk(relaxed = true) {
                    every { did } returns "did:plc:other"
                }
            val secondStore = ViewModelStore()
            val secondVm = createInStore(secondStore, conversationId = "group-9", translationService = service)

            gate.complete("en" to 1.0f)
            advanceUntilIdle()

            assertTrue("Late completion after onCleared must not repopulate service", service.states.value.isEmpty())
            assertEquals(
                TranslationService.TranslationState.Idle,
                secondVm.observeMessageTranslation("msg-123").first(),
            )
            secondStore.clear()
        }

    @Test
    fun `translation is invalidated when MLS message expires with same ID and isSystem false`() =
        runTest {
            val entitiesFlow = MutableSharedFlow<List<MessageEntity>>(replay = 1)
            every { mlsSdkManager.observeMessages("group-9") } returns entitiesFlow
            val service = createRealService()
            val vm = createViewModel(conversationId = "group-9", translationService = service)

            val active = mlsMessageEntity(id = "msg-1", text = "Secret message")
            entitiesFlow.tryEmit(listOf(active))
            advanceUntilIdle()

            vm.translateMessage("msg-1", "Secret message")
            advanceUntilIdle()
            assertEquals(
                TranslationService.TranslationState.Success("Secret message", "en"),
                vm.observeMessageTranslation("msg-1").first(),
            )

            // Message expires while keeping the same ID and isSystem = false.
            entitiesFlow.tryEmit(listOf(active.copy(plaintextExpired = true)))
            advanceUntilIdle()

            val expiredItem =
                vm.uiState.value.messages
                    .single()
            assertFalse(expiredItem.isSystem)
            assertTrue(expiredItem.isPlaintextUnavailable)
            assertEquals("🔒 Message expired (forward secrecy)", expiredItem.text)
            assertEquals(
                TranslationService.TranslationState.Idle,
                vm.observeMessageTranslation("msg-1").first(),
            )
            assertTrue("Expired message translation must be evicted", service.states.value.isEmpty())

            // Attempting to translate the expired placeholder text is ignored.
            vm.translateMessage("msg-1", expiredItem.text)
            advanceUntilIdle()
            assertEquals(
                TranslationService.TranslationState.Idle,
                vm.observeMessageTranslation("msg-1").first(),
            )
            assertTrue(service.states.value.isEmpty())
        }

    @Test
    fun `translation is invalidated when MLS message text changes with same ID or becomes unavailable`() =
        runTest {
            val entitiesFlow = MutableSharedFlow<List<MessageEntity>>(replay = 1)
            every { mlsSdkManager.observeMessages("group-9") } returns entitiesFlow
            val service = createRealService()
            val vm = createViewModel(conversationId = "group-9", translationService = service)

            val original = mlsMessageEntity(id = "msg-1", text = "Original body")
            entitiesFlow.tryEmit(listOf(original))
            advanceUntilIdle()

            vm.translateMessage("msg-1", "Original body")
            advanceUntilIdle()
            assertEquals(
                TranslationService.TranslationState.Success("Original body", "en"),
                vm.observeMessageTranslation("msg-1").first(),
            )

            // Same ID, updated text invalidates prior translation.
            val updated = mlsMessageEntity(id = "msg-1", text = "Updated body")
            entitiesFlow.tryEmit(listOf(updated))
            advanceUntilIdle()
            assertEquals(
                TranslationService.TranslationState.Idle,
                vm.observeMessageTranslation("msg-1").first(),
            )
            assertTrue(service.states.value.isEmpty())

            // Translating the updated text works, then becoming unavailable (null plaintext) evicts it.
            vm.translateMessage("msg-1", "Updated body")
            advanceUntilIdle()
            assertEquals(
                TranslationService.TranslationState.Success("Updated body", "en"),
                vm.observeMessageTranslation("msg-1").first(),
            )

            entitiesFlow.tryEmit(listOf(mlsMessageEntity(id = "msg-1", text = null)))
            advanceUntilIdle()
            assertTrue(
                vm.uiState.value.messages
                    .single()
                    .isPlaintextUnavailable,
            )
            assertEquals(
                TranslationService.TranslationState.Idle,
                vm.observeMessageTranslation("msg-1").first(),
            )
            assertTrue(service.states.value.isEmpty())
        }

    @Test
    fun `delayed translation finishing after MLS message removal does not repopulate state`() =
        runTest {
            val entitiesFlow = MutableSharedFlow<List<MessageEntity>>(replay = 1)
            every { mlsSdkManager.observeMessages("group-9") } returns entitiesFlow
            val gate = CompletableDeferred<Pair<String, Float>?>()
            val identifier =
                mockk<LanguageIdentifierProvider> {
                    coEvery { identifyLanguage(any()) } coAnswers {
                        withContext(NonCancellable) { gate.await() }
                    }
                }
            val service = createRealService(languageIdentifierProvider = identifier)
            val vm = createViewModel(conversationId = "group-9", translationService = service)

            val message = mlsMessageEntity(id = "msg-1", text = "Ephemeral message")
            entitiesFlow.tryEmit(listOf(message))
            advanceUntilIdle()

            vm.translateMessage("msg-1", "Ephemeral message")
            advanceUntilIdle()
            assertEquals(
                TranslationService.TranslationState.Loading,
                vm.observeMessageTranslation("msg-1").first(),
            )

            // Message leaves the active messages list while translation is in flight.
            entitiesFlow.tryEmit(emptyList())
            advanceUntilIdle()
            assertTrue(
                vm.uiState.value.messages
                    .isEmpty(),
            )
            assertTrue("Removing message must clear in-flight entry", service.states.value.isEmpty())
            assertEquals(
                TranslationService.TranslationState.Idle,
                vm.observeMessageTranslation("msg-1").first(),
            )

            // Delayed translation finishes after removal.
            gate.complete("en" to 1.0f)
            advanceUntilIdle()

            assertTrue(
                "Delayed translation after removal must not repopulate service",
                service.states.value.isEmpty(),
            )
            assertEquals(
                TranslationService.TranslationState.Idle,
                vm.observeMessageTranslation("msg-1").first(),
            )
        }
}
