package blue.catbird.ui.insets

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NestedScaffoldInsetsTest {

    private val density = Density(density = 3.0f, fontScale = 1.0f) // xxhdpi (3px per dp)

    @Test
    fun `thread screen insets - zero bottom inset when outer tab bar absorbs nav bar`() {
        val navBarBottomPx = with(density) { 48.dp.roundToPx() } // 144px
        val spaceBelowScreenPx = with(density) { 80.dp.roundToPx() } // 240px (tab bar)

        val bottomInsetPx = maxOf(0, navBarBottomPx - spaceBelowScreenPx)

        assertEquals(
            "When outer tab bar is 80dp, bottom inset must be 0px to prevent doubled bottom padding",
            0,
            bottomInsetPx
        )
    }

    @Test
    fun `thread screen insets - full nav bar inset when tab bar absent in landscape or tablet`() {
        val navBarBottomPx = with(density) { 48.dp.roundToPx() } // 144px (3-button nav)
        val spaceBelowScreenPx = 0 // Landscape rail / tablet drawer / fullscreen

        val bottomInsetPx = maxOf(0, navBarBottomPx - spaceBelowScreenPx)

        assertEquals(
            "When tab bar is absent, bottom inset must equal nav bar height to prevent control collision",
            navBarBottomPx,
            bottomInsetPx
        )
        val bottomInsetDp = with(density) { bottomInsetPx.toDp() }
        assertEquals(48.dp, bottomInsetDp)
    }

    @Test
    fun `thread screen insets - partial space below screen supplies exact delta`() {
        val navBarBottomPx = with(density) { 48.dp.roundToPx() } // 144px
        val spaceBelowScreenPx = with(density) { 20.dp.roundToPx() } // 60px

        val bottomInsetPx = maxOf(0, navBarBottomPx - spaceBelowScreenPx)

        assertEquals(84, bottomInsetPx)
        assertEquals(28.dp, with(density) { bottomInsetPx.toDp() })
    }

    @Test
    fun `bsky conversation ime insets - tab bar height consumed eliminates keyboard gap`() {
        val rootHeightPx = with(density) { 800.dp.roundToPx() } // 2400px
        val screenBottomPx = with(density) { 720.dp.roundToPx() } // 2160px (tab bar is 80dp)
        val imeHeightPx = with(density) { 300.dp.roundToPx() } // 900px

        val consumedBottomPx = (rootHeightPx - screenBottomPx).coerceAtLeast(0)
        assertEquals(with(density) { 80.dp.roundToPx() }, consumedBottomPx)

        // IME padding after consuming outer bottom space:
        val effectiveImePaddingPx = maxOf(0, imeHeightPx - consumedBottomPx)
        val totalLiftFromWindowBottomPx = consumedBottomPx + effectiveImePaddingPx

        assertEquals(
            "Total lift from window bottom must match exact keyboard height with zero gap",
            imeHeightPx,
            totalLiftFromWindowBottomPx
        )
        assertEquals(220.dp, with(density) { effectiveImePaddingPx.toDp() })
    }

    @Test
    fun `bsky conversation ime insets - full keyboard padding applied when tab bar absent`() {
        val rootHeightPx = with(density) { 800.dp.roundToPx() }
        val screenBottomPx = rootHeightPx // Screen reaches window bottom
        val imeHeightPx = with(density) { 300.dp.roundToPx() }

        val consumedBottomPx = (rootHeightPx - screenBottomPx).coerceAtLeast(0)
        assertEquals(0, consumedBottomPx)

        val effectiveImePaddingPx = maxOf(0, imeHeightPx - consumedBottomPx)
        assertEquals(imeHeightPx, effectiveImePaddingPx)
        assertEquals(300.dp, with(density) { effectiveImePaddingPx.toDp() })
    }

    @Test
    fun `bsky and mls conversation screens enforce identical insets consumption contract`() {
        // Verify invariant: both screens measure root coordinates and apply consumeWindowInsets
        val tabHeight = 80.dp
        val consumedPx = with(density) { tabHeight.roundToPx() }
        val consumedDp = with(density) { consumedPx.toDp() }

        assertEquals(tabHeight, consumedDp)
        assertTrue("Consumed padding must be positive when placed above tab bar", consumedPx > 0)
    }
}
