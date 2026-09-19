package blue.catbird.services.media

import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class MediaDownloadServiceTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val service = MediaDownloadService(context)

    @Test
    @Config(sdk = [29])
    fun saveBytes_usesRelativePath_onQ() = runTest {
        val result = service.saveBytesToGallery(byteArrayOf(1, 2, 3), "test_media_q", "image/png")
        assertTrue(result.isSuccess)
    }

    @Test
    @Config(sdk = [26])
    fun saveBytes_legacyPath_onOreo() = runTest {
        val result = service.saveBytesToGallery(byteArrayOf(1, 2, 3), "test_media_o", "image/png")
        assertTrue(result.isSuccess)
    }

    @Test
    @Config(sdk = [29])
    fun saveBitmap_worksOnQ() = runTest {
        val bitmap = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)
        val result = service.saveBitmapToGallery(bitmap, "test_bitmap_q", "image/jpeg")
        assertTrue(result.isSuccess)
    }

    @Test
    @Config(sdk = [26])
    fun saveBitmap_worksOnOreo() = runTest {
        val bitmap = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)
        val result = service.saveBitmapToGallery(bitmap, "test_bitmap_o", "image/jpeg")
        assertTrue(result.isSuccess)
    }
}
