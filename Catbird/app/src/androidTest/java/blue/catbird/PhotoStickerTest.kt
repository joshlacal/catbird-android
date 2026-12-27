package blue.catbird

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.data.bluemoji.BluemojiItem
import blue.catbird.feature.composer.ComposerPostCard
import blue.catbird.feature.composer.CropTarget
import blue.catbird.feature.composer.PhotoStickerEditor
import blue.catbird.feature.composer.PhotoStickerHost
import blue.catbird.feature.composer.PhotoStickerLayer
import blue.catbird.feature.composer.PhotoStickerSession
import blue.catbird.feature.composer.decodeComposerPhoto
import blue.catbird.feature.composer.drafts.DraftMapper
import blue.catbird.feature.composer.state.ComposerImageRef
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.feature.composer.state.composerReduce
import blue.catbird.theme.CatbirdTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class PhotoStickerTest {
    @get:Rule val ui = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val did = "did:plc:w5pfavrjij2ax3ur34tvbkg2"
    private val item =
        BluemojiItem(
            uri = "at://$did/blue.moji.collection.item/sun",
            cid = "bafyreigcbejsa3332dexqnqg5t5nx5d46g57u2nndfotuiwjsq3hvsmkfa",
            did = did,
            name = ":sun:",
            alt = "Smiling sun",
            inlineFormats = mapOf("png_128" to "bafkreid2gz6qqan76e5ixrw2tgrwof5aqhulxj2gqptryn7j7s4og5vepm"),
        )

    private fun photo(): File {
        val file = File.createTempFile("landscape", ".jpg", context.cacheDir)
        val pixels = Bitmap.createBitmap(720, 480, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        Canvas(pixels).apply {
            drawColor(Color.rgb(87, 171, 217))
            paint.color = Color.rgb(30, 110, 104)
            drawCircle(135f, 780f, 470f, paint)
            paint.color = Color.rgb(34, 142, 115)
            drawCircle(560f, 870f, 520f, paint)
        }
        file.outputStream().use { check(pixels.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
        return file
    }

    private fun sun(): Bitmap {
        val pixels = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        Canvas(pixels).apply {
            paint.color = Color.WHITE
            drawCircle(64f, 64f, 62f, paint)
            paint.color = Color.rgb(255, 206, 60)
            drawCircle(64f, 64f, 56f, paint)
            paint.color = Color.rgb(78, 43, 37)
            drawCircle(44f, 54f, 6f, paint)
            drawCircle(84f, 54f, 6f, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 6f
            drawArc(42f, 54f, 86f, 90f, 15f, 150f, false, paint)
        }
        return pixels
    }

    @Test
    fun rotatedPhotoAndTransparentCornersArePreserved() {
        val source = photo()
        ExifInterface(source.path).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }
        val original = source.readBytes()
        val target = CropTarget("A", "1", Uri.fromFile(source).toString())
        val photo = context.contentResolver.decodeComposerPhoto(Uri.fromFile(source))
        val layer = PhotoStickerLayer(sun(), "Sun")
        val (output, width, height) = layer.render(context, photo)
        assertEquals(480, width)
        assertEquals(720, height)
        val result = BitmapFactory.decodeFile(output.path)
        assertTrue(Color.red(result.getPixel(240, 360)) > 225)
        assertTrue(Color.blue(result.getPixel(150, 270)) > 190)
        assertArrayEquals(original, source.readBytes())
        val replaced = ComposerPostDraft(id = "A", images = listOf(ComposerImageRef("1", "other")))
        assertNull(target.cropAction(ComposerThreadState(listOf(replaced)), Uri.fromFile(output), width, height))
        val edge = layer.transform(photo, dx = -100f, dy = 100f, zoom = 40f)
        assertEquals(1f, edge.scale)
        assertEquals(.5f, edge.x)
    }

    @Test
    fun rejectedResultDropsOnlyTheNewCacheFile() =
        runBlocking {
            val source = photo()
            val before = source.readBytes()
            val target = CropTarget("A", "1", Uri.fromFile(source).toString())
            val session = PhotoStickerSession(target)
            val bitmap = context.contentResolver.decodeComposerPhoto(Uri.fromFile(source))
            val sticker = PhotoStickerLayer(sun(), "Sun")
            assertEquals(sticker, sticker.transform(bitmap, dx = Float.NaN))
            assertEquals(sticker, sticker.transform(bitmap, zoom = Float.POSITIVE_INFINITY))
            lateinit var rejected: File
            val accepted =
                session.save(context, bitmap, sticker) { uri, _, _ ->
                    rejected = File(checkNotNull(uri.path))
                    assertTrue(session.applying)
                    assertTrue(rejected.exists())
                    false
                }
            assertFalse(accepted)
            assertFalse(session.applying)
            assertFalse(rejected.exists())
            assertArrayEquals(before, source.readBytes())
        }

    @Test
    fun editInactivePhotoOnlyOnApply() {
        val source = photo()
        val original = source.readBytes()
        val image = ComposerImageRef("shared", Uri.fromFile(source).toString(), "Green hills", localRefPath = "old")
        val a = ComposerPostDraft(id = "A", text = "First post", images = listOf(image))
        val b = a.copy(id = "B", text = "Second post")
        val initial = ComposerThreadState(posts = listOf(a, b), activePostIndex = 1)
        val thread = mutableStateOf(initial)
        val host = PhotoStickerHost()
        val sun = sun()
        var searches = 0
        val restored = StateRestorationTester(ui)
        restored.setContent {
            ComposerFixture(host, initial, thread, sun) { searches++ }
        }
        captureExpressiveScreen("photo-card", ui.onRoot())
        chooseSticker()
        action("Move sticker up")
        ui.onNodeWithText("Cancel").performClick()
        assertEquals(initial, thread.value)
        assertArrayEquals(original, source.readBytes())
        assertEquals(1, searches)
        chooseSticker()
        val session = checkNotNull(host.editor)
        assertEquals(2, searches)
        checkStickerTools(session, restored)
        captureExpressiveScreen("photo-sticker", ui.onRoot())
        assertEquals(initial, thread.value)
        ui.onNodeWithText("Apply").performClick()
        ui.waitUntil(10_000) { host.editor == null }
        checkDraft(thread.value, image, b)
        assertArrayEquals(original, source.readBytes())
        ui.onNodeWithContentDescription("Applied photo").assertIsDisplayed()
        captureExpressiveScreen("photo-applied", ui.onRoot())
    }

    private fun checkDraft(
        result: ComposerThreadState,
        image: ComposerImageRef,
        b: ComposerPostDraft,
    ) {
        val output =
            result.posts
                .first()
                .images
                .single()
        assertFalse(output.uri == image.uri)
        assertNull(output.localRefPath)
        assertEquals(image.altText, output.altText)
        assertEquals(b, result.posts.last())
        assertEquals(1, result.activePostIndex)
        assertTrue(result.isDirty)
        val saved = DraftMapper.withStableLocalRefs(result)
        val (draft, media) = DraftMapper.toServerDraft(saved, "fixture", "Phone")
        val reopened = DraftMapper.fromServerDraft(draft, media.mapValues { File(checkNotNull(it.value.path)) })
        assertEquals(
            output.uri,
            reopened.posts
                .first()
                .images
                .single()
                .uri,
        )
        assertEquals(
            image.altText,
            reopened.posts
                .first()
                .images
                .single()
                .altText,
        )
        assertEquals(
            image.uri,
            reopened.posts
                .last()
                .images
                .single()
                .uri,
        )
    }

    private fun checkStickerTools(
        session: PhotoStickerSession,
        restored: StateRestorationTester,
    ) {
        val start = session.layer
        ui.onNodeWithTag("sticker-photo").performTouchInput {
            swipe(center, center + Offset(width * .2f, -height * .1f))
        }
        ui.runOnIdle { assertTrue(checkNotNull(session.layer).x > .6f) }
        action("Undo")
        assertEquals(start, session.layer)
        ui.onNodeWithTag("sticker-photo").performTouchInput {
            val offset = Offset(width * .1f, 0f)
            pinch(center - offset, center - offset * 2f, center + offset, center + offset * 2f)
        }
        ui.runOnIdle { assertTrue(checkNotNull(session.layer).scale > .6f) }
        action("Undo")
        assertEquals(start, session.layer)
        action("Move sticker right")
        action("Enlarge sticker")
        action("Rotate sticker clockwise")
        val edited = checkNotNull(session.layer)
        assertEquals(1, edited.turns)
        assertEquals(.5f, edited.scale)
        action("Remove sticker")
        ui.onNodeWithText("Apply").assertIsNotEnabled()
        action("Undo")
        assertEquals(edited, session.layer)
        restored.emulateSavedInstanceStateRestore()
        awaitPhoto()
        assertEquals(edited, session.layer)
        action("Undo")
        action("Move sticker up")
    }

    @Composable
    private fun ComposerFixture(
        host: PhotoStickerHost,
        initial: ComposerThreadState,
        thread: MutableState<ComposerThreadState>,
        sun: Bitmap,
        onSearch: () -> Unit,
    ) {
        CatbirdTheme(dynamicColor = false) {
            val session = host.editor
            if (session == null) {
                Column {
                    ComposerPostCard(
                        post = thread.value.posts.first(),
                        isActive = false,
                        isThread = true,
                        onFocus = {},
                        onTextChange = { _, _, _ -> },
                        onRemoveSticker = {},
                        onRemovePost = {},
                        onRemoveImage = {},
                        onEditAlt = { _, _ -> },
                        onEditVideoAlt = {},
                        onEditVideoCaptions = {},
                        onEditGifAlt = {},
                        onCropImage = {},
                        onPhotoSticker = { host.editor = PhotoStickerSession(it) },
                        onRemoveVideo = {},
                        onRemoveGif = {},
                        onRemoveLink = {},
                        onRemoveQuote = {},
                    )
                    if (thread.value != initial) {
                        val path =
                            Uri
                                .parse(
                                    thread.value.posts
                                        .first()
                                        .images
                                        .single()
                                        .uri,
                                ).path
                        Image(BitmapFactory.decodeFile(path).asImageBitmap(), "Applied photo", Modifier.fillMaxWidth())
                    }
                }
            } else {
                PhotoStickerEditor(
                    editor = session,
                    search = {
                        onSearch()
                        listOf(item)
                    },
                    thumbnail = { sun },
                    load = { PhotoStickerLayer(sun, "Smiling sun") },
                    apply = { uri, width, height ->
                        val action = checkNotNull(session.target.cropAction(thread.value, uri, width, height))
                        thread.value = composerReduce(thread.value, action)
                        true
                    },
                    dismiss = { host.editor = null },
                )
            }
        }
    }

    private fun action(label: String) {
        ui
            .onNodeWithContentDescription(label)
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
    }

    private fun awaitPhoto() {
        ui.waitUntil(10_000) { ui.onAllNodes(hasTestTag("sticker-photo")).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun chooseSticker() {
        ui.onNodeWithContentDescription("Add sticker to photo 1").performClick()
        awaitPhoto()
        ui.onNodeWithTag("photo-sticker-query").performTextInput("sun")
        ui.onNodeWithContentDescription("Search Bluemoji").performClick()
        ui.onNodeWithText(":sun:").assertIsDisplayed()
        captureExpressiveScreen("photo-search", ui.onRoot())
        ui.onNodeWithText(":sun:").performClick()
        ui.waitUntil(10_000) { hostReady() }
    }

    private fun hostReady() = ui.onAllNodes(hasTestTag("photo-sticker-query")).fetchSemanticsNodes().isEmpty()
}
