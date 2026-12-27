package blue.catbird.feature.thread

import android.os.Build
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import blue.catbird.domain.search.SearchFilters
import blue.catbird.feature.search.AdvancedSearchSheet
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class ThreadControlsAndSearchGroupsTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `thread controls bar uses radio-role connected button groups and switches mode and sort`() {
        var mode by mutableStateOf(ThreadViewOption.TREE)
        var sort by mutableStateOf(ThreadSortOption.HOTNESS)

        composeTestRule.setContent {
            CatbirdTheme {
                ThreadControlsBar(
                    currentSort = sort,
                    currentView = mode,
                    isReloading = false,
                    onSortChange = { sort = it },
                    onViewChange = { mode = it },
                )
            }
        }

        composeTestRule.onNodeWithTag("thread_controls_bar").assertIsDisplayed()
        composeTestRule
            .onNodeWithText("Threaded")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
        composeTestRule
            .onNodeWithText("Linear")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .performClick()
        assertEquals(ThreadViewOption.LINEAR, mode)

        composeTestRule
            .onNodeWithText("Newest")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .performClick()
        assertEquals(ThreadSortOption.NEWEST, sort)
    }

    @Test
    fun `thread controls bar has no overlapping siblings at 200 percent font scale`() {
        composeTestRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 2.0f)) {
                CatbirdTheme {
                    ThreadControlsBar(
                        currentSort = ThreadSortOption.HOTNESS,
                        currentView = ThreadViewOption.TREE,
                        isReloading = false,
                        onSortChange = {},
                        onViewChange = {},
                    )
                }
            }
        }

        val threadedBounds = composeTestRule.onNodeWithText("Threaded").getUnclippedBoundsInRoot()
        val linearBounds = composeTestRule.onNodeWithText("Linear").getUnclippedBoundsInRoot()
        assertTrue(
            "Threaded and Linear buttons must not overlap at 200% font scale",
            threadedBounds.right <= linearBounds.left || threadedBounds.bottom <= linearBounds.top,
        )
    }

    @Test
    fun `advanced search sheet renders replies, media, and from connected button groups with radio semantics`() {
        composeTestRule.setContent {
            CatbirdTheme {
                AdvancedSearchSheet(
                    q = "catbird",
                    filters = SearchFilters(),
                    onSubmit = { _, _ -> },
                    onDismiss = {},
                )
            }
        }

        listOf("All", "No replies", "Replies only", "All posts", "Has media", "Has video", "Anyone", "Following", "Me")
            .forEach { label ->
                composeTestRule
                    .onNodeWithText(label)
                    .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            }
    }
}
