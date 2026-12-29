package blue.catbird.feature.settings

import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import blue.catbird.data.settings.AccentChoice
import blue.catbird.data.settings.AppFontFamily
import blue.catbird.data.settings.DarkThemeStyle
import blue.catbird.data.settings.TextSize
import blue.catbird.data.settings.ThemeMode
import blue.catbird.data.settings.UiPreferences
import blue.catbird.theme.CatbirdEditorialTypography
import blue.catbird.theme.CatbirdTheme
import blue.catbird.theme.DarkThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(
    application = android.app.Application::class,
    sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE],
    qualifiers = "w390dp-h844dp-xxhdpi",
)
class AppearanceSettingsScreenTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val hasRadioRole = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)

    @Test
    fun `resolveDarkTheme matches CatbirdTheme light dark and system rules`() {
        assertTrue(resolveDarkTheme(ThemeMode.DARK, isSystemInDarkTheme = false))
        assertTrue(resolveDarkTheme(ThemeMode.DARK, isSystemInDarkTheme = true))
        assertFalse(resolveDarkTheme(ThemeMode.LIGHT, isSystemInDarkTheme = true))
        assertFalse(resolveDarkTheme(ThemeMode.LIGHT, isSystemInDarkTheme = false))
        assertTrue(resolveDarkTheme(ThemeMode.SYSTEM, isSystemInDarkTheme = true))
        assertFalse(resolveDarkTheme(ThemeMode.SYSTEM, isSystemInDarkTheme = false))
    }

    @Test
    fun `formatTextScaleFactor formats all four TextSize steps`() {
        assertEquals("0.85x", formatTextScaleFactor(TextSize.SMALL))
        assertEquals("1.0x", formatTextScaleFactor(TextSize.DEFAULT))
        assertEquals("1.15x", formatTextScaleFactor(TextSize.LARGE))
        assertEquals("1.3x", formatTextScaleFactor(TextSize.EXTRA_LARGE))
    }

    @Test
    fun `compact phone viewport pins live specimen while controls scroll`() {
        composeRule.setContent {
            CatbirdTheme(
                darkTheme = true,
                darkThemeMode = DarkThemeMode.Dim,
                uiPreferences = UiPreferences(),
            ) {
                AppearanceSettingsContent(
                    uiState =
                        AppearanceSettingsUiState(
                            themeMode = ThemeMode.DARK,
                            darkThemeStyle = DarkThemeStyle.DIM,
                            fontFamily = AppFontFamily.THEME,
                            accentColor = AccentChoice.Brand("catbird"),
                            textSize = TextSize.DEFAULT,
                        ),
                    onBack = {},
                    onThemeModeChange = {},
                    onDarkThemeStyleChange = {},
                    onFontFamilyChange = {},
                    onAccentColorChange = {},
                    onTextSizeChange = {},
                )
            }
        }

        val specimenBefore = composeRule.onNodeWithTag(APPEARANCE_SPECIMEN_TAG).assertIsDisplayed().getUnclippedBoundsInRoot()
        composeRule.onNodeWithTag(APPEARANCE_SPECIMEN_HEADLINE_TAG).assertTextEquals("Morning in the feed")
        composeRule.onNodeWithTag(APPEARANCE_SPECIMEN_FOLLOW_TAG).assertIsDisplayed()
        composeRule.onNodeWithTag(APPEARANCE_SPECIMEN_FEED_STYLE_TAG).assertIsDisplayed()

        composeRule
            .onNodeWithTag(APPEARANCE_CONTROLS_TAG)
            .performScrollToNode(hasTestTag(APPEARANCE_TEXT_SIZE_SLIDER_TAG))

        val specimenAfter = composeRule.onNodeWithTag(APPEARANCE_SPECIMEN_TAG).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals(specimenBefore.top, specimenAfter.top)
        composeRule.onNodeWithTag(APPEARANCE_TEXT_SIZE_SLIDER_TAG).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w840dp-h844dp-xxhdpi")
    fun `expanded width renders live specimen and controls side by side`() {
        composeRule.setContent {
            CatbirdTheme(
                darkTheme = true,
                darkThemeMode = DarkThemeMode.Dim,
                uiPreferences = UiPreferences(),
            ) {
                Box(modifier = Modifier.size(width = 840.dp, height = 844.dp)) {
                    AppearanceSettingsContent(
                        uiState =
                            AppearanceSettingsUiState(
                                themeMode = ThemeMode.DARK,
                                darkThemeStyle = DarkThemeStyle.DIM,
                                fontFamily = AppFontFamily.THEME,
                            ),
                        onBack = {},
                        onThemeModeChange = {},
                        onDarkThemeStyleChange = {},
                        onFontFamilyChange = {},
                        onAccentColorChange = {},
                        onTextSizeChange = {},
                    )
                }
            }
        }

        val specimenBounds = composeRule.onNodeWithTag(APPEARANCE_SPECIMEN_TAG).assertIsDisplayed().getUnclippedBoundsInRoot()
        val controlsBounds = composeRule.onNodeWithTag(APPEARANCE_CONTROLS_TAG).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(
            "Expected side-by-side layout on 840dp width (specimen right=${specimenBounds.right}, controls left=${controlsBounds.left})",
            specimenBounds.right <= controlsBounds.left,
        )
    }

    @Test
    fun `segmented controls enforce 48dp targets 8dp gutters and hide dark style in light mode`() {
        composeRule.setContent {
            var state by remember {
                mutableStateOf(
                    AppearanceSettingsUiState(
                        themeMode = ThemeMode.DARK,
                        darkThemeStyle = DarkThemeStyle.DIM,
                        fontFamily = AppFontFamily.SYSTEM,
                    ),
                )
            }
            CatbirdTheme(
                darkTheme = state.themeMode != ThemeMode.LIGHT,
                darkThemeMode = DarkThemeMode.Dim,
                uiPreferences = UiPreferences(),
            ) {
                AppearanceSettingsContent(
                    uiState = state,
                    onBack = {},
                    onThemeModeChange = { state = state.copy(themeMode = it) },
                    onDarkThemeStyleChange = { state = state.copy(darkThemeStyle = it) },
                    onFontFamilyChange = { state = state.copy(fontFamily = it) },
                    onAccentColorChange = { state = state.copy(accentColor = it) },
                    onTextSizeChange = { state = state.copy(textSize = it) },
                )
            }
        }

        val systemBtn = composeRule.onNodeWithTag("color_mode_0").assert(hasRadioRole).assertHeightIsAtLeast(48.dp)
        val lightBtn = composeRule.onNodeWithTag("color_mode_1").assert(hasRadioRole).assertHeightIsAtLeast(48.dp)
        val darkBtn = composeRule.onNodeWithTag("color_mode_2").assert(hasRadioRole).assertHeightIsAtLeast(48.dp)

        val gap01 = lightBtn.getUnclippedBoundsInRoot().left - systemBtn.getUnclippedBoundsInRoot().right
        val gap12 = darkBtn.getUnclippedBoundsInRoot().left - lightBtn.getUnclippedBoundsInRoot().right
        assertTrue("Expected >= 8dp gap between System and Light segments, was $gap01", gap01 >= 7.5.dp)
        assertTrue("Expected >= 8dp gap between Light and Dark segments, was $gap12", gap12 >= 7.5.dp)

        composeRule.onNodeWithText("Dark Theme Style").assertIsDisplayed()
        lightBtn.performClick()
        composeRule.onNodeWithText("Dark Theme Style").assertDoesNotExist()
        darkBtn.performClick()
        composeRule.onNodeWithText("Dark Theme Style").assertIsDisplayed()
    }

    @Test
    fun `toggling System and Brand updates live specimen headline typography without scrolling`() {
        composeRule.setContent {
            var state by remember {
                mutableStateOf(
                    AppearanceSettingsUiState(
                        themeMode = ThemeMode.DARK,
                        fontFamily = AppFontFamily.SYSTEM,
                    ),
                )
            }
            CatbirdTheme(
                darkTheme = true,
                useEditorialTypography = state.fontFamily == AppFontFamily.THEME,
                uiPreferences = UiPreferences(fontFamily = state.fontFamily),
            ) {
                AppearanceSettingsContent(
                    uiState = state,
                    onBack = {},
                    onThemeModeChange = { state = state.copy(themeMode = it) },
                    onDarkThemeStyleChange = { state = state.copy(darkThemeStyle = it) },
                    onFontFamilyChange = { state = state.copy(fontFamily = it) },
                    onAccentColorChange = { state = state.copy(accentColor = it) },
                    onTextSizeChange = { state = state.copy(textSize = it) },
                )
            }
        }

        assertEquals(FontFamily.Default, headlineFontFamily())

        composeRule.onNodeWithTag("typography_1").performClick()
        composeRule.waitForIdle()

        assertEquals(CatbirdEditorialTypography.displaySmall.fontFamily, headlineFontFamily())
    }

    @Test
    fun `live specimen Follow button and Feed Style chip respond to taps`() {
        val haptics = mutableListOf<HapticFeedbackType>()
        val recordingHaptic =
            object : HapticFeedback {
                override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                    haptics += hapticFeedbackType
                }
            }

        composeRule.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides recordingHaptic) {
                CatbirdTheme(
                    darkTheme = true,
                    darkThemeMode = DarkThemeMode.Dim,
                    uiPreferences = UiPreferences(hapticsDisabled = false),
                ) {
                    AppearanceSettingsContent(
                        uiState = AppearanceSettingsUiState(themeMode = ThemeMode.DARK),
                        onBack = {},
                        onThemeModeChange = {},
                        onDarkThemeStyleChange = {},
                        onFontFamilyChange = {},
                        onAccentColorChange = {},
                        onTextSizeChange = {},
                    )
                }
            }
        }

        val followNode = composeRule.onNodeWithTag(APPEARANCE_SPECIMEN_FOLLOW_TAG)
        followNode.assertTextEquals("Follow").assertHeightIsAtLeast(48.dp).performClick()
        followNode.assertTextEquals("Following")

        val feedStyleNode = composeRule.onNodeWithTag(APPEARANCE_SPECIMEN_FEED_STYLE_TAG)
        feedStyleNode.assertHeightIsAtLeast(48.dp).performClick()

        val gap = feedStyleNode.getUnclippedBoundsInRoot().left - followNode.getUnclippedBoundsInRoot().right
        assertTrue("Expected >= 8dp gap between Follow and Feed Style, was $gap", gap >= 8.dp)
        assertEquals(2, haptics.size)
    }

    @Test
    fun `text size slider steps through all four sizes and respects hapticsDisabled`() {
        val haptics = mutableListOf<HapticFeedbackType>()
        val recordingHaptic =
            object : HapticFeedback {
                override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                    haptics += hapticFeedbackType
                }
            }
        var hapticsDisabled by mutableStateOf(false)

        composeRule.setContent {
            var state by remember { mutableStateOf(AppearanceSettingsUiState(textSize = TextSize.DEFAULT)) }
            CompositionLocalProvider(LocalHapticFeedback provides recordingHaptic) {
                CatbirdTheme(
                    darkTheme = true,
                    uiPreferences = UiPreferences(hapticsDisabled = hapticsDisabled),
                ) {
                    AppearanceSettingsContent(
                        uiState = state,
                        onBack = {},
                        onThemeModeChange = {},
                        onDarkThemeStyleChange = {},
                        onFontFamilyChange = {},
                        onAccentColorChange = {},
                        onTextSizeChange = { state = state.copy(textSize = it) },
                    )
                }
            }
        }

        composeRule
            .onNodeWithTag(APPEARANCE_CONTROLS_TAG)
            .performScrollToNode(hasTestTag(APPEARANCE_TEXT_SIZE_SLIDER_TAG))

        composeRule.onNodeWithTag(APPEARANCE_TEXT_SIZE_VALUE_TAG).assertTextEquals("1.0x")

        composeRule
            .onNodeWithTag(APPEARANCE_TEXT_SIZE_SLIDER_TAG)
            .performSemanticsAction(SemanticsActions.SetProgress) { it(2f) }
        composeRule.onNodeWithTag(APPEARANCE_TEXT_SIZE_VALUE_TAG).assertTextEquals("1.15x")
        composeRule.onNodeWithText("Large").assertIsDisplayed()
        assertEquals(1, haptics.size)

        hapticsDisabled = true
        composeRule.waitForIdle()

        composeRule
            .onNodeWithTag(APPEARANCE_TEXT_SIZE_SLIDER_TAG)
            .performSemanticsAction(SemanticsActions.SetProgress) { it(3f) }
        composeRule.onNodeWithTag(APPEARANCE_TEXT_SIZE_VALUE_TAG).assertTextEquals("1.3x")
        composeRule.onNodeWithText("Extra Large").assertIsDisplayed()
        assertEquals("Haptics should be suppressed when hapticsDisabled is true", 1, haptics.size)
    }

    @Test
    fun `accent swatches expose accessible names 48dp targets and at least 8dp gutters`() {
        composeRule.setContent {
            var state by remember {
                mutableStateOf(
                    AppearanceSettingsUiState(
                        themeMode = ThemeMode.DARK,
                        accentColor = AccentChoice.Brand("catbird"),
                    ),
                )
            }
            CatbirdTheme(darkTheme = true, uiPreferences = UiPreferences()) {
                AppearanceSettingsContent(
                    uiState = state,
                    onBack = {},
                    onThemeModeChange = {},
                    onDarkThemeStyleChange = {},
                    onFontFamilyChange = {},
                    onAccentColorChange = { state = state.copy(accentColor = it) },
                    onTextSizeChange = {},
                )
            }
        }

        composeRule
            .onNodeWithTag(APPEARANCE_CONTROLS_TAG)
            .performScrollToNode(hasTestTag("accent_swatch_dynamic"))

        val dynamicSwatch =
            composeRule
                .onNode(hasContentDescription("Dynamic (Material You)"))
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .assertIsNotSelected()
        val catbirdSwatch =
            composeRule
                .onNode(hasContentDescription("Catbird Blue"))
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .assertIsSelected()

        val gap = catbirdSwatch.getUnclippedBoundsInRoot().left - dynamicSwatch.getUnclippedBoundsInRoot().right
        assertTrue("Expected >= 8dp gutter between adjacent swatches, was $gap", gap >= 8.dp)

        dynamicSwatch.performClick()
        dynamicSwatch.assertIsSelected()
        catbirdSwatch.assertIsNotSelected()
    }

    private fun headlineFontFamily(): FontFamily? {
        val layouts = mutableListOf<TextLayoutResult>()
        composeRule
            .onNodeWithTag(APPEARANCE_SPECIMEN_HEADLINE_TAG)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts
            .firstOrNull()
            ?.layoutInput
            ?.style
            ?.fontFamily
    }
}
