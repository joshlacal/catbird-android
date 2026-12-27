package blue.catbird

import androidx.activity.ComponentActivity
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import blue.catbird.domain.search.SearchFilters
import blue.catbird.feature.search.SearchHistoryList
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class RecentSearchTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val filters = SearchFilters(media = true, lang = "fr")
    private val query = "Migratory birds at sunrise"
    private val searches = mutableListOf<Pair<String, SearchFilters>>()
    private val removals = mutableListOf<Pair<String, SearchFilters>>()

    @Test
    fun editsOnlyOnSubmit() = checkHistory(false)

    @Test
    fun editsWithKeyboardInRtl() = checkHistory(true)

    @Test
    fun addsWordsToFilterOnlySearch() {
        showHistory(false)
        val title = ui.activity.getString(R.string.nav_search)
        val count = ui.activity.resources.getQuantityString(R.plurals.recent_search_filters, 1, 1)
        ui
            .onNodeWithContentDescription(ui.activity.getString(R.string.recent_search_edit, "$title, $count"))
            .performScrollTo()
            .performTouchInput { click() }
        val field = ui.onNode(hasSetTextAction())
        field.performTextReplacement("sparrows")
        field.performImeAction()
        ui.runOnIdle {
            assertEquals(listOf("sparrows" to SearchFilters(video = true)), searches)
            assertTrue(removals.isEmpty())
        }
    }

    private fun showHistory(rtl: Boolean) {
        val entry = query to filters
        val terms = listOf(entry, "Warblers" to SearchFilters(), "" to SearchFilters(video = true))
        ui.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                CatbirdTheme(darkTheme = rtl, dynamicColor = false) {
                    Surface {
                        SearchHistoryList(
                            saved = emptyList(),
                            terms = terms,
                            profiles = emptyList(),
                            onSavedClick = {},
                            onSavedRemove = {},
                            onTermClick = { searches.add(it) },
                            onTermRemove = { removals.add(it) },
                            onProfileClick = {},
                            onProfileRemove = {},
                        )
                    }
                }
            }
        }
    }

    private fun checkHistory(rtl: Boolean) {
        showHistory(rtl)
        val entry = query to filters
        val mode = if (rtl) "rtl" else "ltr"
        val label = "$query, " + ui.activity.resources.getQuantityString(R.plurals.recent_search_filters, 2, 2)
        val edit = ui.onNodeWithContentDescription(ui.activity.getString(R.string.recent_search_edit, label))
        val remove = ui.onNodeWithContentDescription(ui.activity.getString(R.string.recent_search_remove, label))
        val run = ui.onNodeWithText(query)
        listOf(run, edit, remove).forEach { it.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp) }
        captureExpressiveScreen("recent-$mode", ui.onRoot())
        edit.performTouchInput { click() }
        val field = ui.onNode(hasSetTextAction())
        field.assertIsFocused().assertTextContains(query)
        val cancel = ui.onNodeWithText(ui.activity.getString(android.R.string.cancel))
        val searchTitle = ui.activity.getString(R.string.nav_search)
        val submit =
            ui.onNode(
                hasAnyAncestor(isDialog()) and hasText(searchTitle) and hasClickAction() and !hasSetTextAction(),
            )
        captureExpressiveScreen("editor-$mode", ui.onNode(isDialog()))
        field.performTextReplacement("draft")
        cancel
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performTouchInput { click() }
        ui.runOnIdle {
            assertTrue(searches.isEmpty())
            assertTrue(removals.isEmpty())
        }
        edit.performTouchInput { click() }
        field.assertTextContains(query).performTextReplacement("finches")
        if (rtl) {
            field.performImeAction()
        } else {
            submit
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .performTouchInput { click() }
        }
        ui.runOnIdle {
            assertEquals(listOf("finches" to filters), searches)
            assertTrue(removals.isEmpty())
        }
        run.performTouchInput { click() }
        remove.performTouchInput { click() }
        ui.runOnIdle {
            assertEquals(listOf("finches" to filters, entry), searches)
            assertEquals(listOf(entry), removals)
        }
    }
}
