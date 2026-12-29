package blue.catbird.ui.components

import android.os.Build
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE],
    application = android.app.Application::class,
    qualifiers = "w390dp-h844dp-xhdpi",
)
class MembershipPickerSheetTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `scrolling near end of rows triggers onLoadMore`() {
        val rows =
            (1..20).map { index ->
                MembershipPickerRow(
                    item = "item-$index",
                    isMember = false,
                    membershipItemUri = null,
                )
            }
        var loadMoreCalls = 0

        composeTestRule.setContent {
            CatbirdTheme {
                MembershipPickerSheetContent(
                    title = "Add to Lists",
                    createLabel = "New list",
                    onCreate = {},
                    uiState =
                        MembershipPickerUiState(
                            rows = rows,
                            cursor = "cursor-2",
                            hasMore = true,
                        ),
                    rowKey = { it },
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                    createIconSpacing = 6.dp,
                    emptyContent = { Text("No lists") },
                    onLoadMore = { loadMoreCalls++ },
                ) { row ->
                    Text(
                        text = row.item,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(56.dp),
                    )
                }
            }
        }

        composeTestRule.waitForIdle()
        assertEquals(0, loadMoreCalls)

        composeTestRule.onNode(hasScrollAction()).performScrollToIndex(19)
        composeTestRule.waitForIdle()

        assertTrue("Expected onLoadMore to fire when scrolled near the end", loadMoreCalls >= 1)
    }

    @Test
    fun `isLoadingMore shows loading footer without hiding existing rows`() {
        val rows =
            (1..3).map { index ->
                MembershipPickerRow(
                    item = "List $index",
                    isMember = index == 1,
                    membershipItemUri = if (index == 1) "at://item/1" else null,
                )
            }

        composeTestRule.setContent {
            CatbirdTheme {
                MembershipPickerSheetContent(
                    title = "Add to Lists",
                    createLabel = "New list",
                    onCreate = {},
                    uiState =
                        MembershipPickerUiState(
                            rows = rows,
                            isLoading = false,
                            isLoadingMore = true,
                            cursor = "cursor-2",
                            hasMore = true,
                        ),
                    rowKey = { it },
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                    createIconSpacing = 6.dp,
                    emptyContent = { Text("No lists") },
                ) { row ->
                    Text(
                        text = row.item,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                    )
                }
            }
        }

        composeTestRule.onNodeWithText("List 1").assertIsDisplayed()
        composeTestRule.onNodeWithText("List 2").assertIsDisplayed()
        composeTestRule.onNodeWithText("List 3").assertIsDisplayed()
        composeTestRule.onNodeWithTag(MEMBERSHIP_PICKER_LOADING_MORE_TAG).assertIsDisplayed()
    }

    @Test
    fun `bounded empty pages with cursor and hasMore hide empty state and show 48dp More button`() {
        var loadMoreCalls = 0

        composeTestRule.setContent {
            CatbirdTheme {
                MembershipPickerSheetContent(
                    title = "Add to Lists",
                    createLabel = "New list",
                    onCreate = {},
                    uiState =
                        MembershipPickerUiState<String>(
                            rows = emptyList(),
                            isLoading = false,
                            isLoadingMore = false,
                            cursor = "cursor-6",
                            hasMore = true,
                            error = null,
                        ),
                    rowKey = { it },
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                    createIconSpacing = 6.dp,
                    emptyContent = { Text("No lists") },
                    onLoadMore = { loadMoreCalls++ },
                ) { row ->
                    Text(text = row.item)
                }
            }
        }

        composeTestRule.onNodeWithText("No lists").assertDoesNotExist()
        composeTestRule
            .onNodeWithText("More")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertEquals(1, loadMoreCalls)
    }

    @Test
    fun `failed pagination with cursor and hasMore shows 48dp Retry button`() {
        var loadMoreCalls = 0

        composeTestRule.setContent {
            CatbirdTheme {
                MembershipPickerSheetContent(
                    title = "Add to Lists",
                    createLabel = "New list",
                    onCreate = {},
                    uiState =
                        MembershipPickerUiState<String>(
                            rows = emptyList(),
                            isLoading = false,
                            isLoadingMore = false,
                            cursor = "cursor-2",
                            hasMore = true,
                            error = "Network error",
                        ),
                    rowKey = { it },
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                    createIconSpacing = 6.dp,
                    emptyContent = { Text("No lists") },
                    onLoadMore = { loadMoreCalls++ },
                ) { row ->
                    Text(text = row.item)
                }
            }
        }

        composeTestRule.onNodeWithText("No lists").assertDoesNotExist()
        composeTestRule.onNodeWithText("Network error").assertIsDisplayed()
        composeTestRule
            .onNodeWithText("Retry")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertEquals(1, loadMoreCalls)
    }
}
