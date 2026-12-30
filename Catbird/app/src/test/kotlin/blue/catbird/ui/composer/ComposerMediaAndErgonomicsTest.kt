package blue.catbird.ui.composer

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.bluemoji.BluemojiItem
import blue.catbird.feature.composer.BluemojiDraftPreview
import blue.catbird.feature.composer.ComposerFooter
import blue.catbird.feature.composer.ComposerPostCard
import blue.catbird.feature.composer.CursorSelectionRequest
import blue.catbird.feature.composer.LanguageSuggester
import blue.catbird.feature.composer.PostLanguagePicker
import blue.catbird.feature.composer.state.ComposerImageRef
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.feature.composer.state.ComposerVideoState
import blue.catbird.feature.composer.state.insertBluemoji
import blue.catbird.feature.composer.state.removeBluemojiPlacement
import blue.catbird.theme.CatbirdTheme
import blue.catbird.theme.DarkThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], qualifiers = "w390dp-h844dp-xxhdpi")
class ComposerMediaAndErgonomicsTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val did = "did:plc:w5pfavrjij2ax3ur34tvbkg2"
    private val asset = "bafkreid2gz6qqan76e5ixrw2tgrwof5aqhulxj2gqptryn7j7s4og5vepm"
    private val wave =
        BluemojiItem(
            uri = "at://$did/blue.moji.collection.item/wave",
            cid = "bafyreigcbejsa3332dexqnqg5t5nx5d46g57u2nndfotuiwjsq3hvsmkfa",
            did = did,
            name = ":catbird_wave:",
            alt = "Catbird wave",
            inlineFormats = mapOf("png_128" to asset),
            stickerFormats = mapOf("png_512" to asset),
        )

    private fun setPostCard(
        post: ComposerPostDraft,
        fontScale: Float = 1.0f,
        onPhotoSticker: ((blue.catbird.feature.composer.CropTarget) -> Unit)? = null,
    ) {
        composeTestRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                CatbirdTheme(darkTheme = true, darkThemeMode = DarkThemeMode.TrueBlack, dynamicColor = false) {
                    Surface(Modifier.width(390.dp)) {
                        ComposerPostCard(
                            post = post,
                            isActive = true,
                            isThread = false,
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
                            onPhotoSticker = onPhotoSticker,
                            onRemoveVideo = {},
                            onRemoveGif = {},
                            onRemoveLink = {},
                            onRemoveQuote = {},
                        )
                    }
                }
            }
        }
    }

    @Test
    fun photoAttachmentCard_unobstructedPreviewAboveDocked48dpActionBar() {
        val post =
            ComposerPostDraft(
                id = "p1",
                text = "Harbor view",
                images = listOf(ComposerImageRef(id = "img1", uri = "file:///harbor.jpg", altText = "Harbor pier")),
            )
        setPostCard(post)

        val imageBounds =
            composeTestRule
                .onNodeWithContentDescription("Harbor pier", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
        val altBounds =
            composeTestRule
                .onNodeWithText("ALT ✓", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
        val cropBounds =
            composeTestRule
                .onNodeWithContentDescription("Crop")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
        val removeBounds =
            composeTestRule
                .onNodeWithContentDescription("Remove")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

        assertTrue("Photo width should be ~164dp, was ${imageBounds.width}", imageBounds.width >= 162.dp)
        assertTrue("Photo height should be ~120dp, was ${imageBounds.height}", imageBounds.height >= 119.dp)
        assertTrue("Crop must sit below unobstructed photo", cropBounds.top >= imageBounds.bottom)
        assertTrue("Remove must sit below unobstructed photo", removeBounds.top >= imageBounds.bottom)
        assertTrue("Alt must sit below unobstructed photo", altBounds.top >= imageBounds.bottom)
        assertTrue("Crop target must be >= 48x48dp", cropBounds.width >= 47.9.dp && cropBounds.height >= 47.9.dp)
        assertTrue("Remove target must be >= 48x48dp", removeBounds.width >= 47.9.dp && removeBounds.height >= 47.9.dp)
        val gutter = removeBounds.left - cropBounds.right
        assertTrue("Crop-to-Remove gutter must be >= 8dp, was $gutter", gutter >= 7.9.dp)
    }

    @Test
    fun photoAttachmentCard_withStickerAction_consolidatesIntoSingle48dpActionRow() {
        var stickerTargetId: String? = null
        val post =
            ComposerPostDraft(
                id = "p1",
                text = "Harbor view",
                images = listOf(ComposerImageRef(id = "img1", uri = "file:///harbor.jpg", altText = "Harbor pier")),
            )
        setPostCard(post, onPhotoSticker = { stickerTargetId = it.imageId })

        val cropBounds =
            composeTestRule
                .onNodeWithContentDescription("Crop")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
        val stickerBounds =
            composeTestRule
                .onNodeWithContentDescription("Add sticker to photo 1")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

        assertEquals("Sticker must share the same single row top as Crop", cropBounds.top, stickerBounds.top)
        assertEquals("Sticker must share the same single row bottom as Crop", cropBounds.bottom, stickerBounds.bottom)
        assertTrue("Sticker target must be >= 48x48dp", stickerBounds.width >= 47.9.dp && stickerBounds.height >= 47.9.dp)
        val cropToStickerGutter = stickerBounds.left - cropBounds.right
        assertTrue("Crop-to-Sticker gutter must be >= 8dp, was $cropToStickerGutter", cropToStickerGutter >= 7.9.dp)

        composeTestRule.onNodeWithContentDescription("Add sticker to photo 1").performClick()
        assertEquals("img1", stickerTargetId)
    }

    @Test
    fun videoAttachmentControls_meet48dpTargetsAnd8dpSpacingAtDefaultFontScale() {
        assertVideoControlsLayout(fontScale = 1.0f)
    }

    @Test
    fun videoAttachmentControls_meet48dpTargetsAnd8dpSpacingAtLargeFontScale() {
        assertVideoControlsLayout(fontScale = 1.5f)
    }

    private fun assertVideoControlsLayout(fontScale: Float) {
        val post =
            ComposerPostDraft(
                id = "v1",
                text = "Clip",
                video = ComposerVideoState.Idle(uri = "file:///clip.mp4"),
            )
        setPostCard(post, fontScale = fontScale)

        val alt = composeTestRule.onNodeWithTag("video_alt_badge").assertIsDisplayed().getUnclippedBoundsInRoot()
        val cc = composeTestRule.onNodeWithTag("video_caption_badge").assertIsDisplayed().getUnclippedBoundsInRoot()
        val remove = composeTestRule.onNodeWithTag("video_remove_button").assertIsDisplayed().getUnclippedBoundsInRoot()

        for (bounds in listOf(alt, cc, remove)) {
            assertTrue("fontScale=$fontScale width=${bounds.width}", bounds.width >= 47.9.dp)
            assertTrue("fontScale=$fontScale height=${bounds.height}", bounds.height >= 47.9.dp)
        }
        assertTrue("fontScale=$fontScale ALT-to-CC gap=${cc.left - alt.right}", cc.left - alt.right >= 7.9.dp)
        assertTrue("fontScale=$fontScale CC-to-Remove gap=${remove.left - cc.right}", remove.left - cc.right >= 7.9.dp)
    }

    @Test
    fun composerFooter_portraitLanguageSuggestionsMeet48dpHeightAnd8dpGap() {
        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, darkThemeMode = DarkThemeMode.TrueBlack, dynamicColor = false) {
                ComposerFooter(
                    activePost = ComposerPostDraft(text = "Hello world"),
                    threadState = ComposerThreadState(),
                    requireAltText = false,
                    suggestedLanguage = LanguageSuggester.Suggestion("en", 0.99f),
                    onAddPost = {},
                    onOpenPhotos = {},
                    onOpenVideo = {},
                    onOpenGif = {},
                    onOpenInteractionSettings = {},
                    onOpenLanguages = {},
                    onOpenLabels = {},
                    onAcceptLanguage = {},
                    onDismissLanguage = {},
                    isLandscape = false,
                )
            }
        }

        val acceptBounds = composeTestRule.onNodeWithText("Use English").assertIsDisplayed().getUnclippedBoundsInRoot()
        val dismissBounds =
            composeTestRule
                .onNodeWithContentDescription("Dismiss language suggestion")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
        assertTrue("Portrait Use English height >= 48dp, was ${acceptBounds.height}", acceptBounds.height >= 47.9.dp)
        assertTrue("Portrait Dismiss height >= 48dp, was ${dismissBounds.height}", dismissBounds.height >= 47.9.dp)
        assertTrue(
            "Portrait Use-to-Dismiss gap >= 8dp, was ${dismissBounds.left - acceptBounds.right}",
            dismissBounds.left - acceptBounds.right >= 7.9.dp,
        )
    }

    @Test
    fun composerFooter_landscapeLanguageSuggestionsMeet48dpHeightAnd8dpGap() {
        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, darkThemeMode = DarkThemeMode.TrueBlack, dynamicColor = false) {
                ComposerFooter(
                    activePost = ComposerPostDraft(text = "Hello world"),
                    threadState = ComposerThreadState(),
                    requireAltText = false,
                    suggestedLanguage = LanguageSuggester.Suggestion("en", 0.99f),
                    onAddPost = {},
                    onOpenPhotos = {},
                    onOpenVideo = {},
                    onOpenGif = {},
                    onOpenInteractionSettings = {},
                    onOpenLanguages = {},
                    onOpenLabels = {},
                    onAcceptLanguage = {},
                    onDismissLanguage = {},
                    isLandscape = true,
                )
            }
        }

        val landscapeDismissBounds =
            composeTestRule
                .onNodeWithContentDescription("Dismiss")
                .performScrollTo()
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
        val chipBounds =
            composeTestRule
                .onNodeWithText("Write in English?")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
        assertTrue("Landscape chip height >= 48dp, was ${chipBounds.height}", chipBounds.height >= 47.9.dp)
        assertTrue("Landscape dismiss height >= 48dp, was ${landscapeDismissBounds.height}", landscapeDismissBounds.height >= 47.9.dp)
        assertTrue(
            "Landscape chip-to-dismiss gap >= 8dp, was ${landscapeDismissBounds.left - chipBounds.right}",
            landscapeDismissBounds.left - chipBounds.right >= 7.9.dp,
        )
    }

    @Test
    fun bluemojiDraftChip_tappingRemovesPlacementAndKeepsOtherPlacementsSynchronized() {
        val spark = wave.copy(uri = wave.uri + "2", name = ":spark:")
        val first = ComposerPostDraft(text = "Morning").insertBluemoji(wave, 7, 7)
        val second = first.draft.insertBluemoji(spark, first.cursor, first.cursor)
        var draft by mutableStateOf(second.draft)

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, darkThemeMode = DarkThemeMode.TrueBlack, dynamicColor = false) {
                Surface {
                    BluemojiDraftPreview(
                        post = draft,
                        onRemoveSticker = {},
                        onRemoveBluemoji = { placement -> draft = draft.removeBluemojiPlacement(placement).draft },
                        loadImage = { _, _ -> ByteArray(0) },
                    )
                }
            }
        }

        val firstChipTag = "bluemoji_chip_${draft.bluemojiPlacements.first().start}"
        composeTestRule
            .onNodeWithTag(firstChipTag)
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        composeTestRule.runOnIdle {
            assertEquals("Morning :spark: ", draft.text)
            val remaining = draft.bluemojiPlacements.single()
            assertEquals(spark, remaining.item)
            assertEquals(":spark:", draft.text.substring(remaining.start, remaining.end))
        }
    }

    @Test
    fun languageSheet_trueBlackSearchAllowsScrollingToFinalResult() {
        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, darkThemeMode = DarkThemeMode.TrueBlack, dynamicColor = false) {
                Surface {
                    PostLanguagePicker(
                        current = listOf("en"),
                        history = emptyList(),
                        onSave = { _, _ -> },
                        onDismiss = {},
                    )
                }
            }
        }

        composeTestRule.onNodeWithTag("language-search").performTextReplacement("es")
        composeTestRule.onNodeWithTag("language-choices").performScrollToNode(hasTestTag("lang-es"))
        composeTestRule
            .onNodeWithTag("lang-es")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
    }

    @Test
    fun composerPostCard_syncsTypedTextAndPendingCursorSelectionWithTextFieldState() {
        var draft by mutableStateOf(ComposerPostDraft(id = "p1", text = ""))
        var pendingCursor by mutableStateOf<CursorSelectionRequest?>(null)
        val consumedNonces = mutableListOf<Long>()
        val textChanges = mutableListOf<Triple<String, Int, Int>>()

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, darkThemeMode = DarkThemeMode.TrueBlack, dynamicColor = false) {
                Surface(Modifier.width(390.dp)) {
                    ComposerPostCard(
                        post = draft,
                        isActive = true,
                        isThread = false,
                        onFocus = {},
                        onTextChange = { text, start, end ->
                            textChanges += Triple(text, start, end)
                            draft = draft.copy(text = text)
                        },
                        onRemoveSticker = {},
                        onRemovePost = {},
                        onRemoveImage = {},
                        onEditAlt = { _, _ -> },
                        onEditVideoAlt = {},
                        onEditVideoCaptions = {},
                        onEditGifAlt = {},
                        onCropImage = {},
                        onRemoveVideo = {},
                        onRemoveGif = {},
                        onRemoveLink = {},
                        onRemoveQuote = {},
                        pendingCursorSelection = pendingCursor,
                        onConsumeCursorSelection = { nonce ->
                            consumedNonces += nonce
                            if (pendingCursor?.nonce == nonce) {
                                pendingCursor = null
                            }
                        },
                    )
                }
            }
        }

        val input = composeTestRule.onNodeWithTag("composer_input")
        input.performClick()
        input.performTextInput("Hello")
        composeTestRule.waitForIdle()

        assertEquals("Hello", draft.text)
        assertTrue(
            "Expected onTextChange to report typed text and cursor",
            textChanges.any { it.first == "Hello" && it.second == 5 && it.third == 5 },
        )

        composeTestRule.runOnIdle {
            draft = draft.copy(text = "Hello @alice ")
            pendingCursor = CursorSelectionRequest(postId = "p1", cursorPosition = 6, nonce = 42L)
        }
        composeTestRule.waitForIdle()

        assertEquals(listOf(42L), consumedNonces)
        input.assertTextEquals("Hello @alice ")
        input.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.TextSelectionRange, TextRange(6)),
        )
    }

    @OptIn(ExperimentalFoundationApi::class)
    private fun setPasteablePostCard(
        draftProvider: () -> ComposerPostDraft,
        onTextChange: (String) -> Unit,
        onPasteImages: (List<Uri>) -> Unit,
        onRemainingClip: (ClipData) -> Unit = {},
    ) {
        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, darkThemeMode = DarkThemeMode.TrueBlack, dynamicColor = false) {
                Surface(Modifier.width(390.dp)) {
                    Box(
                        Modifier.contentReceiver(
                            ReceiveContentListener { remaining ->
                                onRemainingClip(remaining.clipEntry.clipData)
                                remaining
                            },
                        ),
                    ) {
                        ComposerPostCard(
                            post = draftProvider(),
                            isActive = true,
                            isThread = false,
                            onFocus = {},
                            onTextChange = { text, _, _ -> onTextChange(text) },
                            onPasteImages = onPasteImages,
                            onRemoveSticker = {},
                            onRemovePost = {},
                            onRemoveImage = {},
                            onEditAlt = { _, _ -> },
                            onEditVideoAlt = {},
                            onEditVideoCaptions = {},
                            onEditGifAlt = {},
                            onCropImage = {},
                            onRemoveVideo = {},
                            onRemoveGif = {},
                            onRemoveLink = {},
                            onRemoveQuote = {},
                        )
                    }
                }
            }
        }
    }

    @Test
    fun composerPostCard_contentReceiverForwardsImageUrisAndLeavesPlainTextUnconsumed() {
        var draft by mutableStateOf(ComposerPostDraft(id = "p1", text = ""))
        val pastedBatches = mutableListOf<List<Uri>>()
        setPasteablePostCard(
            draftProvider = { draft },
            onTextChange = { text -> draft = draft.copy(text = text) },
            onPasteImages = { uris -> pastedBatches += uris },
        )

        val clipboard =
            ApplicationProvider
                .getApplicationContext<Context>()
                .getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val input = composeTestRule.onNodeWithTag("composer_input")
        input.performClick()

        val imageUri = Uri.parse("content://media/external/images/media/101")
        val mixedClip =
            ClipData(
                ClipDescription("mixed", arrayOf("image/png", ClipDescription.MIMETYPE_TEXT_PLAIN)),
                ClipData.Item(imageUri),
            ).apply {
                addItem(ClipData.Item("Sunset caption"))
            }
        clipboard.setPrimaryClip(mixedClip)
        input.performSemanticsAction(SemanticsActions.PasteText)
        composeTestRule.waitForIdle()

        assertEquals(listOf(listOf(imageUri)), pastedBatches)
        assertEquals("Sunset caption", draft.text)

        clipboard.setPrimaryClip(ClipData.newPlainText("plain", " more text"))
        input.performSemanticsAction(SemanticsActions.PasteText)
        composeTestRule.waitForIdle()

        assertEquals(1, pastedBatches.size)
        assertEquals("Sunset caption more text", draft.text)
    }

    @Test
    fun composerPostCard_contentReceiverPreservesNonImageUriAlongsideCaptionInMixedClip() {
        var draft by mutableStateOf(ComposerPostDraft(id = "p1", text = ""))
        val pastedBatches = mutableListOf<List<Uri>>()
        var remainingClip: ClipData? = null
        setPasteablePostCard(
            draftProvider = { draft },
            onTextChange = { text -> draft = draft.copy(text = text) },
            onPasteImages = { uris -> pastedBatches += uris },
            onRemainingClip = { clip -> remainingClip = clip },
        )

        val clipboard =
            ApplicationProvider
                .getApplicationContext<Context>()
                .getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val input = composeTestRule.onNodeWithTag("composer_input")
        input.performClick()

        val imageUri = Uri.parse("content://blue.catbird.test.provider/images/sunset.png")
        val linkUri = Uri.parse("https://bsky.app/profile/alice.bsky.social/post/3k2")
        val pdfUri = Uri.parse("content://blue.catbird.test.provider/documents/notes.pdf")
        val mixedClip =
            ClipData(
                ClipDescription(
                    "mixed-uris",
                    arrayOf(
                        "image/png",
                        ClipDescription.MIMETYPE_TEXT_URILIST,
                        "application/pdf",
                        ClipDescription.MIMETYPE_TEXT_PLAIN,
                    ),
                ),
                ClipData.Item(imageUri),
            ).apply {
                addItem(ClipData.Item(linkUri))
                addItem(ClipData.Item(pdfUri))
                addItem(ClipData.Item("Sunset caption"))
            }
        clipboard.setPrimaryClip(mixedClip)
        input.performSemanticsAction(SemanticsActions.PasteText)
        composeTestRule.waitForIdle()

        assertEquals(listOf(listOf(imageUri)), pastedBatches)
        val preservedItems =
            requireNotNull(remainingClip).let { clip ->
                (0 until clip.itemCount).map { clip.getItemAt(it) }
            }
        assertEquals(listOf(linkUri, pdfUri), preservedItems.mapNotNull { it.uri })
        assertEquals(listOf("Sunset caption"), preservedItems.mapNotNull { it.text?.toString() })
        assertEquals("Sunset caption", draft.text)
    }

    @Test
    fun composerPostCard_contentReceiverRejectsFileAndResourceUrisAndPreservesText() {
        var draft by mutableStateOf(ComposerPostDraft(id = "p1", text = ""))
        val pastedBatches = mutableListOf<List<Uri>>()
        var remainingClip: ClipData? = null
        setPasteablePostCard(
            draftProvider = { draft },
            onTextChange = { text -> draft = draft.copy(text = text) },
            onPasteImages = { uris -> pastedBatches += uris },
            onRemainingClip = { clip -> remainingClip = clip },
        )

        val clipboard =
            ApplicationProvider
                .getApplicationContext<Context>()
                .getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val input = composeTestRule.onNodeWithTag("composer_input")
        input.performClick()

        val fileImageUri = Uri.parse("file:///storage/emulated/0/Pictures/private.png")
        val resourceImageUri = Uri.parse("android.resource://blue.catbird/drawable/sample.png")
        val unsupportedClip =
            ClipData(
                ClipDescription("unsupported-schemes", arrayOf("image/png", ClipDescription.MIMETYPE_TEXT_PLAIN)),
                ClipData.Item(fileImageUri),
            ).apply {
                addItem(ClipData.Item(resourceImageUri))
                addItem(ClipData.Item("Caption only"))
            }
        clipboard.setPrimaryClip(unsupportedClip)
        input.performSemanticsAction(SemanticsActions.PasteText)
        composeTestRule.waitForIdle()

        assertTrue("Unsupported file:// and android.resource:// URIs must not reach image importer", pastedBatches.isEmpty())
        val preservedItems =
            requireNotNull(remainingClip).let { clip ->
                (0 until clip.itemCount).map { clip.getItemAt(it) }
            }
        assertEquals(listOf(fileImageUri, resourceImageUri), preservedItems.mapNotNull { it.uri })
        assertEquals("Caption only", draft.text)

        clipboard.setPrimaryClip(
            ClipData(
                ClipDescription("single-file", arrayOf("image/png")),
                ClipData.Item(fileImageUri),
            ),
        )
        input.performSemanticsAction(SemanticsActions.PasteText)
        composeTestRule.waitForIdle()

        clipboard.setPrimaryClip(
            ClipData(
                ClipDescription("single-resource", arrayOf("image/png")),
                ClipData.Item(resourceImageUri),
            ),
        )
        input.performSemanticsAction(SemanticsActions.PasteText)
        composeTestRule.waitForIdle()

        assertTrue("Single-item file:// and android.resource:// clips must also stay outside importer", pastedBatches.isEmpty())
    }
}
