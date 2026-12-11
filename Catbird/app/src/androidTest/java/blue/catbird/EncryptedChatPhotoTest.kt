package blue.catbird

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import blue.catbird.feature.chat.components.DecryptedImageBubble
import blue.catbird.feature.chat.components.EncryptedChatPhoto
import blue.catbird.feature.chat.components.EncryptedChatPhotoViewer
import blue.catbird.mls.MLSImageEmbedData
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class EncryptedChatPhotoTest {
    @get:Rule val ui = createComposeRule()

    @Test fun failedPhotoRetriesOnceAndOpensAccessibleZoomViewer() {
        val description = "Blue triangle over a sand-colored field"
        val bytes = fixtureImage()
        val embed = MLSImageEmbedData("fixture", "", "", "", "image/png", bytes.size, 1600, 1000, description)
        var loads = 0
        ui.setContent {
            var selected by remember { mutableStateOf<EncryptedChatPhoto?>(null) }
            CatbirdTheme {
                DecryptedImageBubble(
                    embed = embed,
                    caption = "Field sketch",
                    captionColor = MaterialTheme.colorScheme.onSurface,
                    onImageClick = { selected = it },
                    loadImageBytes = {
                        loads++
                        if (loads == 1) throw IOException("Simulated unavailable attachment")
                        bytes
                    },
                )
                selected?.let { EncryptedChatPhotoViewer(it) { selected = null } }
            }
        }
        ui.onNodeWithText("Retry photo").assertIsDisplayed().performClick()
        val ready = hasContentDescription(description) and hasClickAction() and isEnabled()
        ui.waitUntil(10_000) { ui.onAllNodes(ready).fetchSemanticsNodes().size == 1 }
        ui.onNode(ready).performClick()
        val zoom = hasContentDescription("Zoom in") and isEnabled()
        ui.waitUntil(10_000) { ui.onAllNodes(zoom).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(zoom).performClick()
        val reset = hasContentDescription("Reset zoom")
        ui.waitUntil(10_000) { ui.onAllNodes(reset).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(reset).assertIsDisplayed()
        captureExpressiveScreen("chat-photo-zoom", ui.onNode(isDialog()))
        ui.onNodeWithContentDescription("Close photo").performClick()
        ui.onNodeWithText("Field sketch").assertIsDisplayed()
        ui.runOnIdle { assertEquals(2, loads) }
    }

    private fun fixtureImage(): ByteArray {
        val bitmap = Bitmap.createBitmap(1600, 1000, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(10f, 10f)
        canvas.drawColor(android.graphics.Color.rgb(229, 202, 144))
        val path =
            android.graphics.Path().apply {
                moveTo(20f, 80f)
                lineTo(82f, 12f)
                lineTo(145f, 80f)
                close()
            }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.rgb(19, 73, 115) }
        canvas.drawPath(path, paint)
        return ByteArrayOutputStream().use { output ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
            bitmap.recycle()
            output.toByteArray()
        }
    }
}
