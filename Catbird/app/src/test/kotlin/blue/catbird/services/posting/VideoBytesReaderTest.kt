package blue.catbird.services.posting

import android.content.ContentResolver
import android.content.res.AssetFileDescriptor
import android.net.Uri
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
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
class VideoBytesReaderTest {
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

        val e = expect<VideoTooLargeException> { VideoBytesReader.read(resolver, uri, maxBytes = 1_000) }

        assertEquals(1_001L, e.sizeBytes)
        verify(exactly = 0) { resolver.openInputStream(any()) }
    }

    @Test
    fun `over-cap content uri with a known length is rejected before reading`() {
        val uri = Uri.parse("content://media/video/9")
        val afd = mockk<AssetFileDescriptor>(relaxed = true)
        every { afd.length } returns 5_000_000L
        every { resolver.openAssetFileDescriptor(uri, "r") } returns afd

        expect<VideoTooLargeException> { VideoBytesReader.read(resolver, uri, maxBytes = 1_000_000) }

        verify(exactly = 0) { resolver.openInputStream(any()) }
    }

    @Test
    fun `exact-length read returns identical bytes`() {
        val payload = ByteArray(300_123) { (it % 251).toByte() }
        val file = tmp.newFile("ok.mp4").apply { writeBytes(payload) }
        val uri = Uri.fromFile(file)
        every { resolver.openInputStream(uri) } answers { FileInputStream(file) }

        assertEquals(payload.size.toLong(), VideoBytesReader.knownLength(resolver, uri))
        assertArrayEquals(payload, VideoBytesReader.read(resolver, uri, maxBytes = 1_000_000))
    }

    @Test
    fun `unknown-length stream within the cap is read fully`() {
        val uri = Uri.parse("content://media/video/1")
        val payload = ByteArray(70_000) { 7 }
        every { resolver.openAssetFileDescriptor(uri, "r") } returns null
        every { resolver.openInputStream(uri) } answers { ByteArrayInputStream(payload) }

        assertArrayEquals(payload, VideoBytesReader.read(resolver, uri, maxBytes = 70_000))
    }

    @Test
    fun `unknown-length stream over the cap aborts without draining it`() {
        val uri = Uri.parse("content://media/video/2")
        val stream = CountingStream(ByteArrayInputStream(ByteArray(10_000_000)))
        every { resolver.openAssetFileDescriptor(uri, "r") } throws java.io.FileNotFoundException()
        every { resolver.openInputStream(uri) } returns stream

        expect<VideoTooLargeException> { VideoBytesReader.read(resolver, uri, maxBytes = 100_000) }

        assertTrue("read ${stream.count} bytes", stream.count <= 100_000 + 64 * 1024)
    }

    @Test
    fun `out of memory becomes a typed too-large-for-device failure`() {
        val uri = Uri.parse("content://media/video/3")
        every { resolver.openAssetFileDescriptor(uri, "r") } returns null
        every { resolver.openInputStream(uri) } throws OutOfMemoryError("heap")

        val e = expect<VideoTooLargeForDeviceException> { VideoBytesReader.read(resolver, uri) }

        assertTrue(e.message!!.contains("too large to upload on this device"))
    }
}
