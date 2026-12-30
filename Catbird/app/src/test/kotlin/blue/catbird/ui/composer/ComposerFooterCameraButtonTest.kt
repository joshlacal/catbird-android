package blue.catbird.ui.composer

import android.app.Application
import android.content.Context
import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import blue.catbird.R
import blue.catbird.feature.composer.ComposerFooter
import blue.catbird.feature.composer.state.ComposerGif
import blue.catbird.feature.composer.state.ComposerImageRef
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.feature.composer.state.ComposerVideoState
import blue.catbird.feature.composer.state.MAX_GALLERY_IMAGES
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComposerFooterCameraButtonTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun portraitToolbarShows48dpCameraButtonAndInvokesCallback() {
        var clicks = 0
        setFooter(
            activePost = ComposerPostDraft(text = "Hello"),
            isLandscape = false,
            onOpenCamera = { clicks++ },
        )

        val label = context.getString(R.string.composer_take_photo)
        val node = composeTestRule.onNodeWithContentDescription(label)
        val bounds = node.assertIsDisplayed().assertIsEnabled().getUnclippedBoundsInRoot()
        assertTrue("Width must be >= 48dp, was ${bounds.width}", bounds.width >= 47.9.dp)
        assertTrue("Height must be >= 48dp, was ${bounds.height}", bounds.height >= 47.9.dp)

        node.performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun landscapeToolbarShows48dpCameraButtonAndInvokesCallback() {
        var clicks = 0
        setFooter(
            activePost = ComposerPostDraft(text = "Hello"),
            isLandscape = true,
            onOpenCamera = { clicks++ },
        )

        val label = context.getString(R.string.composer_take_photo)
        val node = composeTestRule.onNodeWithContentDescription(label)
        val bounds = node.assertIsDisplayed().assertIsEnabled().getUnclippedBoundsInRoot()
        assertTrue("Width must be >= 48dp, was ${bounds.width}", bounds.width >= 47.9.dp)
        assertTrue("Height must be >= 48dp, was ${bounds.height}", bounds.height >= 47.9.dp)

        node.performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun cameraButtonHiddenWhenCameraUnavailable() {
        setFooter(
            activePost = ComposerPostDraft(text = "No camera"),
            isLandscape = false,
            onOpenCamera = null,
        )

        val label = context.getString(R.string.composer_take_photo)
        composeTestRule.onNodeWithContentDescription(label).assertDoesNotExist()
    }

    @Test
    fun cameraButtonDisabledAt10ImageCapInPortrait() {
        val fullImages =
            List(MAX_GALLERY_IMAGES) { index ->
                ComposerImageRef(id = "img-$index", uri = "file:///img_$index.jpg")
            }
        setFooter(
            activePost = ComposerPostDraft(images = fullImages),
            isLandscape = false,
            onOpenCamera = {},
        )

        val label = context.getString(R.string.composer_take_photo)
        composeTestRule.onNodeWithContentDescription(label).assertIsDisplayed().assertIsNotEnabled()
    }

    @Test
    fun cameraButtonDisabledWhenVideoAttachedInLandscape() {
        setFooter(
            activePost = ComposerPostDraft(video = ComposerVideoState.Idle(uri = "file:///clip.mp4")),
            isLandscape = true,
            onOpenCamera = {},
        )

        val label = context.getString(R.string.composer_take_photo)
        composeTestRule.onNodeWithContentDescription(label).assertIsDisplayed().assertIsNotEnabled()
    }

    @Test
    fun cameraButtonDisabledWhenGifAttached() {
        setFooter(
            activePost =
                ComposerPostDraft(
                    gif = ComposerGif(url = "https://example.com/a.gif", previewUrl = "https://example.com/p.gif"),
                ),
            isLandscape = false,
            onOpenCamera = {},
        )

        val label = context.getString(R.string.composer_take_photo)
        composeTestRule.onNodeWithContentDescription(label).assertIsDisplayed().assertIsNotEnabled()
    }

    @Test
    fun cameraButtonDisabledWhenPosting() {
        setFooter(
            activePost = ComposerPostDraft(text = "Sending"),
            isLandscape = false,
            isPosting = true,
            onOpenCamera = {},
        )

        val label = context.getString(R.string.composer_take_photo)
        composeTestRule.onNodeWithContentDescription(label).assertIsDisplayed().assertIsNotEnabled()
    }

    private fun setFooter(
        activePost: ComposerPostDraft,
        isLandscape: Boolean,
        isPosting: Boolean = false,
        onOpenCamera: (() -> Unit)?,
    ) {
        composeTestRule.setContent {
            CatbirdTheme(dynamicColor = false) {
                ComposerFooter(
                    activePost = activePost,
                    threadState = ComposerThreadState(posts = listOf(activePost)),
                    requireAltText = false,
                    suggestedLanguage = null,
                    onAddPost = {},
                    onOpenPhotos = {},
                    onOpenCamera = onOpenCamera,
                    onOpenVideo = {},
                    onOpenGif = {},
                    onOpenInteractionSettings = {},
                    onOpenLanguages = {},
                    onOpenLabels = {},
                    onAcceptLanguage = {},
                    onDismissLanguage = {},
                    isLandscape = isLandscape,
                    isPosting = isPosting,
                )
            }
        }
    }
}
