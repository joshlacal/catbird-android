package blue.catbird

import android.content.res.Configuration
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.feature.notifications.NotificationsContent
import blue.catbird.feature.notifications.NotificationsUiState
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.components.CatbirdEmptyState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Locale

class NotificationEmptyStateTest {
    @get:Rule val ui = createComposeRule()

    private var state by mutableStateOf(NotificationsUiState(isLoading = false))
    private var loads = 0
    private val screen get() = ui.onNodeWithTag("notifications")

    @Test
    fun english() = exercise("en", LayoutDirection.Ltr)

    @Test
    fun englishRtl() = exercise("en", LayoutDirection.Rtl)

    @Test
    fun arabicLocaleUsesEnglishFallback() = exercise("ar-SA", LayoutDirection.Rtl)

    @Test
    fun spanish() = exercise("es", LayoutDirection.Ltr)

    @Test
    fun japanese() = exercise("ja", LayoutDirection.Ltr)

    @Test
    fun arabicParagraphsKeepTheirOwnDirection() {
        val title = "لا توجد إشارات"
        val message = "ستظهر الردود والإشارات هنا."
        val action = "تحميل الإشعارات السابقة"
        ui.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, 2f),
                LocalLayoutDirection provides LayoutDirection.Rtl,
            ) {
                CatbirdTheme(dynamicColor = false, darkTheme = true) {
                    Surface(Modifier.width(320.dp).fillMaxHeight().testTag("notifications")) {
                        CatbirdEmptyState(
                            title = title,
                            message = message,
                            actionLabel = action,
                            onAction = {},
                            textDirection = TextDirection.Content,
                        )
                    }
                }
            }
        }
        for (text in listOf(title, message, action)) checkText(text, ResolvedTextDirection.Rtl)
        captureExpressiveScreen("empty-arabic-text", screen)
    }

    private fun exercise(
        language: String,
        direction: LayoutDirection,
    ) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val config = Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }
        val resources = context.createConfigurationContext(config).resources
        val name = "empty-$language-$direction"
        ui.setContent {
            CompositionLocalProvider(
                LocalResources provides resources,
                LocalDensity provides Density(LocalDensity.current.density, 2f),
                LocalLayoutDirection provides direction,
            ) {
                CatbirdTheme(dynamicColor = false, darkTheme = direction == LayoutDirection.Rtl) {
                    Surface(Modifier.width(320.dp).fillMaxHeight().testTag("notifications")) {
                        NotificationsContent(
                            uiState = state,
                            onScrolledDown = {},
                            onLoadMore = { loads++ },
                            onTogglePriority = { state = state.copy(isPriorityOnly = !state.isPriorityOnly) },
                            onSelectTab = { state = state.copy(filter = it) },
                            onLoadLatest = {},
                            onRefresh = {},
                            onSettingsClick = {},
                            onComposeClick = {},
                            renderItem = {},
                        )
                    }
                }
            }
        }
        val all = resources.getString(R.string.notifications_empty_all)
        val mentions = resources.getString(R.string.notifications_empty_mentions)
        if (language == "ar-SA") assertEquals("No mentions", mentions)
        checkHeader()
        val heading = checkText(all)
        if (language == "en") assertEquals(1, heading.lineCount)
        checkText(resources.getString(R.string.notifications_empty_all_hint))
        captureExpressiveScreen("$name-all", screen)
        ui.onNodeWithText("Mentions").performClick()
        ui.onNodeWithText(all).assertDoesNotExist()
        checkText(mentions)
        checkText(resources.getString(R.string.notifications_empty_mentions_hint))
        captureExpressiveScreen("$name-mentions", screen)
        ui.onNodeWithContentDescription("Filter by followed users only").performClick()
        checkText(resources.getString(R.string.notifications_empty_following))
        ui
            .onNodeWithText("Following only")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        ui.runOnIdle { state = state.copy(hasMore = true) }
        checkOlder(resources.getString(R.string.notifications_empty_older), name)
        checkText(resources.getString(R.string.notifications_empty_loading))
    }

    private fun checkHeader() {
        val filter = ui.onNodeWithContentDescription("Filter by followed users only")
        val settings = ui.onNodeWithContentDescription("Notification settings")
        for (node in listOf(filter, settings)) {
            node.assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        }
        val a = filter.fetchSemanticsNode().touchBoundsInRoot
        val b = settings.fetchSemanticsNode().touchBoundsInRoot
        assertTrue("$a versus $b", maxOf(a.left - b.right, b.left - a.right) >= with(ui.density) { 8.dp.roundToPx() })
    }

    private fun checkOlder(
        label: String,
        name: String,
    ) {
        val button = ui.onNodeWithText(label).performScrollTo().assertIsDisplayed()
        button.assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        checkText(label)
        val a = button.fetchSemanticsNode().touchBoundsInRoot
        val b = ui.onNodeWithContentDescription("Compose").fetchSemanticsNode().touchBoundsInRoot
        val gap = maxOf(a.left - b.right, b.left - a.right, a.top - b.bottom, b.top - a.bottom)
        assertTrue("$a versus $b", gap >= with(ui.density) { 8.dp.roundToPx() })
        captureExpressiveScreen("$name-older", screen)
        // The list also requests pages as it approaches its end. Count this tap separately.
        val before = ui.runOnIdle { loads }
        button.performTouchInput { click() }
        ui.runOnIdle {
            assertEquals(before + 1, loads)
            state = state.copy(isLoadingMore = true)
        }
        button.assertDoesNotExist()
    }

    private fun checkText(
        text: String,
        direction: ResolvedTextDirection = ResolvedTextDirection.Ltr,
    ): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        val node = ui.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        assertEquals(text, direction, layout.getParagraphDirection(0))
        assertEquals(text.length, layout.getLineEnd(layout.lineCount - 1, visibleEnd = true))
        for (line in 0 until layout.lineCount) assertFalse(text, layout.isLineEllipsized(line))
        return layout
    }
}
