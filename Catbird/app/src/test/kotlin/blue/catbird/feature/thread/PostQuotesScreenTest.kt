package blue.catbird.feature.thread

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPost
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PostQuotesScreenTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun makeQuotePost(
        rkey: String = "q1",
        text: String = "Quoting this post",
    ): FeedPost =
        FeedPost(
            uri = "at://did:plc:alice/app.bsky.feed.post/$rkey",
            cid = "cid-$rkey",
            author =
                FeedAuthor(
                    did = "did:plc:alice",
                    handle = "alice.bsky.social",
                    displayName = "Alice",
                    avatarUrl = null,
                ),
            text = text,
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
            reason = null,
            reply = null,
        )

    @Test
    fun quotesScreen_rendersQuotesAndHandlesCallbacks() {
        val quote = makeQuotePost()
        val state = MutableStateFlow(EngagementUiState(items = listOf(quote), cursor = null, isLoading = false))
        val vm = mockk<PostEngagementViewModel>(relaxed = true)
        every { vm.quotes } returns state
        every { vm.quoteActionErrors } returns emptyFlow()

        var clickedPostUri: String? = null
        var clickedAuthorDid: String? = null
        var backClicked = false

        composeTestRule.setContent {
            MaterialTheme {
                PostQuotesScreen(
                    onBack = { backClicked = true },
                    onPostClick = { clickedPostUri = it },
                    onAuthorClick = { clickedAuthorDid = it },
                    viewModel = vm,
                )
            }
        }

        composeTestRule.onNodeWithText("Quotes").assertIsDisplayed()
        composeTestRule.onNodeWithText("Quoting this post").assertIsDisplayed()
        composeTestRule.onNodeWithText("Alice").assertIsDisplayed()

        composeTestRule.onNodeWithText("Quoting this post").performClick()
        assertEquals(quote.uri, clickedPostUri)

        composeTestRule.onNodeWithContentDescription("Avatar for Alice").performClick()
        assertEquals(quote.author.did, clickedAuthorDid)

        composeTestRule.onNodeWithContentDescription("Back").performClick()
        assertTrue(backClicked)

        verify(atLeast = 1) { vm.loadInitial(EngagementKind.QUOTES) }
    }

    @Test
    fun quotesScreen_emptyAndInitialErrorStatesShowCopyAndRetry() {
        val state =
            MutableStateFlow(
                EngagementUiState<FeedPost>(
                    items = emptyList(),
                    cursor = null,
                    isLoading = false,
                    error = null,
                ),
            )
        val vm = mockk<PostEngagementViewModel>(relaxed = true)
        every { vm.quotes } returns state
        every { vm.quoteActionErrors } returns emptyFlow()

        composeTestRule.setContent {
            MaterialTheme {
                PostQuotesScreen(onBack = {}, viewModel = vm)
            }
        }

        composeTestRule.onNodeWithText("No quotes yet").assertIsDisplayed()

        state.value =
            EngagementUiState(
                items = emptyList(),
                cursor = null,
                isLoading = false,
                error = "Network offline",
            )
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Network offline").assertDoesNotExist()
        composeTestRule.onNodeWithText("Couldn’t load this list").assertIsDisplayed()
        composeTestRule.onNodeWithText("Retry").performClick()
        verify(exactly = 1) { vm.refresh(EngagementKind.QUOTES) }
    }

    @Test
    fun quotesScreen_emptyPageWithCursorAutoLoadsAndStopsOnError() {
        val state =
            MutableStateFlow(
                EngagementUiState<FeedPost>(
                    items = emptyList(),
                    cursor = "cursor-1",
                    isLoading = false,
                    error = null,
                ),
            )
        val vm = mockk<PostEngagementViewModel>(relaxed = true)
        every { vm.quotes } returns state
        every { vm.quoteActionErrors } returns emptyFlow()

        composeTestRule.setContent {
            MaterialTheme {
                PostQuotesScreen(onBack = {}, viewModel = vm)
            }
        }
        composeTestRule.waitForIdle()

        verify(exactly = 1) { vm.loadMore(EngagementKind.QUOTES) }

        state.value = state.value.copy(cursor = "cursor-2", error = "Timeout")
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Couldn’t load more quotes").assertIsDisplayed()
        verify(exactly = 1) { vm.loadMore(EngagementKind.QUOTES) }

        composeTestRule.onNodeWithText("Retry").performClick()
        verify(exactly = 2) { vm.loadMore(EngagementKind.QUOTES) }
        verify(exactly = 0) { vm.refresh(EngagementKind.QUOTES) }
    }

    @Test
    fun quotesScreen_displaysSnackbarOnActionError() {
        val state =
            MutableStateFlow(
                EngagementUiState(
                    items = listOf(makeQuotePost()),
                    cursor = null,
                    isLoading = false,
                ),
            )
        val actionErrors = MutableSharedFlow<String>(extraBufferCapacity = 1)
        val vm = mockk<PostEngagementViewModel>(relaxed = true)
        every { vm.quotes } returns state
        every { vm.quoteActionErrors } returns actionErrors

        composeTestRule.setContent {
            MaterialTheme {
                PostQuotesScreen(onBack = {}, viewModel = vm)
            }
        }
        composeTestRule.waitForIdle()

        actionErrors.tryEmit("Couldn’t update bookmark")
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Couldn’t update bookmark").assertIsDisplayed()
    }
}
