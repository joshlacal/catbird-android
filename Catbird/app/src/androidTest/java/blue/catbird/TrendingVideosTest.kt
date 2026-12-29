package blue.catbird

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.data.feed.FeedConstants
import blue.catbird.domain.error.UiError
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPost
import blue.catbird.feature.search.explore.TrendingVideos
import blue.catbird.feature.video.VideoFeedItem
import blue.catbird.feature.video.VideoFeedPager
import blue.catbird.feature.video.VideoFeedUiState
import blue.catbird.navigation.Routes
import blue.catbird.services.moderation.ModerationUi
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TrendingVideosTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun openSpecificVideoOrWholeFeedAtLargeText() {
        val selection = mutableListOf<String?>()
        val first = video("sky", R.drawable.bird_companion_happy)
        val second = video("cloud", R.drawable.bird_companion_curious)
        val covered = video("rain", R.drawable.bird_companion_rest, covered = true)
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(1.6f)) {
                CatbirdTheme(dynamicColor = false) {
                    Surface(modifier = Modifier.width(360.dp)) {
                        TrendingVideos(
                            VideoFeedUiState(items = listOf(first, second, covered), isLoading = false),
                            onOpen = { selection.add(it) },
                            onRetry = {},
                        )
                    }
                }
            }
        }
        compose
            .onNodeWithText("Trending videos")
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
        compose
            .onNodeWithText("@cloud")
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
        compose.onNodeWithContentDescription("Content warning").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("rain video").assertDoesNotExist()
        captureExpressiveScreen("search-videos-large", compose.onRoot())
        compose.runOnIdle { assertEquals(listOf(null, second.post.uri), selection) }
    }

    @Test
    fun failedRequestCanRecoverWithoutLeavingDiscovery() {
        var state by mutableStateOf(
            VideoFeedUiState(
                error =
                    UiError(
                        title = "Can't connect",
                        message = "Check your internet connection and try again.",
                        kind = UiError.Kind.OFFLINE,
                    ),
                isLoading = false,
            ),
        )
        val videos = listOf(video("bird", R.drawable.bird_companion_chirp), video("dawn", R.drawable.bird_companion_sleepy))
        compose.setContent {
            CatbirdTheme(darkTheme = true, dynamicColor = false) {
                Surface(modifier = Modifier.width(360.dp)) {
                    TrendingVideos(
                        state,
                        onOpen = {},
                        onRetry = { state = VideoFeedUiState(items = videos, isLoading = false) },
                    )
                }
            }
        }
        compose
            .onNodeWithText("Retry")
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
        compose.onNodeWithContentDescription("bird video").assertIsDisplayed()
        compose.onNodeWithText("Retry").assertDoesNotExist()
        captureExpressiveScreen("search-videos-dark", compose.onRoot())
    }

    @Test
    fun secondTileOpensSelectedPageThenSwipesAndReturnsToSearch() {
        val videos =
            listOf(
                video("sky", R.drawable.bird_companion_happy),
                video("cloud", R.drawable.bird_companion_curious),
                video("rain", R.drawable.bird_companion_rest),
            )
        val state = VideoFeedUiState(items = videos, isLoading = false)
        val seen = mutableListOf<Int>()
        compose.setContent {
            val nav = rememberNavController()
            CatbirdTheme {
                NavHost(navController = nav, startDestination = Routes.SEARCH) {
                    composable(Routes.SEARCH) {
                        TrendingVideos(
                            state,
                            onOpen = { uri ->
                                nav.navigate(Routes.videoFeed(FeedConstants.THE_VIDS_FEED_URI, startPostUri = uri))
                            },
                            onRetry = {},
                        )
                    }
                    composable(
                        route = Routes.VIDEO_FEED,
                        arguments =
                            listOf("feedUri", "authorDid", "filter", "startPostUri").map { name ->
                                navArgument(name) {
                                    type = NavType.StringType
                                    nullable = true
                                    defaultValue = null
                                }
                            },
                    ) { entry ->
                        val selected = entry.arguments?.getString("startPostUri")
                        val index = videos.indexOfFirst { it.post.uri == selected }
                        VideoFeedPager(
                            uiState = state.copy(currentIndex = index),
                            onBack = { nav.popBackStack() },
                            onPageChanged = { seen.add(it) },
                        ) { item, _ ->
                            // Exercise the production pager without opening any network streams.
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Surface { Text("Page ${item.post.author.handle}") }
                            }
                        }
                    }
                }
            }
        }
        compose.onNodeWithText("@cloud").performScrollTo().performClick()
        compose.onNodeWithText("Page cloud").assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, seen.last()) }
        compose.onRoot().performTouchInput { swipeUp() }
        compose.onNodeWithText("Page rain").assertIsDisplayed()
        compose.runOnIdle { assertEquals(2, seen.last()) }
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Trending videos").assertIsDisplayed()
    }

    private fun video(
        handle: String,
        drawable: Int,
        covered: Boolean = false,
    ): VideoFeedItem {
        val post =
            FeedPost(
                uri = "at://did:plc:$handle/app.bsky.feed.post/1",
                cid = "cid-$handle",
                author = FeedAuthor("did:plc:$handle", handle, null, null),
                text = "",
                indexedAt = "2026-12-01T00:00:00Z",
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
                reason = null,
                reply = null,
                moderationMediaUi = if (covered) ModerationUi(false, true, false, false, false, null) else null,
            )
        val pkg = InstrumentationRegistry.getInstrumentation().targetContext.packageName
        return VideoFeedItem(post, "", "android.resource://$pkg/$drawable", "$handle video", null, null, null)
    }
}
