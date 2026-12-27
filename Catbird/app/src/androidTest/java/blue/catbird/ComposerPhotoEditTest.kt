package blue.catbird

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import blue.catbird.feature.composer.ComposerPostCard
import blue.catbird.feature.composer.CropImageContract
import blue.catbird.feature.composer.CropResult
import blue.catbird.feature.composer.CropTarget
import blue.catbird.feature.composer.PendingCrop
import blue.catbird.feature.composer.processAndSaveImage
import blue.catbird.feature.composer.rememberCropImage
import blue.catbird.feature.composer.state.ComposerImageRef
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.feature.composer.state.composerReduce
import blue.catbird.theme.CatbirdTheme
import com.yalantis.ucrop.UCrop
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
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
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class ComposerPhotoEditTest {
    @get:Rule val ui = createComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    private fun photo(orientation: Int = ExifInterface.ORIENTATION_NORMAL): File {
        val source = File.createTempFile("composer-test", ".jpg", context.cacheDir)
        val bitmap = Bitmap.createBitmap(320, 160, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLUE)
        canvas.drawRect(0f, 0f, 160f, 160f, Paint().apply { color = Color.RED })
        source.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
        bitmap.recycle()
        ExifInterface(source.path).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
            setAttribute(ExifInterface.TAG_MAKE, "Synthetic Camera")
            setLatLong(45.0, -70.0)
            saveAttributes()
        }
        assertEquals("Synthetic Camera", ExifInterface(source.path).getAttribute(ExifInterface.TAG_MAKE))
        assertTrue(ExifInterface(source.path).latLong != null)
        return source
    }

    private fun assertMetadataRemoved(file: File) {
        val exif = ExifInterface(file.path)
        assertNull(exif.getAttribute(ExifInterface.TAG_MAKE))
        assertNull(exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE))
        assertNull(exif.getAttribute(ExifInterface.TAG_GPS_LONGITUDE))
    }

    @Test
    fun normalizesMirroredAndRotatedCameraPixelsOnce() {
        val orientations =
            listOf(
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL,
                ExifInterface.ORIENTATION_ROTATE_90,
                ExifInterface.ORIENTATION_ROTATE_270,
            )
        for (orientation in orientations) {
            val source = photo(orientation)
            val before = source.readBytes()
            val (file, width, height) = context.processAndSaveImage(Uri.fromFile(source), context.contentResolver)
            assertMetadataRemoved(file)
            val mirrored = orientation == ExifInterface.ORIENTATION_FLIP_HORIZONTAL
            assertEquals(if (mirrored) 320 else 160, width)
            assertEquals(if (mirrored) 160 else 320, height)
            val decoded = BitmapFactory.decodeFile(file.path)
            assertEquals(width, decoded.width)
            assertEquals(height, decoded.height)
            val pixel = decoded.getPixel(20, 20)
            assertEquals(orientation == ExifInterface.ORIENTATION_ROTATE_90, Color.red(pixel) > Color.blue(pixel))
            decoded.recycle()
            assertArrayEquals(before, source.readBytes())
        }
    }

    @Test
    fun pendingCropRetainsPostImageAndSourceAcrossRecreation() {
        val restoration = StateRestorationTester(ui)
        val target = PendingCrop(CropTarget("A", "photo", "file:///camera.jpg"))
        var initial: PendingCrop? = target
        var restored: PendingCrop? = null
        restoration.setContent {
            restored = rememberSaveable(stateSaver = PendingCrop.Saver) { mutableStateOf(initial) }.value
        }
        ui.runOnIdle { initial = null }
        restoration.emulateSavedInstanceStateRestore()
        ui.runOnIdle { assertEquals(target, restored) }
        val destination = target.destination(context)
        destination.writeText("partial")
        assertFalse(checkNotNull(restored).accepts(context, CropResult.Cancelled))
        assertFalse(destination.exists())
    }

    @Test
    fun rejectsRemovedOrChangedPhotoAndDistinguishesCancellation() {
        val target = CropTarget("A", "shared", "old")
        val image = ComposerImageRef("shared", "old")
        val a = ComposerPostDraft(id = "A", images = listOf(image))
        val b = a.copy(id = "B")
        val uri = Uri.parse("file:///crop.jpg")
        val removed = a.copy(images = emptyList())
        val replaced = a.copy(images = listOf(image.copy(uri = "new")))
        for (posts in listOf(listOf(b), listOf(removed, b), listOf(replaced, b))) {
            assertNull(target.cropAction(ComposerThreadState(posts), uri, 20, 30))
        }
        val contract = CropImageContract()
        assertEquals(CropResult.Cancelled, contract.parseResult(Activity.RESULT_CANCELED, null))
        assertEquals(CropResult.Failed, contract.parseResult(Activity.RESULT_OK, null))
        assertEquals(CropResult.Failed, contract.parseResult(UCrop.RESULT_ERROR, null))
    }

    @Test
    fun failedCancelledAndUnexpectedResultsOnlyCleanTheirOwnDestination() {
        val original = photo()
        val before = original.readBytes()
        val uri = Uri.fromFile(original)
        for (result in listOf(CropResult.Cancelled, CropResult.Failed, CropResult.Success(uri))) {
            val crop = PendingCrop(CropTarget("A", "image", uri.toString()))
            val destination = original.copyTo(crop.destination(context))
            assertFalse(crop.accepts(context, result))
            assertFalse(destination.exists())
            assertArrayEquals(before, original.readBytes())
        }
    }

    @Test
    fun replacedTargetDiscardsIntermediateAndUnclaimedOutput() {
        val source = photo()
        val before = source.readBytes()
        val image = ComposerImageRef("image", Uri.fromFile(source).toString(), localRefPath = source.path)
        val post = ComposerPostDraft(id = "A", images = listOf(image))
        val crop = PendingCrop(CropTarget(post.id, image.id, image.uri))
        val input = source.copyTo(crop.destination(context))
        val existing = savedImages()
        var checks = 0
        val applied =
            runBlocking {
                crop.applyTo(context, Dispatchers.IO, {
                    checks++
                    ComposerThreadState(posts = listOf(if (checks == 1) post else post.copy(images = emptyList())))
                }) { error("Stale edit applied") }
            }
        assertEquals(2, checks)
        assertFalse(applied)
        assertFalse(input.exists())
        assertEquals(existing, savedImages())
        assertArrayEquals(before, source.readBytes())
    }

    @Test
    fun corruptOutputCannotReplaceOrDeleteTheDraftSource() {
        val source = photo()
        val before = source.readBytes()
        val image = ComposerImageRef("image", Uri.fromFile(source).toString(), localRefPath = source.path)
        val thread = ComposerThreadState(posts = listOf(ComposerPostDraft(id = "A", images = listOf(image))))
        val crop = PendingCrop(CropTarget("A", image.id, image.uri))
        val input = crop.destination(context)
        input.writeText("not a JPEG")
        val result =
            runCatching {
                runBlocking {
                    crop.applyTo(context, Dispatchers.IO, { thread }) { error("Corrupt edit applied") }
                }
            }
        assertTrue(result.isFailure)
        assertFalse(input.exists())
        assertArrayEquals(before, source.readBytes())
    }

    @Test
    fun cancellingProcessingRemovesOnlyThePendingEdit() {
        val source = photo()
        val before = source.readBytes()
        val image = ComposerImageRef("image", Uri.fromFile(source).toString())
        val thread = ComposerThreadState(posts = listOf(ComposerPostDraft(id = "A", images = listOf(image))))
        val crop = PendingCrop(CropTarget("A", image.id, image.uri))
        val input = source.copyTo(crop.destination(context))
        val existing = savedImages()
        runBlocking {
            val job =
                launch(start = CoroutineStart.UNDISPATCHED) {
                    crop.applyTo(context, Dispatchers.IO, { thread }) { error("Cancelled edit applied") }
                }
            job.cancelAndJoin()
        }
        assertFalse(input.exists())
        assertEquals(existing, savedImages())
        assertArrayEquals(before, source.readBytes())
    }

    private fun savedImages() =
        context.cacheDir
            .listFiles()
            .orEmpty()
            .filter { it.name.startsWith("img_") }
            .toSet()

    @Test
    fun cropInactiveCardWhileSecondPostIsSelected() {
        val source = photo()
        val before = source.readBytes()
        val image = ComposerImageRef("shared", Uri.fromFile(source).toString(), "Two colors", localRefPath = "old")
        val a = ComposerPostDraft(id = "A", text = "First post", images = listOf(image))
        val b = a.copy(id = "B", text = "Second post")
        val thread = ComposerThreadState(posts = listOf(a, b), activePostIndex = 1)
        val pending = cropInactiveCard(a)
        assertEquals(CropTarget("A", image.id, image.uri), pending.target)
        val input = pending.destination(context)
        assertTrue(input.isFile)
        var updated = thread
        val applied =
            runBlocking {
                pending.applyTo(context, Dispatchers.IO, { thread }) { updated = composerReduce(thread, it) }
            }
        assertTrue(applied)
        assertFalse(input.exists())
        val edited = updated.posts[0].images.single()
        val file = File(checkNotNull(Uri.parse(edited.uri).path))
        assertMetadataRemoved(file)
        val decoded = BitmapFactory.decodeFile(file.path)
        val width = decoded.width
        val height = decoded.height
        decoded.recycle()
        assertEquals(b, updated.posts[1])
        assertEquals(1, updated.activePostIndex)
        assertEquals(image.altText, edited.altText)
        assertFalse(edited.uri == image.uri)
        assertNull(edited.localRefPath)
        assertEquals(160, width)
        assertEquals(160, height)
        assertEquals(width, edited.width)
        assertEquals(height, edited.height)
        assertArrayEquals(before, source.readBytes())
    }

    private fun cropInactiveCard(post: ComposerPostDraft): PendingCrop {
        val result = AtomicReference<PendingCrop>()
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                val crop = rememberCropImage({ result.set(it) }, { error("Crop failed") })
                ComposerPostCard(
                    post = post,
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
                    onCropImage = crop,
                    onRemoveVideo = {},
                    onRemoveGif = {},
                    onRemoveLink = {},
                    onRemoveQuote = {},
                )
            }
        }
        val crop = ui.onNodeWithContentDescription("Crop").assertIsDisplayed()
        captureExpressiveScreen("photo-crop-card", ui.onRoot())
        crop.performClick()
        cropSquareInEditor()
        ui.waitUntil(15_000L) { result.get() != null }
        return result.get()
    }

    private fun cropSquareInEditor() {
        val device = UiDevice.getInstance(instrumentation)
        val done = checkNotNull(device.wait(Until.findObject(By.res(context.packageName, "menu_crop")), 30_000L))
        val square = checkNotNull(device.wait(Until.findObject(By.text("1:1")), 15_000L))
        square.click()
        device.waitForIdle()
        val args = InstrumentationRegistry.getArguments()
        if (args.getString("expressiveScreenshots") == "true") {
            val run = args.getString("screenshotRun").orEmpty()
            require(run.all { it.isLetterOrDigit() || it == '-' })
            assertTrue(device.takeScreenshot(File(context.cacheDir, "expressive/$run/photo-editor.png")))
        }
        done.click()
    }
}
