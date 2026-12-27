package blue.catbird.services.media

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImageCompressorOrientationTest {
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var imageCompressor: ImageCompressor

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        imageCompressor =
            ImageCompressor(
                context = context,
                defaultDispatcher = testDispatcher,
                ioDispatcher = testDispatcher,
            )
    }

    @Test
    fun `compressByteArray bakes all eight EXIF orientation tags and strips EXIF metadata`() =
        runTest(testDispatcher) {
            for (spec in ExifTestFixtures.allEightOrientations) {
                val inputFile = File(context.cacheDir, "byte_array_exif_${spec.exifTag}.jpg")
                ExifTestFixtures.writeJpegWithExif(
                    file = inputFile,
                    width = 160,
                    height = 80,
                    orientation = spec.exifTag,
                    includeGps = true,
                )

                val compressedBytes =
                    imageCompressor.compressByteArray(
                        rawBytes = inputFile.readBytes(),
                        maxDimension = 512,
                        maxBytes = 900 * 1024,
                    )

                val decoded = ExifTestFixtures.decodeJpeg(compressedBytes)
                try {
                    val (expectedW, expectedH) = if (spec.swapsDimensions) 80 to 160 else 160 to 80
                    assertEquals("Width mismatch for tag ${spec.exifTag}", expectedW, decoded.width)
                    assertEquals("Height mismatch for tag ${spec.exifTag}", expectedH, decoded.height)
                    ExifTestFixtures.assertQuadrants(decoded, spec)
                } finally {
                    decoded.recycle()
                }

                val outExif = ExifInterface(ByteArrayInputStream(compressedBytes))
                assertEquals(
                    ExifInterface.ORIENTATION_UNDEFINED,
                    outExif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED),
                )
                assertNull(outExif.getAttribute(ExifInterface.TAG_GPS_LATITUDE))
                assertNull(outExif.getAttribute(ExifInterface.TAG_MAKE))
            }
        }

    @Test
    fun `compressImage from Uri bakes all eight EXIF orientation tags and returns post-rotation dimensions`() =
        runTest(testDispatcher) {
            for (spec in ExifTestFixtures.allEightOrientations) {
                val inputFile = File(context.cacheDir, "uri_exif_${spec.exifTag}.jpg")
                ExifTestFixtures.writeJpegWithExif(
                    file = inputFile,
                    width = 160,
                    height = 80,
                    orientation = spec.exifTag,
                    includeGps = true,
                )

                val result =
                    imageCompressor.compressImage(
                        uri = Uri.fromFile(inputFile),
                        maxDimension = 2048,
                        maxBytes = 1_000_000,
                    )
                assertTrue("Expected success for tag ${spec.exifTag}", result.isSuccess)
                val compressed = result.getOrThrow()

                val (expectedW, expectedH) = if (spec.swapsDimensions) 80 to 160 else 160 to 80
                assertEquals("Returned width mismatch for tag ${spec.exifTag}", expectedW, compressed.width)
                assertEquals("Returned height mismatch for tag ${spec.exifTag}", expectedH, compressed.height)

                val decoded = ExifTestFixtures.decodeJpeg(compressed.bytes)
                try {
                    assertEquals(expectedW, decoded.width)
                    assertEquals(expectedH, decoded.height)
                    ExifTestFixtures.assertQuadrants(decoded, spec)
                } finally {
                    decoded.recycle()
                }

                val outExif = ExifInterface(ByteArrayInputStream(compressed.bytes))
                assertNull(outExif.getAttribute(ExifInterface.TAG_GPS_LATITUDE))
                assertNull(outExif.getAttribute(ExifInterface.TAG_MAKE))
            }
        }
}
