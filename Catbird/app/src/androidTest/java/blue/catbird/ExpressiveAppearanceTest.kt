package blue.catbird

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import blue.catbird.data.settings.AccentChoice
import blue.catbird.theme.AccentColor
import blue.catbird.theme.CatbirdTheme
import blue.catbird.theme.DarkThemeMode
import blue.catbird.theme.accentTextColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExpressiveAppearanceTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun brandRolesKeepTextReadableAcrossAccentsAndDarkModes() {
        compose.setContent {
            for (accent in AccentColor.entries) {
                for ((dark, mode) in listOf(false to DarkThemeMode.Dim, true to DarkThemeMode.Dim, true to DarkThemeMode.TrueBlack)) {
                    CatbirdTheme(darkTheme = dark, darkThemeMode = mode, accentColor = accent) {
                        val colors = MaterialTheme.colorScheme
                        val link = accentTextColor()
                        SideEffect {
                            val roles = mapOf(
                                "primary" to (colors.onPrimary to colors.primary),
                                "primary container" to (colors.onPrimaryContainer to colors.primaryContainer),
                                "secondary" to (colors.onSecondary to colors.secondary),
                                "secondary container" to (colors.onSecondaryContainer to colors.secondaryContainer),
                                "tertiary container" to (colors.onTertiaryContainer to colors.tertiaryContainer),
                                "body" to (colors.onSurface to colors.surface),
                                "link" to (link to colors.surface),
                                "error" to (colors.onError to colors.error),
                            )
                            for ((role, pair) in roles) {
                                val a = pair.first.luminance()
                                val b = pair.second.luminance()
                                val ratio = (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
                                assertTrue("$accent/$mode/$dark $role contrast: $ratio", ratio >= 4.5f)
                            }
                            if (dark && mode == DarkThemeMode.TrueBlack) assertEquals(Color.Black, colors.background)
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun missingAccentUsesCatbirdAndSavedChoicesRoundTrip() {
        assertEquals(AccentChoice.Brand("catbird"), AccentChoice.fromString(null))
        for (choice in listOf(AccentChoice.Dynamic, AccentChoice.Brand("sunrise"), AccentChoice.Brand("aurora"))) {
            assertEquals(choice, AccentChoice.fromString(AccentChoice.toString(choice)))
        }
    }
}
