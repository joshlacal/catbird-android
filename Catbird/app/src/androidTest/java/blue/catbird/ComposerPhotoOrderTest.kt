package blue.catbird

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.feature.composer.ComposerPostCard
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
class ComposerPhotoOrderTest {
    @get:Rule val ui = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun photo(index: Int): ComposerImageRef {
        val name = listOf("Dawn", "Noon", "Sunset", "Twilight")[index]
        val sky = listOf(0xFF493C88, 0xFF1374B2, 0xFFC83A39, 0xFF111842)[index].toInt()
        val file = File(context.cacheDir, "order-fixture-$index.png")
        val bitmap = Bitmap.createBitmap(400, 320, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, 0f, 280f, sky, 0xFFFFDBA3.toInt(), Shader.TileMode.CLAMP)
        canvas.drawPaint(paint)
        paint.shader = null
        paint.color = 0xFFFFF5CE.toInt()
        canvas.drawCircle(140f + index * 38f, 176f - index * 15f, 45f, paint)
        paint.color = 0xFF263950.toInt()
        canvas.drawCircle(60f, 535f, 320f, paint)
        paint.color = 0xFF0B203B.toInt()
        canvas.drawCircle(360f, 420f, 220f, paint)
        file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
        return ComposerImageRef(
            name,
            android.net.Uri
                .fromFile(file)
                .toString(),
            altText = name,
        )
    }

    @Test
    fun followPhotoAcrossTheStrip() = verifyOrder(LayoutDirection.Ltr)

    @Test
    fun followPhotoAcrossTheMirroredStrip() = verifyOrder(LayoutDirection.Rtl)

    private fun showPhotos(direction: LayoutDirection): State<ComposerThreadState> {
        val post = ComposerPostDraft(id = "post", text = "A day in four frames", images = (0..3).map(::photo))
        val thread = mutableStateOf(ComposerThreadState(posts = listOf(post)))
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    Surface {
                        ComposerPostCard(
                            post = thread.value.posts.single(),
                            isActive = true,
                            isThread = false,
                            onFocus = {},
                            onTextChange = { _, _, _ -> },
                            onRemoveSticker = {},
                            onRemovePost = {},
                            onRemoveImage = {},
                            onEditAlt = { _, _ -> },
                            onMoveImage = { id, offset ->
                                thread.value = composerReduce(thread.value, ComposerAction.MoveImage(post.id, id, offset))
                            },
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
                }
            }
        }
        return thread
    }

    private fun verifyOrder(direction: LayoutDirection) {
        val thread = showPhotos(direction)
        action(R.string.composer_photo_earlier, 1).assertIsNotEnabled()
        for (number in 1..3) {
            action(R.string.composer_photo_later, number).assertIsDisplayed().performClick()
            ui.runOnIdle {
                assertEquals(
                    "Dawn",
                    thread.value.posts
                        .single()
                        .images[number]
                        .id,
                )
            }
            verifyPosition(number + 1, direction)
            if (number == 1) captureExpressiveScreen("photo-order-$direction", ui.onRoot())
        }
        action(R.string.composer_photo_later, 4).assertIsNotEnabled()
        action(R.string.composer_photo_earlier, 4).performClick()
        verifyPosition(3, direction)
        ui.runOnIdle {
            assertEquals(
                listOf("Noon", "Sunset", "Dawn", "Twilight"),
                thread.value.posts
                    .single()
                    .images
                    .map { it.id },
            )
        }
    }

    private fun action(
        resource: Int,
        number: Int,
    ) = ui.onNodeWithContentDescription(context.getString(resource, number, 4))

    private fun verifyPosition(
        number: Int,
        direction: LayoutDirection,
    ) {
        val photo = ui.onNodeWithContentDescription("Dawn", useUnmergedTree = true).assertIsDisplayed().getUnclippedBoundsInRoot()
        val earlier = action(R.string.composer_photo_earlier, number).assertIsDisplayed().getUnclippedBoundsInRoot()
        val later = action(R.string.composer_photo_later, number).assertIsDisplayed().getUnclippedBoundsInRoot()
        val screen = ui.onRoot().getUnclippedBoundsInRoot()
        assertTrue(
            "Photo $number at $photo must remain fully visible within $screen",
            photo.left >= screen.left && photo.right <= screen.right,
        )
        for (target in listOf(earlier, later)) {
            assertTrue("Control $target", target.width >= 47.9.dp && target.height >= 47.9.dp)
            assertTrue("Photo gap $target", target.top - photo.bottom >= 7.9.dp)
        }
        val gap = if (direction == LayoutDirection.Ltr) later.left - earlier.right else earlier.left - later.right
        assertTrue("Logical direction and gutter", gap >= 7.9.dp)
    }
}
