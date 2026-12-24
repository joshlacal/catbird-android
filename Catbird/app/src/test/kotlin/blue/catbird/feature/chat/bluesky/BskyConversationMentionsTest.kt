package blue.catbird.feature.chat.bluesky

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.chat.ChatEventBus
import blue.catbird.data.chat.CurrentConvoTracker
import blue.catbird.data.chat.MessageDraftStore
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.data.repository.FakeBlueskyConversationRepository
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.data.repository.PostLookupRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.data.repository.detectOutgoingDmFacets
import blue.catbird.data.repository.toDomainFacet
import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.BlueskyEmbedInput
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.domain.model.FacetFeature
import blue.catbird.domain.model.TypeaheadProfile
import blue.catbird.feature.chat.ChatCompositionProbe
import blue.catbird.feature.chat.LocalChatCompositionProbe
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.services.posting.FacetDetector
import blue.catbird.ui.components.applyMentionReplacement
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Date

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class BskyConversationMentionsTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val testDispatcher = StandardTestDispatcher()
    private val testScope = TestScope(testDispatcher)
    private val uiBusScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    private lateinit var fakeRepository: FakeBlueskyConversationRepository
    private lateinit var recordingRepository: RecordingBskyRepo
    private lateinit var moderationRepository: ModerationRepository
    private lateinit var profileRepository: ProfileRepository
    private lateinit var postLookupRepository: PostLookupRepository
    private lateinit var searchRepository: SearchRepository
    private lateinit var sessionManager: SessionManager
    private lateinit var chatEventBus: ChatEventBus
    private lateinit var draftStore: MessageDraftStore
    private lateinit var currentConvoTracker: CurrentConvoTracker
    private lateinit var atProtoClient: ATProtoClient

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        fakeRepository = FakeBlueskyConversationRepository()
        recordingRepository = RecordingBskyRepo(fakeRepository)
        moderationRepository = mockk(relaxed = true)
        profileRepository = mockk(relaxed = true)
        postLookupRepository = mockk(relaxed = true)
        searchRepository = mockk(relaxed = true)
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
        coEvery { profileRepository.getProfile(any()) } returns Result.failure(RuntimeException("n/a"))
        coEvery { searchRepository.searchActorsTypeahead(any(), any()) } returns Result.success(emptyList())
    }

    @After
    fun tearDown() {
        uiBusScope.cancel()
        Dispatchers.resetMain()
    }

    private fun convoWithMembers() =
        BlueskyConvo(
            id = "convo-1",
            rev = "1",
            members =
                listOf(
                    BlueskyProfile("did:plc:me", "me.bsky.social", "Me", null),
                    BlueskyProfile("did:plc:alice", "alice.bsky.social", "Alice Local", null),
                    BlueskyProfile("did:plc:bob", "bob.bsky.social", "Bob", null),
                ),
            lastMessage = null,
            unreadCount = 0,
            muted = false,
            status = null,
        )

    private fun createViewModel(
        bus: ChatEventBus = chatEventBus,
        searchRepo: SearchRepository? = searchRepository,
    ): BskyConversationViewModel =
        BskyConversationViewModel(
            repository = recordingRepository,
            moderationRepository = moderationRepository,
            profileRepository = profileRepository,
            postLookupRepository = postLookupRepository,
            chatEventBus = bus,
            draftStore = draftStore,
            currentConvoTracker = currentConvoTracker,
            atProtoClient = atProtoClient,
            savedStateHandle = SavedStateHandle(mapOf("convoId" to "convo-1")),
            searchRepository = searchRepo,
        )

    @Test
    fun `bare at shows local conversation members immediately with zero remote search calls`() =
        runTest {
            fakeRepository.conversations = listOf(convoWithMembers())
            val vm = createViewModel()
            advanceUntilIdle()

            vm.onComposerValueChanged(TextFieldValue("@", TextRange(1)))
            advanceTimeBy(500L)
            advanceUntilIdle()

            val state = vm.mentionState.value
            assertTrue(state.isVisible)
            assertFalse(state.isLoading)
            assertEquals(listOf("alice.bsky.social", "bob.bsky.social"), state.suggestions.map { it.handle })
            assertTrue(state.suggestions.all { it.isLocalMember })
            coVerify(exactly = 0) { searchRepository.searchActorsTypeahead(any(), any()) }
        }

    @Test
    fun `query merges local members first then debounced remote results deduplicated by DID`() =
        runTest {
            fakeRepository.conversations = listOf(convoWithMembers())
            coEvery { searchRepository.searchActorsTypeahead("ali", BskyConversationViewModel.MENTION_REMOTE_LIMIT) } returns
                Result.success(
                    listOf(
                        TypeaheadProfile("did:plc:alice", "alice.bsky.social", "Alice Remote", null),
                        TypeaheadProfile("did:plc:alicia", "alicia.uno", "Alicia Custom", null),
                    ),
                )

            val vm = createViewModel()
            advanceUntilIdle()

            // Immediately shows local match while remote search is debounced
            vm.onComposerValueChanged(TextFieldValue("hi @ali", TextRange(7)))
            val immediate = vm.mentionState.value
            assertTrue(immediate.isLoading)
            assertEquals(listOf("did:plc:alice"), immediate.suggestions.map { it.did })
            coVerify(exactly = 0) { searchRepository.searchActorsTypeahead(any(), any()) }

            // After debounce window, remote results merge and deduplicate did:plc:alice
            advanceTimeBy(BskyConversationViewModel.MENTION_SEARCH_DEBOUNCE_MS + 10L)
            advanceUntilIdle()

            val merged = vm.mentionState.value
            assertFalse(merged.isLoading)
            assertEquals(listOf("did:plc:alice", "did:plc:alicia"), merged.suggestions.map { it.did })
            assertTrue(merged.suggestions[0].isLocalMember)
            assertFalse(merged.suggestions[1].isLocalMember)
        }

    @Test
    fun `rapid typing cancels stale remote search requests`() =
        runTest {
            fakeRepository.conversations = listOf(convoWithMembers())
            val slowFirst = CompletableDeferred<Result<List<TypeaheadProfile>>>()
            coEvery { searchRepository.searchActorsTypeahead("a", any()) } coAnswers { slowFirst.await() }
            coEvery { searchRepository.searchActorsTypeahead("ali", any()) } returns
                Result.success(listOf(TypeaheadProfile("did:plc:alicia", "alicia.uno", "Alicia", null)))

            val vm = createViewModel()
            advanceUntilIdle()

            // First query fires after debounce and stays in-flight
            vm.onComposerValueChanged(TextFieldValue("@a", TextRange(2)))
            advanceTimeBy(BskyConversationViewModel.MENTION_SEARCH_DEBOUNCE_MS + 1L)
            runCurrent()

            // User types more chars -> cancels first request and runs "ali"
            vm.onComposerValueChanged(TextFieldValue("@ali", TextRange(4)))
            advanceTimeBy(BskyConversationViewModel.MENTION_SEARCH_DEBOUNCE_MS + 1L)
            advanceUntilIdle()

            // Late completion of stale request must not overwrite "ali" results
            slowFirst.complete(Result.success(listOf(TypeaheadProfile("did:plc:stale", "stale.bsky.social", "Stale", null))))
            advanceUntilIdle()

            val currentDids =
                vm.mentionState.value.suggestions
                    .map { it.did }
            assertEquals(listOf("did:plc:alice", "did:plc:alicia"), currentDids)
        }

    @Test
    fun `remote failure preserves local members and clears loading state`() =
        runTest {
            fakeRepository.conversations = listOf(convoWithMembers())
            coEvery { searchRepository.searchActorsTypeahead("ali", any()) } returns Result.failure(RuntimeException("offline"))

            val vm = createViewModel()
            advanceUntilIdle()

            vm.onComposerValueChanged(TextFieldValue("@ali", TextRange(4)))
            advanceTimeBy(BskyConversationViewModel.MENTION_SEARCH_DEBOUNCE_MS + 10L)
            advanceUntilIdle()

            assertFalse(vm.mentionState.value.isLoading)
            val fallbackDids =
                vm.mentionState.value.suggestions
                    .map { it.did }
            assertEquals(listOf("did:plc:alice"), fallbackDids)
        }

    @Test
    fun `selecting remote custom-domain mention caches DID and passes knownMentionDids on send`() =
        runTest {
            fakeRepository.conversations = listOf(convoWithMembers())
            coEvery { searchRepository.searchActorsTypeahead("josh", any()) } returns
                Result.success(listOf(TypeaheadProfile("did:plc:josh123", "josh.uno", "Josh", null)))

            val vm = createViewModel()
            advanceUntilIdle()

            val typing = TextFieldValue("ping @josh now", TextRange(10))
            vm.onComposerValueChanged(typing)
            advanceTimeBy(BskyConversationViewModel.MENTION_SEARCH_DEBOUNCE_MS + 10L)
            advanceUntilIdle()

            val suggestion =
                vm.mentionState.value.suggestions
                    .single { it.handle == "josh.uno" }
            val updated = applyMentionReplacement(typing, vm.mentionState.value.token!!, suggestion.handle)
            vm.onMentionSelected(suggestion, updated)

            assertEquals("ping @josh.uno  now", updated.text)
            assertEquals(TextRange(15), updated.selection)
            assertFalse(vm.mentionState.value.isVisible)

            vm.sendMessage(updated.text)
            advanceUntilIdle()

            assertEquals("did:plc:josh123", recordingRepository.lastKnownMentionDids["josh.uno"])
            assertEquals("did:plc:alice", recordingRepository.lastKnownMentionDids["alice.bsky.social"])
        }

    @Test
    fun `FacetDetector resolves known custom-domain handles locally and preserves them on timeout fallback`() =
        runTest {
            val client = mockk<ATProtoClient>(relaxed = true)
            val detector = FacetDetector(client)
            val known = mapOf("josh.uno" to "did:plc:josh123")

            val facets = detector.detectFacets("hi @josh.uno", knownHandleDids = known)
            assertEquals(1, facets.size)
            assertEquals(FacetFeature.Mention("did:plc:josh123"), facets.single().feature)

            // Even when network resolution times out for another handle, known mention facet survives fallback
            val outgoing =
                detectOutgoingDmFacets(
                    text = "hi @josh.uno and @slow.example",
                    detect = { awaitCancellation() },
                    detectLocal = { detector.detectFacetsLocal(it, known) },
                    timeoutMs = 10L,
                )!!
            val domainFacets = outgoing.mapNotNull { it.toDomainFacet() }
            assertEquals(1, domainFacets.size)
            assertEquals(FacetFeature.Mention("did:plc:josh123"), domainFacets.single().feature)
        }

    private fun mountBskyScreen(counts: MutableMap<ChatCompositionProbe, Int> = mutableMapOf()): BskyConversationViewModel {
        fakeRepository.conversations = listOf(convoWithMembers())
        fakeRepository.messages =
            listOf(
                BlueskyMessage(
                    id = "m1",
                    rev = "1",
                    senderDid = "did:plc:alice",
                    text = "Hello DM",
                    sentAt = Date(1_700_000_000_000L),
                    isFromMe = false,
                ),
            )
        val vm =
            createViewModel(
                bus = ChatEventBus(fakeRepository, sessionManager, uiBusScope, Dispatchers.Unconfined),
                searchRepo = searchRepository,
            )
        val probe: (ChatCompositionProbe) -> Unit = { counts[it] = (counts[it] ?: 0) + 1 }
        composeRule.setContent {
            CompositionLocalProvider(LocalChatCompositionProbe provides probe) {
                MaterialTheme { BskyConversationScreen(convoId = "convo-1", onBack = {}, viewModel = vm) }
            }
        }
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()
        return vm
    }

    @Test
    fun `Bluesky DM screen renders In chat badge for local members, merges remote, and avoids list recomposition`() {
        coEvery { searchRepository.searchActorsTypeahead("ali", any()) } returns
            Result.success(listOf(TypeaheadProfile("did:plc:alicia", "alicia.uno", "Alicia Custom", null)))
        val counts = mutableMapOf<ChatCompositionProbe, Int>()
        val vm = mountBskyScreen(counts)
        val beforeCounts = counts.toMap()

        composeRule.onNode(hasSetTextAction()).performTextInput("@ali")
        testDispatcher.scheduler.advanceTimeBy(BskyConversationViewModel.MENTION_SEARCH_DEBOUNCE_MS + 50L)
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("bsky_mention_suggestions_strip").assertIsDisplayed()
        composeRule.onNodeWithText("@alice.bsky.social").assertIsDisplayed()
        composeRule.onNodeWithText("In chat").assertIsDisplayed()
        composeRule.onNodeWithText("@alicia.uno").assertIsDisplayed()
        assertEquals("typing @ali must not recompose screen root or message rows", beforeCounts, counts.toMap())

        composeRule.onNodeWithTag("bsky_mention_suggestions_strip_item_did:plc:alicia").performClick()
        composeRule.waitForIdle()

        assertEquals("@alicia.uno ", vm.getDraft())
        composeRule.onNodeWithTag("bsky_mention_suggestions_strip").assertDoesNotExist()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `Bluesky DM screen supports hardware keyboard Down Tab acceptance and Escape dismissal`() {
        val vm = mountBskyScreen()
        val field = composeRule.onNode(hasSetTextAction())

        field.performTextInput("@")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("bsky_mention_suggestions_strip").assertIsDisplayed()
        field.performKeyInput {
            pressKey(Key.DirectionDown)
            pressKey(Key.Tab)
        }
        composeRule.waitForIdle()
        assertEquals("@bob.bsky.social ", vm.getDraft())
        composeRule.onNodeWithTag("bsky_mention_suggestions_strip").assertDoesNotExist()

        field.performTextInput("@")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("bsky_mention_suggestions_strip").assertIsDisplayed()
        field.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("bsky_mention_suggestions_strip").assertDoesNotExist()
    }
}

private class RecordingBskyRepo(
    private val delegate: FakeBlueskyConversationRepository,
) : BlueskyConversationRepository by delegate {
    var lastKnownMentionDids: Map<String, String> = emptyMap()

    override suspend fun sendMessage(
        convoId: String,
        text: String,
        replyToMessageId: String?,
        embed: BlueskyEmbedInput?,
        knownMentionDids: Map<String, String>,
    ): Result<BlueskyMessage> {
        lastKnownMentionDids = knownMentionDids
        return delegate.sendMessage(convoId, text, replyToMessageId, embed)
    }
}
