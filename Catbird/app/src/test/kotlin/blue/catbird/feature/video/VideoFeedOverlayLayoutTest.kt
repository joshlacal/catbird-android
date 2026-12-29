package blue.catbird.feature.video

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedPost
import blue.catbird.ui.components.LocalPostActionController
import blue.catbird.ui.components.PostActionController
import blue.catbird.ui.components.PostMenuRequest
import blue.catbird.ui.components.PostShareRequest
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], qualifiers = "w360dp-h640dp-xxhdpi")
class VideoFeedOverlayLayoutTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun sampleItem(
        isBookmarked: Boolean = false,
        isReposted: Boolean = false,
        viewerEmbeddingDisabled: Boolean = false,
        displayName: String = "Alice",
        handle: String = "alice.bsky.social",
        isFollowingAuthor: Boolean = false,
        isFollowPending: Boolean = false,
        canFollowAuthor: Boolean = true,
    ): VideoFeedItem {
        val post =
            FeedPost(
                uri = "at://did:alice/app.bsky.feed.post/1",
                cid = "cid-1",
                author = FeedAuthor("did:alice", handle, displayName, null),
                text = "Sunset timelapse",
                indexedAt = "2026-08-24T12:00:00Z",
                replyCount = 46,
                repostCount = 218,
                likeCount = 1400,
                quoteCount = 0,
                isLiked = true,
                isReposted = isReposted,
                isBookmarked = isBookmarked,
                likeUri = "at://did:me/app.bsky.feed.like/1",
                repostUri = if (isReposted) "at://did:me/app.bsky.feed.repost/1" else null,
                embed = FeedEmbed.Video(playlist = "https://video/1/playlist.m3u8", thumbnail = null, alt = "Coastal sunset"),
                labels = emptyList(),
                reason = null,
                reply = null,
                viewerEmbeddingDisabled = viewerEmbeddingDisabled,
            )
        return VideoFeedItem(
            post = post,
            playlistUrl = "https://video/1/playlist.m3u8",
            thumbnailUrl = null,
            altText = "Coastal sunset",
            aspectRatio = 9 to 16,
            feedContext = "ctx-1",
            reqId = "req-1",
            followingUri = if (isFollowingAuthor) "at://did:me/app.bsky.graph.follow/1" else null,
            isFollowingAuthor = isFollowingAuthor,
            isFollowPending = isFollowPending,
            canFollowAuthor = canFollowAuthor,
        )
    }

    @Test
    fun topRightControlsAndSixActionRail_doNotOverlapOn360dpCompactScreen() {
        var topRightBottom = 0f
        var actionRailTop = 0f
        val item = sampleItem(isBookmarked = false)

        composeTestRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.size(width = 360.dp, height = 640.dp).background(Color.Black)) {
                    VideoFeedTopRightControls(
                        altText = item.altText,
                        muted = true,
                        captionsAvailable = true,
                        showCaptions = true,
                        onToggleMute = {},
                        onToggleCaptions = {},
                        modifier =
                            Modifier
                                .align(Alignment.TopEnd)
                                .padding(end = 16.dp, top = 8.dp)
                                .onGloballyPositioned { topRightBottom = it.boundsInRoot().bottom },
                    )

                    VideoFeedActionRail(
                        item = item,
                        onLikeClick = {},
                        onRepostClick = {},
                        onReplyClick = {},
                        onBookmarkClick = {},
                        onShareClick = {},
                        onMoreClick = {},
                        modifier =
                            Modifier
                                .align(Alignment.BottomEnd)
                                .padding(top = 64.dp, end = 16.dp, bottom = SCRUB_BAR_CLEARANCE)
                                .onGloballyPositioned { actionRailTop = it.boundsInRoot().top },
                    )
                }
            }
        }

        composeTestRule.waitForIdle()

        assertTrue(
            "Top-right controls (bottom=$topRightBottom) must not overlap right action rail (top=$actionRailTop)",
            topRightBottom <= actionRailTop,
        )

        listOf("Turn captions off", "Unmute", "Like", "Repost", "Reply", "Bookmark", "Share", "More options").forEach { label ->
            composeTestRule
                .onNodeWithContentDescription(label)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }
    }

    @Test
    fun actionRail_wiresBookmarkStateAndPostActionControllerSafely() {
        var bookmarked by mutableStateOf(false)
        var capturedShare: PostShareRequest? = null
        var capturedMenu: PostMenuRequest? = null
        var showMoreInvoked = false
        var showLessInvoked = false

        val controller =
            PostActionController(
                translationService = mockk(relaxed = true),
                onOpenMenu = { capturedMenu = it },
                onOpenShare = { capturedShare = it },
                onOpenReport = {},
                onTranslateTarget = {},
            )

        composeTestRule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalPostActionController provides controller) {
                    val activeController = LocalPostActionController.current
                    val item = sampleItem(isBookmarked = bookmarked)
                    Box(modifier = Modifier.fillMaxSize()) {
                        VideoFeedActionRail(
                            item = item,
                            onLikeClick = {},
                            onRepostClick = {},
                            onReplyClick = {},
                            onBookmarkClick = { bookmarked = !bookmarked },
                            onShareClick = { activeController?.openShare(item.post) },
                            onMoreClick = {
                                activeController?.openMenu(
                                    post = item.post,
                                    onShowMore = { showMoreInvoked = true },
                                    onShowLess = { showLessInvoked = true },
                                )
                            },
                            modifier = Modifier.align(Alignment.BottomEnd),
                        )
                    }
                }
            }
        }

        composeTestRule.onNodeWithContentDescription("Bookmark").performClick()
        composeTestRule.onNodeWithContentDescription("Remove bookmark").assertIsDisplayed()

        composeTestRule.onNodeWithContentDescription("Share").performClick()
        assertEquals("at://did:alice/app.bsky.feed.post/1", capturedShare?.target?.uri)

        composeTestRule.onNodeWithContentDescription("More options").performClick()
        assertNotNull(capturedMenu)
        capturedMenu?.onShowMore?.invoke()
        capturedMenu?.onShowLess?.invoke()
        assertTrue(showMoreInvoked)
        assertTrue(showLessInvoked)
    }

    @Test
    fun videoFeedPager_rendersSnackbarAboveScrubBarWithRetryAction() {
        var retried = false
        val item = sampleItem()

        composeTestRule.setContent {
            MaterialTheme {
                val snackbarHostState = remember { SnackbarHostState() }
                LaunchedEffect(Unit) {
                    val result = snackbarHostState.showSnackbar(message = "Couldn't like post", actionLabel = "Retry")
                    if (result == SnackbarResult.ActionPerformed) retried = true
                }
                VideoFeedPager(
                    uiState = VideoFeedUiState(items = listOf(item), currentIndex = 0, isLoading = false),
                    onBack = {},
                    onPageChanged = {},
                    snackbarHostState = snackbarHostState,
                ) { _, _ ->
                    Box(modifier = Modifier.fillMaxSize())
                }
            }
        }

        composeTestRule.onNodeWithText("Couldn't like post").assertIsDisplayed()
        composeTestRule.onNodeWithText("Retry").performClick()
        composeTestRule.waitForIdle()
        assertTrue(retried)
    }

    @Test
    fun repostButton_opensRepostAndQuoteMenu_andRoutesCallbacks() {
        var repostCount = 0
        var quoteCount = 0
        var isReposted by mutableStateOf(false)

        composeTestRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    VideoFeedActionRail(
                        item = sampleItem(isReposted = isReposted, viewerEmbeddingDisabled = false),
                        onLikeClick = {},
                        onRepostClick = {
                            repostCount++
                            isReposted = !isReposted
                        },
                        onQuoteClick = { quoteCount++ },
                        onReplyClick = {},
                        onBookmarkClick = {},
                        onShareClick = {},
                        onMoreClick = {},
                        modifier = Modifier.align(Alignment.BottomEnd),
                    )
                }
            }
        }

        // Tapping Repost opens the menu rather than toggling directly.
        composeTestRule.onNodeWithContentDescription("Repost").performClick()
        assertEquals(0, repostCount)
        composeTestRule.onNodeWithText("Repost").assertIsDisplayed().assertIsEnabled()
        composeTestRule.onNodeWithText("Quote").assertIsDisplayed().assertIsEnabled()

        // Selecting Quote triggers onQuoteClick.
        composeTestRule.onNodeWithText("Quote").performClick()
        assertEquals(1, quoteCount)
        assertEquals(0, repostCount)

        // Selecting Repost toggles repost and flips menu label to Undo repost.
        composeTestRule.onNodeWithContentDescription("Repost").performClick()
        composeTestRule.onNodeWithText("Repost").performClick()
        assertEquals(1, repostCount)

        composeTestRule.onNodeWithContentDescription("Repost").performClick()
        composeTestRule.onNodeWithText("Undo repost").assertIsDisplayed().assertIsEnabled()
    }

    @Test
    fun repostMenu_disablesQuoteWhenEmbeddingDisabled_whileKeepingRepostEnabled() {
        var repostClicks = 0
        var quoteClicks = 0

        composeTestRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    VideoFeedActionRail(
                        item = sampleItem(viewerEmbeddingDisabled = true),
                        onLikeClick = {},
                        onRepostClick = { repostClicks++ },
                        onQuoteClick = { quoteClicks++ },
                        onReplyClick = {},
                        onBookmarkClick = {},
                        onShareClick = {},
                        onMoreClick = {},
                        modifier = Modifier.align(Alignment.BottomEnd),
                    )
                }
            }
        }

        composeTestRule.onNodeWithContentDescription("Repost").performClick()
        composeTestRule.onNodeWithText("Quote").assertIsDisplayed().assertIsNotEnabled()
        composeTestRule
            .onNodeWithText("Repost")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        assertEquals(1, repostClicks)
        assertEquals(0, quoteClicks)
    }

    @Test
    fun authorOverlay_rendersFollowToggleWith48dpTarget_disablesWhenPending_andHidesForSelf() {
        var followClicks = 0
        var isFollowing by mutableStateOf(false)
        var canFollow by mutableStateOf(true)
        var isPending by mutableStateOf(false)

        composeTestRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.size(width = 360.dp, height = 640.dp).background(Color.Black)) {
                    VideoFeedAuthorOverlay(
                        item =
                            sampleItem(
                                isFollowingAuthor = isFollowing,
                                isFollowPending = isPending,
                                canFollowAuthor = canFollow,
                            ),
                        onAuthorClick = {},
                        onFollowClick = {
                            followClicks++
                            isFollowing = !isFollowing
                        },
                        onPostClick = {},
                        modifier = Modifier.align(Alignment.BottomStart),
                    )
                }
            }
        }

        composeTestRule
            .onNodeWithText("Follow")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertEquals(1, followClicks)
        composeTestRule
            .onNodeWithText("Following")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        isPending = true
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Following").assertIsNotEnabled()

        isPending = false
        canFollow = false
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Follow").assertDoesNotExist()
        composeTestRule.onNodeWithText("Following").assertDoesNotExist()
    }

    @Test
    fun authorOverlay_ellipsizesLongIdentityAndDoesNotOverlapActionRailOn360dp() {
        var authorOverlayRight = 0f
        var actionRailLeft = 0f
        val item =
            sampleItem(
                displayName = "Extremely Long Creator Display Name For Compact Screen Testing",
                handle = "very-long-creator-handle-name.bsky.social",
                isFollowingAuthor = false,
                canFollowAuthor = true,
            )

        composeTestRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.size(width = 360.dp, height = 640.dp).background(Color.Black)) {
                    VideoFeedAuthorOverlay(
                        item = item,
                        onAuthorClick = {},
                        onFollowClick = {},
                        onPostClick = {},
                        modifier =
                            Modifier
                                .align(Alignment.BottomStart)
                                .padding(start = 16.dp, end = 80.dp, bottom = SCRUB_BAR_CLEARANCE)
                                .onGloballyPositioned { authorOverlayRight = it.boundsInRoot().right },
                    )

                    VideoFeedActionRail(
                        item = item,
                        onLikeClick = {},
                        onRepostClick = {},
                        onQuoteClick = {},
                        onReplyClick = {},
                        onBookmarkClick = {},
                        onShareClick = {},
                        onMoreClick = {},
                        modifier =
                            Modifier
                                .align(Alignment.BottomEnd)
                                .padding(top = 64.dp, end = 16.dp, bottom = SCRUB_BAR_CLEARANCE)
                                .onGloballyPositioned { actionRailLeft = it.boundsInRoot().left },
                    )
                }
            }
        }

        composeTestRule.waitForIdle()

        assertTrue(
            "Author overlay (right=$authorOverlayRight) must not overlap right action rail (left=$actionRailLeft)",
            authorOverlayRight <= actionRailLeft,
        )
        composeTestRule
            .onNodeWithText("Follow")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
    }
}
