package blue.catbird.data.bluemoji

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BluemojiImageTest {
    @Test
    fun staticUploadsPreserveRatioAndProvideOnlyRequestedSizes() {
        val input = Bitmap.createBitmap(32, 16, Bitmap.Config.ARGB_8888)
        val stream = ByteArrayOutputStream()
        input.compress(Bitmap.CompressFormat.PNG, 100, stream)
        val (small, full) = renderBluemoji(stream.toByteArray(), true)
        val inline = BitmapFactory.decodeByteArray(small, 0, small.size)
        assertEquals(128, inline.width)
        assertEquals(64, inline.height)
        val large = requireNotNull(full)
        val sticker = BitmapFactory.decodeByteArray(large, 0, large.size)
        assertEquals(512, sticker.width)
        assertEquals(256, sticker.height)
        assertNull(renderBluemoji(stream.toByteArray(), false).second)
        assertThrows(IllegalArgumentException::class.java) { renderBluemoji(byteArrayOf(42), true) }
    }
}
