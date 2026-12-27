package blue.catbird

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import blue.catbird.data.bluemoji.BluemojiItem
import blue.catbird.feature.composer.BluemojiGuardedSheet
import blue.catbird.feature.composer.BluemojiUploadForm
import blue.catbird.feature.composer.BluemojiUploadGuard
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class BluemojiArtworkTest {
    @get:Rule val ui = createComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val args = InstrumentationRegistry.getArguments()
    private val direction = if (args.getString("artworkRtl") == "true") LayoutDirection.Rtl else LayoutDirection.Ltr
    private val publications = mutableListOf<Boolean>()
    private val insertions = mutableListOf<Boolean>()
    private var requests = 0

    private val include get() = ui.onNodeWithText(context.getString(R.string.bluemoji_upload_full))
    private val insert get() = ui.onNodeWithText(context.getString(R.string.bluemoji_upload_insert))
    private val submit get() = ui.onNodeWithText(context.getString(R.string.bluemoji_upload_submit))

    private fun picker(): ActivityResultRegistryOwner {
        val file = File(context.cacheDir, "wave-upload.png")
        val bitmap = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawText("👋", 14f, 204f, Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 192f })
        file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
        return object : ActivityResultRegistryOwner {
            override val activityResultRegistry =
                object : ActivityResultRegistry() {
                    override fun <I, O> onLaunch(
                        requestCode: Int,
                        contract: ActivityResultContract<I, O>,
                        input: I,
                        options: ActivityOptionsCompat?,
                    ) {
                        assertTrue(contract is ActivityResultContracts.PickVisualMedia)
                        dispatchResult(requestCode, Activity.RESULT_OK, Intent().setData(Uri.fromFile(file)))
                    }
                }
        }
    }

    private fun fakePublish(
        name: String,
        alt: String,
        data: ByteArray,
        full: Boolean,
    ): BluemojiItem {
        assertEquals("wave", name)
        assertEquals("Waving hand", alt)
        assertTrue(data.isNotEmpty())
        publications += full
        val did = "did:plc:w5pfavrjij2ax3ur34tvbkg2"
        val asset = "bafkreid2gz6qqan76e5ixrw2tgrwof5aqhulxj2gqptryn7j7s4og5vepm"
        return BluemojiItem(
            uri = "at://$did/blue.moji.collection.item/$name",
            cid = "bafyreigcbejsa3332dexqnqg5t5nx5d46g57u2nndfotuiwjsq3hvsmkfa",
            did = did,
            name = ":$name:",
            alt = alt,
            inlineFormats = mapOf("png_128" to asset),
            stickerFormats = if (full) mapOf("png_512" to asset) else emptyMap(),
        )
    }

    private fun show(
        allowSticker: Boolean,
        inSheet: Boolean = true,
    ): StateRestorationTester {
        val restore = StateRestorationTester(ui)
        val picker = picker()
        restore.setContent {
            CatbirdTheme(dynamicColor = false) {
                CompositionLocalProvider(
                    LocalActivityResultRegistryOwner provides picker,
                    LocalLayoutDirection provides direction,
                ) {
                    val guard = remember { BluemojiUploadGuard() }
                    val busy = remember { mutableStateOf(false) }
                    val form: @Composable () -> Unit = {
                        BluemojiUploadForm(
                            guard = guard,
                            allowSticker = allowSticker,
                            authorize = {
                                requests += 1
                                true
                            },
                            publish = ::fakePublish,
                            uploading = busy.value,
                            onUploading = { busy.value = it },
                            onCancel = { error("Unexpected cancellation") },
                            onPublished = { item, asSticker ->
                                assertEquals(publications.single(), item.stickerUrl != null)
                                insertions += asSticker
                            },
                        )
                    }
                    if (inSheet) {
                        BluemojiGuardedSheet(guard, busy.value, { error("Unexpected dismissal") }) { form() }
                    } else {
                        form()
                    }
                }
            }
        }
        return restore
    }

    private fun fillInArtwork() {
        ui.onNodeWithText(context.getString(R.string.bluemoji_upload_choose)).performScrollTo().performClick()
        val name = context.getString(R.string.bluemoji_upload_shortcode)
        val alt = context.getString(R.string.bluemoji_upload_alt)
        ui.onNodeWithText(name).performScrollTo().performTextReplacement("wave")
        ui.onNodeWithText(alt).performScrollTo().performTextReplacement("Waving hand")
    }

    private fun capture(
        name: String,
        marker: String,
    ) {
        if (args.getString("expressiveScreenshots") != "true") return
        val run = args.getString("screenshotRun").orEmpty()
        val device = UiDevice.getInstance(instrumentation)
        ui.waitForIdle()
        device.waitForIdle(1800)
        captureExpressiveScreen(name, ui.onNode(isDialog() and hasAnyDescendant(hasText(marker))))
        assertTrue(device.takeScreenshot(File(context.cacheDir, "expressive/$run/$name-screen.png")))
    }

    private fun confirm(
        artwork: Boolean,
        placement: Boolean,
    ) {
        assertEquals(0, requests)
        val label = context.getString(R.string.bluemoji_upload_publish)
        val publication = ui.onNodeWithText(label).assertIsDisplayed()
        publication.assertHeightIsAtLeast(48.dp).performClick()
        ui.waitUntil(20_000) { insertions.isNotEmpty() }
        ui.runOnIdle {
            assertEquals(1, requests)
            assertEquals(listOf(artwork), publications)
            assertEquals(listOf(placement), insertions)
        }
    }

    @Test
    fun existingMediaAllowsPublishingAStickerButNeverReplacingTheAttachment() {
        show(allowSticker = false)
        insert.assertDoesNotExist()
        include.performScrollTo().assertIsOff().performClick()
        ui.onNodeWithText(context.getString(R.string.bluemoji_upload_cancel)).performScrollTo().performClick()
        ui.onNodeWithText("Keep editing").performClick()
        include.performScrollTo().assertIsOn()
        fillInArtwork()
        val full = include.performScrollTo().assertIsOn()
        full.assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        assertEquals(direction, full.fetchSemanticsNode().layoutInfo.layoutDirection)
        ui.onNodeWithText(context.getString(R.string.bluemoji_upload_cancel)).performScrollTo()
        capture("inline", context.getString(R.string.bluemoji_upload_full))
        submit.performScrollTo().performClick()
        val details = context.getString(R.string.bluemoji_upload_confirm_both, "wave")
        ui.onNodeWithText(details).assertIsDisplayed()
        val title = ui.onNodeWithText(context.getString(R.string.bluemoji_upload_confirm_title))
        val layouts = mutableListOf<TextLayoutResult>()
        title.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertEquals(ResolvedTextDirection.Ltr, layouts.single().getParagraphDirection(0))
        capture("confirm", details)
        val cancel = context.getString(R.string.bluemoji_upload_cancel)
        ui.onNode(isDialog() and hasAnyDescendant(hasText(details))).assertIsDisplayed()
        ui.onNode(hasText(cancel) and hasAnyAncestor(isDialog() and hasAnyDescendant(hasText(details)))).performClick()
        assertEquals(0, requests)
        submit.performScrollTo().performClick()
        confirm(artwork = true, placement = false)
    }

    @Test
    fun explicitOptInSurvivesRestorationAndMayStillBeInsertedInline() {
        // Test the form at the saved-state owner. A modal sheet has a separate dialog window.
        val restoration = show(allowSticker = true, inSheet = false)
        fillInArtwork()
        include.performScrollTo().performClick().assertIsOn()
        restoration.emulateSavedInstanceStateRestore()
        include.performScrollTo().assertIsOn()
        insert.performScrollTo().assertIsOff()
        submit.performScrollTo().performClick()
        confirm(artwork = true, placement = false)
    }

    @Test
    fun insertingAStickerAlsoPublishesItsArtwork() {
        show(allowSticker = true)
        fillInArtwork()
        insert.performScrollTo().assertIsOff().performClick()
        insert.assertIsOn().assertHeightIsAtLeast(48.dp)
        include.performScrollTo().assertIsOn().assertIsNotEnabled()
        ui.onNodeWithText(context.getString(R.string.bluemoji_upload_cancel)).performScrollTo()
        capture("sticker", context.getString(R.string.bluemoji_upload_insert))
        submit.performScrollTo().performClick()
        ui.onNodeWithText(context.getString(R.string.bluemoji_upload_confirm_sticker, "wave")).assertIsDisplayed()
        confirm(artwork = true, placement = true)
    }

    @Test
    fun changingPlacementBackToInlineRestoresTheOriginalOptIn() {
        show(allowSticker = true)
        fillInArtwork()
        include.performScrollTo().assertIsOff().performClick()
        insert.performScrollTo().performClick().performClick()
        include.performScrollTo().assertIsOn().performClick()
        insert.performScrollTo().performClick().performClick()
        include.performScrollTo().assertIsOff()
        submit.performScrollTo().performClick()
        ui.onNodeWithText(context.getString(R.string.bluemoji_upload_confirm_emoji, "wave")).assertIsDisplayed()
        confirm(artwork = false, placement = false)
    }
}
