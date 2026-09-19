package blue.catbird.services.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class ImageCompressorTest {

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

    private fun createTestBitmapBytes(width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val stream = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 90, stream)
        return stream.toByteArray()
    }

    @Test
    fun testCompressByteArrayDownscalesLargeImage() = runTest(testDispatcher) {
        val largeImageBytes = createTestBitmapBytes(1200, 800)
        val compressed = imageCompressor.compressByteArray(
            rawBytes = largeImageBytes,
            maxDimension = 512,
            maxBytes = 900 * 1024,
        )

        assertNotNull(compressed)
        assertTrue(compressed.isNotEmpty())
        assertTrue(compressed.size <= 900 * 1024)

        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(compressed, 0, compressed.size, options)
        assertTrue(options.outWidth <= 512)
        assertTrue(options.outHeight <= 512)
    }

    @Test
    fun testCompressByteArrayPreservesSmallerImage() = runTest(testDispatcher) {
        val smallImageBytes = createTestBitmapBytes(256, 256)
        val compressed = imageCompressor.compressByteArray(
            rawBytes = smallImageBytes,
            maxDimension = 512,
            maxBytes = 900 * 1024,
        )

        assertNotNull(compressed)
        assertTrue(compressed.isNotEmpty())
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(compressed, 0, compressed.size, options)
        assertEquals(256, options.outWidth)
        assertEquals(256, options.outHeight)
    }

    @Test
    fun testCompressByteArrayEnforcesMaxBytes() = runTest(testDispatcher) {
        val largeImageBytes = createTestBitmapBytes(800, 800)
        val maxTargetBytes = 30 * 1024 // 30KB
        val compressed = imageCompressor.compressByteArray(
            rawBytes = largeImageBytes,
            maxDimension = 512,
            maxBytes = maxTargetBytes,
        )

        assertNotNull(compressed)
        assertTrue(compressed.size <= maxTargetBytes)
    }

    @Test
    fun testCompressByteArrayRejectsEmptyBytes() = runTest(testDispatcher) {
        var threw = false
        try {
            imageCompressor.compressByteArray(byteArrayOf())
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun testCompressAvatarFromUri() = runTest(testDispatcher) {
        val testBytes = createTestBitmapBytes(600, 600)
        val tempFile = File(context.cacheDir, "test_avatar_input.jpg")
        tempFile.writeBytes(testBytes)
        val uri = Uri.fromFile(tempFile)

        val result = imageCompressor.compressAvatar(uri, maxDimension = 512)
        assertTrue(result.isSuccess)
        val compressed = result.getOrThrow()
        assertTrue(compressed.isNotEmpty())

        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(compressed, 0, compressed.size, options)
        assertTrue(options.outWidth <= 512)
        assertTrue(options.outHeight <= 512)
    }
}
