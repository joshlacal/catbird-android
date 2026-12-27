package blue.catbird

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.domain.model.NotificationFilter
import blue.catbird.domain.model.ProfileView
import blue.catbird.feature.notifications.NotificationsContent
import blue.catbird.feature.notifications.NotificationsUiState
import blue.catbird.feature.profile.ProfileTab
import blue.catbird.feature.search.PeopleResultsList
import blue.catbird.feature.search.SearchResultTabs
import blue.catbird.feature.search.SearchTab
import blue.catbird.feature.search.TabPage
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.components.SectionTabs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SectionTabsLayoutTest {
    @get:Rule val ui = createComposeRule()

    private val screen get() = ui.onNodeWithTag("sections")
    private val row get() = ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange))
    private lateinit var inputMode: InputModeManager

    @Test
    fun search() = search(LayoutDirection.Ltr)

    @Test
    fun searchRtl() = search(LayoutDirection.Rtl)

    @Test
    fun notifications() = notifications(LayoutDirection.Ltr)

    @Test
    fun notificationsRtl() = notifications(LayoutDirection.Rtl)

    @Composable
    private fun Phone(
        direction: LayoutDirection,
        compact: Boolean = true,
        content: @Composable () -> Unit,
    ) {
        inputMode = LocalInputModeManager.current
        CompositionLocalProvider(
            LocalDensity provides Density(LocalDensity.current.density, if (compact) 2f else 1f),
            LocalLayoutDirection provides direction,
        ) {
            CatbirdTheme(dynamicColor = false, darkTheme = direction == LayoutDirection.Rtl) {
                Surface(Modifier.width(if (compact) 320.dp else 400.dp).fillMaxHeight().testTag("sections")) {
                    content()
                }
            }
        }
    }

    private fun search(direction: LayoutDirection) {
        var opened: String? = null
        val profile = ProfileView("did:example:park", "park.test", "Park Bird Club", null, "City walks")
        ui.setContent {
            Phone(direction) {
                var selected by remember { mutableStateOf(SearchTab.TOP) }
                Column {
                    SearchResultTabs(SearchTab.entries, selected, onSelect = { selected = it })
                    if (selected == SearchTab.PEOPLE) {
                        PeopleResultsList(
                            page = TabPage(items = listOf(profile), isFetched = true),
                            query = "park",
                            onAuthorClick = { opened = it },
                            onLoadMore = {},
                            onRefresh = {},
                            isRefreshing = false,
                        )
                    }
                }
            }
        }
        // The trailing edge of People initially extends past the viewport.
        ui.onNodeWithText("People").performClick()
        assertSelected("People")
        checkGap("Latest", "People")
        captureExpressiveScreen("search-$direction", screen)
        ui.onNodeWithText("Park Bird Club").performClick()
        ui.runOnIdle {
            assertEquals(profile.did, opened)
            inputMode.requestInputMode(InputMode.Keyboard)
        }
        ui
            .onNodeWithText("Latest")
            .requestFocus()
            .assertIsFocused()
            .performKeyInput { pressKey(Key.Enter) }
        assertSelected("Latest")
    }

    private fun notifications(direction: LayoutDirection) {
        var reselected = 0
        ui.setContent {
            Phone(direction) {
                var filter by remember { mutableStateOf(NotificationFilter.ALL) }
                var priority by remember { mutableStateOf(false) }
                NotificationsContent(
                    uiState =
                        NotificationsUiState(
                            filter = filter,
                            isLoading = false,
                            isPriorityOnly = priority,
                            hasUnread = filter == NotificationFilter.MENTIONS,
                        ),
                    onScrolledDown = {},
                    onLoadMore = {},
                    onTogglePriority = { priority = !priority },
                    onSelectTab = { filter = it },
                    onLoadLatest = { reselected++ },
                    onRefresh = {},
                    onSettingsClick = {},
                    onComposeClick = {},
                    renderItem = {},
                )
            }
        }
        ui.onNodeWithText("Mentions").performTouchInput { click() }
        assertSelected("Mentions")
        checkGap("All", "Mentions")
        ui.onNodeWithText("All").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Unread"))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        ui.onNodeWithText(context.getString(R.string.notifications_empty_mentions)).assertIsDisplayed()
        captureExpressiveScreen("mentions-$direction", screen)
        ui.onNodeWithText("Mentions").performClick()
        ui.onNodeWithContentDescription("Filter by followed users only").performClick()
        row.performScrollToIndex(2)
        ui.onNodeWithText("Following only").assertIsDisplayed().performClick()
        assertSelected("Mentions")
        ui.runOnIdle { assertEquals(1, reselected) }
    }

    @Test
    fun selectionSurvivesResizeAndLongerLabelsWithoutBlockingManualScroll() {
        var compact by mutableStateOf(false)
        var selected by mutableStateOf(ProfileTab.POSTS)
        var media by mutableStateOf("Media")
        ui.setContent {
            Phone(LayoutDirection.Rtl, compact) {
                SectionTabs(
                    tabs = ProfileTab.entries,
                    selected = selected,
                    label = { if (it == ProfileTab.MEDIA) media else it.label },
                    onSelect = { selected = it },
                )
            }
        }
        ui.onNodeWithText("Media").performClick()
        ui.runOnIdle { compact = true }
        assertSelected("Media")
        ui.runOnIdle { media = "Photos, videos and other shared media" }
        assertSelected(media)
        row.performScrollToIndex(0)
        ui.onNodeWithText("Labels").assertIsDisplayed()
        ui.runOnIdle { selected = ProfileTab.STARTER_PACKS }
        assertSelected("Starter Packs")
    }

    private fun assertSelected(label: String) {
        val node = ui.onNodeWithText(label)
        node.assertIsSelected().assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
        node.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val bounds = node.fetchSemanticsNode().touchBoundsInRoot
        val viewport = screen.fetchSemanticsNode().boundsInRoot
        val inset = with(ui.density) { 16.dp.roundToPx() } - 1
        assertTrue("$label $bounds within $viewport", bounds.left >= viewport.left + inset && bounds.right <= viewport.right - inset)
        val results = mutableListOf<TextLayoutResult>()
        ui
            .onNodeWithText(label, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        val text = results.single()
        assertEquals(label.length, text.getLineEnd(text.lineCount - 1, visibleEnd = true))
        for (line in 0 until text.lineCount) {
            assertFalse(label, text.isLineEllipsized(line))
            assertTrue(label, text.getLineRight(line) <= text.size.width + 1f)
            assertTrue(label, text.getLineLeft(line) >= -1f)
        }
    }

    private fun checkGap(
        a: String,
        b: String,
    ) {
        fun item(text: String) = ui.onNodeWithText(text).fetchSemanticsNode().touchBoundsInRoot
        val first = item(a)
        val second = item(b)
        assertTrue("$first $second", maxOf(first.left - second.right, second.left - first.right) >= with(ui.density) { 8.dp.roundToPx() })
    }
}
