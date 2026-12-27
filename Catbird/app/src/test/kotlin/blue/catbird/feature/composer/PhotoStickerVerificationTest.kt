package blue.catbird.feature.composer

import android.graphics.Bitmap
import blue.catbird.data.bluemoji.BluemojiCatalog
import blue.catbird.data.bluemoji.bluemojiRecord
import blue.catbird.data.bluemoji.toBluemoji
import blue.catbird.petrel.core.types.ATProtoLink
import blue.catbird.petrel.core.types.Blob
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoStickerVerificationTest {
    @Test
    fun onlyDownloadPixelsAfterMatchingTheRecord() =
        runTest {
            val did = "did:plc:w5pfavrjij2ax3ur34tvbkg2"
            val uri = "at://$did/blue.moji.collection.item/legacy"
            val asset = "bafkreid2gz6qqan76e5ixrw2tgrwof5aqhulxj2gqptryn7j7s4og5vepm"
            val png = Blob(ref = ATProtoLink(asset), size = 1024, mimeType = "image/png")
            val view =
                buildJsonObject {
                    bluemojiRecord("wave", "Waving", png, null).forEach { (key, value) -> put(key, value) }
                    put("uri", uri)
                    put("did", did)
                    put("cid", "bafyreigcbejsa3332dexqnqg5t5nx5d46g57u2nndfotuiwjsq3hvsmkfa")
                }
            val item = checkNotNull(view.toBluemoji())
            var downloads = 0
            val engine =
                MockEngine { request ->
                    assertEquals(HttpMethod.Get, request.method)
                    assertNull(request.headers[HttpHeaders.Authorization])
                    assertEquals("moji.blue", request.url.host)
                    if (request.url.encodedPath.endsWith("collection.getItem")) {
                        assertEquals("legacy", request.url.parameters["name"])
                        respond("""{"uri":"$uri","item":$view}""")
                    } else {
                        assertEquals("/img/$did/$asset", request.url.encodedPath)
                        downloads++
                        val stream = ByteArrayOutputStream()
                        val bitmap = Bitmap.createBitmap(128, 64, Bitmap.Config.ARGB_8888)
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
                        respond(stream.toByteArray())
                    }
                }
            HttpClient(engine).use { http ->
                val catalog = BluemojiCatalog(http, mockk())
                assertTrue(runCatching { catalog.photoSticker(item.copy(cid = asset)) }.isFailure)
                assertEquals(0, downloads)
                val sticker = catalog.photoSticker(item.copy(alt = "Stale"))
                assertEquals("Waving", sticker.label)
                assertEquals(1, downloads)
                assertEquals(128, sticker.bitmap.width)
                assertEquals(64, sticker.bitmap.height)
            }
        }
}
