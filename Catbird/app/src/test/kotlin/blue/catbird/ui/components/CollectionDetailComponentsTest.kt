package blue.catbird.ui.components

import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.ListMember
import blue.catbird.theme.CatbirdTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class CollectionDetailComponentsTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `DetailLoadingState displays indeterminate progress indicator`() {
        composeTestRule.setContent {
            CatbirdTheme(darkTheme = false, dynamicColor = false) {
                DetailLoadingState()
            }
        }

        composeTestRule
            .onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate))
            .assertIsDisplayed()
    }

    @Test
    fun `DetailErrorState displays error message and triggers retry`() {
        var retried = false
        composeTestRule.setContent {
            CatbirdTheme(darkTheme = false, dynamicColor = false) {
                DetailErrorState(
                    message = "Failed to load collection",
                    onRetry = { retried = true },
                )
            }
        }

        composeTestRule.onNodeWithText("Failed to load collection").assertIsDisplayed()
        composeTestRule.onNodeWithText("Retry").performClick()
        assertTrue(retried)
    }

    @Test
    fun `DetailPillTabRow renders tabs and reports selection`() {
        var selected: String? = null
        composeTestRule.setContent {
            CatbirdTheme(darkTheme = false, dynamicColor = false) {
                DetailPillTabRow(
                    tabs = listOf("posts" to "Posts", "people" to "People (4)"),
                    selectedTab = "posts",
                    onSelectTab = { selected = it },
                    tabHorizontalPadding = 10.dp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        composeTestRule.onNodeWithText("Posts").assertIsDisplayed()
        composeTestRule.onNodeWithText("People (4)").assertIsDisplayed()
        composeTestRule.onNodeWithText("People (4)").performClick()
        assertEquals("people", selected)
    }

    @Test
    fun `CollectionDetailHeaderCard renders slots and invokes creator click`() {
        var creatorClicked = false
        composeTestRule.setContent {
            CatbirdTheme(darkTheme = false, dynamicColor = false) {
                CollectionDetailHeaderCard(
                    title = "Kotlin Devs",
                    creatorHandle = "alice.bsky.social",
                    onCreatorClick = { creatorClicked = true },
                    leadingBadge = { Text("Badge") },
                    cornerRadius = 24.dp,
                    headerRowVerticalAlignment = Alignment.CenterVertically,
                    badgeSpacing = 12.dp,
                    titleMaxLines = 2,
                    titleOverflow = TextOverflow.Ellipsis,
                    inlineContent = { Text("Inline description") },
                    footerContent = { Text("Footer action") },
                )
            }
        }

        composeTestRule.onNodeWithText("Badge").assertIsDisplayed()
        composeTestRule.onNodeWithText("Kotlin Devs").assertIsDisplayed()
        composeTestRule.onNodeWithText("Inline description").assertIsDisplayed()
        composeTestRule.onNodeWithText("Footer action").assertIsDisplayed()
        composeTestRule.onNodeWithText("by @alice.bsky.social").performClick()
        assertTrue(creatorClicked)
    }

    @Test
    fun `CollectionMemberCard renders member details and handles card and trailing clicks`() {
        var cardClicked = false
        var actionClicked = false
        val member =
            ListMember(
                did = "did:plc:bob",
                handle = "bob.bsky.social",
                displayName = "Bob",
                avatarUrl = null,
                itemUri = "at://did:plc:alice/app.bsky.graph.listitem/1",
            )

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = false, dynamicColor = false) {
                CollectionMemberCard(
                    member = member,
                    onClick = { cardClicked = true },
                    contentPadding = 14.dp,
                    trailingContent = {
                        TextButton(onClick = { actionClicked = true }) {
                            Text("Follow")
                        }
                    },
                )
            }
        }

        composeTestRule.onNodeWithText("Bob").assertIsDisplayed()
        composeTestRule.onNodeWithText("@bob.bsky.social").assertIsDisplayed()
        composeTestRule.onNodeWithText("Follow").performClick()
        assertTrue(actionClicked)
        composeTestRule.onNodeWithText("Bob").performClick()
        assertTrue(cardClicked)
    }

    @Test
    fun `CollectionMemberCard falls back to handle when displayName is null`() {
        val member =
            ListMember(
                did = "did:plc:carol",
                handle = "carol.bsky.social",
                displayName = null,
                avatarUrl = null,
                itemUri = "at://did:plc:alice/app.bsky.graph.listitem/2",
            )

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = false, dynamicColor = false) {
                CollectionMemberCard(
                    member = member,
                    onClick = {},
                )
            }
        }

        composeTestRule.onNodeWithText("carol.bsky.social").assertIsDisplayed()
        composeTestRule.onNodeWithText("@carol.bsky.social").assertIsDisplayed()
    }

    @Test
    fun `LazyListLoadMoreEffect does not fire when list is empty`() {
        var loadMoreCount = 0
        composeTestRule.setContent {
            CatbirdTheme(darkTheme = false, dynamicColor = false) {
                val listState = rememberLazyListState()
                LazyListLoadMoreEffect(
                    listState = listState,
                    onLoadMore = { loadMoreCount++ },
                )
                LazyColumn(
                    state = listState,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(200.dp),
                ) {
                    // Empty list
                }
            }
        }

        composeTestRule.waitForIdle()
        assertEquals(0, loadMoreCount)
    }

    @Test
    fun `LazyListLoadMoreEffect fires when scrolled within buffer of end`() {
        var loadMoreCount = 0
        lateinit var listState: LazyListState

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = false, dynamicColor = false) {
                listState = rememberLazyListState()
                LazyListLoadMoreEffect(
                    listState = listState,
                    onLoadMore = { loadMoreCount++ },
                    buffer = 3,
                )
                LazyColumn(
                    state = listState,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(100.dp),
                ) {
                    items(20) { index ->
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .height(50.dp),
                        ) {
                            Text("Item $index")
                        }
                    }
                }
            }
        }

        composeTestRule.waitForIdle()
        assertEquals(0, loadMoreCount)

        composeTestRule.runOnIdle {
            runBlocking {
                listState.scrollToItem(17)
            }
        }
        composeTestRule.waitForIdle()
        assertEquals(1, loadMoreCount)
    }
}
