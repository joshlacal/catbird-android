package blue.catbird.feature.chat.bluesky

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.chat.ChatEventBus
import blue.catbird.data.chat.CurrentConvoTracker
import blue.catbird.data.chat.MessageDraftStore
import blue.catbird.data.repository.FakeBlueskyConversationRepository
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.data.repository.PostLookupRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.services.translation.TranslationService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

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

    @Test
    fun `translateMessage delegates with namespaced bsky_dm key and empty sourceLangHints`() =
        runTest {
            val translationService = mockk<TranslationService>(relaxed = true)
            coEvery { translationService.translate(any(), any(), any(), any()) } returns Unit
            val vm = createViewModel(convoId = "convo-7", translationService = translationService)

            vm.translateMessage("msg-42", "Bonjour")
            advanceUntilIdle()

            coVerify(exactly = 1) {
                translationService.translate(
                    key = "bsky_dm:convo-7:msg-42",
                    text = "Bonjour",
                    targetLang = any(),
                    sourceLangHints = emptyList(),
                )
            }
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
    fun `clearMessageTranslation delegates with namespaced bsky_dm key`() =
        runTest {
            val translationService = mockk<TranslationService>(relaxed = true)
            val vm = createViewModel(convoId = "convo-7", translationService = translationService)

            vm.clearMessageTranslation("msg-42")

            verify(exactly = 1) {
                translationService.clear("bsky_dm:convo-7:msg-42")
            }
        }

    @Test
    fun `observeMessageTranslation uses namespaced key and falls back to Idle without service`() =
        runTest {
            val expected = TranslationService.TranslationState.Success("Hello", "fr")
            val translationService = mockk<TranslationService>()
            every { translationService.observeState("bsky_dm:convo-7:msg-42") } returns flowOf(expected)

            val vmWithService = createViewModel(convoId = "convo-7", translationService = translationService)
            assertEquals(expected, vmWithService.observeMessageTranslation("msg-42").first())

            val vmWithoutService = createViewModel(convoId = "convo-7", translationService = null)
            assertEquals(
                TranslationService.TranslationState.Idle,
                vmWithoutService.observeMessageTranslation("msg-42").first(),
            )
        }
}
