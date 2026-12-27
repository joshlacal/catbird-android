package blue.catbird.feature.video

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.feed.FeedConstants
import blue.catbird.data.feed.FeedFeedbackManager
import blue.catbird.data.feed.FeedFeedbackSession
import blue.catbird.data.feed.FeedInteractionEvent
import blue.catbird.data.feed.FeedPageState
import blue.catbird.data.feed.FeedPager
import blue.catbird.data.feed.FeedPagerFactory
import blue.catbird.data.repository.FeedRepository
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.domain.feed.FeedSlice
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedPost
import blue.catbird.feature.search.explore.preview
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyActorDefsProfileView
import blue.catbird.petrel.generated.AppBskyFeedDefsGeneratorView
import blue.catbird.services.feed.ProfileShadowManager
import blue.catbird.services.interactions.PostInteractionService
import blue.catbird.services.moderation.ModerationUi
import blue.catbird.util.MainDispatcherRule
import blue.catbird.util.recordFixtureCid
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class VideoFeedViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val pagerFactory = mockk<FeedPagerFactory>()
    private val feedbackManager = mockk<FeedFeedbackManager>(relaxed = true)
    private val feedRepository =
        mockk<FeedRepository>(relaxed = true).apply {
            coEvery { getFeedGenerator(any()) } returns Result.failure(NoSuchElementException("not stubbed"))
        }
    private val postInteractionService = mockk<PostInteractionService>(relaxed = true)
    private val profileShadowManager = ProfileShadowManager()

    private fun post(
        uri: String,
        isVideo: Boolean,
    ) = FeedPost(
        uri = uri,
        cid = "cid-$uri",
        author = FeedAuthor("did:alice", "alice", "Alice", null),
        text = "Post $uri",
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
        embed = if (isVideo) FeedEmbed.Video(playlist = "https://video/$uri/playlist.m3u8", thumbnail = "thumb.jpg", alt = null) else null,
        labels = emptyList(),
        reason = null,
        reply = null,
    )

    private fun slice(p: FeedPost) =
        FeedSlice(
            key = "slice-${p.uri}",
            items = listOf(p),
            rootUri = p.uri,
            isIncompleteThread = false,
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
                    feedRepository,
                    postInteractionService,
                    profileShadowManager,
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
                    feedRepository,
                    postInteractionService,
                    profileShadowManager,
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
                    feedRepository = feedRepository,
                    postInteractionService = postInteractionService,
                    profileShadowManager = profileShadowManager,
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
                    feedRepository = feedRepository,
                    postInteractionService = postInteractionService,
                    profileShadowManager = profileShadowManager,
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
                    feedRepository = feedRepository,
                    postInteractionService = postInteractionService,
                    profileShadowManager = profileShadowManager,
                )
            val targetPost = post("at://v/2", isVideo = true)

            vm.toggleRepost(targetPost)
            advanceUntilIdle()

            coVerify { postInteractionService.toggleRepost(targetPost) }
        }

    @Test
    fun `custom video feed initializes feedbackSession, records seen like repost, and flushes on clear`() =
        runTest {
            val feedUri = "at://did:plc:creator/app.bsky.feed.generator/video-feed"
            val pager = mockk<FeedPager>(relaxed = true)
            val targetPost =
                post("at://did:plc:alice/app.bsky.feed.post/v1", isVideo = true).copy(
                    feedContext = "vid-ctx",
                    reqId = "vid-req",
                )
            every { pager.state } returns MutableStateFlow(FeedPageState(slices = listOf(slice(targetPost)), isLoading = false))
            every { pagerFactory.create(any(), any(), any(), any()) } returns pager

            val generator =
                AppBskyFeedDefsGeneratorView(
                    uri = ATProtocolURI(feedUri),
                    cid = CID(recordFixtureCid("video-feed")),
                    did = DID.parse("did:plc:videogen"),
                    creator =
                        AppBskyActorDefsProfileView(
                            did = DID.parse("did:plc:creator"),
                            handle = Handle("creator.bsky.social"),
                            displayName = "Creator",
                            avatar = null,
                        ),
                    displayName = "Video Feed",
                    acceptsInteractions = true,
                    indexedAt = ATProtocolDate("2026-08-24T12:00:00Z"),
                )
            val feedbackSession = mockk<FeedFeedbackSession>(relaxed = true)
            coEvery { feedRepository.getFeedGenerator(feedUri) } returns Result.success(generator)
            every {
                feedbackManager.sessionFor(match { it?.uri == feedUri && it.generatorDid == "did:plc:videogen" })
            } returns feedbackSession

            val vm =
                VideoFeedViewModel(
                    savedStateHandle = SavedStateHandle(mapOf("feedUri" to feedUri)),
                    pagerFactory = pagerFactory,
                    feedbackManager = feedbackManager,
                    feedRepository = feedRepository,
                    postInteractionService = postInteractionService,
                    profileShadowManager = profileShadowManager,
                )
            advanceUntilIdle()

            vm.onPageChanged(0)
            vm.toggleLike(targetPost)
            vm.toggleRepost(targetPost)
            advanceUntilIdle()

            verify { feedbackSession.onItemSeen(targetPost.uri, "vid-ctx", "vid-req") }
            verify { feedbackSession.send(FeedInteractionEvent.LIKE, targetPost.uri, "vid-ctx", "vid-req") }
            verify { feedbackSession.send(FeedInteractionEvent.REPOST, targetPost.uri, "vid-ctx", "vid-req") }

            val onClearedMethod = VideoPagerViewModel::class.java.getDeclaredMethod("onCleared")
            onClearedMethod.isAccessible = true
            onClearedMethod.invoke(vm)

            verify(exactly = 1) { feedbackSession.flush() }
        }
}
