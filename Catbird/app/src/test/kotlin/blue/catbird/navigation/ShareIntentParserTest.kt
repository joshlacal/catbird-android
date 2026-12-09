package blue.catbird.navigation

import android.app.Application
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ShareIntentParserTest {

    @Test
    fun `ACTION_SEND text produces composer route without openGallery`() {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "Hello from share sheet")
        }

        val parsed = ShareIntentParser.parse(intent)
        assertNotNull(parsed)
        assertEquals("Hello from share sheet", parsed!!.text)
        assertTrue(parsed.imageUris.isEmpty())
        assertNull(parsed.videoUri)

        val route = ShareIntentParser.toComposerRoute(intent)
        assertNotNull(route)
        assertTrue(route!!.startsWith("post_composer?"))
        assertTrue(route.contains("initialText="))
        assertFalse(route.contains("openGallery=true"))
    }

    @Test
    fun `ACTION_SEND single image extracts EXTRA_STREAM and omits openGallery`() {
        val uri = Uri.parse("content://media/external/images/media/42?foo=a+b,c")
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, "Sunset photo")
        }

        val parsed = ShareIntentParser.parse(intent)!!
        assertEquals("Sunset photo", parsed.text)
        assertEquals(listOf(uri), parsed.imageUris)
        assertNull(parsed.videoUri)

        val route = ShareIntentParser.toComposerRoute(intent)!!
        assertFalse(route.contains("openGallery=true"))
        val encodedParam = Uri.parse("catbird://$route").getQueryParameter("sharedImageUris")
        assertEquals(listOf(uri.toString()), ShareIntentParser.decodeUriList(encodedParam))
    }

    @Test
    fun `ACTION_SEND_MULTIPLE extracts all image URIs in order`() {
        val uris = arrayListOf(
            Uri.parse("content://media/external/images/1"),
            Uri.parse("content://media/external/images/2"),
            Uri.parse("content://media/external/images/3"),
        )
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "image/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        }

        val parsed = ShareIntentParser.parse(intent)!!
        assertEquals(uris, parsed.imageUris)
        assertNull(parsed.videoUri)

        val route = ShareIntentParser.toComposerRoute(intent)!!
        assertFalse(route.contains("openGallery=true"))
        val encodedParam = Uri.parse("catbird://$route").getQueryParameter("sharedImageUris")
        assertEquals(uris.map { it.toString() }, ShareIntentParser.decodeUriList(encodedParam))
    }

    @Test
    fun `ACTION_SEND video extracts videoUri and omits openGallery`() {
        val videoUri = Uri.parse("content://media/external/video/media/99")
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, videoUri)
            putExtra(Intent.EXTRA_TEXT, "Clip caption")
        }

        val parsed = ShareIntentParser.parse(intent)!!
        assertEquals("Clip caption", parsed.text)
        assertEquals(videoUri, parsed.videoUri)
        assertTrue(parsed.imageUris.isEmpty())

        val route = ShareIntentParser.toComposerRoute(intent)!!
        assertFalse(route.contains("openGallery=true"))
        val encodedParam = Uri.parse("catbird://$route").getQueryParameter("sharedVideoUri")
        assertEquals(videoUri.toString(), ShareIntentParser.decodeSingleUri(encodedParam))
    }

    @Test
    fun `ClipData fallback extracts media URIs when EXTRA_STREAM is absent`() {
        val uri1 = Uri.parse("content://com.example.provider/img1.jpg")
        val uri2 = Uri.parse("content://com.example.provider/img2.jpg")
        val clip = ClipData.newRawUri("images", uri1).apply {
            addItem(ClipData.Item(uri2))
        }
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "image/*"
            clipData = clip
        }

        val parsed = ShareIntentParser.parse(intent)!!
        assertEquals(listOf(uri1, uri2), parsed.imageUris)
    }

    @Test
    fun `rejects non-content URI schemes including file and android resource in shared media`() {
        val unsafeUris = listOf(
            "https://evil.example/payload.jpg",
            "file:///data/user/0/blue.catbird/databases/catbird.db",
            "file:///sdcard/DCIM/photo.jpg",
            "android.resource://blue.catbird/raw/secret",
        )
        for (raw in unsafeUris) {
            val imageIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/jpeg"
                putExtra(Intent.EXTRA_STREAM, Uri.parse(raw))
            }
            val parsedImage = ShareIntentParser.parse(imageIntent)!!
            assertTrue("Expected $raw to be rejected for image share", parsedImage.imageUris.isEmpty())
            assertNull("Expected $raw to be rejected as video", parsedImage.videoUri)

            val videoIntent = Intent(Intent.ACTION_SEND).apply {
                type = "video/mp4"
                putExtra(Intent.EXTRA_STREAM, Uri.parse(raw))
            }
            val parsedVideo = ShareIntentParser.parse(videoIntent)!!
            assertNull("Expected $raw to be rejected for video share", parsedVideo.videoUri)

            val encodedList = ShareIntentParser.encodeUriList(listOf(raw))
            assertTrue("Expected decodeUriList to reject $raw", ShareIntentParser.decodeUriList(encodedList).isEmpty())

            val encodedSingle = ShareIntentParser.encodeSingleUri(raw)
            assertNull("Expected decodeSingleUri to reject $raw", ShareIntentParser.decodeSingleUri(encodedSingle))
        }
    }

    @Test
    fun `non-share intent returns null`() {
        assertNull(ShareIntentParser.parse(Intent(Intent.ACTION_VIEW, Uri.parse("https://bsky.app"))))
        assertNull(ShareIntentParser.toComposerRoute(Intent(Intent.ACTION_MAIN)))
    }
}
