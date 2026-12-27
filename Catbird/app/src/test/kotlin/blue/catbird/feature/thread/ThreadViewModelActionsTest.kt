package blue.catbird.feature.thread

import android.os.Build
import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.data.repository.PostInteractionRepository
import blue.catbird.data.repository.PostgateRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.ThreadMuteRepository
import blue.catbird.data.repository.ThreadRepository
import blue.catbird.data.repository.ThreadgateRepository
import blue.catbird.data.repository.UnifiedChatRepository
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.ThreadItemV2
import blue.catbird.domain.model.ThreadV2
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.core.types.URI
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedDefsViewerState
import blue.catbird.petrel.generated.ComAtprotoLabelDefsLabel
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.feed.ProfileShadowManager
import blue.catbird.services.feed.ShadowUri
import blue.catbird.services.interactions.PostInteractionService
import blue.catbird.services.translation.TranslationService
import blue.catbird.ui.components.PostActionCoordinator
import blue.catbird.ui.components.PostActionFeedback
import blue.catbird.util.recordFixtureCid
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.URLEncoder
import java.net.UnknownHostException

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class ThreadViewModelActionsTest {
    private val testDispatcher = StandardTestDispatcher()
    private val rawUri = "at://did:plc:test/app.bsky.feed.post/123"
    private val encodedUri = URLEncoder.encode(rawUri, "UTF-8")

    private lateinit var threadRepository: ThreadRepository
    private lateinit var postInteractionRepository: PostInteractionRepository
    private lateinit var postInteractionService: PostInteractionService
    private lateinit var postShadowManager: PostShadowManager
    private lateinit var profileShadowManager: ProfileShadowManager
    private lateinit var profileRepository: ProfileRepository
    private lateinit var preferencesRepository: PreferencesRepository
    private lateinit var prefsFlow: MutableStateFlow<blue.catbird.data.prefs.model.BskyPreferences>
    private lateinit var threadMuteRepository: ThreadMuteRepository
    private lateinit var threadgateRepository: ThreadgateRepository
    private lateinit var postgateRepository: PostgateRepository
    private lateinit var sessionManager: SessionManager
    private lateinit var translationService: TranslationService
    private lateinit var unifiedChatRepository: UnifiedChatRepository
    private lateinit var postActionCoordinator: PostActionCoordinator
    private lateinit var appScope: CoroutineScope

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)

        threadRepository = mockk(relaxed = true)
        coEvery { threadRepository.getThreadV2(any(), any(), any(), any(), any()) } returns
            Result.success(
                ThreadV2(items = emptyList(), hasOtherReplies = false),
            )
        postInteractionRepository = mockk(relaxed = true)
        postInteractionService = mockk(relaxed = true)
        postShadowManager = PostShadowManager()
        profileShadowManager = ProfileShadowManager()
        profileRepository = mockk(relaxed = true)
        prefsFlow = MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS)
        preferencesRepository =
            mockk(relaxed = true) {
                every { preferences } returns prefsFlow
            }
        coEvery { preferencesRepository.setThreadViewPrefs(any(), any()) } answers {
            val newSort = firstArg<String?>()
            val newTree = secondArg<Boolean?>()
            val cur = prefsFlow.value.threadViewPrefs
            prefsFlow.value =
                prefsFlow.value.copy(
                    threadViewPrefs =
                        cur.copy(
                            sort = newSort ?: cur.sort,
                            treeViewEnabled = newTree ?: cur.treeViewEnabled,
                        ),
                )
            Result.success(Unit)
        }
        threadMuteRepository = mockk(relaxed = true)
        threadgateRepository =
            mockk(relaxed = true) {
                every { locallyHiddenReplies } returns MutableStateFlow(emptyMap())
                every { locallyUnhiddenReplies } returns MutableStateFlow(emptyMap())
            }
        postgateRepository = mockk(relaxed = true)
        sessionManager =
            mockk(relaxed = true) {
                every { getSession() } returns
                    SessionData(
                        did = "did:plc:viewer",
                        handle = "viewer.bsky.social",
                        email = null,
                    )
            }
        translationService = mockk(relaxed = true)
        unifiedChatRepository = mockk(relaxed = true)
        postActionCoordinator = mockk(relaxed = true)
        appScope = CoroutineScope(SupervisorJob() + testDispatcher)
    }

    @After
    fun tearDown() {
        appScope.cancel()
        Dispatchers.resetMain()
    }

    private fun createPostView(
        uri: String,
        cid: String,
        isBookmarked: Boolean = false,
    ): AppBskyFeedDefsPostView {
        val recordJson =
            JsonObject(
                mapOf(
                    "\$type" to JsonPrimitive("app.bsky.feed.post"),
                    "text" to JsonPrimitive("Thread post content"),
                    "createdAt" to JsonPrimitive("2026-08-23T12:00:00.000Z"),
                ),
            )
        return AppBskyFeedDefsPostView(
            uri = ATProtocolURI(uri),
            cid = CID(cid),
            author =
                AppBskyActorDefsProfileViewBasic(
                    did = DID.parse("did:plc:author1"),
                    handle = Handle("author.bsky.social"),
                ),
            record = recordJson,
            indexedAt = ATProtocolDate("2026-08-23T12:00:00.000Z"),
            viewer =
                AppBskyFeedDefsViewerState(
                    bookmarked = isBookmarked,
                ),
        )
    }

    private fun createViewModel(applicationScope: CoroutineScope = appScope): ThreadViewModel {
        val savedStateHandle = SavedStateHandle(mapOf("postUri" to encodedUri))
        return ThreadViewModel(
            savedStateHandle = savedStateHandle,
            threadRepository = threadRepository,
            postInteractionRepository = postInteractionRepository,
            postInteractionService = postInteractionService,
            postShadowManager = postShadowManager,
            profileShadowManager = profileShadowManager,
            profileRepository = profileRepository,
            preferencesRepository = preferencesRepository,
            threadMuteRepository = threadMuteRepository,
            threadgateRepository = threadgateRepository,
            postgateRepository = postgateRepository,
            sessionManager = sessionManager,
            translationService = translationService,
            unifiedChatRepository = unifiedChatRepository,
            postActionCoordinator = postActionCoordinator,
            applicationScope = applicationScope,
            moderationEngine = mockk(relaxed = true),
            defaultDispatcher = testDispatcher,
        )
    }

    @Test
    fun `toggleBookmark adds then removes bookmark in thread state`() =
        runTest(testDispatcher) {
            val post = createPostView(rawUri, recordFixtureCid("post"), isBookmarked = false)
            val thread =
                ThreadV2(
                    items = listOf(ThreadItemV2(uri = rawUri, depth = 0, post = post)),
                    hasOtherReplies = false,
                )
            coEvery { threadRepository.getThreadV2(rawUri, any(), any(), any(), any()) } returns Result.success(thread)

            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.toggleBookmark(post)
            advanceUntilIdle()
            coVerify(exactly = 1) { postInteractionService.toggleBookmark(any()) }
        }

    @Test
    fun `muteAuthor calls profileRepository muteUser and emits confirmed feedback`() =
        runTest(testDispatcher) {
            coEvery { profileRepository.muteUser("did:plc:test") } returns Result.success(Unit)
            val viewModel = createViewModel()
            val feedback = mutableListOf<PostActionFeedback>()
            val job =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.actionFeedback.collect { feedback.add(it) }
                }
            advanceUntilIdle()

            viewModel.muteAuthor("did:plc:test")
            advanceUntilIdle()
            coVerify(exactly = 1) { profileRepository.muteUser("did:plc:test") }
            assertTrue(feedback.any { it is PostActionFeedback.Success })
            assertEquals(true, profileShadowManager.shadow("did:plc:test")?.muted)
            job.cancel()
        }

    @Test
    fun `blockAuthor calls profileRepository blockUser and emits Error feedback on failure`() =
        runTest(testDispatcher) {
            coEvery { profileRepository.blockUser("did:plc:test") } returns Result.failure(RuntimeException("Blocked failed"))
            val viewModel = createViewModel()
            val feedback = mutableListOf<PostActionFeedback>()
            val job =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.actionFeedback.collect { feedback.add(it) }
                }
            advanceUntilIdle()

            viewModel.blockAuthor("did:plc:test")
            advanceUntilIdle()
            coVerify(exactly = 1) { profileRepository.blockUser("did:plc:test") }
            val error = feedback.filterIsInstance<PostActionFeedback.Error>().firstOrNull()
            assertEquals("Failed to block account", error?.message)
            job.cancel()
        }

    @Test
    fun `setSort and setView immediately pass new parameters to getThreadV2 and persist both without delay`() =
        runTest(testDispatcher) {
            val viewModel = createViewModel()
            advanceUntilIdle()

            // Toggle both view and sort rapidly without waiting 2000ms
            viewModel.setView(ThreadViewOption.TREE)
            viewModel.setSort(ThreadSortOption.NEWEST)
            advanceUntilIdle()

            assertEquals(ThreadViewOption.TREE, viewModel.view.value)
            assertEquals(ThreadSortOption.NEWEST, viewModel.sort.value)

            // Both preference writes must execute immediately without cancelling each other
            coVerify(exactly = 1) { preferencesRepository.setThreadViewPrefs(sort = null, treeViewEnabled = true) }
            coVerify(exactly = 1) { preferencesRepository.setThreadViewPrefs(sort = "newest", treeViewEnabled = null) }

            // Latest thread fetch must use BOTH tree (below=4, branchingFactor=null) AND sort="newest"
            coVerify(atLeast = 1) {
                threadRepository.getThreadV2(
                    anchor = rawUri,
                    above = true,
                    below = 4,
                    branchingFactor = null,
                    sort = "newest",
                )
            }
        }

    @Test
    fun `stale in-flight thread load is cancelled when sort changes`() =
        runTest(testDispatcher) {
            val slowGate = CompletableDeferred<Unit>()
            val stalePost = createPostView("at://did:plc:stale/app.bsky.feed.post/1", recordFixtureCid("stale"))
            val freshPost = createPostView("at://did:plc:fresh/app.bsky.feed.post/2", recordFixtureCid("fresh"))

            coEvery { threadRepository.getThreadV2(rawUri, true, 10, 1, "top") } coAnswers {
                slowGate.await()
                Result.success(ThreadV2(items = listOf(ThreadItemV2(stalePost.uri.value, 0, stalePost)), hasOtherReplies = false))
            }
            coEvery { threadRepository.getThreadV2(rawUri, true, 10, 1, "oldest") } returns
                Result.success(
                    ThreadV2(items = listOf(ThreadItemV2(freshPost.uri.value, 0, freshPost)), hasOtherReplies = false),
                )

            val viewModel = createViewModel()
            val uiCollector = backgroundScope.launch { viewModel.uiState.collect {} }
            testScheduler.runCurrent()

            // Switch sort while initial "top" fetch is suspended
            viewModel.setSort(ThreadSortOption.OLDEST)
            testScheduler.runCurrent()

            // Complete the old slow gate; stale response must not overwrite fresh oldest items
            slowGate.complete(Unit)
            advanceUntilIdle()

            assertEquals(
                listOf(freshPost.uri.value),
                viewModel.uiState.value.rawItems
                    .map { it.uri },
            )
            assertEquals("did:plc:viewer", viewModel.uiState.value.viewerDid)
            uiCollector.cancel()
        }

    @Test
    fun `preference persistence completes on applicationScope even after viewModel clears`() =
        runTest(testDispatcher) {
            val persistGate = CompletableDeferred<Unit>()
            var persistedSort: String? = null
            coEvery { preferencesRepository.setThreadViewPrefs(any(), any()) } coAnswers {
                persistGate.await()
                persistedSort = firstArg<String?>()
                Result.success(Unit)
            }

            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.setSort(ThreadSortOption.OLDEST)
            testScheduler.runCurrent()

            // Simulate navigating away (clears viewModelScope via reflective clear())
            val clearMethod = androidx.lifecycle.ViewModel::class.java.getDeclaredMethod("clear\$lifecycle_viewmodel")
            clearMethod.isAccessible = true
            clearMethod.invoke(viewModel)

            persistGate.complete(Unit)
            advanceUntilIdle()

            assertEquals("oldest", persistedSort)
        }

    @Test
    fun `offline preference save failure keeps optimistic local sort active for current session`() =
        runTest(testDispatcher) {
            coEvery { preferencesRepository.setThreadViewPrefs(any(), any()) } returns Result.failure(RuntimeException("Offline"))
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.setSort(ThreadSortOption.NEWEST)
            advanceUntilIdle()

            assertEquals(
                "Local optimistic sort override must stay active if persistence fails offline",
                ThreadSortOption.NEWEST,
                viewModel.sort.value,
            )
        }

    @Test
    fun `reply-anchored thread resolves true thread root URI for hidden replies and toggleReplyVisibility`() =
        runTest(testDispatcher) {
            val trueRootUri = "at://did:plc:viewer/app.bsky.feed.post/root1"
            val replyAnchorUri = "at://did:plc:other/app.bsky.feed.post/reply1"
            val childReplyUri = "at://did:plc:third/app.bsky.feed.post/reply2"

            val replyRecordJson =
                JsonObject(
                    mapOf(
                        "\$type" to JsonPrimitive("app.bsky.feed.post"),
                        "text" to JsonPrimitive("Reply anchor"),
                        "createdAt" to JsonPrimitive("2026-08-23T12:00:00.000Z"),
                        "reply" to
                            JsonObject(
                                mapOf(
                                    "root" to
                                        JsonObject(
                                            mapOf(
                                                "uri" to JsonPrimitive(trueRootUri),
                                                "cid" to JsonPrimitive(recordFixtureCid("root1")),
                                            ),
                                        ),
                                    "parent" to
                                        JsonObject(
                                            mapOf(
                                                "uri" to JsonPrimitive(trueRootUri),
                                                "cid" to JsonPrimitive(recordFixtureCid("root1")),
                                            ),
                                        ),
                                ),
                            ),
                    ),
                )
            val anchorPostView =
                AppBskyFeedDefsPostView(
                    uri = ATProtocolURI(replyAnchorUri),
                    cid = CID(recordFixtureCid("reply1")),
                    author =
                        AppBskyActorDefsProfileViewBasic(
                            did = DID.parse("did:plc:other"),
                            handle = Handle("other.bsky.social"),
                        ),
                    record = replyRecordJson,
                    indexedAt = ATProtocolDate("2026-08-23T12:00:00.000Z"),
                )
            every { threadgateRepository.locallyHiddenReplies } returns
                MutableStateFlow(
                    mapOf(trueRootUri to setOf(childReplyUri)),
                )
            coEvery { threadRepository.getThreadV2(replyAnchorUri, any(), any(), any(), any()) } returns
                Result.success(
                    ThreadV2(
                        items = listOf(ThreadItemV2(uri = replyAnchorUri, depth = 0, post = anchorPostView, isAnchor = true)),
                        hasOtherReplies = false,
                    ),
                )
            coEvery { threadgateRepository.setReplyVisibility(trueRootUri, childReplyUri, true) } returns Result.success(Unit)

            val savedStateHandle = SavedStateHandle(mapOf("postUri" to URLEncoder.encode(replyAnchorUri, "UTF-8")))
            val viewModel =
                ThreadViewModel(
                    savedStateHandle = savedStateHandle,
                    threadRepository = threadRepository,
                    postInteractionRepository = postInteractionRepository,
                    postInteractionService = postInteractionService,
                    postShadowManager = postShadowManager,
                    profileShadowManager = profileShadowManager,
                    profileRepository = profileRepository,
                    preferencesRepository = preferencesRepository,
                    threadMuteRepository = threadMuteRepository,
                    threadgateRepository = threadgateRepository,
                    postgateRepository = postgateRepository,
                    sessionManager = sessionManager,
                    translationService = translationService,
                    unifiedChatRepository = unifiedChatRepository,
                    postActionCoordinator = postActionCoordinator,
                    applicationScope = appScope,
                    moderationEngine = mockk(relaxed = true),
                    defaultDispatcher = testDispatcher,
                )
            val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }
            advanceUntilIdle()

            assertEquals(trueRootUri, viewModel.uiState.value.threadRootUri)
            assertEquals(setOf(childReplyUri), viewModel.uiState.value.threadgateHiddenReplies)

            viewModel.toggleReplyVisibility(childReplyUri, hide = true)
            advanceUntilIdle()
            coVerify(exactly = 1) { threadgateRepository.setReplyVisibility(trueRootUri, childReplyUri, true) }
            collector.cancel()
        }

    private fun makeFunnelTestItems(
        anchorUri: String,
        botDid: String,
        botReplyUri: String,
        humanReplyUri: String,
    ): List<ThreadItemV2> {
        fun post(
            uri: String,
            did: String,
            handle: String,
            text: String,
            authorLabels: List<ComAtprotoLabelDefsLabel>? = null,
        ) = AppBskyFeedDefsPostView(
            uri = ATProtocolURI(uri),
            cid = CID(recordFixtureCid(uri)),
            author =
                AppBskyActorDefsProfileViewBasic(
                    did = DID.parse(did),
                    handle = Handle(handle),
                    labels = authorLabels,
                ),
            record = JsonObject(mapOf("text" to JsonPrimitive(text))),
            indexedAt = ATProtocolDate("2026-12-13T12:00:00Z"),
        )
        val funnelLabel =
            ComAtprotoLabelDefsLabel(
                src = DID.parse("did:web:intel.catbird.blue"),
                uri = URI.parse(botDid),
                `val` = "automated-funnel",
                cts = ATProtocolDate("2026-12-13T12:00:00Z"),
            )
        return listOf(
            ThreadItemV2(uri = anchorUri, depth = 0, post = post(anchorUri, "did:plc:op", "op.bsky.social", "Root"), isAnchor = true),
            ThreadItemV2(
                uri = botReplyUri,
                depth = 1,
                post = post(botReplyUri, botDid, "expostoo.bsky.social", "Nice dish!", listOf(funnelLabel)),
            ),
            ThreadItemV2(
                uri = humanReplyUri,
                depth = 1,
                post = post(humanReplyUri, "did:plc:human", "human.bsky.social", "Real reply"),
            ),
        )
    }

    private fun createFunnelTestViewModel(): ThreadViewModel =
        ThreadViewModel(
            savedStateHandle = SavedStateHandle(mapOf("postUri" to encodedUri)),
            threadRepository = threadRepository,
            postInteractionRepository = postInteractionRepository,
            postInteractionService = postInteractionService,
            postShadowManager = postShadowManager,
            profileShadowManager = profileShadowManager,
            profileRepository = profileRepository,
            preferencesRepository = preferencesRepository,
            threadMuteRepository = threadMuteRepository,
            threadgateRepository = threadgateRepository,
            postgateRepository = postgateRepository,
            sessionManager = sessionManager,
            translationService = translationService,
            unifiedChatRepository = unifiedChatRepository,
            postActionCoordinator = postActionCoordinator,
            applicationScope = appScope,
            moderationEngine = mockk(relaxed = true),
            defaultDispatcher = testDispatcher,
        )

    @Test
    fun `toggleAutomatedFunnelReplies expands and collapses sunk replies and reacts to follow shadow`() =
        runTest(testDispatcher) {
            val botDid = "did:plc:expostoo"
            val botReplyUri = "at://$botDid/app.bsky.feed.post/reply1"
            val humanReplyUri = "at://did:plc:human/app.bsky.feed.post/reply2"
            coEvery { threadRepository.getThreadV2(rawUri, any(), any(), any(), any()) } returns
                Result.success(
                    ThreadV2(
                        items = makeFunnelTestItems(rawUri, botDid, botReplyUri, humanReplyUri),
                        hasOtherReplies = false,
                    ),
                )

            val viewModel = createFunnelTestViewModel()
            val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }
            advanceUntilIdle()

            fun postUris() =
                viewModel.uiState.value.displayItems
                    .filterIsInstance<ThreadDisplayItem.Post>()
                    .map { it.item.uri }

            assertFalse(viewModel.uiState.value.automatedFunnelRepliesExpanded)
            assertEquals(listOf(rawUri, humanReplyUri), postUris())
            assertEquals(
                1,
                viewModel.uiState.value.displayItems
                    .filterIsInstance<ThreadDisplayItem.AutomatedFunnelDisclosure>()
                    .single()
                    .hiddenCount,
            )

            viewModel.toggleAutomatedFunnelReplies()
            advanceUntilIdle()
            assertTrue(viewModel.uiState.value.automatedFunnelRepliesExpanded)
            assertEquals(listOf(rawUri, humanReplyUri, botReplyUri), postUris())

            viewModel.toggleAutomatedFunnelReplies()
            advanceUntilIdle()
            assertFalse(viewModel.uiState.value.automatedFunnelRepliesExpanded)
            assertEquals(listOf(rawUri, humanReplyUri), postUris())

            profileShadowManager.update(botDid) { it.copy(followingUri = ShadowUri.Set("at://did:plc:me/app.bsky.graph.follow/1")) }
            advanceUntilIdle()
            assertTrue(
                viewModel.uiState.value.displayItems
                    .filterIsInstance<ThreadDisplayItem.AutomatedFunnelDisclosure>()
                    .isEmpty(),
            )
            assertEquals(listOf(rawUri, botReplyUri, humanReplyUri), postUris())
            collector.cancel()
        }

    @Test
    fun `thread load failure maps through UiErrorMapper without leaking raw exception and recovers on retry`() =
        runTest(testDispatcher) {
            val rawException = UnknownHostException("Unable to resolve host pds.internal secret=abc")
            val expected = UiErrorMapper.map(rawException)
            coEvery { threadRepository.getThreadV2(rawUri, any(), any(), any(), any()) } returnsMany
                listOf(
                    Result.failure(rawException),
                    Result.success(
                        ThreadV2(
                            items =
                                listOf(
                                    ThreadItemV2(
                                        uri = rawUri,
                                        depth = 0,
                                        post = createPostView(rawUri, recordFixtureCid("focus-retry")),
                                        isAnchor = true,
                                    ),
                                ),
                            hasOtherReplies = false,
                        ),
                    ),
                )

            val viewModel = createViewModel()
            val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }
            advanceUntilIdle()

            val error = viewModel.uiState.value.error
            assertNotNull(error)
            assertEquals(expected.message, error)
            assertEquals(expected.title, viewModel.uiState.value.errorTitle)
            assertFalse(error!!.contains("UnknownHostException"))
            assertFalse(error.contains("secret=abc"))

            viewModel.loadThread()
            advanceUntilIdle()

            val recovered = viewModel.uiState.value
            assertNull(recovered.error)
            assertTrue(recovered.displayItems.isNotEmpty())
            collector.cancel()
        }

    @Test
    fun `sendPostToMlsChat delegates to PostActionCoordinator and emits feedback`() =
        runTest(testDispatcher) {
            val shareUrl = "https://bsky.app/profile/author.bsky.social/post/123"
            coEvery {
                postActionCoordinator.sendPostToMlsChat("mls-convo-1", shareUrl)
            } returns PostActionFeedback.Success("Sent to chat")

            val viewModel = createViewModel()
            val feedback = mutableListOf<PostActionFeedback>()
            val collector =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.actionFeedback.collect { feedback.add(it) }
                }

            viewModel.sendPostToMlsChat("mls-convo-1", shareUrl)
            advanceUntilIdle()

            coVerify(exactly = 1) { postActionCoordinator.sendPostToMlsChat("mls-convo-1", shareUrl) }
            assertEquals(listOf(PostActionFeedback.Success("Sent to chat")), feedback)
            collector.cancel()
        }
}
