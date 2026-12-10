package blue.catbird.services.media

import android.app.PictureInPictureParams
import android.content.Context
import androidx.media3.exoplayer.ExoPlayer
import blue.catbird.domain.model.DraftPost
import blue.catbird.feature.composer.VideoMetadataExtractor
import blue.catbird.ui.video.pip.VideoPipManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Random
import kotlin.math.abs

/**
 * Empirical challenger stress tests for MediaCompressor downscaling, H.264 macroblock
 * alignment, shared DraftPost video-limit bitrate budgets, and VideoPipManager boundary clamping.
 */
@RunWith(RobolectricTestRunner::class)
class MediaCompressorStressTest {
    private lateinit var context: Context
    private lateinit var metadataExtractor: VideoMetadataExtractor
    private lateinit var compressor: MediaCompressor
    private lateinit var pipManager: VideoPipManager

    @Before
    fun setup() {
        context = mockk(relaxed = true)
        metadataExtractor = mockk(relaxed = true)
        compressor =
            MediaCompressor(
                context = context,
                metadataExtractor = metadataExtractor,
                ioDispatcher = Dispatchers.Unconfined,
            )
        pipManager = VideoPipManager(context = context)
    }

    // =========================================================================
    // 1. PROPERTY-BASED FUZZING: H.264 Macroblock Alignment & Dimension Invariants
    // =========================================================================

    @Test
    fun `fuzz test 10_000 random dimensions enforces even parity, minimum floor, and 1080p cap`() {
        val random = Random(42L) // Deterministic seed
        for (i in 1..10_000) {
            val srcW = random.nextInt(8000) + 1 // 1 to 8000
            val srcH = random.nextInt(8000) + 1 // 1 to 8000

            val (outW, outH) = compressor.calculateTargetResolution(srcW, srcH)

            // Invariant 1: Dimensions must be strictly positive and >= 16 (macroblock floor)
            assertTrue("Width $outW must be >= 16 for input ($srcW, $srcH)", outW >= 16)
            assertTrue("Height $outH must be >= 16 for input ($srcW, $srcH)", outH >= 16)

            // Invariant 2: Dimensions must be strictly even for H.264 / AVC encoding
            assertEquals("Width $outW must be even for input ($srcW, $srcH)", 0, outW % 2)
            assertEquals("Height $outH must be even for input ($srcW, $srcH)", 0, outH % 2)

            // Invariant 3: Neither dimension may exceed MAX_DIMENSION (1080)
            assertTrue("Width $outW must be <= 1080 for input ($srcW, $srcH)", outW <= 1080)
            assertTrue("Height $outH must be <= 1080 for input ($srcW, $srcH)", outH <= 1080)

            // Invariant 4: At least one dimension must equal 1080 if either original dimension > 1080
            if (srcW > 1080 || srcH > 1080) {
                val maxDim = maxOf(outW, outH)
                assertEquals("Scaled max dimension must equal 1080 for ($srcW, $srcH)", 1080, maxDim)
            }
        }
    }

    // =========================================================================
    // 2. EXTREME BOUNDARY CONDITIONS FOR DOWNSCALING
    // =========================================================================

    @Test
    fun `boundary resolution tests with odd, prime, and extreme aspect ratios`() {
        val testCases =
            listOf(
                // (srcW, srcH, expectedW, expectedH)
                Triple(1, 1, Pair(16, 16)),
                Triple(2, 2, Pair(16, 16)),
                Triple(15, 15, Pair(16, 16)),
                Triple(16, 16, Pair(16, 16)),
                Triple(17, 17, Pair(16, 16)),
                Triple(31, 31, Pair(30, 30)),
                Triple(1079, 1079, Pair(1078, 1078)),
                Triple(1080, 1080, Pair(1080, 1080)),
                Triple(1081, 1081, Pair(1080, 1080)),
                Triple(1920, 1080, Pair(1080, 608)),
                Triple(1080, 1920, Pair(608, 1080)),
                Triple(1921, 1081, Pair(1080, 608)),
                Triple(3840, 2160, Pair(1080, 608)),
                Triple(7680, 4320, Pair(1080, 608)),
                Triple(10000, 100, Pair(1080, 16)),
                Triple(100, 10000, Pair(16, 1080)),
                Triple(5000, 5000, Pair(1080, 1080)),
                Triple(0, 0, Pair(1280, 720)),
                Triple(-1, -1, Pair(1280, 720)),
                Triple(Int.MIN_VALUE, Int.MIN_VALUE, Pair(1280, 720)),
            )

        for ((w, h, expected) in testCases) {
            val actual = compressor.calculateTargetResolution(w, h)
            assertEquals("Failed for input ($w, $h)", expected, actual)
            assertEquals("Width must be even for ($w, $h)", 0, actual.first % 2)
            assertEquals("Height must be even for ($w, $h)", 0, actual.second % 2)
        }
    }

    @Test
    fun `aspect ratio accuracy within 1 percent for standard video formats`() {
        val standardFormats =
            listOf(
                Pair(3840, 2160), // 16:9 4K
                Pair(2560, 1440), // 16:9 1440p
                Pair(1920, 1080), // 16:9 1080p
                Pair(2160, 3840), // 9:16 vertical 4K
                Pair(1080, 1920), // 9:16 vertical 1080p
                Pair(2048, 1536), // 4:3
                Pair(1536, 2048), // 3:4
                Pair(3440, 1440), // 21:9 Ultrawide
                Pair(2000, 2000), // 1:1 Square
            )

        for ((w, h) in standardFormats) {
            val (outW, outH) = compressor.calculateTargetResolution(w, h)
            val originalRatio = w.toDouble() / h.toDouble()
            val outputRatio = outW.toDouble() / outH.toDouble()
            val relativeDiff = abs(originalRatio - outputRatio) / originalRatio
            assertTrue(
                "Aspect ratio distortion for ($w, $h) was $relativeDiff, expected < 0.01",
                relativeDiff < 0.01,
            )
        }
    }

    // =========================================================================
    // 3. BITRATE, DURATION & ATPROTO FILE SIZE BUDGET VERIFICATION
    // =========================================================================

    @Test
    fun `4Mbps pass 1 fits 9 minutes and a max-length video needs the fallback pass`() {
        val totalBitrateBps = MediaCompressor.TARGET_VIDEO_BITRATE + 128_000 // + AAC stereo
        val maxAllowedBytes = DraftPost.MAX_VIDEO_SIZE_BYTES.toDouble()

        // 9 min at 4.128 Mbps = ~278.6 MB (< 300 MB, ~7% margin)
        val nineMinBytes = (totalBitrateBps * 540.0) / 8.0
        assertTrue("Estimated $nineMinBytes exceeds $maxAllowedBytes", nineMinBytes < maxAllowedBytes)
        assertTrue("Safety margin should be at least 5%", (maxAllowedBytes - nineMinBytes) / maxAllowedBytes > 0.05)

        // 10 min at 4.128 Mbps = ~309.6 MB: over the cap, so MediaCompressor re-encodes at the fallback rate.
        val maxDurationSec = DraftPost.MAX_VIDEO_DURATION_MS / 1000.0
        assertTrue((totalBitrateBps * maxDurationSec) / 8.0 > maxAllowedBytes)
    }

    @Test
    fun `2_5Mbps fallback fits a max-length video within the size limit`() {
        val totalBitrateBps = MediaCompressor.FALLBACK_VIDEO_BITRATE + 128_000
        val maxDurationSec = DraftPost.MAX_VIDEO_DURATION_MS / 1000.0
        val fallbackSizeBytes = (totalBitrateBps * maxDurationSec) / 8.0
        val maxAllowedBytes = DraftPost.MAX_VIDEO_SIZE_BYTES.toDouble()

        // 10 min at 2.628 Mbps = ~197.1 MB (~34% under the 300 MB limit)
        assertTrue(
            "Fallback size $fallbackSizeBytes exceeds max allowed $maxAllowedBytes",
            fallbackSizeBytes < maxAllowedBytes,
        )
        val safetyMargin = (maxAllowedBytes - fallbackSizeBytes) / maxAllowedBytes
        assertTrue("Fallback safety margin should be at least 30%", safetyMargin > 0.30)
    }

    // =========================================================================
    // 4. VideoPipManager ASPECT RATIO BOUNDARY CLAMPING STRESS TESTING
    // =========================================================================

    @Test
    fun `pip aspect ratio clamping rigorously tested across 0_1 to 5_0 boundary points`() {
        val testCases =
            listOf(
                // (width, height, expectedRatioFloat, expectedClamped)
                TestCase(100, 1000, 0.1f, expectedClamped = true, isMin = true),
                TestCase(418, 1000, 0.418f, expectedClamped = true, isMin = true),
                TestCase(4184, 10000, 0.4184f, expectedClamped = true, isMin = true),
                TestCase(419, 1000, 0.419f, expectedClamped = false, isMin = false),
                TestCase(500, 1000, 0.5f, expectedClamped = false, isMin = false),
                TestCase(1000, 1000, 1.0f, expectedClamped = false, isMin = false),
                TestCase(1333, 1000, 1.333f, expectedClamped = false, isMin = false),
                TestCase(1777, 1000, 1.777f, expectedClamped = false, isMin = false),
                TestCase(2389, 1000, 2.389f, expectedClamped = false, isMin = false),
                TestCase(2390, 1000, 2.390f, expectedClamped = false, isMin = false),
                TestCase(2391, 1000, 2.391f, expectedClamped = true, isMin = false),
                TestCase(3000, 1000, 3.0f, expectedClamped = true, isMin = false),
                TestCase(5000, 1000, 5.0f, expectedClamped = true, isMin = false),
                TestCase(0, 1000, 0f, expectedClamped = false, isDefault = true),
                TestCase(1000, 0, 0f, expectedClamped = false, isDefault = true),
                TestCase(-100, 500, 0f, expectedClamped = false, isDefault = true),
                TestCase(500, -100, 0f, expectedClamped = false, isDefault = true),
            )

        for (tc in testCases) {
            val clamped = pipManager.clampAspectRatio(tc.width, tc.height)
            assertNotNull(clamped)
            assertTrue("Numerator must be > 0", clamped.numerator > 0)
            assertTrue("Denominator must be > 0", clamped.denominator > 0)

            val ratioVal = clamped.toFloat()
            // Invariant: The resulting aspect ratio MUST be within Android PiP allowed range [0.4184, 2.3900]
            assertTrue(
                "Ratio $ratioVal out of Android bounds for input (${tc.width}, ${tc.height})",
                ratioVal >= 0.4184f - 0.001f && ratioVal <= 2.3900f + 0.001f,
            )

            if (tc.isDefault) {
                assertEquals(16, clamped.numerator)
                assertEquals(9, clamped.denominator)
            } else if (tc.expectedClamped) {
                if (tc.isMin) {
                    assertEquals(100, clamped.numerator)
                    assertEquals(239, clamped.denominator)
                } else {
                    assertEquals(239, clamped.numerator)
                    assertEquals(100, clamped.denominator)
                }
            } else {
                val inputRatio = tc.width.toFloat() / tc.height.toFloat()
                assertEquals("Unclamped ratio should match input", inputRatio, ratioVal, 0.001f)
            }

            // Android PictureInPictureParams.Builder must successfully accept this aspect ratio
            val builder = PictureInPictureParams.Builder()
            builder.setAspectRatio(clamped)
            val params = builder.build()
            assertNotNull(params)
        }
    }

    private data class TestCase(
        val width: Int,
        val height: Int,
        val inputRatio: Float,
        val expectedClamped: Boolean,
        val isMin: Boolean = false,
        val isDefault: Boolean = false,
    )

    // =========================================================================
    // 5. VideoPipManager PLAYBACK COORDINATION & SEEK BOUNDS
    // =========================================================================

    @Test
    fun `pipManager togglePlayPause controls ExoPlayer playback`() {
        val mockPlayer = mockk<ExoPlayer>(relaxed = true)
        every { mockPlayer.isPlaying } returns false

        pipManager.registerPlayer(mockPlayer, 1920, 1080)
        assertFalse(pipManager.isPlaying.value)

        // Toggle from pause to play
        pipManager.togglePlayPause()
        verify { mockPlayer.play() }

        // Toggle from play to pause
        every { mockPlayer.isPlaying } returns true
        pipManager.togglePlayPause()
        verify { mockPlayer.pause() }
    }

    @Test
    fun `pipManager seekBy respects zero and duration boundaries`() {
        val mockPlayer = mockk<ExoPlayer>(relaxed = true)
        every { mockPlayer.duration } returns 30_000L // 30s

        pipManager.registerPlayer(mockPlayer, 1920, 1080)

        // Seek backward past 0 -> clamped to 0
        every { mockPlayer.currentPosition } returns 5_000L
        pipManager.seekBy(-10_000L)
        verify { mockPlayer.seekTo(0L) }

        // Seek forward past duration -> clamped to 30_000L
        every { mockPlayer.currentPosition } returns 25_000L
        pipManager.seekBy(10_000L)
        verify { mockPlayer.seekTo(30_000L) }

        // Seek normal within bounds
        every { mockPlayer.currentPosition } returns 15_000L
        pipManager.seekBy(10_000L)
        verify { mockPlayer.seekTo(25_000L) }
    }

    @Test
    fun `pipManager unregisterPlayer cleanly clears state and listeners`() {
        val mockPlayer = mockk<ExoPlayer>(relaxed = true)
        pipManager.registerPlayer(mockPlayer, 1920, 1080)
        assertEquals(mockPlayer, pipManager.activePlayer)

        pipManager.unregisterPlayer()
        assertEquals(null, pipManager.activePlayer)
        assertFalse(pipManager.isPlaying.value)
        verify { mockPlayer.removeListener(any()) }
    }
}
