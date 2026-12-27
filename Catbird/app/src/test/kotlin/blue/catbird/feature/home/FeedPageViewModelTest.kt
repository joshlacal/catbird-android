package blue.catbird.feature.home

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
import kotlinx.coroutines.flow.MutableStateFlow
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
    fun `showLess and showMore forward feedContext and reqId and showMore emits confirmation`() =
        runTest {
            val pager = mockk<FeedPager>(relaxed = true)
            val feedbackSession =
                mockk<FeedFeedbackSession>(relaxed = true) {
                    every { enabled } returns true
                }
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
            vm.initDescriptor(FeedDescriptor.Feedgen("at://did:plc:gen/app.bsky.feed.generator/discover"))
            assertTrue(vm.feedbackEnabled.value)

            val receivedMessages = mutableListOf<String>()
            val collectJob =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    vm.feedbackMessages.collect { receivedMessages.add(it) }
                }

            vm.showLess(
                postUri = "at://did:plc:alice/app.bsky.feed.post/10",
                feedContext = "ctx-less",
                reqId = "req-less",
            )
            vm.showMore(
                postUri = "at://did:plc:alice/app.bsky.feed.post/11",
                feedContext = "ctx-more",
                reqId = "req-more",
            )
            advanceUntilIdle()

            verify { pager.showLess("at://did:plc:alice/app.bsky.feed.post/10") }
            verify {
                feedbackSession.send(
                    event = FeedInteractionEvent.REQUEST_LESS,
                    postUri = "at://did:plc:alice/app.bsky.feed.post/10",
                    feedContext = "ctx-less",
                    reqId = "req-less",
                )
            }
            verify {
                feedbackSession.send(
                    event = FeedInteractionEvent.REQUEST_MORE,
                    postUri = "at://did:plc:alice/app.bsky.feed.post/11",
                    feedContext = "ctx-more",
                    reqId = "req-more",
                )
            }
            assertEquals(
                listOf(FeedPageViewModel.SHOW_MORE_CONFIRMATION_MESSAGE),
                receivedMessages,
            )
            collectJob.cancel()
        }

    @Test
    fun `updateFeedbackSource updates feedbackEnabled and active session after initDescriptor`() =
        runTest {
            val pager = mockk<FeedPager>(relaxed = true)
            val disabledSession =
                mockk<FeedFeedbackSession>(relaxed = true) {
                    every { enabled } returns false
                }
            val enabledSession =
                mockk<FeedFeedbackSession>(relaxed = true) {
                    every { enabled } returns true
                }
            val sourceInfo =
                FeedSourceInfo(
                    savedFeed = null,
                    descriptor = FeedDescriptor.Feedgen("at://did:plc:gen/app.bsky.feed.generator/test"),
                    uri = "at://did:plc:gen/app.bsky.feed.generator/test",
                    displayName = "Test Feed",
                    avatarUrl = null,
                    creatorDid = "did:plc:creator",
                    creatorHandle = "creator.bsky.social",
                    likeCount = 42,
                    acceptsInteractions = true,
                    generatorDid = "did:plc:gen",
                    contentMode = null,
                )
            every { pager.state } returns MutableStateFlow(FeedPageState(isLoading = false))
            every { pagerFactory.create(any(), any(), any(), any()) } returns pager
            every { feedbackManager.sessionFor(null) } returns disabledSession
            every { feedbackManager.sessionFor(sourceInfo) } returns enabledSession

            val vm =
                FeedPageViewModel(
                    pagerFactory = pagerFactory,
                    feedbackManager = feedbackManager,
                    postInteractionService = postInteractionService,
                    preferencesRepository = prefsRepo,
                    smartFilters = smartFilters,
                )

            vm.initDescriptor(FeedDescriptor.Feedgen(sourceInfo.uri))
            assertFalse(vm.feedbackEnabled.value)

            vm.updateFeedbackSource(sourceInfo)
            assertTrue(vm.feedbackEnabled.value)

            vm.showMore("at://did:plc:alice/app.bsky.feed.post/20", "ctx-20", "req-20")
            verify {
                enabledSession.send(
                    event = FeedInteractionEvent.REQUEST_MORE,
                    postUri = "at://did:plc:alice/app.bsky.feed.post/20",
                    feedContext = "ctx-20",
                    reqId = "req-20",
                )
            }
        }
}
