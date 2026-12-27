package blue.catbird

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import blue.catbird.data.repository.ResolvedLink
import blue.catbird.feature.composer.ComposerPostCard
import blue.catbird.feature.composer.ComposerUiState
import blue.catbird.feature.composer.linkTextEdit
import blue.catbird.feature.composer.state.ComposerAction
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.feature.composer.state.composerReduce
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LinkTextTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    private val url = "https://example.org/post"
    private val preview = ResolvedLink.External(url, "Winter at the lake", "Which birds stay all year?", null)
    private val initial = ComposerPostDraft(text = "Field notes $url", linkUrl = url)
    private val thread = mutableStateOf(ComposerThreadState(posts = listOf(initial)))
    private val resolved = mutableStateOf<ResolvedLink.External?>(null)

    @Test
    fun previewAndRestore() = exercise(LayoutDirection.Ltr)

    @Test
    fun previewAndRestoreMirrored() = exercise(LayoutDirection.Rtl)

    private fun exercise(direction: LayoutDirection) {
        val hide = ui.activity.getString(R.string.link_hide_url)
        val show = ui.activity.getString(R.string.link_show_url)
        mount(direction)
        ui.onNodeWithText(hide).assertIsNotEnabled()
        ui.runOnIdle { resolved.value = preview }
        tap(hide, "before-$direction")
        ui.onNodeWithText(preview.title).assertIsDisplayed()
        ui.runOnIdle {
            assertEquals("Field notes ", thread.value.activePost.text)
            assertEquals(url, thread.value.activePost.linkUrl)
            assertTrue(ComposerUiState(threadState = thread.value, resolvedLinks = mapOf(url to preview)).canPost)
        }
        captureExpressiveScreen("hidden-$direction", ui.onRoot())
        ui.runOnIdle { resolved.value = null }
        ui.onNodeWithText(ui.activity.getString(R.string.link_card_recovery)).performScrollTo().assertIsDisplayed()
        assertFalse(ComposerUiState(threadState = thread.value).canPost)
        tap(show, "unavailable-$direction")
        ui.runOnIdle { assertEquals(initial.text, thread.value.activePost.text) }
        ui.onNodeWithContentDescription(ui.activity.getString(R.string.link_remove_preview)).performScrollTo().performTouchInput { click() }
        ui.onNodeWithText(hide).assertDoesNotExist()
        ui.runOnIdle {
            assertEquals(null, thread.value.activePost.linkUrl)
            assertEquals(initial.text, thread.value.activePost.text)
        }
    }

    private fun tap(
        label: String,
        name: String,
    ) {
        val node = ui.onNodeWithText(label)
        node
            .performScrollTo()
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        captureExpressiveScreen(name, ui.onRoot())
        node.performTouchInput { click() }
    }

    private fun mount(direction: LayoutDirection) {
        ui.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                CatbirdTheme(dynamicColor = false, darkTheme = direction == LayoutDirection.Rtl) {
                    Surface {
                        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp)) {
                            ComposerPostCard(
                                post = thread.value.posts.first(),
                                isActive = true,
                                isThread = false,
                                onFocus = {},
                                onTextChange = { _, _, _ -> },
                                onRemoveSticker = {},
                                onRemovePost = {},
                                onRemoveImage = {},
                                resolvedLink = resolved.value,
                                onChangeLinkText = { post ->
                                    val edit = checkNotNull(post.linkTextEdit(resolved.value))
                                    thread.value = composerReduce(thread.value, ComposerAction.UpdateText(post.id, edit.text, edit.cursor))
                                },
                                onEditAlt = { _, _ -> },
                                onEditVideoAlt = {},
                                onEditVideoCaptions = {},
                                onEditGifAlt = {},
                                onCropImage = {},
                                onRemoveVideo = {},
                                onRemoveGif = {},
                                onRemoveLink = { thread.value = composerReduce(thread.value, ComposerAction.DismissLink(initial.id, it)) },
                                onRemoveQuote = {},
                            )
                        }
                    }
                }
            }
        }
    }
}
