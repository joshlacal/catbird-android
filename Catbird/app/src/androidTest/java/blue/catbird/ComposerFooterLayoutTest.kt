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
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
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
import blue.catbird.feature.composer.LanguageSuggester
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Locale

class ComposerFooterLayoutTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun ordinaryPhone() = exercise(400, LayoutDirection.Ltr)

    @Test
    fun largeText() = exercise(320, LayoutDirection.Ltr)

    @Test
    fun largeTextRtl() = exercise(320, LayoutDirection.Rtl)

    private val events = mutableListOf<String>()
    private var languages by mutableStateOf(listOf("en"))
    private var prompt by mutableStateOf(false)
    private var keyboardVisible = false

    private fun exercise(
        width: Int,
        direction: LayoutDirection,
    ) {
        val compact = width == 320
        val name = "footer-$width-$direction"
        ui.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, if (compact) 2f else 1f),
                LocalLayoutDirection provides direction,
            ) {
                keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
                CatbirdTheme(darkTheme = direction == LayoutDirection.Rtl) {
                    Surface(Modifier.width(width.dp).fillMaxHeight().testTag("screen")) {
                        Column(Modifier.systemBarsPadding().imePadding()) {
                            TextField("A new post", {}, Modifier.fillMaxWidth().weight(1f).testTag("editor"))
                            Footer()
                        }
                    }
                }
            }
        }
        if (compact && InstrumentationRegistry.getArguments().getString("footerIme") == "true") {
            ui.onNodeWithTag("editor").performClick()
            ui.waitUntil(15000) { keyboardVisible }
            ui.waitForIdle()
        }
        captureExpressiveScreen(name, ui.onNodeWithTag("screen"))
        checkSettings(if (compact) "Anyone" else "Anybody can reply", "EN")
        val initial = ui.onNodeWithTag("footer").getUnclippedBoundsInRoot()
        // The Add button below scales with font size. Measure only the settings row.
        val language = ui.onNodeWithContentDescription("Languages").getUnclippedBoundsInRoot()
        assertTrue("$language within $initial", language.bottom - initial.top <= 51.dp)
        ui.runOnIdle {
            languages = listOf("en", "ja", "es")
            prompt = true
        }
        captureExpressiveScreen("$name-prompt", ui.onNodeWithTag("screen"))
        checkSettings(if (compact) "Limited" else "Replies limited", if (compact) "EN +2" else "EN · JA · ES")
        checkPrompt()
        ui.runOnIdle {
            languages = emptyList()
            prompt = false
        }
        captureExpressiveScreen("$name-none", ui.onNodeWithTag("screen"))
        checkSettings(if (compact) "Anyone" else "Anybody can reply", if (compact) "None" else "No language tags")
    }

    @androidx.compose.runtime.Composable
    private fun Footer() {
        ComposerFooter(
            activePost = ComposerPostDraft(text = "A new post"),
            threadState = ComposerThreadState(languages = languages, quotesDisabled = languages.size == 3),
            requireAltText = false,
            suggestedLanguage = if (prompt) LanguageSuggester.Suggestion("pt", 0.99f) else null,
            onAddPost = {},
            onOpenPhotos = {},
            onOpenVideo = {},
            onOpenGif = {},
            onOpenInteractionSettings = { events.add("reply") },
            onOpenLanguages = { events.add("language") },
            onOpenLabels = {},
            onAcceptLanguage = { events.add(it) },
            onDismissLanguage = { events.add("dismiss") },
            isLandscape = false,
            onOpenBluemoji = {},
            modifier = Modifier.testTag("footer"),
        )
    }

    private fun checkSettings(
        reply: String,
        language: String,
    ) {
        val a = ui.onNodeWithContentDescription("Interaction settings")
        val b = ui.onNodeWithContentDescription("Languages")
        checkPair(a, b)
        checkText(reply)
        checkText(language)
        val names = languages.joinToString { Locale.forLanguageTag(it).displayName }.ifEmpty { "No language tags" }
        assertEquals(names, b.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        a.performTouchInput { click() }
        b.performTouchInput { click() }
        ui.runOnIdle { assertEquals(listOf("reply", "language"), events.takeLast(2)) }
    }

    private fun checkPrompt() {
        val yes = ui.onNodeWithText("Use Portuguese")
        val dismiss = ui.onNodeWithContentDescription("Dismiss language suggestion")
        checkPair(yes, dismiss)
        checkText("Use Portuguese")
        ui.onNodeWithTag("editor").assertHeightIsAtLeast(96.dp)
        dismiss.performTouchInput { click() }
        yes.performTouchInput { click() }
        ui.runOnIdle { assertEquals(listOf("dismiss", "pt"), events.takeLast(2)) }
    }

    private fun checkPair(
        first: SemanticsNodeInteraction,
        second: SemanticsNodeInteraction,
    ) {
        for (item in listOf(first, second)) {
            item.assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            val bounds = item.fetchSemanticsNode().touchBoundsInRoot
            val screen = ui.onNodeWithTag("screen").fetchSemanticsNode().boundsInRoot
            assertTrue("$bounds outside $screen", bounds.left >= screen.left && bounds.right <= screen.right)
        }
        val a = first.fetchSemanticsNode().touchBoundsInRoot
        val b = second.fetchSemanticsNode().touchBoundsInRoot
        val gap = maxOf(a.left - b.right, b.left - a.right)
        assertTrue("$a versus $b", gap >= with(ui.density) { 8.dp.roundToPx() })
    }

    private fun checkText(text: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        ui
            .onNodeWithText(text, useUnmergedTree = true)
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        // Paragraph bounds can differ from integer layout bounds by a fraction of a pixel.
        val last = layout.lineCount - 1
        assertEquals(text.length, layout.getLineEnd(last, visibleEnd = true))
        assertTrue(text, layout.getLineBottom(last) <= layout.size.height + 1f)
        for (line in 0..last) {
            assertFalse(text, layout.isLineEllipsized(line))
            assertTrue(text, layout.getLineLeft(line) >= -1f)
            assertTrue(text, layout.getLineRight(line) <= layout.size.width + 1f)
        }
    }
}
