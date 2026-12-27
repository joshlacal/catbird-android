package blue.catbird

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import blue.catbird.data.bluemoji.BluemojiItem
import blue.catbird.data.bluemoji.BluemojiPage
import blue.catbird.feature.composer.BluemojiDraftSticker
import blue.catbird.feature.composer.BluemojiDraftWarning
import blue.catbird.feature.composer.BluemojiGuardedSheet
import blue.catbird.feature.composer.BluemojiPickerContent
import blue.catbird.feature.composer.BluemojiPickerPages
import blue.catbird.feature.composer.BluemojiUploadForm
import blue.catbird.feature.composer.BluemojiUploadGuard
import blue.catbird.feature.composer.ComposerFooter
import blue.catbird.feature.composer.ConfirmBluemojiPublication
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.theme.CatbirdTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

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

    private fun artwork(
        item: BluemojiItem,
        sticker: Boolean,
    ): ByteArray =
        ByteArrayOutputStream().use { stream ->
            // Deliberately different fixtures for the inline and sticker assets.
            image(if (sticker) items[4] else item).compress(Bitmap.CompressFormat.PNG, 100, stream)
            stream.toByteArray()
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
                    loadPreview = ::artwork,
                    imageModel = images::getValue,
                )
            }
        }
        ui.onNode(hasText("Bluemoji") and isHeading()).assertIsDisplayed()
        ui.onNodeWithContentDescription("Publish new Bluemoji").assertDoesNotExist()
        ui.onNodeWithText("Searches and image requests go to moji.blue.").assertIsDisplayed()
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
        ui.runOnIdle { assertEquals(listOf(":swan:" to false), chosen) }
        ui.onNodeWithText("Sticker").performScrollTo().assertIsSelected()
        awaitAttachable()
        ui
            .onNodeWithText("Attach sticker")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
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
                    loadPreview = ::artwork,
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
    fun laterPageDistinguishesMatchingAliasesByCreator() {
        val first = items.first()
        val other = "did:plc:aaaaaaaaaaaaaaaaaaaaaaaa"
        val second = first.copy(did = other, uri = first.uri.replace(did, other))
        val picture = image(first)
        val chosen = mutableListOf<String>()
        val cursors = mutableListOf<String?>()
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                BluemojiPickerContent(
                    did = did,
                    allowSticker = false,
                    search = { _, _, cursor ->
                        cursors.add(cursor)
                        if (cursor == null) BluemojiPage(listOf(first), "next") else BluemojiPage(listOf(first, second), "third")
                    },
                    onSelect = { item, _ -> chosen.add(item.uri) },
                    onDismiss = {},
                    loadPreview = ::artwork,
                    imageModel = { picture },
                )
            }
        }
        ui.onNodeWithContentDescription("Creator $did").assertDoesNotExist()
        ui.onNodeWithText("Load more").performScrollTo().performClick()
        ui.onNodeWithContentDescription("Creator $did").assertIsDisplayed()
        ui.onNodeWithContentDescription("Creator $other").assertIsDisplayed().performClick()
        ui.onNodeWithText("Creator $other").assertIsDisplayed()
        ui.onNodeWithText("Attach sticker").assertDoesNotExist()
        ui.onNodeWithText("Sticker").assertDoesNotExist()
        captureExpressiveScreen("bluemoji-creator-preview", ui.onNode(isDialog()))
        ui.onNodeWithText("Back").performScrollTo().performClick()
        ui.runOnIdle { assertTrue(chosen.isEmpty()) }
        ui.onNodeWithText("Load more").assertExists()
        ui.onNodeWithContentDescription("Creator $other").assertIsDisplayed().performClick()
        ui.onNodeWithText("Insert inline").performScrollTo().performClick()
        ui.runOnIdle {
            assertEquals(listOf(null, "next"), cursors)
            assertEquals(listOf(second.uri), chosen)
        }
        captureExpressiveScreen("bluemoji-creators", ui.onRoot())
    }

    @Test
    fun previewSwitchesArtworkWithoutChangingSearchOrInsertingEarly() {
        val chosen = mutableListOf<Pair<String, Boolean>>()
        val requests = mutableListOf<Pair<String, Boolean>>()
        val images = items.associateWith(::image)
        var searches = 0
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                BluemojiPickerContent(
                    did = did,
                    allowSticker = true,
                    search = { _, _, _ ->
                        searches++
                        BluemojiPage(items)
                    },
                    onSelect = { item, sticker -> chosen.add(item.uri to sticker) },
                    onDismiss = {},
                    loadPreview = { item, sticker ->
                        requests.add(item.uri to sticker)
                        artwork(item, sticker)
                    },
                    imageModel = images::getValue,
                )
            }
        }
        ui.onNodeWithText(":wave:").performClick()
        ui.onNodeWithText("Inline").performScrollTo().assertIsSelected()
        ui.onNodeWithText("Insert inline").performScrollTo().assertIsDisplayed()
        captureExpressiveScreen("bluemoji-inline-preview", ui.onNode(isDialog()))
        ui
            .onNodeWithText("Sticker")
            .performScrollTo()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        ui.onNodeWithText("Sticker").assertIsSelected()
        ui.onNodeWithText("Attach sticker").performScrollTo().assertIsDisplayed()
        captureExpressiveScreen("bluemoji-sticker-preview", ui.onNode(isDialog()))
        Espresso.pressBack()
        val wave = items.first().uri
        ui.runOnIdle {
            assertEquals(listOf(wave to false, wave to true), requests)
            assertTrue(chosen.isEmpty())
        }
        ui.onNodeWithText(":wave:").performClick()
        ui.onNodeWithText("Insert inline").performScrollTo().performClick()
        ui.runOnIdle {
            assertEquals(1, searches)
            assertEquals(listOf(wave to false), chosen)
        }
    }

    @Test
    fun attachStickerWaitsForItsArtworkAndRetriesInPlace() {
        val chosen = mutableListOf<Boolean>()
        val images = items.associateWith(::image)
        var stickerLoads = 0
        val second = CompletableDeferred<ByteArray>()
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                BluemojiPickerContent(
                    did = null,
                    allowSticker = true,
                    search = { _, _, _ -> BluemojiPage(items.take(1)) },
                    onSelect = { _, sticker -> chosen.add(sticker) },
                    onDismiss = {},
                    loadPreview = { item, sticker ->
                        when {
                            !sticker -> artwork(item, false)
                            ++stickerLoads == 1 -> error("Offline")
                            else -> second.await()
                        }
                    },
                    imageModel = images::getValue,
                )
            }
        }
        ui.onNodeWithText(":wave:").performClick()
        ui.onNodeWithText("Sticker").performScrollTo().performClick()
        ui.onNodeWithText("Preview unavailable").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Attach sticker").performScrollTo().assertIsNotEnabled()
        captureExpressiveScreen("bluemoji-sticker-failed", ui.onNode(isDialog()))
        ui.onNodeWithText("Inline").performScrollTo().performClick()
        ui.onNodeWithText("Insert inline").performScrollTo().assertIsEnabled()
        ui.onNodeWithText("Sticker").performScrollTo().performClick()
        // The second request is still pending.
        ui.onNodeWithText("Attach sticker").performScrollTo().assertIsNotEnabled()
        ui.runOnIdle { second.complete(artwork(items.first(), true)) }
        awaitAttachable()
        ui.onNodeWithText("Attach sticker").performScrollTo().performClick()
        ui.runOnIdle { assertEquals(listOf(true), chosen) }
    }

    @Test
    fun retryReloadsTheFailedSticker() {
        val images = items.associateWith(::image)
        var stickerLoads = 0
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                BluemojiPickerContent(
                    did = null,
                    allowSticker = true,
                    search = { _, _, _ -> BluemojiPage(items.take(1)) },
                    onSelect = { _, _ -> },
                    onDismiss = {},
                    loadPreview = { item, sticker ->
                        if (sticker && ++stickerLoads == 1) error("Offline")
                        artwork(item, sticker)
                    },
                    imageModel = images::getValue,
                )
            }
        }
        ui.onNodeWithText(":wave:").performClick()
        ui.onNodeWithText("Sticker").performScrollTo().performClick()
        ui
            .onNodeWithText("Retry")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        awaitAttachable()
        ui.runOnIdle { assertEquals(2, stickerLoads) }
    }

    private fun awaitAttachable() =
        ui.waitUntil(5_000) {
            ui.onAllNodes(hasText("Attach sticker") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }

    @Test
    fun longPressKeepsUnavailableInlinePreviewReversible() {
        val item = items[1]
        val picture = image(item)
        var inserted = false
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                BluemojiPickerContent(
                    did = null,
                    allowSticker = true,
                    search = { _, _, _ -> BluemojiPage(listOf(item)) },
                    loadPreview = { _, _ -> error("Offline") },
                    imageModel = { picture },
                    onSelect = { _, _ -> inserted = true },
                    onDismiss = {},
                )
            }
        }
        ui.onNodeWithText(item.name).performSemanticsAction(SemanticsActions.OnLongClick)
        ui.onNodeWithText("Preview unavailable").assertIsDisplayed()
        ui.onNodeWithText("Sticker").assertDoesNotExist()
        ui.onNodeWithText("Back").performScrollTo().performClick()
        ui.runOnIdle { assertTrue(!inserted) }
        ui.onNodeWithText(item.name).performClick()
        ui.runOnIdle { assertTrue(inserted) }
    }

    @Test
    fun grantedAccountCanReviewAndCancelPublicUploadWithoutPublishing() {
        val account = mutableStateOf(did)
        val restoration = StateRestorationTester(ui)
        showPublishingPicker(restoration) { account.value }
        ui.onNodeWithText("Stickers").performClick()
        ui.onNodeWithText("My collection").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("wav")
        ui.mainClock.advanceTimeBy(500)
        ui.onNodeWithText(":wave:").assertIsDisplayed()
        ui.onNodeWithContentDescription("Publish new Bluemoji").performClick()
        ui.onNode(hasText("New Bluemoji") and isHeading()).assertIsDisplayed()
        ui.onNodeWithText("public collection", substring = true).assertIsDisplayed()
        ui.onNodeWithText("Publish and insert").assertIsNotEnabled()
        val sticker = ui.onNodeWithText("Insert as a sticker")
        sticker.performScrollTo().assertIsDisplayed()
        sticker.performClick().assertIsOn()
        captureExpressiveScreen("bluemoji-publication", ui.onRoot())
        val name = ui.onNodeWithText("Shortcode")
        name.performScrollTo().assertIsDisplayed()
        name.performTextInput(":wave:")
        restoration.emulateSavedInstanceStateRestore()
        ui.onNodeWithText(":wave:").performScrollTo().assertIsDisplayed()
        sticker.performScrollTo().assertIsOn()
        val cancel = ui.onNodeWithText("Cancel")
        cancel.performScrollTo().assertIsDisplayed()
        cancel.performClick()
        ui.onNodeWithText("Keep editing").performClick()
        ui.onNodeWithText(":wave:").performScrollTo().assertIsDisplayed()
        sticker.performScrollTo().assertIsOn()
        cancel.performScrollTo().performClick()
        ui.onNodeWithText("Discard").performClick()
        ui.mainClock.advanceTimeBy(500)
        ui.onNodeWithText("wav").assertIsDisplayed()
        ui.onNodeWithText("Stickers").assertIsSelected()
        ui.onNodeWithText("My collection").assertIsSelected()
        ui.onNodeWithText(":wave:").assertIsDisplayed()
        captureExpressiveScreen("bluemoji-restored", ui.onRoot())
        ui.runOnIdle { account.value = "did:plc:aaaaaaaaaaaaaaaaaaaaaaaa" }
        ui.onNodeWithText("wav").assertDoesNotExist()
        ui.onNodeWithText("Stickers").assertIsNotSelected()
        ui.onNodeWithText("My collection").assertIsNotSelected()
        ui.onNodeWithContentDescription("Publish new Bluemoji").assertIsDisplayed()
    }

    private fun showPublishingPicker(
        restoration: StateRestorationTester,
        account: () -> String,
    ) {
        val images = items.associateWith(::image)
        restoration.setContent {
            CatbirdTheme(dynamicColor = false) {
                BluemojiPickerPages(
                    did = account(),
                    allowUpload = true,
                    upload = { _, cancel ->
                        BluemojiUploadForm(
                            guard = remember { BluemojiUploadGuard() },
                            allowSticker = true,
                            authorize = { error("No permission request expected") },
                            publish = { _, _, _, _ -> error("No upload expected") },
                            uploading = false,
                            onUploading = {},
                            onCancel = cancel,
                            onPublished = { _, _ -> error("No upload expected") },
                        )
                    },
                    browse = { add ->
                        BluemojiPickerContent(
                            did = account(),
                            allowSticker = true,
                            search = { query, repo, _ ->
                                BluemojiPage(items.filter { query in it.name && it.did == repo })
                            },
                            onSelect = { _, _ -> },
                            onDismiss = {},
                            onAdd = add,
                            loadPreview = ::artwork,
                            imageModel = images::getValue,
                        )
                    },
                )
            }
        }
    }

    @Test
    fun backAndSwipeProtectUnpublishedDetails() {
        val account = mutableStateOf(did)
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                val guard = remember(account.value) { BluemojiUploadGuard() }
                BluemojiGuardedSheet(guard, false, { error("Unexpected dismissal") }) {
                    BluemojiPickerPages(
                        did = account.value,
                        allowUpload = true,
                        upload = { _, cancel ->
                            BluemojiUploadForm(
                                guard = guard,
                                allowSticker = true,
                                authorize = { error("Unexpected authorization") },
                                publish = { _, _, _, _ -> error("Unexpected publication") },
                                uploading = false,
                                onUploading = {},
                                onCancel = cancel,
                                onPublished = { _, _ -> error("Unexpected insertion") },
                            )
                        },
                        browse = { add ->
                            androidx.compose.material3.Button(onClick = add) {
                                androidx.compose.material3.Text("New item")
                            }
                        },
                    )
                }
            }
        }
        ui.onNodeWithText("New item").performClick()
        val sticker = ui.onNodeWithText("Insert as a sticker")
        sticker.performScrollTo().performClick().assertIsOn()
        Espresso.pressBack()
        ui.onNodeWithText("Keep editing").performClick()
        sticker.performScrollTo().assertIsOn()
        ui.onNodeWithText("Image description").performScrollTo().performTextInput("Wave hello")
        Espresso.closeSoftKeyboard()
        ui.onNodeWithText("Wave hello").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("New Bluemoji").performScrollTo().performTouchInput { swipeDown(endY = 1800f) }
        ui.onNodeWithText("Keep editing").assertIsDisplayed()
        captureExpressiveScreen("bluemoji-discard", ui.onNode(isDialog() and hasAnyDescendant(hasText("Discard new Bluemoji?"))))
        ui.runOnIdle { account.value = "did:plc:aaaaaaaaaaaaaaaaaaaaaaaa" }
        ui.onNodeWithText("New item").performClick()
        ui.onNodeWithText("Wave hello").assertDoesNotExist()
        ui.onNodeWithText("Cancel").performScrollTo().performClick()
        ui.onNodeWithText("New item").assertIsDisplayed()
    }

    @Test
    fun publicConfirmationLetsYouBackOutBeforeAnyPermissionRequest() {
        val showing = mutableStateOf(true)
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                if (showing.value) {
                    ConfirmBluemojiPublication(
                        "wave",
                        onCancel = { showing.value = false },
                        onConfirm = { error("Unexpected permission request") },
                    )
                }
            }
        }
        ui.onNodeWithText("Publish publicly?").assertIsDisplayed()
        ui.onNodeWithText(":wave:", substring = true).assertIsDisplayed()
        ui.onNodeWithText("Publish publicly").assertIsDisplayed()
        ui.onNodeWithText("Cancel").performClick()
        ui.onNodeWithText("Publish publicly").assertDoesNotExist()
    }

    @Test
    fun composerOpensPickerFromBothToolbarsAndDisablesWhilePosting() {
        val posting = mutableStateOf(false)
        val compact = mutableStateOf(false)
        var opens = 0
        val thread = ComposerThreadState()
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                ComposerFooter(
                    activePost = thread.activePost,
                    threadState = thread,
                    requireAltText = false,
                    suggestedLanguage = null,
                    onAddPost = {},
                    onOpenPhotos = {},
                    onOpenVideo = {},
                    onOpenGif = {},
                    onOpenInteractionSettings = {},
                    onOpenLanguages = {},
                    onOpenLabels = {},
                    onAcceptLanguage = {},
                    onDismissLanguage = {},
                    onOpenBluemoji = { opens++ },
                    isLandscape = compact.value,
                    isPosting = posting.value,
                )
            }
        }
        for (isCompact in listOf(false, true)) {
            ui.runOnIdle {
                compact.value = isCompact
                posting.value = false
            }
            for (action in listOf("Add image", "Add video", "Add GIF")) {
                val bounds = ui.onNodeWithContentDescription(action).getUnclippedBoundsInRoot()
                assertTrue(bounds.width >= 47.5.dp && bounds.height >= 47.5.dp)
            }
            val add = ui.onNodeWithContentDescription("Add Bluemoji").performScrollTo().assertIsDisplayed()
            val bounds = add.getUnclippedBoundsInRoot()
            assertTrue(bounds.width >= 47.5.dp && bounds.height >= 47.5.dp)
            captureExpressiveScreen(if (isCompact) "bluemoji-compact" else "bluemoji-footer", ui.onRoot())
            add.performClick()
            ui.runOnIdle { posting.value = true }
            add.assertIsNotEnabled()
        }
        ui.runOnIdle { assertEquals(2, opens) }
    }

    @Test
    fun keepEditingCancelsLossOfBluemojiSelections() {
        val showing = mutableStateOf(true)
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                if (showing.value) {
                    BluemojiDraftWarning(
                        "Save draft",
                        onConfirm = { error("Unexpected save") },
                        onDiscard = { error("Unexpected discard") },
                        onDismiss = { showing.value = false },
                    )
                }
            }
        }
        ui.onNodeWithText("Bluemoji names as plain text", substring = true).assertIsDisplayed()
        ui.onNodeWithText("Save draft").assertIsDisplayed()
        ui.onNodeWithText("Discard").assertIsDisplayed().assertIsNotFocused()
        captureExpressiveScreen("bluemoji-draft-warning", ui.onNode(isDialog()))
        ui.onNodeWithText("Keep editing").performClick()
        ui.onNodeWithText("Save draft").assertDoesNotExist()
    }

    @Test
    fun switchingDraftsDisclosesThatUnsavedChangesAreLost() {
        var switched = false
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                BluemojiDraftWarning("Switch drafts", onConfirm = { switched = true }, onDismiss = {}, switching = true)
            }
        }
        ui.onNodeWithText("lose any unsaved changes", substring = true).assertIsDisplayed()
        ui.runOnIdle { assertTrue(!switched) }
        ui.onNodeWithText("Switch drafts").performClick()
        ui.runOnIdle { assertTrue(switched) }
    }

    @Test
    fun offlineStickerWrapsBesideTheRemoveButton() {
        val item = items.first().copy(name = ":" + "w".repeat(128) + ":")
        var removed = false
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                Box(Modifier.width(280.dp)) {
                    BluemojiDraftSticker(item, onRemove = { removed = true }) { _, _ -> error("Offline") }
                }
            }
        }
        val label = ui.onNodeWithText(item.name).assertIsDisplayed().getUnclippedBoundsInRoot()
        val remove = ui.onNodeWithContentDescription("Remove sticker").assertIsDisplayed()
        val bounds = remove.getUnclippedBoundsInRoot()
        assertTrue(bounds.left - label.right >= 7.5.dp)
        assertTrue(bounds.width >= 47.5.dp && bounds.height >= 47.5.dp)
        captureExpressiveScreen("bluemoji-offline", ui.onRoot())
        remove.performClick()
        ui.runOnIdle { assertTrue(removed) }
    }
}
