package blue.catbird.feature.video

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.feed.FeedFeedbackManager
import blue.catbird.data.feed.FeedPageState
import blue.catbird.data.feed.FeedPager
import blue.catbird.data.feed.FeedPagerFactory
import blue.catbird.domain.feed.FeedSlice
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedPost
import blue.catbird.services.feed.ProfileShadowManager
import blue.catbird.services.interactions.PostInteractionService
import blue.catbird.util.MainDispatcherRule
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class VideoFeedViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val pagerFactory = mockk<FeedPagerFactory>()
    private val feedbackManager = mockk<FeedFeedbackManager>(relaxed = true)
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
                    postInteractionService = postInteractionService,
                    profileShadowManager = profileShadowManager,
                )
            val targetPost = post("at://v/2", isVideo = true)

            vm.toggleRepost(targetPost)
            advanceUntilIdle()

            coVerify { postInteractionService.toggleRepost(targetPost) }
        }
}
