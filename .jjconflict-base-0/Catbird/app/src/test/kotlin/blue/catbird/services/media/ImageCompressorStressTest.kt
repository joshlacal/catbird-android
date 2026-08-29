package blue.catbird.services.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.random.Random

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class ImageCompressorStressTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var imageCompressor: ImageCompressor

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        imageCompressor = ImageCompressor(
            context = context,
            defaultDispatcher = testDispatcher,
            ioDispatcher = testDispatcher,
        )
    }

    private fun createSyntheticBitmap(
        width: Int,
        height: Int,
        color: Int = Color.BLUE,
    ): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
        bitmap.eraseColor(color)
        val stream = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 90, stream)
        bitmap.recycle()
        return stream.toByteArray()
    }

    @Test
    fun test4KResolutionImageCompression() = runTest(testDispatcher) {
        val bytes4k = createSyntheticBitmap(3840, 2160, Color.GREEN)
        val compressed = imageCompressor.compressByteArray(
            rawBytes = bytes4k,
            maxDimension = 512,
            maxBytes = 900 * 1024,
        )

        assertNotNull(compressed)
        assertTrue("Output must be <= 900KB", compressed.size <= 900 * 1024)

        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(compressed, 0, compressed.size, options)
        assertTrue("Width must be <= 512 (was ${options.outWidth})", options.outWidth <= 512)
        assertTrue("Height must be <= 512 (was ${options.outHeight})", options.outHeight <= 512)
    }

    @Test
    fun testHighResolutionDownscale() = runTest(testDispatcher) {
        val bytesLarge = createSyntheticBitmap(4096, 4096, Color.RED)
        val compressed = imageCompressor.compressByteArray(
            rawBytes = bytesLarge,
            maxDimension = 512,
            maxBytes = 900 * 1024,
        )

        assertNotNull(compressed)
        assertTrue("Output must be <= 900KB", compressed.size <= 900 * 1024)

        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(compressed, 0, compressed.size, options)
        assertEquals(512, options.outWidth)
        assertEquals(512, options.outHeight)
    }

    @Test
    fun test1x1PixelMinimalImage() = runTest(testDispatcher) {
        val bytes1x1 = createSyntheticBitmap(1, 1, Color.MAGENTA)

        val compressed = imageCompressor.compressByteArray(
            rawBytes = bytes1x1,
            maxDimension = 512,
            maxBytes = 900 * 1024,
        )

        assertNotNull(compressed)
        assertTrue(compressed.isNotEmpty())
        assertTrue("Output must be <= 900KB", compressed.size <= 900 * 1024)

        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(compressed, 0, compressed.size, options)
        assertEquals(1, options.outWidth)
        assertEquals(1, options.outHeight)
    }

    @Test
    fun testExtremeAspectRatios() = runTest(testDispatcher) {
        // Ultra-wide
        val ultraWideBytes = createSyntheticBitmap(4000, 20, Color.YELLOW)
        val compWide = imageCompressor.compressByteArray(
            rawBytes = ultraWideBytes,
            maxDimension = 512,
            maxBytes = 900 * 1024,
        )
        val optWide = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(compWide, 0, compWide.size, optWide)
        assertTrue("Ultra-wide width must be <= 512", optWide.outWidth <= 512)
        assertTrue("Ultra-wide height must be >= 1", optWide.outHeight >= 1)
        assertTrue("Ultra-wide size must be <= 900KB", compWide.size <= 900 * 1024)

        // Ultra-tall
        val ultraTallBytes = createSyntheticBitmap(20, 4000, Color.GRAY)
        val compTall = imageCompressor.compressByteArray(
            rawBytes = ultraTallBytes,
            maxDimension = 512,
            maxBytes = 900 * 1024,
        )
        val optTall = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(compTall, 0, compTall.size, optTall)
        assertTrue("Ultra-tall height must be <= 512", optTall.outHeight <= 512)
        assertTrue("Ultra-tall width must be >= 1", optTall.outWidth >= 1)
        assertTrue("Ultra-tall size must be <= 900KB", compTall.size <= 900 * 1024)
    }

    @Test
    fun testTightByteBudgetQualityDegradation() = runTest(testDispatcher) {
        val smoothImageBytes = createSyntheticBitmap(800, 800, Color.BLACK)
        val tightBudget = 25 * 1024 // 25KB
        val compressed = imageCompressor.compressByteArray(
            rawBytes = smoothImageBytes,
            maxDimension = 512,
            maxBytes = tightBudget,
        )

        assertNotNull(compressed)
        assertTrue("Output size ${compressed.size} must be <= $tightBudget", compressed.size <= tightBudget)
    }

    @Test
    fun testImpossiblySmallBudgetThrowsIllegalStateException() = runTest(testDispatcher) {
        val imageBytes = createSyntheticBitmap(500, 500, Color.WHITE)

        var threw = false
        try {
            imageCompressor.compressByteArray(
                rawBytes = imageBytes,
                maxDimension = 512,
                maxBytes = 50, // 50 bytes cannot fit JPEG headers
            )
        } catch (e: IllegalStateException) {
            threw = true
            assertTrue(e.message!!.contains("exceeds maximum allowed size"))
        }
        assertTrue("Should throw IllegalStateException on impossible budget", threw)
    }

    @Test
    fun testEmptyBytesRejection() = runTest(testDispatcher) {
        var threw = false
        try {
            imageCompressor.compressByteArray(byteArrayOf())
        } catch (e: IllegalArgumentException) {
            threw = true
            assertTrue(e.message!!.contains("cannot be empty"))
        }
        assertTrue("Empty byte array must throw IllegalArgumentException", threw)
    }





    @Test
    fun testZeroByteStreamUri() = runTest(testDispatcher) {
        val emptyFile = File(context.cacheDir, "empty_image_test.jpg")
        emptyFile.writeBytes(byteArrayOf())
        val uri = Uri.fromFile(emptyFile)

        val result = imageCompressor.compressAvatar(uri)
        assertTrue("Compressing empty URI must fail", result.isFailure)
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun testNonExistentUri() = runTest(testDispatcher) {
        val nonExistentFile = File(context.cacheDir, "non_existent_file_${System.currentTimeMillis()}.jpg")
        val uri = Uri.fromFile(nonExistentFile)

        val result = imageCompressor.compressAvatar(uri)
        assertTrue("Compressing non-existent URI must fail", result.isFailure)
    }
}
