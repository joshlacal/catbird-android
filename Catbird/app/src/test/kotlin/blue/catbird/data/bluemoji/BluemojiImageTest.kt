package blue.catbird.data.bluemoji

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BluemojiImageTest {
    @Test
    fun checkedImagesRejectCorruptOrOversizedContentAndReuseSuccessfulReads() =
        runTest {
            val did = "did:plc:w5pfavrjij2ax3ur34tvbkg2"
            val asset = "bafkreid2gz6qqan76e5ixrw2tgrwof5aqhulxj2gqptryn7j7s4og5vepm"
            val item = BluemojiItem("at://$did/blue.moji.collection.item/wave", asset, did, ":wave:", null, mapOf("png_128" to asset))
            var calls = 0
            val engine =
                MockEngine {
                    calls++
                    val bitmap = Bitmap.createBitmap(if (calls == 2) 1025 else 128, 64, Bitmap.Config.ARGB_8888)
                    val stream = ByteArrayOutputStream()
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
                    respond(if (calls == 1) byteArrayOf(42) else stream.toByteArray())
                }
            HttpClient(engine).use { http ->
                val catalog = BluemojiCatalog(http, mockk())
                repeat(2) { assertTrue(runCatching { catalog.imageData(item) }.isFailure) }
                val initial = catalog.imageData(item)
                assertTrue(initial.contentEquals(catalog.imageData(item)))
                assertEquals(3, calls)
            }
        }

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
