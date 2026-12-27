package blue.catbird.services.media

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.io.path.createTempDirectory

object ExifTestFixtures {
    enum class QuadrantColor { RED, GREEN, BLUE, YELLOW }

    data class ExpectedOrientation(
        val exifTag: Int,
        val requiresTransform: Boolean,
        val swapsDimensions: Boolean,
        val topLeft: QuadrantColor,
        val topRight: QuadrantColor,
        val bottomLeft: QuadrantColor,
        val bottomRight: QuadrantColor,
    )

    val allEightOrientations: List<ExpectedOrientation> =
        listOf(
            ExpectedOrientation(
                exifTag = ExifInterface.ORIENTATION_NORMAL,
                requiresTransform = false,
                swapsDimensions = false,
                topLeft = QuadrantColor.RED,
                topRight = QuadrantColor.GREEN,
                bottomLeft = QuadrantColor.BLUE,
                bottomRight = QuadrantColor.YELLOW,
            ),
            ExpectedOrientation(
                exifTag = ExifInterface.ORIENTATION_FLIP_HORIZONTAL,
                requiresTransform = true,
                swapsDimensions = false,
                topLeft = QuadrantColor.GREEN,
                topRight = QuadrantColor.RED,
                bottomLeft = QuadrantColor.YELLOW,
                bottomRight = QuadrantColor.BLUE,
            ),
            ExpectedOrientation(
                exifTag = ExifInterface.ORIENTATION_ROTATE_180,
                requiresTransform = true,
                swapsDimensions = false,
                topLeft = QuadrantColor.YELLOW,
                topRight = QuadrantColor.BLUE,
                bottomLeft = QuadrantColor.GREEN,
                bottomRight = QuadrantColor.RED,
            ),
            ExpectedOrientation(
                exifTag = ExifInterface.ORIENTATION_FLIP_VERTICAL,
                requiresTransform = true,
                swapsDimensions = false,
                topLeft = QuadrantColor.BLUE,
                topRight = QuadrantColor.YELLOW,
                bottomLeft = QuadrantColor.RED,
                bottomRight = QuadrantColor.GREEN,
            ),
            ExpectedOrientation(
                exifTag = ExifInterface.ORIENTATION_TRANSPOSE,
                requiresTransform = true,
                swapsDimensions = true,
                topLeft = QuadrantColor.RED,
                topRight = QuadrantColor.BLUE,
                bottomLeft = QuadrantColor.GREEN,
                bottomRight = QuadrantColor.YELLOW,
            ),
            ExpectedOrientation(
                exifTag = ExifInterface.ORIENTATION_ROTATE_90,
                requiresTransform = true,
                swapsDimensions = true,
                topLeft = QuadrantColor.BLUE,
                topRight = QuadrantColor.RED,
                bottomLeft = QuadrantColor.YELLOW,
                bottomRight = QuadrantColor.GREEN,
            ),
            ExpectedOrientation(
                exifTag = ExifInterface.ORIENTATION_TRANSVERSE,
                requiresTransform = true,
                swapsDimensions = true,
                topLeft = QuadrantColor.YELLOW,
                topRight = QuadrantColor.GREEN,
                bottomLeft = QuadrantColor.BLUE,
                bottomRight = QuadrantColor.RED,
            ),
            ExpectedOrientation(
                exifTag = ExifInterface.ORIENTATION_ROTATE_270,
                requiresTransform = true,
                swapsDimensions = true,
                topLeft = QuadrantColor.GREEN,
                topRight = QuadrantColor.YELLOW,
                bottomLeft = QuadrantColor.RED,
                bottomRight = QuadrantColor.BLUE,
            ),
        )

    fun createFourQuadrantBitmap(
        width: Int = 80,
        height: Int = 40,
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint()
        val halfW = width / 2f
        val halfH = height / 2f

        paint.color = Color.RED
        canvas.drawRect(0f, 0f, halfW, halfH, paint)
        paint.color = Color.GREEN
        canvas.drawRect(halfW, 0f, width.toFloat(), halfH, paint)
        paint.color = Color.BLUE
        canvas.drawRect(0f, halfH, halfW, height.toFloat(), paint)
        paint.color = Color.YELLOW
        canvas.drawRect(halfW, halfH, width.toFloat(), height.toFloat(), paint)
        return bitmap
    }

    fun writeJpegWithExif(
        file: File,
        width: Int = 80,
        height: Int = 40,
        orientation: Int = ExifInterface.ORIENTATION_NORMAL,
        includeGps: Boolean = false,
    ): File {
        val bitmap = createFourQuadrantBitmap(width, height)
        try {
            FileOutputStream(file).use { out ->
                assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out))
            }
        } finally {
            bitmap.recycle()
        }
        val exif = ExifInterface(file)
        exif.setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
        if (includeGps) {
            exif.setAttribute(ExifInterface.TAG_GPS_LATITUDE, "37/1,46/1,0/1")
            exif.setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
            exif.setAttribute(ExifInterface.TAG_MAKE, "TestCamera")
        }
        exif.saveAttributes()
        return file
    }

    fun classifyPixel(pixel: Int): QuadrantColor {
        val r = Color.red(pixel)
        val g = Color.green(pixel)
        val b = Color.blue(pixel)
        return when {
            r > 180 && g > 180 && b < 80 -> QuadrantColor.YELLOW
            r > 180 && g < 80 && b < 80 -> QuadrantColor.RED
            g > 180 && r < 80 && b < 80 -> QuadrantColor.GREEN
            b > 180 && r < 80 && g < 80 -> QuadrantColor.BLUE
            else -> error("Unexpected pixel color rgb($r, $g, $b)")
        }
    }

    fun assertQuadrants(
        bitmap: Bitmap,
        expected: ExpectedOrientation,
    ) {
        val w = bitmap.width
        val h = bitmap.height
        assertEquals(
            "Top-left quadrant mismatch for EXIF tag ${expected.exifTag}",
            expected.topLeft,
            classifyPixel(bitmap.getPixel(w / 4, h / 4)),
        )
        assertEquals(
            "Top-right quadrant mismatch for EXIF tag ${expected.exifTag}",
            expected.topRight,
            classifyPixel(bitmap.getPixel((3 * w) / 4, h / 4)),
        )
        assertEquals(
            "Bottom-left quadrant mismatch for EXIF tag ${expected.exifTag}",
            expected.bottomLeft,
            classifyPixel(bitmap.getPixel(w / 4, (3 * h) / 4)),
        )
        assertEquals(
            "Bottom-right quadrant mismatch for EXIF tag ${expected.exifTag}",
            expected.bottomRight,
            classifyPixel(bitmap.getPixel((3 * w) / 4, (3 * h) / 4)),
        )
    }

    fun decodeJpeg(bytes: ByteArray): Bitmap =
        requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size)) {
            "Failed to decode JPEG bytes"
        }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BitmapOrientationTest {
    @Test
    fun `all eight EXIF tags report expected transform requirement and oriented dimensions`() {
        for (spec in ExifTestFixtures.allEightOrientations) {
            assertEquals(
                "requiresOrientationTransform mismatch for tag ${spec.exifTag}",
                spec.requiresTransform,
                requiresOrientationTransform(spec.exifTag),
            )
            val expectedDims = if (spec.swapsDimensions) 40 to 80 else 80 to 40
            assertEquals(
                "orientedDimensions mismatch for tag ${spec.exifTag}",
                expectedDims,
                orientedDimensions(80, 40, spec.exifTag),
            )
        }
        assertFalse(requiresOrientationTransform(ExifInterface.ORIENTATION_UNDEFINED))
        assertEquals(80 to 40, orientedDimensions(80, 40, ExifInterface.ORIENTATION_UNDEFINED))
    }

    @Test
    fun `readExifOrientation reads all eight tags from InputStream and ByteArray`() {
        val tempDir = createTempDirectory(prefix = "exif_read_test").toFile()
        try {
            for (spec in ExifTestFixtures.allEightOrientations) {
                val file = File(tempDir, "exif_${spec.exifTag}.jpg")
                ExifTestFixtures.writeJpegWithExif(file, orientation = spec.exifTag)
                val bytes = file.readBytes()

                assertEquals(spec.exifTag, readExifOrientation(bytes))
                assertEquals(spec.exifTag, readExifOrientation(ByteArrayInputStream(bytes)))
            }
            assertEquals(ExifInterface.ORIENTATION_NORMAL, readExifOrientation(null as java.io.InputStream?))
            assertEquals(ExifInterface.ORIENTATION_NORMAL, readExifOrientation(ByteArray(0)))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `orientFrom transforms pixels and recycles source bitmap for all eight EXIF tags`() {
        val tempDir = createTempDirectory(prefix = "exif_orient_test").toFile()
        try {
            for (spec in ExifTestFixtures.allEightOrientations) {
                val file = File(tempDir, "orient_${spec.exifTag}.jpg")
                ExifTestFixtures.writeJpegWithExif(file, width = 80, height = 40, orientation = spec.exifTag)
                val bytes = file.readBytes()
                val rawBitmap = ExifTestFixtures.decodeJpeg(bytes)

                val oriented = rawBitmap.orientFrom(ByteArrayInputStream(bytes))
                try {
                    if (spec.requiresTransform) {
                        assertNotSame(rawBitmap, oriented)
                        assertTrue("Source bitmap should be recycled for tag ${spec.exifTag}", rawBitmap.isRecycled)
                    } else {
                        assertSame(rawBitmap, oriented)
                        assertFalse(rawBitmap.isRecycled)
                    }

                    val (expectedW, expectedH) = if (spec.swapsDimensions) 40 to 80 else 80 to 40
                    assertEquals(expectedW, oriented.width)
                    assertEquals(expectedH, oriented.height)
                    ExifTestFixtures.assertQuadrants(oriented, spec)
                } finally {
                    if (!oriented.isRecycled) oriented.recycle()
                }
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
