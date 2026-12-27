package blue.catbird

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.material3.TextField
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.feature.composer.ComposerFooter
import blue.catbird.feature.composer.ComposerTopBar
import blue.catbird.feature.composer.DraftSaveStatus
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ComposerTopBarLayoutTest {
    @get:Rule val ui = createComposeRule()

    private var status by mutableStateOf<DraftSaveStatus>(DraftSaveStatus.Idle)
    private var posting by mutableStateOf(false)
    private var keyboardVisible = false
    private var retries = 0

    @Test
    fun ordinaryPhone() = exercise(400, "New Post", "Post")

    @Test
    fun enlargedPhone() = exercise(320, "New Post", "Post")

    @Test
    fun enlargedThread() = exercise(320, "Thread", "Post All")

    @Test
    fun enlargedRtl() = exercise(320, "منشور جديد", "نشر", LayoutDirection.Rtl)

    private fun exercise(
        width: Int,
        title: String,
        action: String,
        direction: LayoutDirection = LayoutDirection.Ltr,
    ) {
        val compact = width == 320
        val name = "header-$width-$direction-" + if (action == "Post All") "thread" else "post"
        showComposer(width, title, action, direction)
        val screen = ui.onNodeWithTag("screen")
        captureExpressiveScreen("$name-idle", screen)
        checkBar(title, action)
        val editor = ui.onNodeWithTag("editor")
        if (compact && InstrumentationRegistry.getArguments().getString("headerIme") == "true") {
            editor.performClick()
            ui.waitUntil(40000) { keyboardVisible }
            ui.waitForIdle()
        }
        val drafts = ui.onNodeWithContentDescription("Drafts")
        val original = drafts.fetchSemanticsNode().touchBoundsInRoot
        for ((state, label) in listOf(DraftSaveStatus.Saving to "Saving...", DraftSaveStatus.Saved to "Saved")) {
            ui.runOnIdle { status = state }
            checkBar(title, action)
            checkText(label)
            assertEquals(original, drafts.fetchSemanticsNode().touchBoundsInRoot)
        }
        captureExpressiveScreen("$name-saved", screen)
        ui.runOnIdle { status = DraftSaveStatus.Error("Retryable") }
        checkBar(title, action, retry = true)
        editor.assertHeightIsAtLeast(96.dp)
        captureExpressiveScreen("$name-retry", screen)
        ui.onNodeWithText("Retry save").performTouchInput { click() }
        ui.runOnIdle {
            assertEquals(1, retries)
            status = DraftSaveStatus.Error("Full", isLimitReached = true)
            posting = true
        }
        ui.onNodeWithText("Retry save").assertDoesNotExist()
        ui.onNodeWithContentDescription("Posting...").assertIsDisplayed()
        ui.onNode(hasClickAction() and hasAnyDescendant(hasContentDescription("Posting..."))).assertIsNotEnabled()
        checkText(title)
        captureExpressiveScreen("$name-posting", screen)
    }

    private fun showComposer(
        width: Int,
        title: String,
        action: String,
        direction: LayoutDirection,
    ) {
        ui.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, if (width == 320) 2f else 1f),
                LocalLayoutDirection provides direction,
            ) {
                keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
                CatbirdTheme(dynamicColor = false, darkTheme = direction == LayoutDirection.Rtl) {
                    Surface(Modifier.width(width.dp).fillMaxHeight().testTag("screen")) {
                        Column(Modifier.systemBarsPadding().imePadding()) {
                            ComposerTopBar(
                                title = title,
                                postLabel = if (posting) "Posting..." else action,
                                canPost = true,
                                isPosting = posting,
                                onClose = {},
                                onDrafts = {},
                                onPost = {},
                                draftSaveStatus = status,
                                onRetrySaveDraft = { retries++ },
                            )
                            TextField("A new post", {}, Modifier.fillMaxWidth().weight(1f).testTag("editor"))
                            Footer()
                        }
                    }
                }
            }
        }
    }

    private fun checkBar(
        title: String,
        action: String,
        retry: Boolean = false,
    ) {
        checkText(title)
        checkText(action)
        val controls =
            mutableListOf(
                ui.onNodeWithContentDescription("Close"),
                ui.onNodeWithContentDescription("Drafts"),
                ui.onNodeWithText(action),
            )
        if (retry) {
            checkText("Retry save")
            controls.add(ui.onNodeWithText("Retry save"))
        }
        val screen = ui.onNodeWithTag("screen").fetchSemanticsNode().boundsInRoot
        for ((index, control) in controls.withIndex()) {
            control.assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            val a = control.fetchSemanticsNode().touchBoundsInRoot
            assertTrue("$a outside $screen", a.left >= screen.left && a.right <= screen.right)
            for (other in controls.take(index)) {
                val b = other.fetchSemanticsNode().touchBoundsInRoot
                val gap = maxOf(a.left - b.right, b.left - a.right, a.top - b.bottom, b.top - a.bottom)
                assertTrue("$a versus $b", gap >= with(ui.density) { 8.dp.roundToPx() })
            }
        }
    }

    @androidx.compose.runtime.Composable
    private fun Footer() {
        ComposerFooter(
            activePost = ComposerPostDraft(text = "A new post"),
            threadState = ComposerThreadState(languages = listOf("en")),
            requireAltText = false,
            suggestedLanguage = null,
            onAddPost = {},
            onOpenPhotos = {},
            onOpenVideo = {},
            onOpenGif = {},
            onOpenInteractionSettings = {},
            onOpenLanguages = {},
            onOpenLabels = {},
            onAcceptLanguage = {},
            onDismissLanguage = {},
            isLandscape = false,
            onOpenBluemoji = {},
            modifier = Modifier.testTag("footer"),
        )
    }

    private fun checkText(text: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        val node = ui.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        // Check the complete visible line and its placed bounds. Fractional font metrics
        // can overhang the rounded text size even when every glyph fits on screen.
        assertEquals(text, 1, layout.lineCount)
        assertEquals(text.length, layout.getLineEnd(0, visibleEnd = true))
        assertFalse(text, layout.isLineEllipsized(0))
        assertTrue(text, layout.getLineBottom(0) <= layout.size.height + 1f)
        val placed = node.fetchSemanticsNode()
        assertEquals(text, placed.size.width.toFloat(), placed.boundsInRoot.width, 1f)
        assertEquals(text, placed.size.height.toFloat(), placed.boundsInRoot.height, 1f)
    }
}
