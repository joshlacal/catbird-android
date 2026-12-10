package blue.catbird.services.media

import android.content.Context
import android.util.Rational
import blue.catbird.feature.composer.VideoMetadataExtractor
import blue.catbird.ui.video.pip.VideoPipManager
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MediaCompressorTest {

    private lateinit var context: Context
    private lateinit var metadataExtractor: VideoMetadataExtractor
    private lateinit var compressor: MediaCompressor
    private lateinit var pipManager: VideoPipManager

    @Before
    fun setup() {
        context = mockk(relaxed = true)
        metadataExtractor = mockk(relaxed = true)
        compressor = MediaCompressor(
            context = context,
            metadataExtractor = metadataExtractor,
            ioDispatcher = Dispatchers.Unconfined,
        )
        pipManager = VideoPipManager(context = context)
    }

    @Test
    fun `ATProto constants conform to official Bluesky video specifications`() {
        // Held below upstream 10 min / 300 MB (social-app/src/lib/constants.ts:197-203) until streaming upload.
        assertEquals(180_000L, blue.catbird.domain.model.DraftPost.MAX_VIDEO_DURATION_MS)
        assertEquals(100_000_000L, blue.catbird.domain.model.DraftPost.MAX_VIDEO_SIZE_BYTES)
        assertEquals(4_000_000, MediaCompressor.TARGET_VIDEO_BITRATE)
        assertEquals(2_500_000, MediaCompressor.FALLBACK_VIDEO_BITRATE)
        assertEquals(1080, MediaCompressor.MAX_DIMENSION)
    }

    @Test
    fun `calculateTargetResolution downscales 4K landscape to 1080p with even dimensions`() {
        val (w, h) = compressor.calculateTargetResolution(3840, 2160)
        assertEquals(1080, w)
        assertEquals(608, h)
        assertEquals(0, w % 2)
        assertEquals(0, h % 2)
    }

    @Test
    fun `calculateTargetResolution downscales 4K portrait to 1080p with even dimensions`() {
        val (w, h) = compressor.calculateTargetResolution(2160, 3840)
        assertEquals(608, w)
        assertEquals(1080, h)
        assertEquals(0, w % 2)
        assertEquals(0, h % 2)
    }

    @Test
    fun `calculateTargetResolution downscales 1080p landscape preserving even bounds`() {
        val (w, h) = compressor.calculateTargetResolution(1920, 1080)
        assertEquals(1080, w)
        assertEquals(608, h)
        assertEquals(0, w % 2)
        assertEquals(0, h % 2)
    }

    @Test
    fun `calculateTargetResolution preserves sub-1080p resolution while ensuring even parity`() {
        val (w, h) = compressor.calculateTargetResolution(640, 480)
        assertEquals(640, w)
        assertEquals(480, h)
        assertEquals(0, w % 2)
        assertEquals(0, h % 2)
    }

    @Test
    fun `calculateTargetResolution rounds odd dimensions down to even integers for H264 macroblocks`() {
        val (w, h) = compressor.calculateTargetResolution(721, 481)
        assertEquals(720, w)
        assertEquals(480, h)
        assertEquals(0, w % 2)
        assertEquals(0, h % 2)
    }

    @Test
    fun `calculateTargetResolution handles square 4K video`() {
        val (w, h) = compressor.calculateTargetResolution(2000, 2000)
        assertEquals(1080, w)
        assertEquals(1080, h)
        assertEquals(0, w % 2)
        assertEquals(0, h % 2)
    }

    @Test
    fun `calculateTargetResolution falls back to default 720p on invalid dimensions`() {
        val (wZero, hZero) = compressor.calculateTargetResolution(0, 0)
        assertEquals(1280, wZero)
        assertEquals(720, hZero)

        val (wNeg, hNeg) = compressor.calculateTargetResolution(-100, -200)
        assertEquals(1280, wNeg)
        assertEquals(720, hNeg)
    }

    @Test
    fun `calculateTargetResolution enforces minimum dimension floor`() {
        val (w, h) = compressor.calculateTargetResolution(10, 10)
        assertTrue(w >= 16)
        assertTrue(h >= 16)
        assertEquals(0, w % 2)
        assertEquals(0, h % 2)
    }

    @Test
    fun `pip clampAspectRatio preserves standard 16 by 9 landscape`() {
        val ratio = pipManager.clampAspectRatio(1920, 1080)
        assertEquals(16, ratio.numerator)
        assertEquals(9, ratio.denominator)
        assertEquals(16f / 9f, ratio.toFloat(), 0.001f)
    }

    @Test
    fun `pip clampAspectRatio preserves standard 9 by 16 portrait`() {
        val ratio = pipManager.clampAspectRatio(1080, 1920)
        assertEquals(9, ratio.numerator)
        assertEquals(16, ratio.denominator)
        assertEquals(9f / 16f, ratio.toFloat(), 0.001f)
    }

    @Test
    fun `pip clampAspectRatio clamps ultra-tall aspect ratio to minimum 1 to 2_39`() {
        // Ratio = 100 / 1000 = 0.1 < 0.4184
        val ratio = pipManager.clampAspectRatio(100, 1000)
        assertEquals(100, ratio.numerator)
        assertEquals(239, ratio.denominator)
        assertEquals(1f / 2.39f, ratio.toFloat(), 0.001f)
    }

    @Test
    fun `pip clampAspectRatio clamps ultra-wide aspect ratio to maximum 2_39 to 1`() {
        // Ratio = 3000 / 1000 = 3.0 > 2.39
        val ratio = pipManager.clampAspectRatio(3000, 1000)
        assertEquals(239, ratio.numerator)
        assertEquals(100, ratio.denominator)
        assertEquals(2.39f, ratio.toFloat(), 0.001f)
    }

    @Test
    fun `pip clampAspectRatio falls back to 16 by 9 for invalid dimensions`() {
        val ratioZero = pipManager.clampAspectRatio(0, 0)
        assertEquals(16, ratioZero.numerator)
        assertEquals(9, ratioZero.denominator)

        val ratioNeg = pipManager.clampAspectRatio(-100, 500)
        assertEquals(16, ratioNeg.numerator)
        assertEquals(9, ratioNeg.denominator)
    }
}
