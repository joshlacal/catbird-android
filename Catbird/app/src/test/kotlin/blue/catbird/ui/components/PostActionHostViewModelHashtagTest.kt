package blue.catbird.ui.components

import android.content.Context
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.dao.PreferencesCacheDao
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.BskyPreferences
import blue.catbird.data.prefs.model.FeedViewPrefs
import blue.catbird.data.prefs.model.ModerationPrefs
import blue.catbird.data.prefs.model.MutedWord
import blue.catbird.data.prefs.model.MutedWordTarget
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.data.prefs.model.ThreadViewPrefs
import blue.catbird.data.repository.ThreadgateRepository
import blue.catbird.data.repository.UnifiedChatRepository
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.AppBskyActorGetPreferencesOutput
import blue.catbird.petrel.generated.AppBskyActorPutPreferencesInput
import blue.catbird.petrel.generated.getPreferences
import blue.catbird.petrel.generated.putPreferences
import blue.catbird.petrel.network.ATProtoResponse
import blue.catbird.services.interactions.PostShareService
import blue.catbird.services.translation.TranslationService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
import java.time.Instant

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

    private fun createViewModel(repo: PreferencesRepository = preferencesRepository): PostActionHostViewModel =
        PostActionHostViewModel(
            coordinator = coordinator,
            sessionManager = sessionManager,
            unifiedChatRepository = unifiedChatRepository,
            translationService = translationService,
            postShareService = postShareService,
            preferencesRepository = repo,
            threadgateRepository = threadgateRepository,
        )

    private fun createRealPreferencesRepository(initialMutedWords: List<MutedWord>): Pair<PreferencesRepository, () -> List<MutedWord>> {
        mockkStatic("blue.catbird.petrel.generated.AppBskyActorGetPreferencesKt")
        mockkStatic("blue.catbird.petrel.generated.AppBskyActorPutPreferencesKt")

        val context = mockk<Context>(relaxed = true)
        val atProtoClient = mockk<ATProtoClient>(relaxed = true)
        val dao = mockk<PreferencesCacheDao>(relaxed = true)
        val authRepository = mockk<AuthRepository>(relaxed = true)
        val settingsRepository = mockk<SettingsRepository>(relaxed = true)
        val authFlow = MutableStateFlow<AuthState>(AuthState.Authenticated("did:plc:testuser123"))
        every { authRepository.authState } returns authFlow

        var serverRaw = PreferencesMapper.toUnion(makePrefs(initialMutedWords))
        coEvery { any<ATProtoClient.App.Bsky.Actor>().getPreferences(any()) } answers {
            ATProtoResponse(responseCode = 200, data = AppBskyActorGetPreferencesOutput(preferences = serverRaw), errorBody = null)
        }
        val putSlot = slot<AppBskyActorPutPreferencesInput>()
        coEvery { any<ATProtoClient.App.Bsky.Actor>().putPreferences(capture(putSlot)) } answers {
            serverRaw = putSlot.captured.preferences
            ATProtoResponse(responseCode = 200, data = Unit, errorBody = null)
        }

        val repo =
            PreferencesRepository(
                context = context,
                atProtoClient = atProtoClient,
                dao = dao,
                authRepository = authRepository,
                settingsRepository = settingsRepository,
                scope = TestScope(UnconfinedTestDispatcher()),
            )
        return repo to { PreferencesMapper.fromUnion(serverRaw).moderationPrefs.mutedWords }
    }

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
    fun `toggleMuteHashtag unmutes tag atomically while preserving mixed targets legacy rules and expired mutes`() =
        runTest {
            val future = Instant.now().plusSeconds(86_400)
            val past = Instant.now().minusSeconds(60)
            val mixedRule =
                MutedWord(
                    id = "id-mixed",
                    value = "spoilers",
                    targets = setOf(MutedWordTarget.CONTENT, MutedWordTarget.TAG),
                    actorTarget = "exclude-following",
                    expiresAt = future,
                )
            val legacyContentOnly = MutedWord(null, "spoilers", setOf(MutedWordTarget.CONTENT), "all", null)
            val legacyTagOnly = MutedWord(null, "spoilers", setOf(MutedWordTarget.TAG), "all", null)
            val expiredTag = MutedWord("id-expired", "spoilers", setOf(MutedWordTarget.TAG), "all", past)
            val unrelated = MutedWord("id-cats", "cats", setOf(MutedWordTarget.TAG), "all", null)

            val (realRepo, readServerWords) =
                createRealPreferencesRepository(listOf(mixedRule, legacyContentOnly, legacyTagOnly, expiredTag, unrelated))
            val vm = createViewModel(realRepo)
            val events = mutableListOf<PostActionFeedback>()
            val job = launch { vm.feedback.collect { events += it } }

            assertTrue(vm.isHashtagMuted("#Spoilers"))
            vm.toggleMuteHashtag(
                tag = "#Spoilers",
                mutedMessage = "Muted #Spoilers",
                unmutedMessage = "Unmuted #Spoilers",
                errorMessage = "Error",
            )
            advanceUntilIdle()

            val expected =
                listOf(
                    mixedRule.copy(targets = setOf(MutedWordTarget.CONTENT)),
                    legacyContentOnly,
                    expiredTag,
                    unrelated,
                )
            assertEquals(expected, readServerWords())
            assertEquals(expected, realRepo.preferences.value.moderationPrefs.mutedWords)
            assertFalse(vm.isHashtagMuted("#Spoilers"))
            assertEquals(listOf(PostActionFeedback.Success("Unmuted #Spoilers")), events)
            job.cancel()
        }

    @Test
    fun `toggleMuteHashtag treats expired mute as unmuted and appends active tag rule without clobbering existing rules`() =
        runTest {
            val past = Instant.now().minusSeconds(60)
            val expiredTag = MutedWord("id-expired", "spoilers", setOf(MutedWordTarget.TAG), "exclude-following", past)
            val legacyContentOnly = MutedWord(null, "spoilers", setOf(MutedWordTarget.CONTENT), "all", null)

            val (realRepo, readServerWords) = createRealPreferencesRepository(listOf(expiredTag, legacyContentOnly))
            val vm = createViewModel(realRepo)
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

            val written = readServerWords()
            assertEquals(3, written.size)
            assertEquals(expiredTag, written[0])
            assertEquals(legacyContentOnly, written[1])
            assertEquals("spoilers", written[2].value)
            assertEquals(setOf(MutedWordTarget.TAG), written[2].targets)
            assertEquals("all", written[2].actorTarget)
            assertEquals(null, written[2].expiresAt)
            assertTrue(!written[2].id.isNullOrBlank())
            assertTrue(vm.isHashtagMuted("#Spoilers"))
            assertEquals(listOf(PostActionFeedback.Success("Muted #Spoilers")), events)
            job.cancel()
        }

    @Test
    fun `toggleMuteHashtag emits retryable error feedback on failure`() =
        runTest {
            coEvery { preferencesRepository.setHashtagMuted(any(), any(), any()) } returns Result.failure(IllegalStateException("network"))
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
            coVerify { preferencesRepository.setHashtagMuted("spoilers", muted = true, any()) }
            job.cancel()
        }
}
