package blue.catbird

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import blue.catbird.feature.composer.ComposerPostCard
import blue.catbird.feature.composer.ComposerUiState
import blue.catbird.feature.composer.state.ComposerAction
import blue.catbird.feature.composer.state.ComposerImageRef
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.feature.composer.state.composerReduce
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PhotoImportTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun retryAndRemove() = exercise(LayoutDirection.Ltr)

    @Test
    fun retryAndRemoveMirrored() = exercise(LayoutDirection.Rtl)

    private fun exercise(direction: LayoutDirection) {
        val failed = ComposerImageRef("pending", "", importSource = "content://fixture/two")
        val first =
            ComposerImageRef("ready", "android.resource://${ui.activity.packageName}/${android.R.drawable.ic_menu_gallery}", "Gallery")
        val post = ComposerPostDraft(text = "At the lake", images = listOf(first, failed))
        val thread = mutableStateOf(ComposerThreadState(posts = listOf(post, ComposerPostDraft(text = "Evening")), activePostIndex = 1))
        val retry = ui.activity.getString(R.string.photo_import_retry, 2)
        val remove = ui.activity.getString(R.string.photo_import_remove, 2)
        mount(direction, thread, post, failed)
        assertFalse(ComposerUiState(threadState = thread.value).canPost)
        for (label in listOf(retry, remove)) {
            ui
                .onNodeWithText(label)
                .performScrollTo()
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }
        captureExpressiveScreen("failed-$direction", ui.onRoot())
        ui.onNodeWithText(retry).performScrollTo().performTouchInput { click() }
        ui.onNodeWithText(retry).assertDoesNotExist()
        ui.onNodeWithText(ui.activity.getString(R.string.photo_import_loading, 2)).assertIsDisplayed()
        assertFalse(ComposerUiState(threadState = thread.value).canPost)
        captureExpressiveScreen("loading-$direction", ui.onRoot())
        ui.onNodeWithText(remove).performScrollTo().performTouchInput { click() }
        ui.onNodeWithText(remove).assertDoesNotExist()
        ui.runOnIdle {
            assertEquals(
                listOf(first),
                thread.value.posts
                    .first()
                    .images,
            )
            assertEquals("Evening", thread.value.activePost.text)
            assertTrue(ComposerUiState(threadState = thread.value).canPost)
        }
    }

    private fun mount(
        direction: LayoutDirection,
        thread: MutableState<ComposerThreadState>,
        post: ComposerPostDraft,
        failed: ComposerImageRef,
    ) {
        ui.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                CatbirdTheme(dynamicColor = false, darkTheme = direction == LayoutDirection.Rtl) {
                    Surface {
                        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp)) {
                            ComposerPostCard(
                                post = thread.value.posts.first(),
                                isActive = false,
                                isThread = true,
                                onFocus = {},
                                onTextChange = { _, _, _ -> },
                                onRemoveSticker = {},
                                onRemovePost = {},
                                onRemoveImage = { id ->
                                    thread.value = composerReduce(thread.value, ComposerAction.RemoveImage(post.id, id))
                                },
                                onRetryPhoto = { id ->
                                    assertEquals(failed.id, id)
                                    thread.value =
                                        composerReduce(
                                            thread.value,
                                            ComposerAction.UpdateImport(post.id, failed, failed.copy(importing = true)),
                                        )
                                },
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
    }
}
