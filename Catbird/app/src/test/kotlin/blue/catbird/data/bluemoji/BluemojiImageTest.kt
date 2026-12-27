package blue.catbird.data.bluemoji

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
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

    @Test
    fun texturedPhotoFitsStickerBudgetWithoutLosingRatioOrAlpha() {
        for (height in listOf(512, 448)) {
            val data = detailedPhoto(height)
            assertTrue(data.size in 512_001..32_000_000)
            val (inline, large) = renderBluemoji(data, true)
            assertTrue(inline.size in 1..128_000)
            val small = BitmapFactory.decodeByteArray(inline, 0, inline.size)
            assertEquals(128, small.width)
            assertEquals(height / 4, small.height)
            small.recycle()
            val full = requireNotNull(large)
            assertTrue(full.size in 1..512_000)
            val sticker = BitmapFactory.decodeByteArray(full, 0, full.size)
            println("PNG 512x$height (${data.size} bytes) -> ${sticker.width}x${sticker.height} (${full.size} bytes)")
            assertTrue(sticker.width in listOf(448, 384, 352))
            assertEquals(sticker.width * height / 512, sticker.height)
            assertEquals(0, Color.alpha(sticker.getPixel(0, 0)))
            assertEquals(255, Color.alpha(sticker.getPixel(sticker.width / 2, sticker.height / 2)))
            sticker.recycle()
        }
    }

    @Test
    fun extremePortraitRetainsAtLeastOnePixelAcross() {
        val input = Bitmap.createBitmap(1, 1024, Bitmap.Config.ARGB_8888)
        val stream = ByteArrayOutputStream()
        check(input.compress(Bitmap.CompressFormat.PNG, 100, stream))
        input.recycle()
        val (small, large) = renderBluemoji(stream.toByteArray(), true)
        for ((encoded, height) in listOf(small to 128, requireNotNull(large) to 512)) {
            val bitmap = BitmapFactory.decodeByteArray(encoded, 0, encoded.size)
            assertEquals(1, bitmap.width)
            assertEquals(height, bitmap.height)
            bitmap.recycle()
        }
    }

    // Same deterministic three-channel texture and clear left edge as BluemojiKit.
    private fun detailedPhoto(height: Int): ByteArray {
        var seed = 42
        val pixels =
            IntArray(512 * height) { index ->
                if (index % 512 < 32) {
                    Color.TRANSPARENT
                } else {
                    seed = 1_664_525 * seed + 1_013_904_223
                    Color.rgb((seed ushr 8) and 255, (seed ushr 16) and 255, seed ushr 24)
                }
            }
        val image = Bitmap.createBitmap(pixels, 512, height, Bitmap.Config.ARGB_8888)
        val output = ByteArrayOutputStream()
        check(image.compress(Bitmap.CompressFormat.PNG, 100, output))
        image.recycle()
        return output.toByteArray()
    }
}
