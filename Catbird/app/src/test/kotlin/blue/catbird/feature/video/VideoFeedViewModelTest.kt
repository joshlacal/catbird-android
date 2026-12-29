package blue.catbird.feature.video

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.feed.FeedConstants
import blue.catbird.data.feed.FeedFeedbackManager
import blue.catbird.data.feed.FeedFeedbackSession
import blue.catbird.data.feed.FeedInteractionEvent
import blue.catbird.data.feed.FeedPageState
import blue.catbird.data.feed.FeedPager
import blue.catbird.data.feed.FeedPagerFactory
import blue.catbird.data.feed.FeedSourceInfo
import blue.catbird.data.feed.SavedFeedsHydrator
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.domain.feed.FeedSlice
import blue.catbird.domain.model.AuthorModerationState
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedPost
import blue.catbird.feature.search.explore.preview
import blue.catbird.services.feed.ProfileShadowManager
import blue.catbird.services.feed.ShadowUri
import blue.catbird.services.interactions.PostInteractionService
import blue.catbird.services.moderation.ModerationUi
import blue.catbird.util.MainDispatcherRule
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.IOException

class VideoFeedViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val pagerFactory = mockk<FeedPagerFactory>()
    private val feedbackManager = mockk<FeedFeedbackManager>(relaxed = true)
    private val savedFeedsHydrator = mockk<SavedFeedsHydrator>()
    private val postInteractionService = mockk<PostInteractionService>()
    private val profileShadowManager = ProfileShadowManager()
    private val profileRepository = mockk<ProfileRepository>()
    private val sessionManager = mockk<SessionManager>()

    @Before
    fun setUp() {
        coEvery { savedFeedsHydrator.hydrateGenerators(any()) } returns Result.success(emptyList())
        coEvery { postInteractionService.toggleLike(any(), any()) } returns Result.success(Unit)
        coEvery { postInteractionService.toggleRepost(any(), any()) } returns Result.success(Unit)
        coEvery { postInteractionService.toggleBookmark(any()) } returns Result.success(Unit)
        coEvery { profileRepository.followUser(any()) } returns Result.success("at://did:me/app.bsky.graph.follow/1")
        coEvery { profileRepository.unfollowUser(any()) } returns Result.success(Unit)
        every { sessionManager.getSession() } returns
            SessionData(
                did = "did:me",
                email = null,
                handle = "me.bsky.social",
            )
    }

    private fun post(
        uri: String,
        isVideo: Boolean,
        isLiked: Boolean = false,
        isReposted: Boolean = false,
        isBookmarked: Boolean = false,
        feedContext: String? = null,
        reqId: String? = null,
        authorDid: String = "did:alice",
        authorHandle: String = "alice",
        followingUri: String? = null,
    ) = FeedPost(
        uri = uri,
        cid = "cid-$uri",
        author = FeedAuthor(authorDid, authorHandle, "Alice", null),
        text = "Post $uri",
        indexedAt = "2026-08-24T12:00:00Z",
        replyCount = 0,
        repostCount = 0,
        likeCount = 0,
        quoteCount = 0,
        isLiked = isLiked,
        isReposted = isReposted,
        isBookmarked = isBookmarked,
        likeUri = if (isLiked) "at://did:me/app.bsky.feed.like/1" else null,
        repostUri = if (isReposted) "at://did:me/app.bsky.feed.repost/1" else null,
        embed = if (isVideo) FeedEmbed.Video(playlist = "https://video/$uri/playlist.m3u8", thumbnail = "thumb.jpg", alt = null) else null,
        labels = emptyList(),
        reason = null,
        reply = null,
        feedContext = feedContext,
        reqId = reqId,
        authorModeration = AuthorModerationState(followingUri = followingUri),
    )

    private fun slice(p: FeedPost) =
        FeedSlice(
            key = "slice-${p.uri}",
            items = listOf(p),
            rootUri = p.uri,
            isIncompleteThread = false,
        )

    private fun feedSourceInfo(uri: String = FeedConstants.THE_VIDS_FEED_URI) =
        FeedSourceInfo(
            savedFeed = null,
            descriptor = FeedDescriptor.Feedgen(uri),
            uri = uri,
            displayName = "Videos",
            avatarUrl = null,
            creatorDid = "did:plc:z72i7hdynmk6r22z27h6tvur",
            creatorHandle = "bsky.app",
            likeCount = 100,
            acceptsInteractions = true,
            generatorDid = "did:web:discover.bsky.app",
            contentMode = null,
        )

    @Test
    fun `search selects exact video in the shared page and rejects stale taps`() =
        runTest {
            val pager = mockk<FeedPager>(relaxed = true)
            val first = post("at://v/1", isVideo = true)
            val second = post("at://v/2", isVideo = true)
            val pages = MutableStateFlow(FeedPageState(slices = listOf(slice(first), slice(second))))
            every { pager.state } returns pages
            every { pagerFactory.create(any(), FeedDescriptor.Feedgen(FeedConstants.THE_VIDS_FEED_URI), any(), any()) } returns pager
            val saved = SavedStateHandle()
            val vm =
                TrendingVideosViewModel(
                    saved,
                    pagerFactory,
                    feedbackManager,
                    savedFeedsHydrator,
                    postInteractionService,
                    profileShadowManager,
                    profileRepository,
                    sessionManager,
                )
            advanceUntilIdle()
            assertTrue(vm.selectPreview(second.uri))
            assertEquals(1, vm.uiState.value.currentIndex)
            assertEquals(second.uri, saved.get<String>("startPostUri"))
            vm.onPageChanged(0)
            assertEquals(first.uri, saved.get<String>("startPostUri"))
            pages.value = FeedPageState(slices = listOf(slice(second), slice(first), slice(second)))
            advanceUntilIdle()
            val restored =
                TrendingVideosViewModel(
                    saved,
                    pagerFactory,
                    feedbackManager,
                    savedFeedsHydrator,
                    postInteractionService,
                    profileShadowManager,
                    profileRepository,
                    sessionManager,
                )
            advanceUntilIdle()
            assertEquals(1, restored.uiState.value.currentIndex)
            assertEquals(2, restored.uiState.value.items.size)
            assertTrue(vm.selectPreview(null))
            assertEquals(0, vm.uiState.value.currentIndex)
            pages.value = FeedPageState(slices = listOf(slice(second)))
            advanceUntilIdle()
            assertFalse(vm.selectPreview(first.uri))
            assertTrue(vm.selectPreview(second.uri))
            assertEquals(0, vm.uiState.value.currentIndex)
        }

    @Test
    fun `hidden and covered media never expose alt text or thumbnail previews`() {
        val post = post("at://v/1", isVideo = true)
        val item = VideoFeedItem(post, "playlist", "thumbnail", "alt", null, null, null)
        assertEquals("thumbnail", item.preview()?.thumbnail)
        assertEquals("alt", item.preview()?.alt)
        val blur = ModerationUi(false, true, false, false, false, null)
        val covered = item.copy(post = post.copy(moderationMediaUi = blur)).preview()
        assertTrue(requireNotNull(covered).covered)
        assertNull(covered.thumbnail)
        assertNull(covered.alt)
        assertNull(item.copy(post = post.copy(moderationListUi = blur.copy(filter = true))).preview())
    }

    @Test
    fun `items contain only video posts and start index matches startPostUri`() =
        runTest {
            val pager = mockk<FeedPager>(relaxed = true)
            val posts =
                listOf(
                    post("at://v/1", isVideo = true),
                    post("at://t/1", isVideo = false),
                    post("at://v/2", isVideo = true).let { video ->
                        video.copy(
                            embed = FeedEmbed.LinkedRecord("Feed", "Birds", "https://bsky.app/profile/alice.test/feed/birds", video.embed),
                        )
                    },
                )
            val pageState =
                FeedPageState(
                    slices = posts.map { slice(it) },
                    isLoading = false,
                )
            every { pager.state } returns MutableStateFlow(pageState)
            every { pagerFactory.create(any(), any(), any(), any()) } returns pager

            val vm =
                VideoFeedViewModel(
                    savedStateHandle =
                        SavedStateHandle(
                            mapOf(
                                "feedUri" to "at://did:plc:feed/app.bsky.feed.generator/vids",
                                "startPostUri" to "at://v/2",
                            ),
                        ),
                    pagerFactory = pagerFactory,
                    feedbackManager = feedbackManager,
                    savedFeedsHydrator = savedFeedsHydrator,
                    postInteractionService = postInteractionService,
                    profileShadowManager = profileShadowManager,
                    profileRepository = profileRepository,
                    sessionManager = sessionManager,
                )
            advanceUntilIdle()

            assertEquals(
                listOf("at://v/1", "at://v/2"),
                vm.uiState.value.items
                    .map { it.post.uri },
            )
            assertEquals(1, vm.uiState.value.currentIndex)

            profileShadowManager.update("did:alice") { it.copy(muted = true) }
            advanceUntilIdle()
            assertEquals(emptyList<VideoFeedItem>(), vm.uiState.value.items)
            assertEquals(0, vm.uiState.value.currentIndex)
        }

    @Test
    fun `toggleLike invokes PostInteractionService without throwing when feedbackSession is null`() =
        runTest {
            val pager = mockk<FeedPager>(relaxed = true)
            every { pager.state } returns MutableStateFlow(FeedPageState(isLoading = false))
            every { pagerFactory.create(any(), any(), any(), any()) } returns pager

            val vm =
                VideoFeedViewModel(
                    savedStateHandle = SavedStateHandle(),
                    pagerFactory = pagerFactory,
                    feedbackManager = feedbackManager,
                    savedFeedsHydrator = savedFeedsHydrator,
                    postInteractionService = postInteractionService,
                    profileShadowManager = profileShadowManager,
                    profileRepository = profileRepository,
                    sessionManager = sessionManager,
                )
            val targetPost = post("at://v/1", isVideo = true)

            vm.toggleLike(targetPost)
            advanceUntilIdle()

            coVerify { postInteractionService.toggleLike(targetPost) }
        }

    @Test
    fun `toggleRepost invokes PostInteractionService without throwing when feedbackSession is null`() =
        runTest {
            val pager = mockk<FeedPager>(relaxed = true)
            every { pager.state } returns MutableStateFlow(FeedPageState(isLoading = false))
            every { pagerFactory.create(any(), any(), any(), any()) } returns pager

            val vm =
                VideoFeedViewModel(
                    savedStateHandle = SavedStateHandle(),
                    pagerFactory = pagerFactory,
                    feedbackManager = feedbackManager,
                    savedFeedsHydrator = savedFeedsHydrator,
                    postInteractionService = postInteractionService,
                    profileShadowManager = profileShadowManager,
                    profileRepository = profileRepository,
                    sessionManager = sessionManager,
                )
            val targetPost = post("at://v/2", isVideo = true)

            vm.toggleRepost(targetPost)
            advanceUntilIdle()

            coVerify { postInteractionService.toggleRepost(targetPost) }
        }

    @Test
    fun `supported feed hydrates feedback session, replays seen, sends signals, and flushes on clear`() =
        runTest {
            val pager = mockk<FeedPager>(relaxed = true)
            val videoPost = post("at://v/1", isVideo = true, feedContext = "ctx-1", reqId = "req-1")
            every { pager.state } returns MutableStateFlow(FeedPageState(slices = listOf(slice(videoPost)), isLoading = false))
            every { pagerFactory.create(any(), any(), any(), any()) } returns pager

            val sourceInfo = feedSourceInfo(FeedConstants.THE_VIDS_FEED_URI)
            val hydrateGate = CompletableDeferred<Result<List<FeedSourceInfo>>>()
            coEvery { savedFeedsHydrator.hydrateGenerators(listOf(FeedConstants.THE_VIDS_FEED_URI)) } coAnswers { hydrateGate.await() }

            val session = mockk<FeedFeedbackSession>(relaxed = true)
            every { session.enabled } returns true
            every { feedbackManager.sessionFor(sourceInfo) } returns session

            val vm =
                VideoFeedViewModel(
                    savedStateHandle = SavedStateHandle(mapOf("feedUri" to FeedConstants.THE_VIDS_FEED_URI)),
                    pagerFactory = pagerFactory,
                    feedbackManager = feedbackManager,
                    savedFeedsHydrator = savedFeedsHydrator,
                    postInteractionService = postInteractionService,
                    profileShadowManager = profileShadowManager,
                    profileRepository = profileRepository,
                    sessionManager = sessionManager,
                )
            advanceUntilIdle()
            // Page 0 viewed before hydration completes; once hydrated, seen must be replayed.
            vm.onPageChanged(0)
            verify(exactly = 0) { session.onItemSeen(any(), any(), any()) }

            hydrateGate.complete(Result.success(listOf(sourceInfo)))
            advanceUntilIdle()

            verify(exactly = 1) { session.onItemSeen("at://v/1", "ctx-1", "req-1") }

            vm.toggleLike(videoPost)
            vm.toggleRepost(videoPost)
            vm.toggleBookmark(videoPost)
            vm.showMore(videoPost)
            vm.showLess(videoPost)
            advanceUntilIdle()

            coVerify { postInteractionService.toggleBookmark(videoPost) }
            verify { session.send(FeedInteractionEvent.LIKE, "at://v/1", "ctx-1", "req-1") }
            verify { session.send(FeedInteractionEvent.REPOST, "at://v/1", "ctx-1", "req-1") }
            verify { session.send(FeedInteractionEvent.REQUEST_MORE, "at://v/1", "ctx-1", "req-1") }
            verify { session.send(FeedInteractionEvent.REQUEST_LESS, "at://v/1", "ctx-1", "req-1") }
            verify { pager.showLess("at://v/1") }

            // Unliking and unreposting should NOT send positive LIKE/REPOST feedback signals.
            vm.toggleLike(videoPost.copy(isLiked = true, likeUri = "at://did:me/app.bsky.feed.like/1"))
            vm.toggleRepost(videoPost.copy(isReposted = true, repostUri = "at://did:me/app.bsky.feed.repost/1"))
            advanceUntilIdle()
            verify(exactly = 1) { session.send(FeedInteractionEvent.LIKE, any(), any(), any()) }
            verify(exactly = 1) { session.send(FeedInteractionEvent.REPOST, any(), any(), any()) }

            // Clearing the ViewModel flushes pending feedback telemetry.
            val store = ViewModelStore()
            store.put("video", vm)
            store.clear()
            verify(exactly = 1) { session.flush() }
        }

    @Test
    fun `failed like, repost, and bookmark do not send feedback and emit retryable errors`() =
        runTest {
            val pager = mockk<FeedPager>(relaxed = true)
            val videoPost = post("at://v/1", isVideo = true, feedContext = "ctx-1", reqId = "req-1")
            every { pager.state } returns MutableStateFlow(FeedPageState(slices = listOf(slice(videoPost)), isLoading = false))
            every { pagerFactory.create(any(), any(), any(), any()) } returns pager

            val sourceInfo = feedSourceInfo(FeedConstants.THE_VIDS_FEED_URI)
            coEvery {
                savedFeedsHydrator.hydrateGenerators(listOf(FeedConstants.THE_VIDS_FEED_URI))
            } returns Result.success(listOf(sourceInfo))

            val session = mockk<FeedFeedbackSession>(relaxed = true)
            every { session.enabled } returns true
            every { feedbackManager.sessionFor(sourceInfo) } returns session

            coEvery { postInteractionService.toggleLike(any(), any()) } returns Result.failure(IOException("offline"))
            coEvery { postInteractionService.toggleRepost(any(), any()) } returns Result.failure(IOException("offline"))
            coEvery { postInteractionService.toggleBookmark(any()) } returns Result.failure(IOException("offline"))

            val vm =
                VideoFeedViewModel(
                    savedStateHandle = SavedStateHandle(mapOf("feedUri" to FeedConstants.THE_VIDS_FEED_URI)),
                    pagerFactory = pagerFactory,
                    feedbackManager = feedbackManager,
                    savedFeedsHydrator = savedFeedsHydrator,
                    postInteractionService = postInteractionService,
                    profileShadowManager = profileShadowManager,
                    profileRepository = profileRepository,
                    sessionManager = sessionManager,
                )
            val errors = mutableListOf<VideoInteractionError>()
            val collector = launch { vm.interactionErrors.collect { errors.add(it) } }
            advanceUntilIdle()

            vm.toggleLike(videoPost)
            vm.toggleRepost(videoPost)
            vm.toggleBookmark(videoPost)
            advanceUntilIdle()

            assertEquals(3, errors.size)
            assertEquals("Couldn't like post", errors[0].message)
            assertEquals("Couldn't repost", errors[1].message)
            assertEquals("Couldn't save bookmark", errors[2].message)
            verify(exactly = 0) { session.send(FeedInteractionEvent.LIKE, any(), any(), any()) }
            verify(exactly = 0) { session.send(FeedInteractionEvent.REPOST, any(), any(), any()) }

            // Retry recovers and sends positive feedback when succeeding.
            coEvery { postInteractionService.toggleLike(any(), any()) } returns Result.success(Unit)
            errors[0].retry()
            advanceUntilIdle()
            verify(exactly = 1) { session.send(FeedInteractionEvent.LIKE, "at://v/1", "ctx-1", "req-1") }

            collector.cancel()
        }

    @Test
    fun `follow state hydrates from authorModeration and syncs live from ProfileShadowManager`() =
        runTest {
            val pager = mockk<FeedPager>(relaxed = true)
            val followedPost =
                post(
                    uri = "at://v/1",
                    isVideo = true,
                    authorDid = "did:alice",
                    followingUri = "at://did:me/app.bsky.graph.follow/alice",
                )
            val selfPost = post("at://v/2", isVideo = true, authorDid = "did:me", authorHandle = "me.bsky.social")
            every { pager.state } returns
                MutableStateFlow(FeedPageState(slices = listOf(slice(followedPost), slice(selfPost)), isLoading = false))
            every { pagerFactory.create(any(), any(), any(), any()) } returns pager

            val vm = createVideoFeedViewModel()
            advanceUntilIdle()

            val initialAlice = vm.uiState.value.items[0]
            assertTrue(initialAlice.isFollowingAuthor)
            assertEquals("at://did:me/app.bsky.graph.follow/alice", initialAlice.followingUri)
            assertTrue(initialAlice.canFollowAuthor)
            assertFalse(initialAlice.isFollowPending)
            val initialSelf = vm.uiState.value.items[1]
            assertFalse(initialSelf.canFollowAuthor)

            profileShadowManager.update("did:alice") { it.copy(followingUri = ShadowUri.Cleared) }
            advanceUntilIdle()
            val cleared = vm.uiState.value.items[0]
            assertFalse(cleared.isFollowingAuthor)
            assertNull(cleared.followingUri)

            profileShadowManager.update("did:alice") {
                it.copy(followingUri = ShadowUri.Set("at://did:me/app.bsky.graph.follow/new"))
            }
            advanceUntilIdle()
            val refollowed = vm.uiState.value.items[0]
            assertTrue(refollowed.isFollowingAuthor)
            assertEquals("at://did:me/app.bsky.graph.follow/new", refollowed.followingUri)
        }

    @Test
    fun `toggleFollow handles optimistic follow, pending guard, rollback, and retry`() =
        runTest {
            val pager = mockk<FeedPager>(relaxed = true)
            val videoPost = post("at://v/1", isVideo = true, authorDid = "did:alice", authorHandle = "alice.bsky.social")
            every { pager.state } returns MutableStateFlow(FeedPageState(slices = listOf(slice(videoPost)), isLoading = false))
            every { pagerFactory.create(any(), any(), any(), any()) } returns pager

            val followGate = CompletableDeferred<Result<String>>()
            coEvery { profileRepository.followUser("did:alice") } coAnswers { followGate.await() }

            val vm = createVideoFeedViewModel()
            val errors = mutableListOf<VideoInteractionError>()
            val collector = launch { vm.interactionErrors.collect { errors.add(it) } }
            advanceUntilIdle()

            vm.toggleFollow(videoPost)
            advanceUntilIdle()
            val pending = vm.uiState.value.items[0]
            assertTrue(pending.isFollowingAuthor)
            assertTrue(pending.isFollowPending)

            vm.toggleFollow(videoPost)
            advanceUntilIdle()
            coVerify(exactly = 1) { profileRepository.followUser("did:alice") }
            coVerify(exactly = 0) { profileRepository.unfollowUser(any()) }

            followGate.complete(Result.failure(IOException("offline")))
            advanceUntilIdle()
            val rolledBack = vm.uiState.value.items[0]
            assertFalse(rolledBack.isFollowingAuthor)
            assertFalse(rolledBack.isFollowPending)
            assertEquals("Couldn't follow @alice.bsky.social", errors.single().message)

            val committedUri = "at://did:me/app.bsky.graph.follow/99"
            coEvery { profileRepository.followUser("did:alice") } returns Result.success(committedUri)
            errors.single().retry()
            advanceUntilIdle()
            val committed = vm.uiState.value.items[0]
            assertTrue(committed.isFollowingAuthor)
            assertFalse(committed.isFollowPending)
            assertEquals(committedUri, committed.followingUri)
            collector.cancel()
        }

    @Test
    fun `toggleFollow handles optimistic unfollow, rollback on failure, and retry`() =
        runTest {
            val pager = mockk<FeedPager>(relaxed = true)
            val followUri = "at://did:me/app.bsky.graph.follow/99"
            val videoPost =
                post(
                    uri = "at://v/1",
                    isVideo = true,
                    authorDid = "did:alice",
                    authorHandle = "alice.bsky.social",
                    followingUri = followUri,
                )
            every { pager.state } returns MutableStateFlow(FeedPageState(slices = listOf(slice(videoPost)), isLoading = false))
            every { pagerFactory.create(any(), any(), any(), any()) } returns pager

            val vm = createVideoFeedViewModel()
            val errors = mutableListOf<VideoInteractionError>()
            val collector = launch { vm.interactionErrors.collect { errors.add(it) } }
            advanceUntilIdle()

            coEvery { profileRepository.unfollowUser(followUri) } returns Result.failure(IOException("offline"))
            vm.toggleFollow(videoPost)
            advanceUntilIdle()
            val rolledBack = vm.uiState.value.items[0]
            assertTrue(rolledBack.isFollowingAuthor)
            assertEquals(followUri, rolledBack.followingUri)
            assertEquals("Couldn't unfollow @alice.bsky.social", errors.single().message)

            coEvery { profileRepository.unfollowUser(followUri) } returns Result.success(Unit)
            errors.single().retry()
            advanceUntilIdle()
            val unfollowed = vm.uiState.value.items[0]
            assertFalse(unfollowed.isFollowingAuthor)
            assertNull(unfollowed.followingUri)
            collector.cancel()
        }

    private fun createVideoFeedViewModel(savedStateHandle: SavedStateHandle = SavedStateHandle()): VideoFeedViewModel =
        VideoFeedViewModel(
            savedStateHandle = savedStateHandle,
            pagerFactory = pagerFactory,
            feedbackManager = feedbackManager,
            savedFeedsHydrator = savedFeedsHydrator,
            postInteractionService = postInteractionService,
            profileShadowManager = profileShadowManager,
            profileRepository = profileRepository,
            sessionManager = sessionManager,
        )

    @Test
    fun `toggleFollow ignores self-authored videos and external pending shadow`() =
        runTest {
            val pager = mockk<FeedPager>(relaxed = true)
            val selfPost = post("at://v/self", isVideo = true, authorDid = "did:me", authorHandle = "me.bsky.social")
            val otherPost = post("at://v/other", isVideo = true, authorDid = "did:bob", authorHandle = "bob.bsky.social")
            every { pager.state } returns
                MutableStateFlow(FeedPageState(slices = listOf(slice(selfPost), slice(otherPost)), isLoading = false))
            every { pagerFactory.create(any(), any(), any(), any()) } returns pager

            val vm =
                VideoFeedViewModel(
                    savedStateHandle = SavedStateHandle(),
                    pagerFactory = pagerFactory,
                    feedbackManager = feedbackManager,
                    savedFeedsHydrator = savedFeedsHydrator,
                    postInteractionService = postInteractionService,
                    profileShadowManager = profileShadowManager,
                    profileRepository = profileRepository,
                    sessionManager = sessionManager,
                )
            advanceUntilIdle()

            // Self-follow is ignored.
            vm.toggleFollow(selfPost)
            advanceUntilIdle()
            coVerify(exactly = 0) { profileRepository.followUser("did:me") }
            coVerify(exactly = 0) { profileRepository.unfollowUser(any()) }

            // External ShadowUri.Pending blocks toggleFollow and never calls unfollowUser("pending").
            profileShadowManager.update("did:bob") { it.copy(followingUri = ShadowUri.Pending) }
            advanceUntilIdle()
            assertTrue(
                vm.uiState.value.items[1]
                    .isFollowPending,
            )
            vm.toggleFollow(otherPost)
            advanceUntilIdle()
            coVerify(exactly = 0) { profileRepository.followUser("did:bob") }
            coVerify(exactly = 0) { profileRepository.unfollowUser(any()) }
        }
}
