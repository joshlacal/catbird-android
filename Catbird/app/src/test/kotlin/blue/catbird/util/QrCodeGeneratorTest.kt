package blue.catbird.util

import android.graphics.Color
import android.os.Build
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class QrCodeGeneratorTest {
    @Test
    fun `starterPackShareUrl formats canonical link`() {
        val url = starterPackShareUrl("alice.bsky.social", "3kxyz")
        assertEquals("https://bsky.app/starter-pack/alice.bsky.social/3kxyz", url)
    }

    @Test
    fun `generate uses black foreground on white background with 4-module quiet zone on all edges`() {
        val bitmap = QrCodeGenerator.generate("https://bsky.app/starter-pack/alice.bsky.social/3kxyz", sizePx = 720)
        val width = bitmap.width
        val height = bitmap.height
        assertEquals(720, width)
        assertEquals(720, height)

        var minX = width
        var maxX = -1
        var minY = height
        var maxY = -1
        var blackCount = 0
        var whiteCount = 0

        for (y in 0 until height) {
            for (x in 0 until width) {
                val pixel = bitmap.getPixel(x, y)
                when (pixel) {
                    Color.BLACK -> {
                        blackCount++
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                        if (y < minY) minY = y
                        if (y > maxY) maxY = y
                    }

                    Color.WHITE -> {
                        whiteCount++
                    }

                    else -> {
                        throw AssertionError("Unexpected pixel color at ($x, $y): $pixel")
                    }
                }
            }
        }

        assertTrue("QR bitmap must contain black modules", blackCount > 0)
        assertTrue("QR bitmap must contain white quiet zone and modules", whiteCount > 0)

        // The top-left QR finder pattern is always exactly 7 modules wide along row minY.
        var finderRunPx = 0
        while (minX + finderRunPx < width && bitmap.getPixel(minX + finderRunPx, minY) == Color.BLACK) {
            finderRunPx++
        }
        assertTrue("Finder pattern run ($finderRunPx) must be positive", finderRunPx > 0)
        val moduleSizePx = finderRunPx / 7.0
        val minQuietZonePx = (4.0 * moduleSizePx) - 1.0

        val leftMarginPx = minX
        val rightMarginPx = width - 1 - maxX
        val topMarginPx = minY
        val bottomMarginPx = height - 1 - maxY

        assertTrue("Left quiet zone ($leftMarginPx px) must be >= 4 modules ($minQuietZonePx px)", leftMarginPx >= minQuietZonePx)
        assertTrue("Right quiet zone ($rightMarginPx px) must be >= 4 modules ($minQuietZonePx px)", rightMarginPx >= minQuietZonePx)
        assertTrue("Top quiet zone ($topMarginPx px) must be >= 4 modules ($minQuietZonePx px)", topMarginPx >= minQuietZonePx)
        assertTrue("Bottom quiet zone ($bottomMarginPx px) must be >= 4 modules ($minQuietZonePx px)", bottomMarginPx >= minQuietZonePx)

        // Verify all four corners are pure white.
        assertEquals(Color.WHITE, bitmap.getPixel(0, 0))
        assertEquals(Color.WHITE, bitmap.getPixel(width - 1, 0))
        assertEquals(Color.WHITE, bitmap.getPixel(0, height - 1))
        assertEquals(Color.WHITE, bitmap.getPixel(width - 1, height - 1))
    }
}
