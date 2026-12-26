package blue.catbird

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import blue.catbird.data.bluemoji.BluemojiItem
import blue.catbird.data.bluemoji.BluemojiPage
import blue.catbird.feature.composer.BluemojiPickerContent
import blue.catbird.feature.composer.BluemojiUploadForm
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BluemojiPickerTest {
    @get:Rule val ui = createComposeRule()
    private val did = "did:plc:w5pfavrjij2ax3ur34tvbkg2"
    private val asset = "bafkreid2gz6qqan76e5ixrw2tgrwof5aqhulxj2gqptryn7j7s4og5vepm"
    private val faces = mapOf("wave" to "👋", "heart" to "💙", "swan" to "🦢", "smile" to "😊", "party" to "🥳", "spark" to "✨")
    private val items =
        faces.keys.map { name ->
            BluemojiItem(
                uri = "at://$did/blue.moji.collection.item/$name",
                cid = "bafyreigcbejsa3332dexqnqg5t5nx5d46g57u2nndfotuiwjsq3hvsmkfa",
                did = did,
                name = ":$name:",
                alt = name,
                inlineFormats = mapOf("png_128" to asset),
                stickerFormats = if (name == "wave") mapOf("png_512" to asset) else emptyMap(),
            )
        }

    private fun image(item: BluemojiItem): Bitmap {
        val bitmap = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 94f }
        Canvas(bitmap).drawText(faces.getValue(item.name.trim(':')), 4f, 96f, paint)
        return bitmap
    }

    @Test
    fun searchCollectionAndChooseSticker() {
        val chosen = mutableListOf<Pair<String, Boolean>>()
        val images = items.associateWith(::image)
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                BluemojiPickerContent(
                    did = did,
                    allowSticker = true,
                    search = { query, repo, _ ->
                        BluemojiPage(items.filter { query in it.name && (repo == null || it.did == repo) })
                    },
                    onSelect = { item, sticker -> chosen.add(item.name to sticker) },
                    onDismiss = {},
                    imageModel = images::getValue,
                )
            }
        }
        ui.onNodeWithContentDescription("Publish new Bluemoji").assertDoesNotExist()
        val first = ui.onNodeWithText(":wave:").assertIsDisplayed().getUnclippedBoundsInRoot()
        val second = ui.onNodeWithText(":heart:").getUnclippedBoundsInRoot()
        assertTrue(first.width >= 47.5.dp && first.height >= 47.5.dp)
        assertTrue(second.left - first.right >= 7.5.dp)
        captureExpressiveScreen("bluemoji-catalog", ui.onRoot())
        ui.onNodeWithText(":swan:").performClick()
        ui.onNodeWithText("Stickers").performClick()
        ui.onNodeWithText(":swan:").assertDoesNotExist()
        ui.onNodeWithText("My collection").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("wave")
        ui.mainClock.advanceTimeBy(500)
        ui.onNodeWithText(":wave:").performClick()
        ui.runOnIdle { assertEquals(listOf(":swan:" to false, ":wave:" to true), chosen) }
    }

    @Test
    fun loadFailureCanRetryAndPageWithoutDiscardingEarlierResults() {
        var calls = 0
        val images = items.associateWith(::image)
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                BluemojiPickerContent(
                    did = null,
                    allowSticker = false,
                    search = { _, _, cursor ->
                        if (++calls == 1) error("Offline")
                        if (cursor == null) BluemojiPage(items.take(1), "next") else BluemojiPage(items.drop(1))
                    },
                    onSelect = { _, _ -> },
                    onDismiss = {},
                    imageModel = images::getValue,
                )
            }
        }
        ui.onNodeWithText("Retry").performClick()
        ui.onNodeWithText("Load more").performClick()
        ui.onNodeWithText(":wave:").assertIsDisplayed()
        ui.onNodeWithText(":swan:").assertIsDisplayed()
        ui.onNodeWithText("Stickers").assertDoesNotExist()
    }

    @Test
    fun grantedAccountCanReviewAndCancelPublicUploadWithoutPublishing() {
        val adding = mutableStateOf(false)
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                if (adding.value) {
                    BluemojiUploadForm(
                        publish = { _, _, _, _ -> error("No upload expected") },
                        uploading = false,
                        onUploading = {},
                        onCancel = { adding.value = false },
                        onPublished = { error("No upload expected") },
                    )
                } else {
                    BluemojiPickerContent(
                        did = did,
                        allowSticker = true,
                        search = { _, _, _ -> BluemojiPage(emptyList()) },
                        onSelect = { _, _ -> },
                        onDismiss = {},
                        onAdd = { adding.value = true },
                    )
                }
            }
        }
        ui.onNodeWithContentDescription("Publish new Bluemoji").performClick()
        ui.onNodeWithText("public collection", substring = true).assertIsDisplayed()
        ui.onNodeWithText("Publish and insert").assertIsNotEnabled()
        ui.onNodeWithText("Also make available as a sticker").performClick().assertIsOn()
        captureExpressiveScreen("bluemoji-publication", ui.onRoot())
        ui.onNodeWithText("Cancel").performClick()
        ui.onNodeWithContentDescription("Publish new Bluemoji").assertIsDisplayed()
    }
}
