package blue.catbird.services.posting

import android.graphics.Bitmap
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PostingServiceThumbnailDecodeTest {
    @Test
    fun `real png passes the bounds decode gate`() {
        val bitmap = Bitmap.createBitmap(8, 4, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        assertTrue(PostingService.hasDecodableImageBounds(out.toByteArray()))
    }

    @Test
    fun `html or truncated bytes labelled image are not uploaded`() {
        assertFalse(PostingService.hasDecodableImageBounds("<html>internal admin</html>".toByteArray()))
        assertFalse(PostingService.hasDecodableImageBounds(ByteArray(0)))
        assertFalse(
            PostingService.hasDecodableImageBounds(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())),
        )
    }
}
