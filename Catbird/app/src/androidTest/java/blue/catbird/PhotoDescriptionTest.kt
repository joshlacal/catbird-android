package blue.catbird

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.net.Uri
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import blue.catbird.feature.composer.ComposerPostCard
import blue.catbird.feature.composer.PhotoDescriptionDialog
import blue.catbird.feature.composer.state.ComposerAction
import blue.catbird.feature.composer.state.ComposerImageRef
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.feature.composer.state.composerReduce
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class PhotoDescriptionTest {
    @get:Rule val ui = createComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    private fun photo(boat: Boolean): ComposerImageRef {
        val id = if (boat) "boat" else "sky"
        val file = File(context.cacheDir, "photo-alt-$id.png")
        val bitmap = Bitmap.createBitmap(640, 400, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val sky = if (boat) 0xff644276 else 0xff196EA6
        paint.shader = LinearGradient(0f, 0f, 0f, 300f, sky.toInt(), 0xffffbb7e.toInt(), Shader.TileMode.CLAMP)
        canvas.drawPaint(paint)
        paint.shader = null
        paint.color = 0xffffe2a4.toInt()
        canvas.drawCircle(462f, 206f, 58f, paint)
        paint.color = 0xff353457.toInt()
        canvas.drawCircle(18f, 493f, 287f, paint)
        canvas.drawCircle(604f, 491f, 261f, paint)
        paint.color = 0xff386c83.toInt()
        canvas.drawRect(0f, 280f, 640f, 400f, paint)
        if (boat) {
            paint.color = 0xff11273b.toInt()
            canvas.drawRoundRect(208f, 305f, 377f, 331f, 15f, 15f, paint)
            canvas.drawRect(289f, 108f, 295f, 316f, paint)
            paint.color = 0xfffff2d2.toInt()
            val sails =
                Path().apply {
                    moveTo(300f, 104f)
                    lineTo(382f, 289f)
                    lineTo(300f, 289f)
                    close()
                    moveTo(283f, 149f)
                    lineTo(195f, 289f)
                    lineTo(283f, 289f)
                    close()
                }
            canvas.drawPath(sails, paint)
        }
        file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
        return ComposerImageRef(id, Uri.fromFile(file).toString(), altText = if (boat) "A sailboat" else "")
    }

    private fun capture(name: String) {
        val args = InstrumentationRegistry.getArguments()
        if (args.getString("expressiveScreenshots") != "true") return
        val run = args.getString("screenshotRun").orEmpty()
        val device = UiDevice.getInstance(instrumentation)
        if (name == "typing" && args.getString("expectCompactPreview") == "true") {
            val previews = ui.onAllNodesWithContentDescription("Photo preview")
            ui.waitUntil(30_000) {
                val node = previews.fetchSemanticsNodes().singleOrNull()
                node != null && node.boundsInRoot.height <= with(node.layoutInfo.density) { 64.dp.roundToPx() }
            }
        }
        ui.waitForIdle()
        device.waitForIdle(1800)
        captureExpressiveScreen(name, ui.onNode(isDialog()))
        assertTrue(device.takeScreenshot(File(context.cacheDir, "expressive/$run/$name-screen.png")))
    }

    private fun openEditor(): () -> ComposerThreadState {
        val post = ComposerPostDraft(id = "first", text = "On the lake", images = listOf(photo(false), photo(true)))
        val other = post.copy(id = "second", text = "Other post")
        val thread = mutableStateOf(ComposerThreadState(posts = listOf(post, other), activePostIndex = 1))
        val target = mutableStateOf<String?>(null)
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                Surface {
                    ComposerPostCard(
                        post = thread.value.posts.first(),
                        isActive = false,
                        isThread = true,
                        onFocus = {},
                        onTextChange = { _, _, _ -> },
                        onRemoveSticker = {},
                        onRemovePost = {},
                        onRemoveImage = {},
                        onEditAlt = { id, _ -> target.value = id },
                        onEditVideoAlt = {},
                        onEditVideoCaptions = {},
                        onEditGifAlt = {},
                        onCropImage = {},
                        onPhotoSticker = {},
                        onRemoveVideo = {},
                        onRemoveGif = {},
                        onRemoveLink = {},
                        onRemoveQuote = {},
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                    )
                }
                target.value?.let { id ->
                    PhotoDescriptionDialog(
                        thread = thread.value,
                        postId = post.id,
                        imageId = id,
                        onSave = { thread.value = composerReduce(thread.value, it) },
                        onDismiss = { target.value = null },
                    )
                }
            }
        }
        val edit =
            SemanticsMatcher("Edit photo 2") {
                it.config.getOrNull(SemanticsActions.OnClick)?.label == "Edit description for photo 2 of 2"
            }
        ui
            .onNode(edit)
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
        return { thread.value }
    }

    @Test
    fun imageDescription() {
        val thread = openEditor()
        val original = ui.runOnIdle { thread() }
        ui.onNodeWithText("Photo 2 of 2").assertIsDisplayed()
        ui.waitUntil(30_000) { ui.onAllNodesWithContentDescription("Photo preview").fetchSemanticsNodes().isNotEmpty() }
        val preview =
            ui
                .onNodeWithContentDescription("Photo preview")
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .boundsInRoot
        val field = ui.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).assertTextContains("A sailboat")
        capture("description")
        field.performClick().performTextReplacement("A sailboat on a lake at sunset.")
        capture("typing")
        val compact =
            ui
                .onNodeWithContentDescription("Photo preview")
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .boundsInRoot
        assertTrue(compact.height <= preview.height)
        field.assertIsDisplayed()
        val cancel =
            ui
                .onNodeWithText("Cancel")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assertWidthIsAtLeast(48.dp)
        val save =
            ui
                .onNodeWithText("Save")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assertWidthIsAtLeast(48.dp)
        val first = cancel.fetchSemanticsNode()
        val gap = save.fetchSemanticsNode().boundsInRoot.left - first.boundsInRoot.right
        assertTrue(gap >= with(first.layoutInfo.density) { 8.dp.roundToPx() })
        save.performClick()
        ui.onNode(isDialog()).assertDoesNotExist()
        ui.runOnIdle {
            val edited = thread().posts.first()
            val initial = original.posts.first()
            assertEquals("A sailboat on a lake at sunset.", edited.images[1].altText)
            assertEquals(initial.images.first(), edited.images.first())
            assertEquals(original.activePost, thread().activePost)
        }
    }

    @Test
    fun restorationAndReorderKeepEditsLocalUntilSave() {
        val post = ComposerPostDraft(id = "post", images = listOf(photo(true), photo(false)))
        val state = mutableStateOf(ComposerThreadState(posts = listOf(post)))
        val restore = StateRestorationTester(ui)
        var dismissed = false
        restore.setContent {
            CatbirdTheme {
                PhotoDescriptionDialog(state.value, "post", "boat", { error("Cancelled") }, { dismissed = true })
            }
        }
        ui.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextReplacement("Still editing")
        restore.emulateSavedInstanceStateRestore()
        ui.runOnIdle { state.value = composerReduce(state.value, ComposerAction.MoveImage("post", "boat", 1)) }
        ui.onNodeWithText("Photo 2 of 2").assertIsDisplayed()
        ui.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).assertTextContains("Still editing")
        ui.onNodeWithText("Cancel").performClick()
        ui.runOnIdle {
            assertTrue(dismissed)
            val edited = state.value.activePost
            val lastPhoto = edited.images.last()
            assertEquals("A sailboat", lastPhoto.altText)
        }
    }
}
