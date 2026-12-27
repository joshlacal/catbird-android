package blue.catbird.services.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import blue.catbird.services.posting.PostingService
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImageOrientationNormalizerTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    /**
     * Creates a 60x30 JPEG with 4 distinct colored quadrants:
     *   TL = RED, TR = GREEN
     *   BL = BLUE, BR = YELLOW
     * and writes the requested EXIF orientation tag.
     */
    private fun createTaggedJpeg(orientation: Int): File {
        val width = 60
        val height = 30
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val color =
                    when {
                        x < width / 2 && y < height / 2 -> Color.RED
                        x >= width / 2 && y < height / 2 -> Color.GREEN
                        x < width / 2 && y >= height / 2 -> Color.BLUE
                        else -> Color.YELLOW
                    }
                bitmap.setPixel(x, y, color)
            }
        }
        val file = tempFolder.newFile("exif_$orientation.jpg")
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 100, out)
        }
        bitmap.recycle()

        ExifInterface(file.absolutePath).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
            saveAttributes()
        }
        return file
    }

    private fun dominantCornerColor(
        bitmap: Bitmap,
        x: Int,
        y: Int,
    ): Int {
        val pixel = bitmap.getPixel(x, y)
        val r = Color.red(pixel)
        val g = Color.green(pixel)
        val b = Color.blue(pixel)
        return when {
            r > 180 && g > 180 && b < 100 -> Color.YELLOW
            r > 180 && g < 100 && b < 100 -> Color.RED
            r < 100 && g > 180 && b < 100 -> Color.GREEN
            r < 100 && g < 100 && b > 180 -> Color.BLUE
            else -> pixel
        }
    }

    @Test
    fun `orientedDimensions swaps width and height for 90, 270, transpose, and transverse`() {
        val swapping =
            listOf(
                ExifInterface.ORIENTATION_ROTATE_90,
                ExifInterface.ORIENTATION_ROTATE_270,
                ExifInterface.ORIENTATION_TRANSPOSE,
                ExifInterface.ORIENTATION_TRANSVERSE,
            )
        val nonSwapping =
            listOf(
                ExifInterface.ORIENTATION_UNDEFINED,
                ExifInterface.ORIENTATION_NORMAL,
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL,
                ExifInterface.ORIENTATION_ROTATE_180,
                ExifInterface.ORIENTATION_FLIP_VERTICAL,
            )

        for (orientation in swapping) {
            assertTrue("Expected swap for $orientation", ImageOrientationNormalizer.swapsDimensions(orientation))
            assertEquals(30 to 60, ImageOrientationNormalizer.orientedDimensions(60, 30, orientation))
        }
        for (orientation in nonSwapping) {
            assertFalse("Did not expect swap for $orientation", ImageOrientationNormalizer.swapsDimensions(orientation))
            assertEquals(60 to 30, ImageOrientationNormalizer.orientedDimensions(60, 30, orientation))
        }
    }

    @Test
    fun `normalize rotates and flips test JPEGs for EXIF orientations 2 through 8`() {
        // Expected (width, height, topLeftColor, topRightColor, bottomLeftColor, bottomRightColor)
        data class Expectation(
            val orientation: Int,
            val expectedWidth: Int,
            val expectedHeight: Int,
            val tl: Int,
            val tr: Int,
            val bl: Int,
            val br: Int,
        )

        val cases =
            listOf(
                Expectation(ExifInterface.ORIENTATION_FLIP_HORIZONTAL, 60, 30, Color.GREEN, Color.RED, Color.YELLOW, Color.BLUE),
                Expectation(ExifInterface.ORIENTATION_ROTATE_180, 60, 30, Color.YELLOW, Color.BLUE, Color.GREEN, Color.RED),
                Expectation(ExifInterface.ORIENTATION_FLIP_VERTICAL, 60, 30, Color.BLUE, Color.YELLOW, Color.RED, Color.GREEN),
                Expectation(ExifInterface.ORIENTATION_TRANSPOSE, 30, 60, Color.RED, Color.BLUE, Color.GREEN, Color.YELLOW),
                Expectation(ExifInterface.ORIENTATION_ROTATE_90, 30, 60, Color.BLUE, Color.RED, Color.YELLOW, Color.GREEN),
                Expectation(ExifInterface.ORIENTATION_TRANSVERSE, 30, 60, Color.YELLOW, Color.GREEN, Color.BLUE, Color.RED),
                Expectation(ExifInterface.ORIENTATION_ROTATE_270, 30, 60, Color.GREEN, Color.YELLOW, Color.RED, Color.BLUE),
            )

        for (case in cases) {
            val file = createTaggedJpeg(case.orientation)
            val bytes = file.readBytes()

            assertEquals(case.orientation, ImageOrientationNormalizer.readOrientation(bytes))
            assertEquals(case.orientation, ImageOrientationNormalizer.readOrientation(file.inputStream()))

            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            assertNotNull(decoded)
            val normalized = ImageOrientationNormalizer.normalize(decoded, bytes)

            assertEquals("width for orientation ${case.orientation}", case.expectedWidth, normalized.width)
            assertEquals("height for orientation ${case.orientation}", case.expectedHeight, normalized.height)
            assertEquals("TL for ${case.orientation}", case.tl, dominantCornerColor(normalized, 4, 4))
            assertEquals("TR for ${case.orientation}", case.tr, dominantCornerColor(normalized, normalized.width - 5, 4))
            assertEquals("BL for ${case.orientation}", case.bl, dominantCornerColor(normalized, 4, normalized.height - 5))
            assertEquals(
                "BR for ${case.orientation}",
                case.br,
                dominantCornerColor(normalized, normalized.width - 5, normalized.height - 5),
            )
            normalized.recycle()
        }
    }

    private fun createPostingService(context: Context): PostingService =
        PostingService(
            atProtoClient = mockk(relaxed = true),
            facetDetector = mockk(relaxed = true),
            sessionManager = mockk(relaxed = true),
            json = kotlinx.serialization.json.Json,
            httpClient = mockk(relaxed = true),
            context = context,
        )

    @Test
    fun `PostingService getImageAspectRatio swaps dimensions for 90 and 270 degree EXIF rotation`() =
        runTest {
            val context: Context = RuntimeEnvironment.getApplication()
            val service = createPostingService(context)

            val rotated90 = createTaggedJpeg(ExifInterface.ORIENTATION_ROTATE_90)
            val ratio90 = service.getImageAspectRatio(Uri.fromFile(rotated90))
            assertNotNull(ratio90)
            assertEquals(30, ratio90!!.width)
            assertEquals(60, ratio90.height)

            val rotated270 = createTaggedJpeg(ExifInterface.ORIENTATION_ROTATE_270)
            val ratio270 = service.getImageAspectRatio(Uri.fromFile(rotated270))
            assertNotNull(ratio270)
            assertEquals(30, ratio270!!.width)
            assertEquals(60, ratio270.height)

            val normal = createTaggedJpeg(ExifInterface.ORIENTATION_NORMAL)
            val ratioNormal = service.getImageAspectRatio(Uri.fromFile(normal))
            assertNotNull(ratioNormal)
            assertEquals(60, ratioNormal!!.width)
            assertEquals(30, ratioNormal.height)
        }

    @Test
    fun `PostingService compressImageBytes normalizes rotated JPEG bytes to upright portrait dimensions`() =
        runTest {
            val context: Context = RuntimeEnvironment.getApplication()
            val service = createPostingService(context)

            val rotated90 = createTaggedJpeg(ExifInterface.ORIENTATION_ROTATE_90)
            val compressed = service.compressImageBytes(rotated90.readBytes())

            val decoded = BitmapFactory.decodeByteArray(compressed, 0, compressed.size)
            assertNotNull(decoded)
            assertEquals(30, decoded.width)
            assertEquals(60, decoded.height)
            assertEquals(Color.BLUE, dominantCornerColor(decoded, 4, 4))
            decoded.recycle()
        }
}
