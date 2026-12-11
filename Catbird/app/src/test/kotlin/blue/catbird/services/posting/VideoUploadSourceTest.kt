package blue.catbird.services.posting

import android.content.ContentResolver
import android.content.res.AssetFileDescriptor
import android.net.Uri
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.FileInputStream
import java.io.InputStream

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class VideoUploadSourceTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val resolver = mockk<ContentResolver>()

    /** Counts bytes handed out so tests can prove how much was (not) read. */
    private class CountingStream(
        private val inner: InputStream,
    ) : InputStream() {
        var count = 0L

        override fun read(): Int = inner.read().also { if (it >= 0) count++ }

        override fun read(
            b: ByteArray,
            off: Int,
            len: Int,
        ): Int = inner.read(b, off, len).also { if (it > 0) count += it }
    }

    private inline fun <reified T : Throwable> expect(block: () -> Unit): T {
        try {
            block()
        } catch (t: Throwable) {
            if (t is T) return t
            throw t
        }
        fail("Expected ${T::class.simpleName}")
        throw IllegalStateException()
    }

    @Test
    fun `over-cap file is rejected before the stream is opened`() {
        val file = tmp.newFile("big.mp4").apply { writeBytes(ByteArray(1_001)) }
        val uri = Uri.fromFile(file)

        val e =
            expect<VideoTooLargeException> {
                VideoUploadSource.open(resolver, uri, tmp.root, maxBytes = 1_000)
            }

        assertEquals(1_001L, e.sizeBytes)
        verify(exactly = 0) { resolver.openInputStream(any()) }
    }

    @Test
    fun `over-cap content uri with a known length is rejected before reading`() {
        val uri = Uri.parse("content://media/video/9")
        val afd = mockk<AssetFileDescriptor>(relaxed = true)
        every { afd.length } returns 5_000_000L
        every { resolver.openAssetFileDescriptor(uri, "r") } returns afd

        expect<VideoTooLargeException> { VideoUploadSource.open(resolver, uri, tmp.root, maxBytes = 1_000_000) }

        verify(exactly = 0) { resolver.openInputStream(any()) }
    }

    @Test
    fun `known-length file streams lazily and reopens identical bytes on each open`() {
        val payload = ByteArray(300_123) { (it % 251).toByte() }
        val file = tmp.newFile("ok.mp4").apply { writeBytes(payload) }
        val uri = Uri.fromFile(file)
        every { resolver.openInputStream(uri) } answers { FileInputStream(file) }

        val source = VideoUploadSource.open(resolver, uri, tmp.root, maxBytes = 1_000_000)

        assertEquals(payload.size.toLong(), source.length)
        verify(exactly = 0) { resolver.openInputStream(any()) }
        assertArrayEquals(payload, source.openStream().use { it.readBytes() })
        assertArrayEquals(payload, source.openStream().use { it.readBytes() })
    }

    @Test
    fun `unknown-length stream within the cap is spooled to a cache file and deleted on close`() {
        val uri = Uri.parse("content://media/video/1")
        val payload = ByteArray(70_000) { 7 }
        every { resolver.openAssetFileDescriptor(uri, "r") } returns null
        every { resolver.openInputStream(uri) } answers { ByteArrayInputStream(payload) }

        val source = VideoUploadSource.open(resolver, uri, tmp.root, maxBytes = 70_000)

        assertEquals(70_000L, source.length)
        assertArrayEquals(payload, source.openStream().use { it.readBytes() })
        assertEquals(1, tmp.root.listFiles()!!.count { it.name.startsWith("video-upload-") })
        source.close()
        assertEquals(0, tmp.root.listFiles()!!.count { it.name.startsWith("video-upload-") })
    }

    @Test
    fun `unknown-length stream over the cap aborts without draining it and leaves no spool file`() {
        val uri = Uri.parse("content://media/video/2")
        val stream = CountingStream(ByteArrayInputStream(ByteArray(10_000_000)))
        every { resolver.openAssetFileDescriptor(uri, "r") } throws java.io.FileNotFoundException()
        every { resolver.openInputStream(uri) } returns stream

        expect<VideoTooLargeException> { VideoUploadSource.open(resolver, uri, tmp.root, maxBytes = 100_000) }

        assertTrue("read ${stream.count} bytes", stream.count <= 100_000 + 64 * 1024)
        assertFalse(tmp.root.listFiles()!!.any { it.name.startsWith("video-upload-") })
    }
}
