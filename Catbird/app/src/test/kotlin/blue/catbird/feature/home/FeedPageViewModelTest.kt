package blue.catbird.feature.home

import blue.catbird.data.feed.FeedFeedbackError
import blue.catbird.data.feed.FeedFeedbackManager
import blue.catbird.data.feed.FeedFeedbackSession
import blue.catbird.data.feed.FeedInteractionEvent
import blue.catbird.data.feed.FeedPageState
import blue.catbird.data.feed.FeedPager
import blue.catbird.data.feed.FeedPagerFactory
import blue.catbird.data.feed.FeedSourceInfo
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPost
import blue.catbird.feature.smartfilters.SmartFilterStore
import blue.catbird.services.interactions.PostInteractionService
import blue.catbird.util.MainDispatcherRule
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FeedPageViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val pagerFactory = mockk<FeedPagerFactory>()
    private val feedbackManager = mockk<FeedFeedbackManager>(relaxed = true)
    private val postInteractionService = mockk<PostInteractionService>(relaxed = true)
    private val prefsRepo = mockk<PreferencesRepository>(relaxed = true)
    private val smartFilters = mockk<SmartFilterStore>(relaxed = true)

    @Test
    fun `poll triggers hasNew when pager reports new posts`() =
        runTest {
            val pager = mockk<FeedPager>(relaxed = true)
            val pagerStateFlow = MutableStateFlow(FeedPageState(isLoading = false))
            every { pager.state } returns pagerStateFlow
            coEvery { pager.hasNewPosts() } returns true

            every { pagerFactory.create(any(), any(), any(), any()) } returns pager

            val vm =
                FeedPageViewModel(
                    pagerFactory = pagerFactory,
                    feedbackManager = feedbackManager,
                    postInteractionService = postInteractionService,
                    preferencesRepository = prefsRepo,
                    smartFilters = smartFilters,
                )

            vm.initDescriptor(FeedDescriptor.Following)
            vm.setPageFocused(true)
            advanceTimeBy(61_000)

            assertTrue(vm.hasNew.value)

            coEvery { pager.hasNewPosts() } returns false
            vm.onLoadLatest()
            assertFalse(vm.hasNew.value)
            coVerify { pager.refresh(truncate = true) }
            vm.setPageFocused(false)
        }

    private fun samplePost(
        uri: String = "at://did:plc:alice/app.bsky.feed.post/1",
        feedContext: String? = "ctx-1",
        reqId: String? = "req-1",
    ) = FeedPost(
        uri = uri,
        cid = "cid-$uri",
        author = FeedAuthor("did:plc:alice", "alice.bsky.social", "Alice", null),
        text = "Hello world",
        indexedAt = "2026-08-24T12:00:00Z",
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
        feedContext = feedContext,
        reqId = reqId,
    )

    @Test
    fun `toggleLike invokes PostInteractionService and sends LIKE feedback when session is active`() =
        runTest {
            val pager = mockk<FeedPager>(relaxed = true)
            val feedbackSession = mockk<FeedFeedbackSession>(relaxed = true)
            every { pager.state } returns MutableStateFlow(FeedPageState(isLoading = false))
            every { pagerFactory.create(any(), any(), any(), any()) } returns pager
            every { feedbackManager.sessionFor(any()) } returns feedbackSession

            val vm =
                FeedPageViewModel(
                    pagerFactory = pagerFactory,
                    feedbackManager = feedbackManager,
                    postInteractionService = postInteractionService,
                    preferencesRepository = prefsRepo,
                    smartFilters = smartFilters,
                )
            vm.initDescriptor(FeedDescriptor.Following)

            val post = samplePost()
            vm.toggleLike(post)
            advanceUntilIdle()

            coVerifyOrder {
                postInteractionService.toggleLike(post)
                feedbackSession.send(
                    event = FeedInteractionEvent.LIKE,
                    postUri = post.uri,
                    feedContext = post.feedContext,
                    reqId = post.reqId,
                )
            }
        }

    @Test
    fun `toggleRepost invokes PostInteractionService and sends REPOST feedback when session is active`() =
        runTest {
            val pager = mockk<FeedPager>(relaxed = true)
            val feedbackSession = mockk<FeedFeedbackSession>(relaxed = true)
            every { pager.state } returns MutableStateFlow(FeedPageState(isLoading = false))
            every { pagerFactory.create(any(), any(), any(), any()) } returns pager
            every { feedbackManager.sessionFor(any()) } returns feedbackSession

            val vm =
                FeedPageViewModel(
                    pagerFactory = pagerFactory,
                    feedbackManager = feedbackManager,
                    postInteractionService = postInteractionService,
                    preferencesRepository = prefsRepo,
                    smartFilters = smartFilters,
                )
            vm.initDescriptor(FeedDescriptor.Following)

            val post =
                samplePost(
                    uri = "at://did:plc:alice/app.bsky.feed.post/2",
                    feedContext = "ctx-2",
                    reqId = "req-2",
                )
            vm.toggleRepost(post)
            advanceUntilIdle()

            coVerifyOrder {
                postInteractionService.toggleRepost(post)
                feedbackSession.send(
                    event = FeedInteractionEvent.REPOST,
                    postUri = post.uri,
                    feedContext = post.feedContext,
                    reqId = post.reqId,
                )
            }
        }

    @Test
    fun `toggleLike and toggleRepost invoke PostInteractionService and skip feedback before initDescriptor`() =
        runTest {
            val vm =
                FeedPageViewModel(
                    pagerFactory = pagerFactory,
                    feedbackManager = feedbackManager,
                    postInteractionService = postInteractionService,
                    preferencesRepository = prefsRepo,
                    smartFilters = smartFilters,
                )

            val post = samplePost()
            vm.toggleLike(post)
            vm.toggleRepost(post)
            advanceUntilIdle()

            coVerify { postInteractionService.toggleLike(post) }
            coVerify { postInteractionService.toggleRepost(post) }
            verify(exactly = 0) { feedbackManager.sessionFor(any()) }
        }

    @Test
    fun `showLess and showMore forward feedContext and reqId and flush session`() =
        runTest {
            val pager = mockk<FeedPager>(relaxed = true)
            val feedbackSession = mockk<FeedFeedbackSession>(relaxed = true)
            every { pager.state } returns MutableStateFlow(FeedPageState(isLoading = false))
            every { pagerFactory.create(any(), any(), any(), any()) } returns pager
            every { feedbackManager.sessionFor(any()) } returns feedbackSession

            val vm =
                FeedPageViewModel(
                    pagerFactory = pagerFactory,
                    feedbackManager = feedbackManager,
                    postInteractionService = postInteractionService,
                    preferencesRepository = prefsRepo,
                    smartFilters = smartFilters,
                )
            vm.initDescriptor(FeedDescriptor.Feedgen("at://did:plc:gen/app.bsky.feed.generator/custom"))

            vm.showLess("at://did:plc:alice/app.bsky.feed.post/1", "ctx-less", "req-less")
            vm.showMore("at://did:plc:alice/app.bsky.feed.post/2", "ctx-more", "req-more")

            verify { pager.showLess("at://did:plc:alice/app.bsky.feed.post/1") }
            verify {
                feedbackSession.send(
                    event = FeedInteractionEvent.REQUEST_LESS,
                    postUri = "at://did:plc:alice/app.bsky.feed.post/1",
                    feedContext = "ctx-less",
                    reqId = "req-less",
                )
            }
            verify {
                feedbackSession.send(
                    event = FeedInteractionEvent.REQUEST_MORE,
                    postUri = "at://did:plc:alice/app.bsky.feed.post/2",
                    feedContext = "ctx-more",
                    reqId = "req-more",
                )
            }
            verify(exactly = 2) { feedbackSession.flush() }
        }

    private fun sampleSourceInfo(
        uri: String = "at://did:plc:gen/app.bsky.feed.generator/custom",
        acceptsInteractions: Boolean = true,
        generatorDid: String? = "did:plc:gen",
    ) = FeedSourceInfo(
        savedFeed = null,
        descriptor = FeedDescriptor.Feedgen(uri),
        uri = uri,
        displayName = "Custom",
        avatarUrl = null,
        creatorDid = "did:plc:gen",
        creatorHandle = "gen.bsky.social",
        likeCount = 5,
        acceptsInteractions = acceptsInteractions,
        generatorDid = generatorDid,
        contentMode = null,
    )

    @Test
    fun `updateSourceInfo attaches live session asynchronously, surfaces errors, and flushes on clear`() =
        runTest {
            val pager = mockk<FeedPager>(relaxed = true)
            val noOpSession = mockk<FeedFeedbackSession>(relaxed = true)
            every { noOpSession.enabled } returns false
            val errorsFlow = MutableSharedFlow<FeedFeedbackError>(extraBufferCapacity = 4)
            val liveSession = mockk<FeedFeedbackSession>(relaxed = true)
            every { liveSession.enabled } returns true
            every { liveSession.errors } returns errorsFlow
            every { pager.state } returns MutableStateFlow(FeedPageState(isLoading = false))
            every { pagerFactory.create(any(), any(), any(), any()) } returns pager
            val sourceInfo = sampleSourceInfo()
            every { feedbackManager.sessionFor(null) } returns noOpSession
            every { feedbackManager.sessionFor(sourceInfo) } returns liveSession

            val vm =
                FeedPageViewModel(
                    pagerFactory = pagerFactory,
                    feedbackManager = feedbackManager,
                    postInteractionService = postInteractionService,
                    preferencesRepository = prefsRepo,
                    smartFilters = smartFilters,
                )
            val messages = mutableListOf<String>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                vm.messages.toList(messages)
            }

            vm.initDescriptor(FeedDescriptor.Feedgen(sourceInfo.uri))
            assertFalse(vm.feedbackEnabled.value)
            vm.updateSourceInfo(sourceInfo)
            assertTrue(vm.feedbackEnabled.value)
            advanceUntilIdle()

            vm.showMore("at://did:plc:alice/app.bsky.feed.post/2", "ctx-2", "req-2")
            errorsFlow.tryEmit(
                FeedFeedbackError(
                    event = FeedInteractionEvent.REQUEST_LESS,
                    postUri = "at://did:plc:alice/app.bsky.feed.post/1",
                    statusCode = 500,
                    message = "boom",
                ),
            )
            advanceUntilIdle()

            assertEquals(
                listOf(
                    FeedPageViewModel.SHOW_MORE_CONFIRMATION_MESSAGE,
                    "Couldn't send Show less feedback",
                ),
                messages,
            )

            val onClearedMethod = FeedPageViewModel::class.java.getDeclaredMethod("onCleared")
            onClearedMethod.isAccessible = true
            onClearedMethod.invoke(vm)

            verify(atLeast = 1) { liveSession.flush() }
        }

    @Test
    fun `initDescriptor refreshes feedback session when called again with hydrated sourceInfo`() =
        runTest {
            val pager = mockk<FeedPager>(relaxed = true)
            val disabledSession = mockk<FeedFeedbackSession>(relaxed = true)
            every { disabledSession.enabled } returns false
            val enabledSession = mockk<FeedFeedbackSession>(relaxed = true)
            every { enabledSession.enabled } returns true
            every { enabledSession.errors } returns MutableSharedFlow()
            every { pager.state } returns MutableStateFlow(FeedPageState(isLoading = false))
            every { pagerFactory.create(any(), any(), any(), any()) } returns pager
            val initialInfo = sampleSourceInfo(acceptsInteractions = false, generatorDid = null)
            val hydratedInfo = sampleSourceInfo(acceptsInteractions = true, generatorDid = "did:plc:gen")
            every { feedbackManager.sessionFor(initialInfo) } returns disabledSession
            every { feedbackManager.sessionFor(hydratedInfo) } returns enabledSession

            val vm =
                FeedPageViewModel(
                    pagerFactory = pagerFactory,
                    feedbackManager = feedbackManager,
                    postInteractionService = postInteractionService,
                    preferencesRepository = prefsRepo,
                    smartFilters = smartFilters,
                )

            vm.initDescriptor(descriptor = initialInfo.descriptor, sourceInfo = initialInfo)
            assertFalse(vm.feedbackEnabled.value)

            vm.initDescriptor(descriptor = hydratedInfo.descriptor, sourceInfo = hydratedInfo)
            assertTrue(vm.feedbackEnabled.value)
        }
}
