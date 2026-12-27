package blue.catbird

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import blue.catbird.data.bluemoji.BluemojiItem
import blue.catbird.data.bluemoji.BluemojiPage
import blue.catbird.feature.chat.ChatAttachmentButton
import blue.catbird.feature.chat.ChatBluemojiSheet
import blue.catbird.feature.chat.ChatPhotoSelection
import blue.catbird.feature.chat.MlsComposerSection
import blue.catbird.feature.chat.components.PhotoReviewDialog
import blue.catbird.feature.chat.prepareChatBluemoji
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

@RunWith(AndroidJUnit4::class)
class ChatBluemojiTest {
    @get:Rule val ui = createComposeRule()
    private val did = "did:plc:w5pfavrjij2ax3ur34tvbkg2"
    private val item =
        BluemojiItem(
            uri = "at://$did/blue.moji.collection.item/wave",
            cid = "bafyreigcbejsa3332dexqnqg5t5nx5d46g57u2nndfotuiwjsq3hvsmkfa",
            did = did,
            name = ":wave:",
            alt = "Waving hand",
            stickerFormats = mapOf("png_512" to "bafkreid2gz6qqan76e5ixrw2tgrwof5aqhulxj2gqptryn7j7s4og5vepm"),
            inlineFormats = mapOf("png_128" to "bafkreid2gz6qqan76e5ixrw2tgrwof5aqhulxj2gqptryn7j7s4og5vepm"),
        )
    private val sent = mutableListOf<Pair<String, String>>()
    private var photos = 0
    private val draft = "Meet at the station"

    private fun image(size: Int = 128): ByteArray {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 92f }
        Canvas(bitmap).drawText("👋", 4f, 96f, paint)
        return ByteArrayOutputStream()
            .also {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                bitmap.recycle()
            }.toByteArray()
    }

    private fun showComposer(
        enabled: Boolean = true,
        load: suspend () -> ByteArray = { image() },
    ) {
        val thumbnail = image()
        ui.setContent {
            var selection by remember { mutableStateOf<ChatPhotoSelection.Bluemoji?>(null) }
            CatbirdTheme(dynamicColor = false) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomStart) {
                    Box(Modifier.width(320.dp)) {
                        MlsComposerSection(
                            conversationId = "local-test",
                            initialDraft = { draft },
                            draftRestored = null,
                            onDraftRestoredConsumed = {},
                            onValueChange = {},
                            onSend = { error("Text must not send") },
                            attachmentButton = {
                                ChatAttachmentButton(enabled, { photos++ }) { dismiss ->
                                    ChatBluemojiSheet(
                                        ownerDid = did,
                                        search = { _, _, _ -> BluemojiPage(listOf(item)) },
                                        imageData = { _, sticker ->
                                            assertTrue(sticker)
                                            load()
                                        },
                                        onReview = { selection = it },
                                        onDismiss = dismiss,
                                        imageModel = { thumbnail },
                                    )
                                }
                            },
                            isSending = false,
                            isQuarantined = !enabled,
                        )
                    }
                }
                selection?.let { selected ->
                    PhotoReviewDialog(
                        selection = selected,
                        isSending = false,
                        error = null,
                        onDismiss = { selection = null },
                        onSend = { caption, alt -> sent.add(caption to alt) },
                    )
                }
            }
        }
    }

    private fun awaitText(text: String) {
        ui.waitUntil(15_000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun openPicker() {
        ui
            .onNodeWithContentDescription("Attach")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        ui.onNodeWithText("Photo").assertHeightIsAtLeast(48.dp)
        captureExpressiveScreen("chat-attachments", ui.onNode(isPopup()))
        ui.onNodeWithText("Bluemoji").assertHeightIsAtLeast(48.dp).performClick()
        awaitText(":wave:")
        ui.onNodeWithContentDescription("Publish new Bluemoji").assertDoesNotExist()
        ui.onNodeWithText("Sticker").assertDoesNotExist()
    }

    @Test
    fun reviewDoesNotSendUntilConfirmedAndKeepsAnEditableDescription() {
        showComposer()
        openPicker()
        captureExpressiveScreen("chat-bluemoji-picker", ui.onNode(isDialog()))
        ui.onNodeWithText(":wave:").performClick()
        awaitText("Send Bluemoji")
        ui.onNodeWithText("Waving hand").assertExists()
        ui.onNode(hasText("Caption") and hasSetTextAction()).performTextReplacement("Hello")
        ui.onNode(hasText("Waving hand") and hasSetTextAction()).performTextReplacement("A friendly wave")
        captureExpressiveScreen("chat-bluemoji-review", ui.onNode(isDialog()))
        ui.runOnIdle { assertTrue(sent.isEmpty()) }
        ui.onNodeWithText("Send").assertHeightIsAtLeast(48.dp).performClick()
        ui.runOnIdle { assertEquals(listOf("Hello" to "A friendly wave"), sent) }
    }

    @Test
    fun badImageCanBeRetriedAndCancelPreservesTheTextDraftAndPhotoRoute() {
        var attempts = 0
        showComposer { if (++attempts == 1) byteArrayOf(0) else image() }
        openPicker()
        ui.onNode(hasText("Search Bluemoji") and hasSetTextAction()).performTextReplacement("wav")
        ui.onNodeWithText("My collection").performClick()
        awaitText(":wave:")
        ui.onNodeWithText(":wave:").performClick()
        awaitText("Couldn’t load that Bluemoji. Try again or choose another.")
        ui.onNodeWithText("wav").assertIsDisplayed()
        ui.onNodeWithText("My collection").assertIsSelected()
        awaitText(":wave:")
        captureExpressiveScreen("chat-bluemoji-retry", ui.onNode(isDialog()))
        ui.onNodeWithText(":wave:").performClick()
        awaitText("Send Bluemoji")
        ui.onNodeWithText("Cancel").performClick()
        ui.onNodeWithText(draft).assertIsDisplayed()
        ui.onNodeWithContentDescription("Attach").performClick()
        ui.onNodeWithText("Photo").performClick()
        ui.runOnIdle {
            assertEquals(1, photos)
            assertTrue(sent.isEmpty())
        }
    }

    @Test
    fun blockedComposerCannotOpenAttachments() {
        showComposer(enabled = false)
        ui.onNodeWithContentDescription("Attach").assertIsNotEnabled()
    }

    @Test
    fun preparationPreservesTransparencyFallsBackToAliasAndRejectsOversizedImages() {
        val photo = prepareChatBluemoji(did, item.copy(alt = null), image())
        assertEquals(item.name, photo.alt)
        assertEquals(128, photo.width)
        assertEquals(128, photo.height)
        val decoded = android.graphics.BitmapFactory.decodeByteArray(photo.png, 0, photo.png.size)
        assertEquals(0, decoded.getPixel(0, 0))
        decoded.recycle()
        assertEquals(1024, prepareChatBluemoji(did, item, image(1024)).width)
        assertTrue(runCatching { prepareChatBluemoji(did, item, image(1025)) }.isFailure)
        val inline = item.copy(stickerFormats = emptyMap())
        val oversizedInline = image().copyOf(262_145)
        assertTrue(runCatching { prepareChatBluemoji(did, inline, oversizedInline) }.isFailure)
        assertTrue(runCatching { prepareChatBluemoji(did, item, image().copyOf(512_001)) }.isFailure)
    }
}
