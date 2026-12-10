package blue.catbird.feature.chat

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import blue.catbird.theme.AccentColor
import blue.catbird.theme.CatbirdGradients
import blue.catbird.theme.DarkThemeMode
import blue.catbird.ui.components.buildHighlightedPostText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Stitch insight 51be5088: sent chat bubble text AND highlighted links/mentions/hashtags must
 * clear WCAG 2.1 AA (4.5:1) over every gradient stop, for every accent in every theme the app
 * ships. Light = darkTheme false; both dark modes (Dim, True Black) render bubbles with
 * darkTheme true (the screens derive it from surface luminance).
 */
class SentBubbleContrastTest {
    private val themes: List<Pair<String, Boolean>> =
        listOf("Light" to false) + DarkThemeMode.entries.map { it.name to true }

    private fun contrast(
        a: Color,
        b: Color,
    ): Float {
        val hi = maxOf(a.luminance(), b.luminance())
        val lo = minOf(a.luminance(), b.luminance())
        return (hi + 0.05f) / (lo + 0.05f)
    }

    @Test
    fun `text and links clear 4_5 to 1 over every stop for every accent and theme`() {
        val failures = mutableListOf<String>()
        for (accent in AccentColor.entries) {
            for ((theme, dark) in themes) {
                val ink = CatbirdGradients.sentBubbleContentColor(accent, dark)
                val linkColor = sentBubbleHighlightStyle(ink).color
                val stops = CatbirdGradients.sentBubbleColors(accent, dark)
                stops.forEachIndexed { i, stop ->
                    val text = contrast(ink, stop)
                    val link = contrast(linkColor, stop)
                    if (text < 4.5f || link < 4.5f) {
                        failures += "${accent.name}/$theme stop[$i]=$stop text=$text link=$link"
                    }
                }
                if (stops[0] == stops[1]) failures += "${accent.name}/$theme stops collapsed to one color"
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun `sent bubble highlight marks links mentions and hashtags with ink, weight and underline`() {
        val ink = Color.White
        val text = "see https://catbird.blue with @alice.bsky.social #catbird"
        val annotated = buildHighlightedPostText(text, sentBubbleHighlightStyle(ink))

        val spans = annotated.spanStyles.map { text.substring(it.start, it.end) }
        assertEquals(listOf("https://catbird.blue", "@alice.bsky.social", "#catbird"), spans)
        annotated.spanStyles.forEach { range ->
            assertEquals(ink, range.item.color)
            assertEquals(FontWeight.SemiBold, range.item.fontWeight)
            assertEquals(TextDecoration.Underline, range.item.textDecoration)
        }
    }

    @Test
    fun `decorative brand gradient is unchanged`() {
        assertEquals(listOf(Color(0xFF5192FF), Color(0xFF7FAEFF)), CatbirdGradients.CatbirdBrandStops)
        assertNotEquals(CatbirdGradients.CatbirdBrandStops, CatbirdGradients.sentBubbleColors(AccentColor.Catbird, false))
    }
}
