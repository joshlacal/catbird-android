package blue.catbird.feature.search.tag

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.local.dao.PreferencesCacheDao
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.BskyPreferences
import blue.catbird.data.prefs.model.FeedViewPrefs
import blue.catbird.data.prefs.model.ModerationPrefs
import blue.catbird.data.prefs.model.MutedWord
import blue.catbird.data.prefs.model.MutedWordTarget
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.data.prefs.model.ThreadViewPrefs
import blue.catbird.data.repository.SearchRepository
import blue.catbird.data.repository.TopicPostPage
import blue.catbird.data.repository.TopicSearchMode
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.PostSearchPage
import blue.catbird.domain.search.SearchFilters
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.AppBskyActorGetPreferencesOutput
import blue.catbird.petrel.generated.AppBskyActorPutPreferencesInput
import blue.catbird.petrel.generated.getPreferences
import blue.catbird.petrel.generated.putPreferences
import blue.catbird.petrel.network.ATProtoResponse
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.interactions.PostInteractionService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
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
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class TagFeedViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private val searchRepository: SearchRepository = mockk(relaxed = true)
    private val postInteractionService: PostInteractionService = mockk(relaxed = true)
    private val postShadowManager: PostShadowManager = mockk(relaxed = true)
    private val preferencesRepository: PreferencesRepository = mockk(relaxed = true)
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

    private fun makePost(uri: String): FeedPost {
        return FeedPost(
            uri = uri,
            cid = "cid",
            author = FeedAuthor("did:plc:a", "alice", "Alice", null),
            text = "Post text",
            indexedAt = "2024-01-01T00:00:00Z",
            replyCount = 0,
            repostCount = 0,
            likeCount = 0,
            quoteCount = 0,
            isLiked = false,
            isReposted = false,
            isBookmarked = false,
            likeUri = null,
            repostUri = null,
            embed = null,
            labels = emptyList(),
            reason = null,
            reply = null,
        )
    }

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        prefsFlow = MutableStateFlow(makePrefs())
        every { preferencesRepository.preferences } returns prefsFlow
        every { postShadowManager.revision } returns MutableStateFlow(0L)
        every { postShadowManager.mergeInto(any()) } answers { firstArg() }
        coEvery { searchRepository.searchPosts(any(), any(), any(), any()) } returns page("at://post/1", "cur1")
        coEvery { searchRepository.searchTopicPosts(any(), any(), any(), any()) } returns
            page("at://post/1", "cur1").map { TopicPostPage(it, TopicSearchMode.DECLARED) }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `hashtag title formats lowercased with hash`() =
        runTest {
            val handle = SavedStateHandle(mapOf("tag" to "KotlinAndroid"))
            val vm = TagFeedViewModel(searchRepository, postInteractionService, postShadowManager, preferencesRepository, handle)
            advanceUntilIdle()

            assertFalse(vm.uiState.value.showingKeywordMatches)
            assertEquals("#kotlinandroid", vm.uiState.value.title)
            assertEquals("#kotlinandroid", vm.uiState.value.displayTag)
            assertNull(vm.uiState.value.authorHandle)
            assertTrue(vm.buildShareUrl().contains("hashtag/KotlinAndroid"))
        }

    @Test
    fun `cashtag title formats uppercased with dollar sign`() =
        runTest {
            val handle = SavedStateHandle(mapOf("tag" to "\$aapl"))
            val vm = TagFeedViewModel(searchRepository, postInteractionService, postShadowManager, preferencesRepository, handle)
            advanceUntilIdle()

            assertEquals("\$AAPL", vm.uiState.value.title)
            assertEquals("\$AAPL", vm.uiState.value.displayTag)
        }

    @Test
    fun `author subtitle appears when author param present`() =
        runTest {
            val handle = SavedStateHandle(mapOf("tag" to "cats", "author" to "alice.bsky.social"))
            val vm = TagFeedViewModel(searchRepository, postInteractionService, postShadowManager, preferencesRepository, handle)
            advanceUntilIdle()

            assertEquals("#cats", vm.uiState.value.title)
            assertEquals("alice.bsky.social", vm.uiState.value.authorHandle)
            assertTrue(vm.buildShareUrl().contains("author=alice.bsky.social"))
            coVerify { searchRepository.searchPosts("#cats", SearchFilters(author = "alice.bsky.social"), "top", null) }
            coVerify(exactly = 0) { searchRepository.searchTopicPosts(any(), any(), any(), any()) }
        }

    @Test
    fun `topic mode sets topic title and query`() =
        runTest {
            val handle = SavedStateHandle(mapOf("topic" to "Machine%20Learning"))
            val vm = TagFeedViewModel(searchRepository, postInteractionService, postShadowManager, preferencesRepository, handle)
            advanceUntilIdle()

            assertEquals("Machine Learning", vm.uiState.value.title)
            assertEquals("", vm.uiState.value.displayTag)
            assertFalse(vm.uiState.value.isHashtag)
            assertEquals("https://bsky.app/topic/Machine%20Learning", vm.buildShareUrl())
            coVerify { searchRepository.searchTopicPosts("Machine Learning", "top", null, TopicSearchMode.DECLARED) }
            coVerify(exactly = 0) { searchRepository.searchPosts(any(), any(), any(), any()) }
        }

    @Test
    fun `restored topic arguments decode exactly once for search and sharing`() =
        runTest {
            val encoded = "C%2B%2B+%252B%2F%23%E7%8C%AB"
            val handle = SavedStateHandle(mapOf("topic" to encoded))
            val vm = TagFeedViewModel(searchRepository, postInteractionService, postShadowManager, preferencesRepository, handle)
            advanceUntilIdle()

            assertEquals("C++ %2B/#猫", vm.uiState.value.title)
            assertEquals("https://bsky.app/topic/C%2B%2B%20%252B%2F%23%E7%8C%AB", vm.buildShareUrl())
            coVerify { searchRepository.searchTopicPosts("C++ %2B/#猫", "top", null, TopicSearchMode.DECLARED) }
        }

    private fun page(
        uri: String,
        cursor: String? = null,
    ) = Result.success(PostSearchPage(listOf(makePost(uri)), cursor, cursor != null, emptyList()))

    private fun tagFeed(key: String = "tag") =
        TagFeedViewModel(
            searchRepository,
            postInteractionService,
            postShadowManager,
            preferencesRepository,
            SavedStateHandle(mapOf(key to "birds")),
        )

    @Test
    fun `returning offline keeps loaded top rows and the next cursor`() =
        runTest {
            coEvery { searchRepository.searchPosts(any(), any(), "top", "cur1") } returns page("second", "cur2")
            coEvery { searchRepository.searchPosts(any(), any(), "top", "cur2") } returns page("third")
            val vm = tagFeed()
            advanceUntilIdle()
            vm.loadMore()
            advanceUntilIdle()
            val top = vm.uiState.value.page
            assertEquals(2, top.items.size)
            coEvery { searchRepository.searchPosts(any(), any(), any(), null) } returns Result.failure(Exception("offline"))
            vm.selectSort(TagSort.LATEST)
            advanceUntilIdle()
            assertEquals(
                "Failed to load posts",
                vm.uiState.value.page.error
                    ?.message,
            )
            vm.selectSort(TagSort.TOP)
            advanceUntilIdle()
            assertEquals(top, vm.uiState.value.page)
            coVerify(exactly = 1) { searchRepository.searchPosts(any(), any(), "top", null) }
            vm.loadMore()
            advanceUntilIdle()
            assertEquals(
                listOf("at://post/1", "second", "third"),
                vm.uiState.value.page.items
                    .map { it.uri },
            )
        }

    @Test
    fun `slow latest stays isolated and completes once even across switches`() =
        runTest {
            val latest = CompletableDeferred<Result<PostSearchPage>>()
            coEvery { searchRepository.searchTopicPosts("birds", "recent", null, TopicSearchMode.DECLARED) } coAnswers {
                latest.await().map { TopicPostPage(it, TopicSearchMode.DECLARED) }
            }
            val vm = tagFeed("topic")
            advanceUntilIdle()
            vm.selectSort(TagSort.LATEST)
            advanceUntilIdle()
            vm.selectSort(TagSort.TOP)
            vm.selectSort(TagSort.LATEST)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.page.isLoading)
            vm.selectSort(TagSort.TOP)
            latest.complete(page("new"))
            advanceUntilIdle()
            assertEquals(
                "at://post/1",
                vm.uiState.value.page.items
                    .single()
                    .uri,
            )
            vm.selectSort(TagSort.LATEST)
            assertEquals(
                "new",
                vm.uiState.value.page.items
                    .single()
                    .uri,
            )
            coVerify(exactly = 1) { searchRepository.searchTopicPosts("birds", "recent", null, TopicSearchMode.DECLARED) }
        }

    @Test
    fun filteredKeywordPagesWaitForVisibleMatchesBeforeLabeling() =
        runTest {
            val keyword = TopicSearchMode.KEYWORD
            every { postShadowManager.mergeInto(any()) } answers { firstArg<FeedPost>().takeUnless { it.uri == "hidden" } }
            coEvery { searchRepository.searchTopicPosts("birds", "top", null, TopicSearchMode.DECLARED) } returns
                page("hidden", "cursor").map { TopicPostPage(it, keyword) }
            coEvery { searchRepository.searchTopicPosts("birds", "top", "cursor", keyword) } returns
                page("visible").map { TopicPostPage(it, keyword) }
            val vm = tagFeed("topic")
            advanceUntilIdle()
            assertFalse(vm.uiState.value.showingKeywordMatches)
            vm.loadMore()
            advanceUntilIdle()
            assertTrue(vm.uiState.value.showingKeywordMatches)
        }

    @Test
    fun `each topic tab keeps its cursor mode until a successful refresh`() =
        runTest {
            val declared = TopicSearchMode.DECLARED
            val keyword = TopicSearchMode.KEYWORD
            coEvery { searchRepository.searchTopicPosts("birds", "top", null, declared) } returns
                page("fallback", "first").map { TopicPostPage(it, keyword) } andThen
                Result.failure<TopicPostPage>(Exception("offline")) andThen
                page("declared", "reset").map { TopicPostPage(it, declared) }
            coEvery { searchRepository.searchTopicPosts("birds", "top", "first", keyword) } returns
                Result.failure<TopicPostPage>(Exception("offline")) andThen
                page("fallback2").map { TopicPostPage(it, keyword) }

            val vm = tagFeed("topic")
            advanceUntilIdle()
            assertTrue(vm.uiState.value.showingKeywordMatches)
            vm.selectSort(TagSort.LATEST)
            assertFalse(vm.uiState.value.showingKeywordMatches)
            advanceUntilIdle()
            vm.loadMore()
            advanceUntilIdle()
            coVerify { searchRepository.searchTopicPosts("birds", "recent", "cur1", declared) }
            assertFalse(vm.uiState.value.showingKeywordMatches)
            vm.selectSort(TagSort.TOP)
            vm.refresh()
            advanceUntilIdle()
            assertTrue(vm.uiState.value.showingKeywordMatches)
            assertEquals(
                "Failed to load posts",
                vm.uiState.value.page.error
                    ?.message,
            )
            vm.loadMore()
            advanceUntilIdle()
            assertEquals("first", vm.uiState.value.page.failedCursor)
            vm.loadMore()
            advanceUntilIdle()
            assertEquals(
                listOf("fallback", "fallback2"),
                vm.uiState.value.page.items
                    .map { it.uri },
            )
            assertTrue(vm.uiState.value.showingKeywordMatches)
            coVerify(exactly = 2) { searchRepository.searchTopicPosts("birds", "top", "first", keyword) }
            vm.refresh()
            advanceUntilIdle()
            assertFalse(vm.uiState.value.showingKeywordMatches)
            assertEquals(
                "declared",
                vm.uiState.value.page.items
                    .single()
                    .uri,
            )
            vm.loadMore()
            advanceUntilIdle()
            coVerify { searchRepository.searchTopicPosts("birds", "top", "reset", declared) }
        }

    @Test
    fun `an empty tab stays fetched until refresh and refreshing leaves the other tab alone`() =
        runTest {
            val empty = PostSearchPage(emptyList(), null, false, emptyList())
            coEvery { searchRepository.searchPosts(any(), any(), "recent", null) } returns Result.success(empty) andThen page("new")
            val vm = tagFeed()
            advanceUntilIdle()
            val top = vm.uiState.value.page
            vm.selectSort(TagSort.LATEST)
            advanceUntilIdle()
            vm.selectSort(TagSort.TOP)
            vm.selectSort(TagSort.LATEST)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.page.isFetched)
            assertTrue(
                vm.uiState.value.page.items
                    .isEmpty(),
            )
            coVerify(exactly = 1) { searchRepository.searchPosts(any(), any(), "recent", null) }
            vm.refresh()
            advanceUntilIdle()
            assertEquals(
                "new",
                vm.uiState.value.page.items
                    .single()
                    .uri,
            )
            vm.selectSort(TagSort.TOP)
            assertEquals(top, vm.uiState.value.page)
        }

    @Test
    fun `shadow changes and a failed second page survive a round trip`() =
        runTest {
            val revision = MutableStateFlow(0L)
            every { postShadowManager.revision } returns revision
            coEvery { searchRepository.searchPosts(any(), any(), "top", "cur1") } returns
                Result.failure<PostSearchPage>(Exception("offline")) andThen page("second")
            val vm = tagFeed()
            advanceUntilIdle()
            vm.loadMore()
            advanceUntilIdle()
            vm.selectSort(TagSort.LATEST)
            advanceUntilIdle()
            every { postShadowManager.mergeInto(any()) } answers { firstArg<FeedPost>().copy(isBookmarked = true) }
            revision.value++
            advanceUntilIdle()
            vm.selectSort(TagSort.TOP)
            assertTrue(
                vm.uiState.value.page.items
                    .single()
                    .isBookmarked,
            )
            assertEquals("cur1", vm.uiState.value.page.failedCursor)
            vm.loadMore()
            advanceUntilIdle()
            assertEquals(2, vm.uiState.value.page.items.size)
            assertNull(vm.uiState.value.page.error)
            every { postShadowManager.mergeInto(any()) } returns null
            revision.value++
            advanceUntilIdle()
            vm.selectSort(TagSort.LATEST)
            assertTrue(
                vm.uiState.value.page.items
                    .isEmpty(),
            )
            assertTrue(vm.uiState.value.page.isFetched)
            assertFalse(vm.uiState.value.page.isLoading)
        }

    @Test
    fun `loadMore deduplicates overlapping posts and stops when server repeats cursor`() =
        runTest {
            coEvery { searchRepository.searchPosts(any(), any(), "top", "cur1") } returns
                Result.success(
                    PostSearchPage(
                        posts = listOf(makePost("at://post/1"), makePost("at://post/2")),
                        cursor = "cur1",
                        hasMore = true,
                        detectedQueryLanguages = emptyList(),
                    ),
                )
            val vm = tagFeed()
            advanceUntilIdle()

            vm.loadMore()
            advanceUntilIdle()
            vm.loadMore()
            advanceUntilIdle()

            val page = vm.uiState.value.page
            assertEquals(listOf("at://post/1", "at://post/2"), page.items.map { it.uri })
            assertFalse(page.hasMore)
            assertFalse(page.isLoadingMore)
            coVerify(exactly = 1) { searchRepository.searchPosts(any(), any(), "top", "cur1") }
        }

    @Test
    fun `canceled loadMore cannot publish failure over refresh results`() =
        runTest {
            val releaseOldLoadMore = CompletableDeferred<Unit>()
            coEvery { searchRepository.searchPosts(any(), any(), "top", "cur1") } coAnswers {
                runCatching { awaitCancellation() }.onFailure {
                    withContext(NonCancellable) { releaseOldLoadMore.await() }
                }
            }
            val vm = tagFeed()
            advanceUntilIdle()

            vm.loadMore()
            runCurrent()
            assertTrue(vm.uiState.value.page.isLoadingMore)

            coEvery { searchRepository.searchPosts(any(), any(), "top", null) } returns page("at://post/refreshed", "cur2")
            vm.refresh()
            advanceUntilIdle()
            releaseOldLoadMore.complete(Unit)
            advanceUntilIdle()

            val page = vm.uiState.value.page
            assertEquals(listOf("at://post/refreshed"), page.items.map { it.uri })
            assertNull(page.error)
            assertNull(page.failedCursor)
            assertFalse(page.isLoadingMore)
            assertFalse(page.isLoading)
        }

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

    @Test
    fun `isMuted reacts to active tag-targeted muted words and ignores content-only and expired words`() =
        runTest {
            val vm = tagFeed()
            advanceUntilIdle()
            assertFalse(vm.uiState.value.isMuted)

            prefsFlow.value = makePrefs(listOf(MutedWord("1", "birds", setOf(MutedWordTarget.CONTENT), "all", null)))
            advanceUntilIdle()
            assertFalse(vm.uiState.value.isMuted)

            prefsFlow.value =
                makePrefs(listOf(MutedWord("2", "birds", setOf(MutedWordTarget.TAG), "all", Instant.now().minusSeconds(60))))
            advanceUntilIdle()
            assertFalse(vm.uiState.value.isMuted)

            prefsFlow.value =
                makePrefs(listOf(MutedWord("3", "#BIRDS", setOf(MutedWordTarget.TAG), "all", Instant.now().plusSeconds(3600))))
            advanceUntilIdle()
            assertTrue(vm.uiState.value.isMuted)
        }

    @Test
    fun `toggleMuteTag unmutes tag atomically while preserving mixed targets legacy rules and expired mutes`() =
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
            val vm =
                TagFeedViewModel(
                    searchRepository,
                    postInteractionService,
                    postShadowManager,
                    realRepo,
                    SavedStateHandle(mapOf("tag" to "spoilers")),
                )
            val events = mutableListOf<TagMuteEvent>()
            val job = launch { vm.muteEvents.collect { events += it } }
            advanceUntilIdle()

            assertTrue(vm.uiState.value.isMuted)
            vm.toggleMuteTag()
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
            assertFalse(vm.uiState.value.isMuted)
            assertEquals(listOf(TagMuteEvent.Unmuted("#spoilers")), events)
            assertFalse(vm.uiState.value.isMuteUpdating)
            job.cancel()
        }

    @Test
    fun `toggleMuteTag treats expired mute as unmuted and appends active tag rule`() =
        runTest {
            val past = Instant.now().minusSeconds(60)
            val expiredTag = MutedWord("id-expired", "spoilers", setOf(MutedWordTarget.TAG), "exclude-following", past)
            val legacyContentOnly = MutedWord(null, "spoilers", setOf(MutedWordTarget.CONTENT), "all", null)

            val (realRepo, readServerWords) = createRealPreferencesRepository(listOf(expiredTag, legacyContentOnly))
            val vm =
                TagFeedViewModel(
                    searchRepository,
                    postInteractionService,
                    postShadowManager,
                    realRepo,
                    SavedStateHandle(mapOf("tag" to "spoilers")),
                )
            val events = mutableListOf<TagMuteEvent>()
            val job = launch { vm.muteEvents.collect { events += it } }
            advanceUntilIdle()

            assertFalse(vm.uiState.value.isMuted)
            vm.toggleMuteTag()
            advanceUntilIdle()

            val written = readServerWords()
            assertEquals(3, written.size)
            assertEquals(expiredTag, written[0])
            assertEquals(legacyContentOnly, written[1])
            assertEquals("spoilers", written[2].value)
            assertEquals(setOf(MutedWordTarget.TAG), written[2].targets)
            assertEquals("all", written[2].actorTarget)
            assertNull(written[2].expiresAt)
            assertTrue(!written[2].id.isNullOrBlank())
            assertTrue(vm.uiState.value.isMuted)
            assertEquals(listOf(TagMuteEvent.Muted("#spoilers")), events)
            assertFalse(vm.uiState.value.isMuteUpdating)
            job.cancel()
        }

    @Test
    fun `toggleMuteTag emits error on failure and is a no-op in topic mode`() =
        runTest {
            coEvery { preferencesRepository.setHashtagMuted(any(), any(), any()) } returns Result.failure(Exception("offline"))
            val cashtagVm =
                TagFeedViewModel(
                    searchRepository,
                    postInteractionService,
                    postShadowManager,
                    preferencesRepository,
                    SavedStateHandle(mapOf("tag" to "\$aapl")),
                )
            val events = mutableListOf<TagMuteEvent>()
            val job = launch { cashtagVm.muteEvents.collect { events += it } }
            advanceUntilIdle()

            cashtagVm.toggleMuteTag()
            advanceUntilIdle()

            assertEquals(listOf(TagMuteEvent.Error("\$AAPL", targetMuted = true)), events)
            assertFalse(cashtagVm.uiState.value.isMuteUpdating)
            job.cancel()

            val topicVm = tagFeed("topic")
            advanceUntilIdle()
            topicVm.toggleMuteTag()
            advanceUntilIdle()
            coVerify(exactly = 1) { preferencesRepository.setHashtagMuted(any(), any(), any()) }
        }
}
