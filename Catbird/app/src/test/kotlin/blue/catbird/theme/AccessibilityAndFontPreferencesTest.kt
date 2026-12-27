package blue.catbird.theme

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.settings.AccentChoice
import blue.catbird.data.settings.AppFontFamily
import blue.catbird.data.settings.DarkThemeStyle
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.data.settings.TextSize
import blue.catbird.data.settings.ThemeMode
import blue.catbird.data.settings.UiPreferences
import blue.catbird.ui.components.AltBadge
import blue.catbird.ui.components.HapticFeedbackController
import blue.catbird.ui.components.rememberHapticFeedbackController
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AccessibilityAndFontPreferencesTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class RecordingHapticFeedback : HapticFeedback {
        val recorded = mutableListOf<HapticFeedbackType>()
        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
            recorded.add(hapticFeedbackType)
        }
    }

    @Test
    fun systemTypography_usesDefaultFontFamilyAcrossAllRoles() {
        val roles = listOf(
            SystemTypography.displayLarge,
            SystemTypography.displayMedium,
            SystemTypography.displaySmall,
            SystemTypography.headlineLarge,
            SystemTypography.headlineMedium,
            SystemTypography.headlineSmall,
            SystemTypography.titleLarge,
            SystemTypography.titleMedium,
            SystemTypography.titleSmall,
            SystemTypography.bodyLarge,
            SystemTypography.bodyMedium,
            SystemTypography.bodySmall,
            SystemTypography.labelLarge,
            SystemTypography.labelMedium,
            SystemTypography.labelSmall,
        )
        for (style in roles) {
            assertEquals(FontFamily.Default, style.fontFamily)
        }
        assertNotEquals(FontFamily.Default, CatbirdEditorialTypography.displaySmall.fontFamily)
        assertNotEquals(FontFamily.Default, CatbirdEditorialTypography.bodyLarge.fontFamily)
    }

    @Test
    fun catbirdTheme_routesSystemAndBrandTypographyAndEmphasizedTitle() {
        var systemBodyFamily: FontFamily? = null
        var systemEmphasizedFamily: FontFamily? = null
        var editorialBodyFamily: FontFamily? = null
        var editorialEmphasizedFamily: FontFamily? = null

        composeRule.setContent {
            CatbirdTheme(useEditorialTypography = false) {
                systemBodyFamily = MaterialTheme.typography.bodyLarge.fontFamily
                systemEmphasizedFamily = titleMediumEmphasizedStyle().fontFamily
            }
            CatbirdTheme(useEditorialTypography = true) {
                editorialBodyFamily = MaterialTheme.typography.bodyLarge.fontFamily
                editorialEmphasizedFamily = titleMediumEmphasizedStyle().fontFamily
            }
        }

        composeRule.runOnIdle {
            assertEquals(FontFamily.Default, systemBodyFamily)
            assertEquals(FontFamily.Default, systemEmphasizedFamily)
            assertNotEquals(FontFamily.Default, editorialBodyFamily)
            assertNotEquals(FontFamily.Default, editorialEmphasizedFamily)
        }
    }

    @Test
    fun catbirdTheme_suppressesHapticsWhenDisabledAndForwardsWhenEnabled() {
        val mutedRecorder = RecordingHapticFeedback()
        val enabledRecorder = RecordingHapticFeedback()
        lateinit var mutedController: HapticFeedbackController
        lateinit var mutedDirectHaptic: HapticFeedback
        lateinit var enabledController: HapticFeedbackController

        composeRule.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides mutedRecorder) {
                CatbirdTheme(
                    accessibilityPreferences = AccessibilityPreferences(hapticsDisabled = true),
                ) {
                    mutedController = rememberHapticFeedbackController()
                    mutedDirectHaptic = LocalHapticFeedback.current
                }
            }
            CompositionLocalProvider(LocalHapticFeedback provides enabledRecorder) {
                CatbirdTheme(
                    accessibilityPreferences = AccessibilityPreferences(hapticsDisabled = false),
                ) {
                    enabledController = rememberHapticFeedbackController()
                }
            }
        }

        composeRule.runOnIdle {
            mutedController.performTap()
            mutedController.performLongPress()
            mutedController.performSuccess()
            mutedDirectHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
            assertTrue("Expected zero haptic calls when disabled", mutedRecorder.recorded.isEmpty())

            enabledController.performTap()
            enabledController.performLongPress()
            enabledController.performSuccess()
            assertEquals(3, enabledRecorder.recorded.size)
        }
    }

    @Test
    fun altBadge_defaultsFromLocalAccessibilityPreferences() {
        var resolvedDefault = true
        var resolvedLarge = false
        composeRule.setContent {
            Column {
                CatbirdTheme(
                    accessibilityPreferences = AccessibilityPreferences(largeAltBadgeEnabled = false),
                ) {
                    resolvedDefault = LocalAccessibilityPreferences.current.largeAltBadgeEnabled
                    AltBadge(text = "Small alt text", modifier = Modifier.testTag("alt_small"))
                }
                CatbirdTheme(
                    accessibilityPreferences = AccessibilityPreferences(largeAltBadgeEnabled = true),
                ) {
                    resolvedLarge = LocalAccessibilityPreferences.current.largeAltBadgeEnabled
                    AltBadge(text = "Large alt text", modifier = Modifier.testTag("alt_large"))
                }
            }
        }

        composeRule.runOnIdle {
            assertEquals(false, resolvedDefault)
            assertEquals(true, resolvedLarge)
        }
        val smallResults = mutableListOf<TextLayoutResult>()
        val largeResults = mutableListOf<TextLayoutResult>()
        composeRule.onNodeWithTag("alt_small").fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action?.invoke(smallResults)
        composeRule.onNodeWithTag("alt_large").fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action?.invoke(largeResults)
        assertEquals(9.sp, smallResults.first().layoutInput.style.fontSize)
        assertEquals(12.sp, largeResults.first().layoutInput.style.fontSize)
    }

    @Test
    fun settingsRepository_observeUiPreferences_emitsAllFields() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = SettingsRepository(context)
        repo.themeMode = ThemeMode.DARK
        repo.darkThemeStyle = DarkThemeStyle.DARK
        repo.accentColor = AccentChoice.Brand("sunrise")
        repo.fontFamily = AppFontFamily.THEME
        repo.textSize = TextSize.LARGE
        repo.largeAltBadgeEnabled = true
        repo.hapticsDisabled = true
        repo.reduceMotion = true
        repo.increaseContrast = true

        val emitted: UiPreferences = repo.observeUiPreferences().first()
        assertEquals(ThemeMode.DARK, emitted.themeMode)
        assertEquals(DarkThemeStyle.DARK, emitted.darkThemeStyle)
        assertEquals(AccentChoice.Brand("sunrise"), emitted.accentColor)
        assertEquals(AppFontFamily.THEME, emitted.fontFamily)
        assertEquals(TextSize.LARGE, emitted.textSize)
        assertEquals(true, emitted.largeAltBadgeEnabled)
        assertEquals(true, emitted.hapticsDisabled)
        assertTrue(emitted.reduceMotion)
        assertTrue(emitted.increaseContrast)
        assertEquals(emitted, SettingsRepository(context).uiPreferences)
    }
}
