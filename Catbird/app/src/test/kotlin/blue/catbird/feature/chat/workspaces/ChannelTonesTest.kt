package blue.catbird.feature.chat.workspaces

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.junit4.createComposeRule
import blue.catbird.theme.AccessibilityPreferences
import blue.catbird.theme.CatbirdTheme
import blue.catbird.theme.DarkThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ChannelTonesTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun contrast(
        a: Color,
        b: Color,
    ): Float {
        val light = maxOf(a.luminance(), b.luminance())
        val dark = minOf(a.luminance(), b.luminance())
        return (light + 0.05f) / (dark + 0.05f)
    }

    private fun assertTonesAreLegible(
        darkTheme: Boolean,
        darkThemeMode: DarkThemeMode = DarkThemeMode.Dim,
    ) {
        val tones = mutableMapOf<ChannelTone, ChannelToneColors>()
        var peach = Color.Unspecified
        var mint = Color.Unspecified
        composeTestRule.setContent {
            CatbirdTheme(
                darkTheme = darkTheme,
                darkThemeMode = darkThemeMode,
                accessibilityPreferences = AccessibilityPreferences(reduceMotion = true),
            ) {
                peach = MaterialTheme.colorScheme.secondaryContainer
                mint = MaterialTheme.colorScheme.tertiaryContainer
                ChannelTone.entries.forEach { tones[it] = channelToneColors(it) }
            }
        }
        composeTestRule.waitForIdle()

        assertEquals(ChannelTone.entries.toSet(), tones.keys)
        tones.forEach { (tone, colors) ->
            assertTrue("$tone text", contrast(colors.content, colors.container) >= 4.5f)
            assertTrue("$tone icon", contrast(colors.icon, colors.container) >= 3f)
            assertTrue("$tone fill", colors.container != peach && colors.container != mint)
        }
    }

    @Test
    fun lightTonesAreLegible() = assertTonesAreLegible(darkTheme = false)

    @Test
    fun dimTonesAreLegible() = assertTonesAreLegible(darkTheme = true)

    @Test
    fun trueBlackTonesAreLegible() = assertTonesAreLegible(darkTheme = true, darkThemeMode = DarkThemeMode.TrueBlack)
}
