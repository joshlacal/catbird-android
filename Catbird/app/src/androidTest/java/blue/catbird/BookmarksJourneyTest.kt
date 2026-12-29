package blue.catbird

import android.view.View
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.domain.error.UiError
import blue.catbird.domain.model.ExternalLink
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedImage
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.QuotePost
import blue.catbird.feature.bookmarks.BookmarkLoadFailure
import blue.catbird.feature.bookmarks.BookmarksContent
import blue.catbird.feature.bookmarks.BookmarksUiState
import blue.catbird.feature.bookmarks.bookmarkFields
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.lightbox.LightboxController
import blue.catbird.ui.lightbox.LocalLightboxController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BookmarksJourneyTest {
    @get:Rule val ui = createComposeRule()

    private fun label(id: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    private val posts =
        listOf(
            post("lena", "Lena Park", "Sketching the seed heads that stayed standing through the first frost."),
            post("river", "River Journal", "A kingfisher spent the morning fishing from the same low branch."),
            post("mika", "Mika Silva", "The tiny bookshop on the corner has a shelf for local field guides."),
        ) + (4..12).map { post("field$it", "Field notes", "A short walk through the park, day $it.") }

    @Test
    fun populated() {
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                BookmarksContent(BookmarksUiState(posts = posts, cursor = "next"))
            }
        }
        ui
            .onNodeWithContentDescription(label(R.string.bookmarks_search))
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
        captureExpressiveScreen("saved-list", ui.onRoot())
    }

    @Test
    fun empty() {
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                BookmarksContent(BookmarksUiState())
            }
        }
        ui.onNodeWithText(label(R.string.bookmarks_empty)).assertIsDisplayed()
        captureExpressiveScreen("saved-empty", ui.onRoot())
    }

    @Test
    fun initialFailureCanRetry() {
        var state by mutableStateOf(BookmarksUiState(loadFailure = BookmarkLoadFailure.Refresh))
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                BookmarksContent(state, refresh = { state = BookmarksUiState(posts = posts) })
            }
        }
        ui.onNodeWithText(label(R.string.bookmarks_empty)).assertDoesNotExist()
        val retry = ui.onNodeWithText(label(R.string.bookmarks_retry)).performScrollTo().assertHeightIsAtLeast(48.dp)
        captureExpressiveScreen("saved-failure", ui.onRoot())
        retry.performClick()
        ui.onAllNodesWithTag("post_card")[0].assertIsDisplayed()
    }

    @Test
    fun failedRefreshKeepsSavedPostsAndOffersRetryAboveFirstPost() {
        var state by mutableStateOf(BookmarksUiState(posts = posts))
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                BookmarksContent(state, refresh = { state = state.copy(loadFailure = null) })
            }
        }
        ui.onAllNodesWithTag("post_card")[0].assertIsDisplayed()
        ui.runOnIdle { state = state.copy(loadFailure = BookmarkLoadFailure.Refresh) }
        val retry = ui.onNodeWithText(label(R.string.bookmarks_retry)).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        ui.onAllNodesWithTag("post_card")[0].assertIsDisplayed()
        captureExpressiveScreen("saved-refresh", ui.onRoot())
        retry.performClick()
        ui.onNodeWithText(label(R.string.bookmarks_retry)).assertDoesNotExist()
    }

    private fun searchable(
        rows: List<FeedPost>,
        cursor: String? = null,
    ) = BookmarksUiState(
        posts = rows,
        cursor = cursor,
        searchFields = rows.associate { it.uri to it.bookmarkFields(readableQuote = true) },
    )

    @Test
    fun searchKeepsPlaceAfterReadingAndClosingSearch() {
        var detail by mutableStateOf<String?>(null)
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                val holder = rememberSaveableStateHolder()
                if (detail == null) {
                    holder.SaveableStateProvider("saved") {
                        BookmarksContent(searchable(posts), onPostClick = { detail = it })
                    }
                } else {
                    Button(onClick = { detail = null }) { Text("Return") }
                }
            }
        }
        ui.onNodeWithTag("bookmarks_list").performScrollToIndex(4)
        ui.onNodeWithContentDescription(label(R.string.bookmarks_search)).performClick()
        val query = ui.onNodeWithTag("bookmarks_query")
        query.performTextReplacement("Field notes")
        query.performImeAction()
        ui.onNodeWithTag("bookmarks_list").performScrollToIndex(2)
        ui.onAllNodesWithTag("post_card")[0].performClick()
        ui.runOnIdle { assertEquals(posts[5].uri, detail) }
        ui.onNodeWithText("Return").performClick()
        query.assertTextContains("Field notes")
        ui.onNodeWithText(posts[5].text, useUnmergedTree = true).assertIsDisplayed()
        captureExpressiveScreen("saved-search", ui.onRoot())
        ui.onNodeWithContentDescription(label(R.string.bookmarks_close)).performClick()
        ui.onNodeWithText(posts[4].text, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun searchFindsOnlyReadableEmbedsWithoutPaging() {
        val quote = QuotePost(posts[2].uri, "q", posts[2].author, "Winter birdwatching", posts[2].indexedAt, null)
        val rows =
            listOf(
                posts[0].copy(embed = FeedEmbed.Images(listOf(FeedImage("", "", "A linnet", null)))),
                posts[1].copy(embed = FeedEmbed.External(ExternalLink("https://birds.example", "Marsh trails", "A birding guide", null))),
                posts[2].copy(embed = FeedEmbed.Record(quote)),
                posts[3].copy(embed = FeedEmbed.Record(quote.copy(isBlocked = true, text = "Restricted"))),
            )
        var loads = 0
        val lightbox = LightboxController()
        // Keep the unfiltered list away from the normal five-row pagination threshold.
        val state = searchable(rows + posts.drop(4), "next")
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                CompositionLocalProvider(LocalLightboxController provides lightbox) {
                    BookmarksContent(state, loadMore = { loads++ })
                }
            }
        }
        ui.onNodeWithContentDescription(label(R.string.bookmarks_search)).performClick()
        val query = ui.onNodeWithTag("bookmarks_query")
        for ((index, term) in listOf("linnet", "Marsh", "Winter").withIndex()) {
            query.performTextReplacement(term)
            query.performImeAction()
            ui.onNodeWithText(rows[index].text, useUnmergedTree = true).assertIsDisplayed()
            if (term == "Marsh") captureExpressiveScreen("saved-preview", ui.onRoot())
        }
        query.performTextReplacement("Restricted")
        query.performImeAction()
        ui.onNodeWithText(label(R.string.bookmarks_no_match)).assertIsDisplayed()
        ui.runOnIdle { assertEquals(0, loads) }
    }

    @Test
    fun noMatchLoadsAnotherPageOnlyOnRequestAndRetriesIt() {
        var state by mutableStateOf(searchable(posts, "next"))
        var loads = 0
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                BookmarksContent(
                    state,
                    loadMore = {
                        loads++
                        state =
                            if (loads == 1) {
                                state.copy(loadFailure = BookmarkLoadFailure.More)
                            } else {
                                searchable(posts + post("sea", "Sea", "High tide"))
                            }
                    },
                )
            }
        }
        ui.onNodeWithContentDescription(label(R.string.bookmarks_search)).performClick()
        val query = ui.onNodeWithTag("bookmarks_query")
        query.performTextReplacement("tide")
        query.performImeAction()
        ui.onNodeWithText(label(R.string.bookmarks_scope)).assertIsDisplayed()
        ui.onNodeWithText(label(R.string.bookmarks_no_match)).assertIsDisplayed()
        ui.runOnIdle { assertEquals(0, loads) }
        val more = ui.onNodeWithText(label(R.string.bookmarks_more)).performScrollTo().assertHeightIsAtLeast(48.dp)
        captureExpressiveScreen("saved-no-match", ui.onRoot())
        more.performClick()
        ui.onNodeWithText(label(R.string.bookmarks_more_failure)).assertIsDisplayed()
        captureExpressiveScreen("saved-more-failure", ui.onRoot())
        ui.onNodeWithText(label(R.string.bookmarks_retry)).performClick()
        ui.onNodeWithText("High tide", useUnmergedTree = true).assertIsDisplayed()
        ui.runOnIdle { assertEquals(2, loads) }
        ui.onNodeWithContentDescription(label(R.string.bookmarks_clear)).performClick()
        ui.onNodeWithText(posts.first().text, useUnmergedTree = true).assertIsDisplayed()
    }

    private fun swipeToRemove() {
        val resources = InstrumentationRegistry.getInstrumentation().targetContext.resources
        val rtl = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        ui.onAllNodesWithTag("post_card")[0].performTouchInput {
            if (rtl) swipeRight() else swipeLeft()
        }
    }

    @Test
    fun leavingSavedClearsUndoAndTransientErrors() {
        var showing by mutableStateOf(true)
        val failure =
            UiError(
                title = "Couldn't remove bookmark",
                message = label(R.string.bookmarks_action_failure),
            )
        var state by mutableStateOf(
            BookmarksUiState(
                posts = posts.drop(1),
                recentlyRemoved = posts.first(),
                error = failure,
            ),
        )
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                if (showing) {
                    BookmarksContent(
                        state,
                        onPostClick = { showing = false },
                        consumeRemoval = { state = state.copy(recentlyRemoved = null) },
                        clearError = { state = state.copy(error = null) },
                    )
                }
            }
        }
        ui.onAllNodesWithTag("post_card")[0].performClick()
        ui.runOnIdle {
            assertNull(state.error)
            assertNull(state.recentlyRemoved)
            showing = true
        }
        ui.onNodeWithText(label(R.string.bookmarks_undo)).assertDoesNotExist()
        ui.onNodeWithText(label(R.string.bookmarks_action_failure)).assertDoesNotExist()
    }

    @Test
    fun rejectedSwipeLeavesThePostVisibleAndInteractive() {
        var rejection by mutableStateOf<UiError?>(null)
        var opened: String? = null
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                BookmarksContent(
                    BookmarksUiState(posts = posts.take(1), error = rejection),
                    removeBookmark = {
                        rejection =
                            UiError(
                                title = "Couldn't remove bookmark",
                                message = label(R.string.bookmarks_action_failure),
                            )
                    },
                    onPostClick = { opened = it },
                )
            }
        }
        swipeToRemove()
        ui.onNodeWithText(label(R.string.bookmarks_action_failure)).assertIsDisplayed()
        ui.onAllNodesWithTag("post_card")[0].assertIsDisplayed().performClick()
        ui.runOnIdle { assertEquals(posts.first().uri, opened) }
    }

    @Test
    fun undoRemainsAvailableUntilAction() {
        var event by mutableStateOf<FeedPost?>(null)
        var visible by mutableStateOf(posts.take(1))
        var removals = 0
        var restored: FeedPost? = null
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                BookmarksContent(
                    BookmarksUiState(posts = visible, recentlyRemoved = event),
                    removeBookmark = {
                        removals++
                        event = it
                        visible = emptyList()
                    },
                    consumeRemoval = { event = null },
                    undoRemove = {
                        restored = it
                        visible = listOf(it)
                    },
                )
            }
        }
        swipeToRemove()
        val undo = ui.onNodeWithText(label(R.string.bookmarks_undo)).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        ui.runOnIdle { assertEquals(posts.first(), event) }
        captureExpressiveScreen("saved-undo", ui.onRoot())
        undo.performClick()
        ui.onAllNodesWithTag("post_card")[0].assertIsDisplayed()
        ui.runOnIdle {
            assertEquals(1, removals)
            assertEquals(posts.first(), restored)
            assertNull(event)
        }
    }

    private fun post(
        handle: String,
        name: String,
        text: String,
    ) = FeedPost(
        uri = "at://did:example:$handle/app.bsky.feed.post/1",
        cid = handle,
        author = FeedAuthor("did:example:$handle", "$handle.example", name, null),
        text = text,
        indexedAt = "2026-11-24T12:00:00Z",
        replyCount = 0,
        repostCount = 0,
        likeCount = 0,
        quoteCount = 0,
        isLiked = false,
        isReposted = false,
        isBookmarked = true,
        likeUri = null,
        repostUri = null,
        embed = null,
        reason = null,
        reply = null,
    )
}
