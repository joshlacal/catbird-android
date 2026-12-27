package blue.catbird.ui.feed

import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import blue.catbird.data.feed.FeedPageState
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.domain.feed.FeedRow
import blue.catbird.domain.feed.FeedSlice
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPost
import blue.catbird.feature.home.FeedPageViewModel
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class FeedFeedbackUiTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun sampleRow(
        postUri: String = "at://did:plc:alice/app.bsky.feed.post/1",
        postFeedContext: String? = null,
        postReqId: String? = null,
        sliceFeedContext: String? = "slice-ctx",
        sliceReqId: String? = "slice-req",
    ): FeedRow.Slice {
        val post =
            FeedPost(
                uri = postUri,
                cid = "cid-1",
                author = FeedAuthor("did:plc:alice", "alice.bsky.social", "Alice", null),
                text = "Custom feed post",
                indexedAt = "2026-12-27T10:00:00Z",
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
                feedContext = postFeedContext,
                reqId = postReqId,
            )
        val slice =
            FeedSlice(
                key = "slice-$postUri",
                items = listOf(post),
                rootUri = postUri,
                isIncompleteThread = false,
                feedContext = sliceFeedContext,
                reqId = sliceReqId,
            )
        return FeedRow.Slice(
            slice = slice,
            indexInSlice = 0,
            showReplyTo = false,
            key = "row-$postUri",
        )
    }

    @Test
    fun `post menu hides feedback actions when callbacks are null`() {
        val state =
            FeedPageState(
                rows = listOf(sampleRow()),
                isLoading = false,
            )

        composeTestRule.setContent {
            CatbirdTheme {
                FeedPageList(
                    state = state,
                    descriptor = FeedDescriptor.Following,
                    listState = rememberLazyListState(),
                    onRefresh = {},
                    onLoadMore = {},
                    onRetryLoadMore = {},
                    onPostClick = {},
                    onAuthorClick = {},
                    onLikeClick = {},
                    onRepostClick = {},
                    onShowLess = null,
                    onShowMore = null,
                )
            }
        }

        composeTestRule.onNodeWithContentDescription("More options").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Show more like this").assertDoesNotExist()
        composeTestRule.onNodeWithText("Show less like this").assertDoesNotExist()
    }

    @Test
    fun `post menu shows feedback actions and forwards slice ranking metadata when enabled`() {
        val state =
            FeedPageState(
                rows = listOf(sampleRow()),
                isLoading = false,
            )
        var capturedShowMore: Triple<String, String?, String?>? = null

        composeTestRule.setContent {
            CatbirdTheme {
                FeedPageList(
                    state = state,
                    descriptor = FeedDescriptor.Feedgen("at://did:plc:gen/app.bsky.feed.generator/discover"),
                    listState = rememberLazyListState(),
                    onRefresh = {},
                    onLoadMore = {},
                    onRetryLoadMore = {},
                    onPostClick = {},
                    onAuthorClick = {},
                    onLikeClick = {},
                    onRepostClick = {},
                    onShowLess = { _, _, _ -> },
                    onShowMore = { uri, ctx, reqId -> capturedShowMore = Triple(uri, ctx, reqId) },
                )
            }
        }

        composeTestRule.onNodeWithContentDescription("More options").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Show less like this").assertIsDisplayed()
        composeTestRule.onNodeWithText("Show more like this").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        assertEquals(
            Triple("at://did:plc:alice/app.bsky.feed.post/1", "slice-ctx", "slice-req"),
            capturedShowMore,
        )
    }

    @Test
    fun `FeedFeedbackSnackbarHost renders show more confirmation message`() {
        composeTestRule.setContent {
            CatbirdTheme {
                val snackbarHostState = remember { SnackbarHostState() }
                LaunchedEffect(Unit) {
                    snackbarHostState.showSnackbar(FeedPageViewModel.SHOW_MORE_CONFIRMATION_MESSAGE)
                }
                Scaffold(
                    snackbarHost = { FeedFeedbackSnackbarHost(hostState = snackbarHostState) },
                ) { innerPadding ->
                    Box(modifier = Modifier.padding(innerPadding))
                }
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(FeedPageViewModel.SHOW_MORE_CONFIRMATION_MESSAGE).assertIsDisplayed()
    }
}
