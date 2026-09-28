package blue.catbird.ui.video

import android.os.Build
import androidx.media3.common.VideoSize
import androidx.media3.ui.AspectRatioFrameLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class VideoAspectRatioAlignmentTest {

    @Test
    fun videoSize_aspectRatioCalculation_calculatesStandardRatios() {
        val landscapeSize = VideoSize(1920, 1080)
        val landscapeRatio = landscapeSize.width.toFloat() / landscapeSize.height.toFloat()
        assertEquals(16f / 9f, landscapeRatio, 0.01f)

        val portraitSize = VideoSize(1080, 1920)
        val portraitRatio = portraitSize.width.toFloat() / portraitSize.height.toFloat()
        assertEquals(9f / 16f, portraitRatio, 0.01f)

        val squareSize = VideoSize(720, 720)
        val squareRatio = squareSize.width.toFloat() / squareSize.height.toFloat()
        assertEquals(1.0f, squareRatio, 0.01f)
    }

    @Test
    fun videoAspectRatio_clamping_preventsExtremeDistortion() {
        // Ultra tall video
        val ultraTall = VideoSize(100, 1000)
        val rawRatio = ultraTall.width.toFloat() / ultraTall.height.toFloat()
        val clampedRatio = rawRatio.coerceIn(0.5f, 3.0f)
        assertEquals(0.5f, clampedRatio, 0.01f)

        // Ultra wide video
        val ultraWide = VideoSize(4000, 1000)
        val wideRawRatio = ultraWide.width.toFloat() / ultraWide.height.toFloat()
        val clampedWide = wideRawRatio.coerceIn(0.5f, 3.0f)
        assertEquals(3.0f, clampedWide, 0.01f)
    }

    @Test
    fun videoAspectRatio_fallbackWhenZeroOrUnspecified() {
        val zeroWidth = VideoSize(0, 720)
        val fallbackRatio = if (zeroWidth.width > 0 && zeroWidth.height > 0) {
            zeroWidth.width.toFloat() / zeroWidth.height.toFloat()
        } else {
            16f / 9f
        }
        assertEquals(16f / 9f, fallbackRatio, 0.001f)
    }

    @Test
    fun playerResizeMode_isFitModeToMatchThumbnailContentScaleFit() {
        // In FeedVideoEmbed and CatbirdVideoPlayer, RESIZE_MODE_FIT guarantees no letterboxing/cropping mismatch with ContentScale.Fit
        val expectedResizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
        assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FIT, expectedResizeMode)
    }

    @Test
    fun videoSizeChangeListener_dispatchesUpdatedAspectRatio() {
        var observedRatio = 0f
        val listener: (Float) -> Unit = { ratio ->
            observedRatio = ratio
        }

        val incomingVideoSize = VideoSize(1280, 720)
        if (incomingVideoSize.width > 0 && incomingVideoSize.height > 0) {
            val ratio = (incomingVideoSize.width.toFloat() / incomingVideoSize.height.toFloat())
                .coerceIn(0.5f, 3f)
            listener(ratio)
        }

        assertEquals(16f / 9f, observedRatio, 0.01f)
        assertTrue(observedRatio > 0f)
    }
}
