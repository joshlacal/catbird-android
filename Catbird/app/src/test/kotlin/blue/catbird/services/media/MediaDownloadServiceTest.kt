package blue.catbird.services.media

import android.content.Context
import android.graphics.Bitmap
import android.os.Environment
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
class MediaDownloadServiceTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val service = MediaDownloadService(context, OkHttpClient())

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

    @Test
    @Config(sdk = [29])
    fun downloadAndSaveFromUrl_rejectsNonHttpsSchemesWithoutReadingLocalFiles() = runTest {
        val secretFile = File(context.filesDir, "private_secret.txt").apply {
            writeText("top-secret-token")
        }
        var httpCalls = 0
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                httpCalls += 1
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(byteArrayOf(1, 2, 3).toResponseBody("image/jpeg".toMediaType()))
                    .build()
            }
            .build()
        val svc = MediaDownloadService(context, client)

        val rejected = listOf(
            "file://${secretFile.absolutePath}",
            "http://cdn.bsky.app/image.jpg",
            "jar:file://${secretFile.absolutePath}!/x",
            "content://blue.catbird.fileprovider/shared/secret.png",
            "javascript:alert(1)",
            " https://cdn.bsky.app/image.jpg",
            "",
        )
        for (url in rejected) {
            val res = svc.downloadAndSaveFromUrl(url, "attempt", "image/jpeg")
            assertTrue("Expected failure for '$url'", res.isFailure)
        }
        assertEquals("Rejected non-HTTPS URIs must make zero HTTP calls", 0, httpCalls)
        secretFile.delete()
    }

    @Test
    @Config(sdk = [29])
    fun downloadAndSaveFromUrl_acceptsHttpsAndBlocksNonHttpsRedirectOrOversizedBody() = runTest {
        // 1. Valid HTTPS download succeeds
        val okClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(ByteArray(128) { 0x2A }.toResponseBody("image/jpeg".toMediaType()))
                    .build()
            }
            .build()
        val okSvc = MediaDownloadService(context, okClient, maxDownloadBytes = 512L)
        val okRes = okSvc.downloadAndSaveFromUrl("https://cdn.bsky.app/img.jpg", "valid_img", "image/jpeg")
        assertTrue(okRes.isSuccess)

        // 2. Non-HTTPS redirect (302 not followed because followSslRedirects=false) fails closed
        assertFalse(MediaTransferSecurity.httpsOnlyClient(okClient).followSslRedirects)
        val redirectClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(302)
                    .message("Found")
                    .headers(Headers.headersOf("Location", "http://evil.example/payload"))
                    .body(ByteArray(0).toResponseBody("text/plain".toMediaType()))
                    .build()
            }
            .build()
        val redirectSvc = MediaDownloadService(context, redirectClient, maxDownloadBytes = 512L)
        assertTrue(redirectSvc.downloadAndSaveFromUrl("https://cdn.bsky.app/redirect", "redir", "image/jpeg").isFailure)

        // 3. Unknown-length stream exceeding maxDownloadBytes aborts and cleans up
        val oversizedStreamClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val unknownLenBody = object : ResponseBody() {
                    override fun contentType() = "image/jpeg".toMediaType()
                    override fun contentLength(): Long = -1L
                    override fun source(): BufferedSource = Buffer().write(ByteArray(1024) { 0x55 })
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(unknownLenBody)
                    .build()
            }
            .build()
        val boundedSvc = MediaDownloadService(context, oversizedStreamClient, maxDownloadBytes = 256L)
        val overRes = boundedSvc.downloadAndSaveFromUrl("https://cdn.bsky.app/huge.jpg", "huge_img", "image/jpeg")
        assertTrue("Oversized media stream must fail", overRes.isFailure)
        assertTrue(overRes.exceptionOrNull() is MediaSizeLimitExceededException)
    }

    @Test
    @Config(sdk = [26])
    fun downloadAndSaveFromUrl_cleansPartialFileOnOverflowAndSanitizesTraversalOnLegacySdk() = runTest {
        val picturesCatbird = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
            "Catbird",
        )
        picturesCatbird.listFiles()?.forEach { it.delete() }

        val oversizedClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val unknownLenBody = object : ResponseBody() {
                    override fun contentType() = "image/png".toMediaType()
                    override fun contentLength(): Long = -1L
                    override fun source(): BufferedSource = Buffer().write(ByteArray(1024) { 0x33 })
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(unknownLenBody)
                    .build()
            }
            .build()
        val svc = MediaDownloadService(context, oversizedClient, maxDownloadBytes = 128L)
        val overflow = svc.downloadAndSaveFromUrl("https://cdn.bsky.app/big.png", "overflow_legacy", "image/png")
        assertTrue(overflow.isFailure)
        assertFalse(
            "Partial file must be deleted on size overflow",
            File(picturesCatbird, "overflow_legacy.png").exists(),
        )

        // Traversal in displayName and mimeType cannot escape Pictures/Catbird
        val parentBefore = picturesCatbird.parentFile?.listFiles()?.map { it.name }?.toSet().orEmpty()
        val saveRes = service.saveBytesToGallery(
            bytes = byteArrayOf(1, 2, 3, 4),
            displayName = "../../../escaped_secret",
            mimeType = "image/../../evil",
        )
        assertTrue(saveRes.isSuccess)
        val parentAfter = picturesCatbird.parentFile?.listFiles()?.map { it.name }?.toSet().orEmpty()
        assertEquals("Traversal must not create files in parent directory", parentBefore, parentAfter)
        assertTrue(
            "Sanitized file must reside inside Pictures/Catbird with safe .bin extension",
            File(picturesCatbird, "escaped_secret.bin").exists(),
        )
    }
}
