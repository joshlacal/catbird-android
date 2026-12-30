package blue.catbird.ui.components

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.BskyPreferences
import blue.catbird.data.prefs.model.FeedViewPrefs
import blue.catbird.data.prefs.model.ModerationPrefs
import blue.catbird.data.prefs.model.MutedWord
import blue.catbird.data.prefs.model.MutedWordTarget
import blue.catbird.data.prefs.model.ThreadViewPrefs
import blue.catbird.data.repository.ThreadgateRepository
import blue.catbird.data.repository.UnifiedChatRepository
import blue.catbird.services.interactions.PostShareService
import blue.catbird.services.translation.TranslationService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PostActionHostViewModelHashtagTest {
    private val testDispatcher = StandardTestDispatcher()
    private val coordinator: PostActionCoordinator = mockk(relaxed = true)
    private val sessionManager: SessionManager = mockk(relaxed = true)
    private val unifiedChatRepository: UnifiedChatRepository = mockk(relaxed = true)
    private val translationService: TranslationService = mockk(relaxed = true)
    private val postShareService: PostShareService = mockk(relaxed = true)
    private val preferencesRepository: PreferencesRepository = mockk(relaxed = true)
    private val threadgateRepository: ThreadgateRepository = mockk(relaxed = true)

    private lateinit var prefsFlow: MutableStateFlow<BskyPreferences>

    private fun makePrefs(mutedWords: List<MutedWord> = emptyList()): BskyPreferences =
        BskyPreferences(
            moderationPrefs =
                ModerationPrefs(
                    adultContentEnabled = false,
                    labels = emptyMap(),
                    labelersPrefs = emptyMap(),
                    labelers = emptyList(),
                    mutedWords = mutedWords,
                    hiddenPosts = emptySet(),
                ),
            savedFeeds = emptyList(),
            feedViewPrefs = FeedViewPrefs(),
            threadViewPrefs = ThreadViewPrefs(),
            interests = emptyList(),
            birthDate = null,
            verificationHideBadges = false,
            postInteractionSettings = null,
            passthrough = emptyList(),
        )

    private fun createViewModel(): PostActionHostViewModel =
        PostActionHostViewModel(
            coordinator = coordinator,
            sessionManager = sessionManager,
            unifiedChatRepository = unifiedChatRepository,
            translationService = translationService,
            postShareService = postShareService,
            preferencesRepository = preferencesRepository,
            threadgateRepository = threadgateRepository,
        )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        prefsFlow = MutableStateFlow(makePrefs())
        every { preferencesRepository.preferences } returns prefsFlow
        every { threadgateRepository.locallyHiddenReplies } returns MutableStateFlow(emptyMap())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `copyHashtag copies formatted hashtag and cashtag and emits feedback`() =
        runTest {
            val vm = createViewModel()
            val events = mutableListOf<PostActionFeedback>()
            val job = launch { vm.feedback.collect { events += it } }
            runCurrent()

            vm.copyHashtag("photography", "Hashtag", "Copied #photography")
            vm.copyHashtag("\$aapl", "Hashtag", "Copied \$AAPL")
            advanceUntilIdle()

            verify { postShareService.copyToClipboard("Hashtag", "#photography") }
            verify { postShareService.copyToClipboard("Hashtag", "\$AAPL") }
            assertEquals(
                listOf(
                    PostActionFeedback.Success("Copied #photography"),
                    PostActionFeedback.Success("Copied \$AAPL"),
                ),
                events,
            )
            job.cancel()
        }

    @Test
    fun `toggleMuteHashtag upserts tag-targeted muted word when unmuted`() =
        runTest {
            coEvery { preferencesRepository.upsertMutedWords(any()) } returns Result.success(Unit)
            val vm = createViewModel()
            val events = mutableListOf<PostActionFeedback>()
            val job = launch { vm.feedback.collect { events += it } }

            assertFalse(vm.isHashtagMuted("#Spoilers"))
            vm.toggleMuteHashtag(
                tag = "#Spoilers",
                mutedMessage = "Muted #Spoilers",
                unmutedMessage = "Unmuted #Spoilers",
                errorMessage = "Error",
            )
            advanceUntilIdle()

            coVerify {
                preferencesRepository.upsertMutedWords(
                    listOf(
                        MutedWord(
                            id = null,
                            value = "spoilers",
                            targets = setOf(MutedWordTarget.TAG),
                            actorTarget = "all",
                            expiresAt = null,
                        ),
                    ),
                )
            }
            assertEquals(listOf(PostActionFeedback.Success("Muted #Spoilers")), events)
            job.cancel()
        }

    @Test
    fun `toggleMuteHashtag removes all matching tag entries when muted`() =
        runTest {
            val contentOnly = MutedWord("1", "spoilers", setOf(MutedWordTarget.CONTENT), "all", null)
            val tagEntry1 = MutedWord("2", "spoilers", setOf(MutedWordTarget.TAG), "all", null)
            val tagEntry2 = MutedWord("3", "#SPOILERS", setOf(MutedWordTarget.TAG), "all", null)
            prefsFlow.value = makePrefs(listOf(contentOnly, tagEntry1, tagEntry2))
            coEvery { preferencesRepository.removeMutedWords(any()) } returns Result.success(Unit)

            val vm = createViewModel()
            val events = mutableListOf<PostActionFeedback>()
            val job = launch { vm.feedback.collect { events += it } }

            assertTrue(vm.isHashtagMuted("spoilers"))
            vm.toggleMuteHashtag(
                tag = "spoilers",
                mutedMessage = "Muted #spoilers",
                unmutedMessage = "Unmuted #spoilers",
                errorMessage = "Error",
            )
            advanceUntilIdle()

            coVerify { preferencesRepository.removeMutedWords(listOf(tagEntry1, tagEntry2)) }
            assertEquals(listOf(PostActionFeedback.Success("Unmuted #spoilers")), events)
            job.cancel()
        }

    @Test
    fun `toggleMuteHashtag emits retryable error feedback on failure`() =
        runTest {
            coEvery { preferencesRepository.upsertMutedWords(any()) } returns Result.failure(IllegalStateException("network"))
            val vm = createViewModel()
            val events = mutableListOf<PostActionFeedback>()
            val job = launch { vm.feedback.collect { events += it } }

            vm.toggleMuteHashtag(
                tag = "spoilers",
                mutedMessage = "Muted #spoilers",
                unmutedMessage = "Unmuted #spoilers",
                errorMessage = "Couldn't update mute for #spoilers",
            )
            advanceUntilIdle()

            val error = events.single() as PostActionFeedback.Error
            assertEquals("Couldn't update mute for #spoilers", error.message)
            assertNotNull(error.retry)
            job.cancel()
        }
}
