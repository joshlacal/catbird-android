package blue.catbird.services.media

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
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
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class MediaShareServiceTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        File(context.cacheDir, "shared_media").listFiles()?.forEach { it.delete() }
    }

    @Test
    fun shareMediaFromUrl_rejectsFileAndHttpUrisWithoutReadingLocalFiles() = runTest {
        val secretFile = File(context.filesDir, "private_auth.xml").apply {
            writeText("secret-session-cookie")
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
        val shareService = MediaShareService(context, client, maxShareBytes = 1024L)

        val rejected = listOf(
            "file://${secretFile.absolutePath}",
            "http://cdn.bsky.app/img.jpg",
            "jar:file://${secretFile.absolutePath}!/a",
            "content://blue.catbird.fileprovider/shared/a.jpg",
            "https://",
        )
        for (url in rejected) {
            val res = shareService.shareMediaFromUrl(url, "image/jpeg")
            assertTrue("Expected failure for '$url'", res.isFailure)
        }
        assertEquals(0, httpCalls)
        assertTrue(
            "No files may be written to shared_media for rejected URIs",
            shareService.getShareCacheDir().listFiles().orEmpty().isEmpty(),
        )
        secretFile.delete()
    }

    @Test
    fun shareMediaFromUrl_abortsAndDeletesPartialFileWhenExceedingSizeCap() = runTest {
        val oversizedClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val unknownLenBody = object : ResponseBody() {
                    override fun contentType() = "image/jpeg".toMediaType()
                    override fun contentLength(): Long = -1L
                    override fun source(): BufferedSource = Buffer().write(ByteArray(2048) { 0x7F })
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
        val shareService = MediaShareService(context, oversizedClient, maxShareBytes = 256L)

        val res = shareService.shareMediaFromUrl("https://cdn.bsky.app/oversized.jpg", "image/jpeg")
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull() is MediaSizeLimitExceededException)
        assertTrue(
            "Oversized share download must delete partial cache file",
            shareService.getShareCacheDir().listFiles().orEmpty().isEmpty(),
        )
    }

    @Test
    fun resolveConfinedFileAndShareBytes_preventPathTraversalViaFileNameOrMimeType() = runTest {
        val shareService = MediaShareService(context, OkHttpClient(), maxShareBytes = 1024L)
        val shareDir = shareService.getShareCacheDir().canonicalFile

        val safe1 = MediaTransferSecurity.resolveConfinedFile(
            targetDir = shareDir,
            rawBaseName = "../../outside_secret",
            mimeType = "image/../../sh",
            fallbackPrefix = "share",
        )
        assertEquals(shareDir, safe1.parentFile)
        assertTrue(safe1.canonicalPath.startsWith(shareDir.path + File.separator))
        assertEquals("outside_secret.bin", safe1.name)

        val safe2 = MediaTransferSecurity.resolveConfinedFile(
            targetDir = shareDir,
            rawBaseName = "../..",
            mimeType = "image/webp; charset=utf-8",
            fallbackPrefix = "share",
        )
        assertEquals(shareDir, safe2.parentFile)
        assertTrue(safe2.name.startsWith("share_") && safe2.name.endsWith(".webp"))

        // Attempting shareBytes with traversal filename must never write outside cacheDir/shared_media
        val cacheParentBefore = context.cacheDir.listFiles()?.map { it.name }?.toSet().orEmpty()
        shareService.shareBytes(
            bytes = byteArrayOf(9, 8, 7),
            mimeType = "image/../../evil",
            fileName = "../../escape_share",
        )
        val cacheParentAfter = context.cacheDir.listFiles()?.map { it.name }?.toSet().orEmpty()
        assertEquals(cacheParentBefore, cacheParentAfter)
        assertFalse(File(context.cacheDir, "escape_share.evil").exists())
        assertTrue(File(shareDir, "escape_share.bin").exists())
    }
}
