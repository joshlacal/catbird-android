package blue.catbird.feature.chat.bluesky

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.chat.ChatEventBus
import blue.catbird.data.chat.CurrentConvoTracker
import blue.catbird.data.chat.MessageDraftStore
import blue.catbird.data.repository.FakeBlueskyConversationRepository
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.data.repository.PostLookupRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.feature.composer.LanguageIdentifierProvider
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.services.translation.TranslationService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Date

@OptIn(ExperimentalCoroutinesApi::class)
class BskyConversationViewModelTranslationTest {
    private val testDispatcher = StandardTestDispatcher()
    private val testScope = TestScope(testDispatcher)

    private lateinit var fakeRepository: FakeBlueskyConversationRepository
    private lateinit var moderationRepository: ModerationRepository
    private lateinit var profileRepository: ProfileRepository
    private lateinit var postLookupRepository: PostLookupRepository
    private lateinit var sessionManager: SessionManager
    private lateinit var chatEventBus: ChatEventBus
    private lateinit var draftStore: MessageDraftStore
    private lateinit var currentConvoTracker: CurrentConvoTracker
    private lateinit var atProtoClient: ATProtoClient

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        fakeRepository = FakeBlueskyConversationRepository()
        moderationRepository = mockk(relaxed = true)
        profileRepository = mockk(relaxed = true)
        postLookupRepository = mockk(relaxed = true)
        sessionManager = mockk(relaxed = true)
        chatEventBus =
            ChatEventBus(
                repo = fakeRepository,
                sessionManager = sessionManager,
                scope = testScope,
                dispatcher = testDispatcher,
            )
        draftStore = MessageDraftStore()
        currentConvoTracker = CurrentConvoTracker()
        atProtoClient = mockk(relaxed = true)
        every { atProtoClient.getDid() } returns "did:plc:me"
        coEvery { profileRepository.getProfile(any()) } returns Result.failure(RuntimeException("Not found"))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(
        convoId: String = "convo-7",
        translationService: TranslationService? = null,
    ): BskyConversationViewModel {
        val savedState = SavedStateHandle(mapOf("convoId" to convoId))
        return BskyConversationViewModel(
            repository = fakeRepository,
            moderationRepository = moderationRepository,
            profileRepository = profileRepository,
            postLookupRepository = postLookupRepository,
            chatEventBus = chatEventBus,
            draftStore = draftStore,
            currentConvoTracker = currentConvoTracker,
            atProtoClient = atProtoClient,
            savedStateHandle = savedState,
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
        convoId: String = "convo-7",
        translationService: TranslationService? = null,
    ): BskyConversationViewModel {
        val factory =
            object : androidx.lifecycle.ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T =
                    createViewModel(convoId = convoId, translationService = translationService) as T
            }
        return androidx.lifecycle.ViewModelProvider(store, factory)[BskyConversationViewModel::class.java]
    }

    @Test
    fun `translateMessage delegates with account- and session-scoped bsky_dm key and empty sourceLangHints`() =
        runTest {
            val keySlot = slot<String>()
            val translationService = mockk<TranslationService>(relaxed = true)
            coEvery { translationService.translate(capture(keySlot), any(), any(), any()) } returns Unit
            val vm = createViewModel(convoId = "convo-7", translationService = translationService)

            vm.translateMessage("msg-42", "Bonjour")
            advanceUntilIdle()

            coVerify(exactly = 1) {
                translationService.translate(
                    key = any(),
                    text = "Bonjour",
                    targetLang = any(),
                    sourceLangHints = emptyList(),
                )
            }
            assertTrue(
                "Expected key scoped to protocol, account, convo, instance, and message; got ${keySlot.captured}",
                Regex("^bsky_dm:did:plc:me:convo-7:\\d+:msg-42$").matches(keySlot.captured),
            )
        }

    @Test
    fun `translateMessage ignores blank text`() =
        runTest {
            val translationService = mockk<TranslationService>(relaxed = true)
            val vm = createViewModel(convoId = "convo-7", translationService = translationService)

            vm.translateMessage("msg-42", "   ")
            advanceUntilIdle()

            coVerify(exactly = 0) {
                translationService.translate(any(), any(), any(), any())
            }
        }

    @Test
    fun `clearMessageTranslation delegates with scoped bsky_dm key`() =
        runTest {
            val keySlot = slot<String>()
            val translationService = mockk<TranslationService>(relaxed = true)
            every { translationService.clear(capture(keySlot)) } returns Unit
            val vm = createViewModel(convoId = "convo-7", translationService = translationService)

            vm.clearMessageTranslation("msg-42")

            verify(exactly = 1) {
                translationService.clear(any())
            }
            assertTrue(Regex("^bsky_dm:did:plc:me:convo-7:\\d+:msg-42$").matches(keySlot.captured))
        }

    @Test
    fun `observeMessageTranslation uses scoped key and falls back to Idle without service`() =
        runTest {
            val expected = TranslationService.TranslationState.Success("Hello", "fr")
            val keySlot = slot<String>()
            val translationService = mockk<TranslationService>()
            every { translationService.observeState(capture(keySlot)) } returns flowOf(expected)

            val vmWithService = createViewModel(convoId = "convo-7", translationService = translationService)
            assertEquals(expected, vmWithService.observeMessageTranslation("msg-42").first())
            assertTrue(Regex("^bsky_dm:did:plc:me:convo-7:\\d+:msg-42$").matches(keySlot.captured))

            val vmWithoutService = createViewModel(convoId = "convo-7", translationService = null)
            assertEquals(
                TranslationService.TranslationState.Idle,
                vmWithoutService.observeMessageTranslation("msg-42").first(),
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
            val firstVm = createInStore(firstStore, convoId = "convo-7", translationService = service)

            firstVm.translateMessage("msg-42", "Private message")
            advanceUntilIdle()
            assertEquals(
                TranslationService.TranslationState.Loading,
                firstVm.observeMessageTranslation("msg-42").first(),
            )

            // Leaving the chat or switching accounts clears the ViewModelStore and triggers onCleared().
            firstStore.clear()
            assertTrue("onCleared must evict translation state", service.states.value.isEmpty())

            // Re-opening the same conversation (or under a different account) shares the singleton service.
            every { atProtoClient.getDid() } returns "did:plc:other"
            val secondStore = ViewModelStore()
            val secondVm = createInStore(secondStore, convoId = "convo-7", translationService = service)

            gate.complete("en" to 1.0f)
            advanceUntilIdle()

            assertTrue("Late completion after onCleared must not repopulate service", service.states.value.isEmpty())
            assertEquals(
                TranslationService.TranslationState.Idle,
                secondVm.observeMessageTranslation("msg-42").first(),
            )
            secondStore.clear()
        }

    private fun seedConversation(
        convoId: String,
        messages: List<BlueskyMessage>,
    ) {
        val me = BlueskyProfile(did = "did:plc:me", handle = "me.bsky.social", displayName = "Me", avatarUrl = null)
        val other =
            BlueskyProfile(
                did = "did:plc:other",
                handle = "other.bsky.social",
                displayName = "Other",
                avatarUrl = null,
            )
        fakeRepository.conversations =
            listOf(
                BlueskyConvo(
                    id = convoId,
                    rev = "1",
                    members = listOf(me, other),
                    muted = false,
                    unreadCount = 0,
                    status = "accepted",
                    lastMessage = null,
                ),
            )
        fakeRepository.messages = messages
    }

    @Test
    fun `delayed translation finishing after Bluesky DM deletion does not repopulate state`() =
        runTest {
            val gate = CompletableDeferred<Pair<String, Float>?>()
            val identifier =
                mockk<LanguageIdentifierProvider> {
                    coEvery { identifyLanguage(any()) } coAnswers {
                        withContext(NonCancellable) { gate.await() }
                    }
                }
            val service = createRealService(languageIdentifierProvider = identifier)
            seedConversation(
                convoId = "convo-7",
                messages =
                    listOf(
                        BlueskyMessage(
                            id = "msg-42",
                            rev = "1",
                            senderDid = "did:plc:other",
                            text = "Bonjour",
                            sentAt = Date(1_700_000_000_000L),
                            isFromMe = false,
                        ),
                    ),
            )

            val vm = createViewModel(convoId = "convo-7", translationService = service)
            advanceUntilIdle()

            vm.translateMessage("msg-42", "Bonjour")
            advanceUntilIdle()
            assertEquals(
                TranslationService.TranslationState.Loading,
                vm.observeMessageTranslation("msg-42").first(),
            )

            // Deleting the message removes it from active messages while translation is in flight.
            vm.deleteMessage("msg-42")
            advanceUntilIdle()
            assertTrue("Deleting message must clear in-flight entry", service.states.value.isEmpty())
            assertEquals(
                TranslationService.TranslationState.Idle,
                vm.observeMessageTranslation("msg-42").first(),
            )

            // Delayed translation finishes after removal.
            gate.complete("en" to 1.0f)
            advanceUntilIdle()

            assertTrue(
                "Delayed translation after deletion must not repopulate service",
                service.states.value.isEmpty(),
            )
            assertEquals(
                TranslationService.TranslationState.Idle,
                vm.observeMessageTranslation("msg-42").first(),
            )
        }
}
