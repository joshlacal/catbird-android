package blue.catbird.services.posting

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.auth.SessionManager
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.services.media.ExifTestFixtures
import blue.catbird.services.media.ImageCompressor
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PostingServiceImageOrientationTest {
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var service: PostingService

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        service =
            PostingService(
                atProtoClient = mockk<ATProtoClient>(relaxed = true),
                facetDetector = mockk<FacetDetector>(relaxed = true),
                sessionManager = mockk<SessionManager>(relaxed = true),
                json = Json { ignoreUnknownKeys = true },
                httpClient = mockk<OkHttpClient>(relaxed = true),
                context = context,
                imageCompressor = ImageCompressor(context, testDispatcher, testDispatcher),
            )
    }

    @Test
    fun `compressImageBytes rotates small rotated JPEGs instead of returning them unrotated`() =
        runTest(testDispatcher) {
            val file = File(context.cacheDir, "small_rotated_90.jpg")
            ExifTestFixtures.writeJpegWithExif(
                file = file,
                width = 160,
                height = 80,
                orientation = ExifInterface.ORIENTATION_ROTATE_90,
            )
            val rawBytes = file.readBytes()

            val resultBytes = service.compressImageBytes(rawBytes)
            val decoded = ExifTestFixtures.decodeJpeg(resultBytes)
            try {
                assertEquals(80, decoded.width)
                assertEquals(160, decoded.height)
                val rot90Spec = ExifTestFixtures.allEightOrientations.first { it.exifTag == ExifInterface.ORIENTATION_ROTATE_90 }
                ExifTestFixtures.assertQuadrants(decoded, rot90Spec)
            } finally {
                decoded.recycle()
            }
        }

    @Test
    fun `compressImageBytes fast-paths small normal JPEGs without re-encoding`() =
        runTest(testDispatcher) {
            val file = File(context.cacheDir, "small_normal.jpg")
            ExifTestFixtures.writeJpegWithExif(
                file = file,
                width = 160,
                height = 80,
                orientation = ExifInterface.ORIENTATION_NORMAL,
            )
            val rawBytes = file.readBytes()

            val resultBytes = service.compressImageBytes(rawBytes)
            assertSame(rawBytes, resultBytes)
        }

    @Test
    fun `getImageAspectRatio returns post-rotation dimensions for 90, 270, transpose, and transverse tags`() =
        runTest(testDispatcher) {
            for (spec in ExifTestFixtures.allEightOrientations) {
                val file = File(context.cacheDir, "aspect_ratio_${spec.exifTag}.jpg")
                ExifTestFixtures.writeJpegWithExif(
                    file = file,
                    width = 160,
                    height = 80,
                    orientation = spec.exifTag,
                )

                val ratio = service.getImageAspectRatio(Uri.fromFile(file))
                assertNotNull("Expected AspectRatio for tag ${spec.exifTag}", ratio)
                val (expectedW, expectedH) = if (spec.swapsDimensions) 80 to 160 else 160 to 80
                assertEquals("Width mismatch for tag ${spec.exifTag}", expectedW, ratio!!.width)
                assertEquals("Height mismatch for tag ${spec.exifTag}", expectedH, ratio.height)
            }
        }
}
