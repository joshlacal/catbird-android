package blue.catbird.feature.search

import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import blue.catbird.domain.search.SearchFilters
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class SearchScreenFilterStripTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `active search filters strip renders removable chips and clear filters action`() {
        var latestFilters = SearchFilters(media = true, lang = "en")
        var clearedAll = false

        composeTestRule.setContent {
            CatbirdTheme {
                ActiveSearchFiltersStrip(
                    filters = latestFilters,
                    fixedAuthor = null,
                    onUpdateFilters = { latestFilters = it },
                    onClearFilters = { clearedAll = true },
                )
            }
        }

        composeTestRule.onNodeWithText("Has media").assertIsDisplayed().performClick()
        assertFalse(latestFilters.media)
        assertEquals("en", latestFilters.lang)

        composeTestRule.onNodeWithText("Clear filters").assertIsDisplayed().performClick()
        assertTrue(clearedAll)
    }

    @Test
    fun `post filters unavailable hint explains tab scope`() {
        composeTestRule.setContent {
            CatbirdTheme {
                PostFiltersUnavailableHint()
            }
        }

        composeTestRule
            .onNodeWithText("Post filters are available on Top and Latest tabs.")
            .assertIsDisplayed()
    }
}
