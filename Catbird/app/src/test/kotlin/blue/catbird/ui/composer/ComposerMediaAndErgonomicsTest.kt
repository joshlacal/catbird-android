package blue.catbird.ui.composer

import android.os.Build
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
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
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import blue.catbird.data.bluemoji.BluemojiItem
import blue.catbird.feature.composer.BluemojiDraftPreview
import blue.catbird.feature.composer.ComposerFooter
import blue.catbird.feature.composer.ComposerPostCard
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
}
