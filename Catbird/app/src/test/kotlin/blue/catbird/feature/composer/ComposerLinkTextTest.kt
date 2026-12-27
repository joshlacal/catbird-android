package blue.catbird.feature.composer

import blue.catbird.data.repository.ResolvedLink
import blue.catbird.feature.composer.drafts.DraftMapper
import blue.catbird.feature.composer.state.ComposerAction
import blue.catbird.feature.composer.state.ComposerImageRef
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.feature.composer.state.composerReduce
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposerLinkTextTest {
    private val url = "https://example.org/post"
    private val preview = ResolvedLink.External(url, "News", "Winter", null)

    @Test
    fun removesOnlyFirstExactTokenAndKeepsPunctuationAndWhitespace() {
        val prefix = "\n💬  $url/longer   $url?x=1\t"
        val post = ComposerPostDraft(text = "$prefix($url),  $url.\n", linkUrl = url)
        val edit = checkNotNull(post.linkTextEdit(preview))
        assertEquals("$prefix(),  $url.\n", edit.text)
        assertEquals(prefix.length + 1, edit.cursor)
        assertFalse(post.copy(text = edit.text).cardOnlyLink)
    }

    @Test
    fun ignoresLinksInsideOtherTokensAndNeverDeletesAPrefix() {
        for (text in listOf("x$url", "$url/path", "$url?x=1", "$url#section", "https://site.test/?to=$url", "$url(abc)")) {
            val post = ComposerPostDraft(text = text, linkUrl = url)
            assertTrue(post.cardOnlyLink)
            assertEquals("$text $url", post.linkTextEdit(preview)?.text)
        }
    }

    @Test
    fun blocksHidingUntilResolvedAndWhenMediaOrGifDraftWouldReplaceCard() {
        val post = ComposerPostDraft(text = url, linkUrl = url)
        assertNull(post.linkTextEdit(null))
        val withMedia = post.copy(images = listOf(ComposerImageRef("a", "file:///a.jpg")))
        assertNull(withMedia.linkTextEdit(preview))
        assertTrue(withMedia.copy(text = "").needsLinkRecovery(preview))
        val gif = "https://gifs.bsky.app/a?hh=2&ww=2"
        assertNull(ComposerPostDraft(text = gif, linkUrl = gif).linkTextEdit(preview.copy(uri = gif)))
    }

    @Test
    fun cardOnlyDraftKeepsExternalAndRequiresRecoveryIfUnavailable() {
        val original = ComposerPostDraft(text = url, linkUrl = url)
        val edit = checkNotNull(original.linkTextEdit(preview))
        val state = ComposerThreadState(posts = listOf(original.copy(text = edit.text)))
        assertEquals("", state.activePost.text)
        val (draft, _) = DraftMapper.toServerDraft(state, "device", "Pixel")
        val restored = DraftMapper.fromServerDraft(draft, emptyMap())
        val post = restored.activePost
        assertEquals(url, post.linkUrl)
        assertEquals("", post.text)
        val unresolved = ComposerUiState(threadState = restored)
        assertFalse(unresolved.canPost)
        assertTrue(unresolved.copy(resolvedLinks = mapOf(url to preview)).canPost)
        val show = checkNotNull(post.linkTextEdit(null))
        assertEquals(url, show.text)
        val visible = composerReduce(restored, ComposerAction.UpdateText(post.id, show.text, show.cursor))
        assertTrue(ComposerUiState(threadState = visible).canPost)
        val dismissed = composerReduce(visible, ComposerAction.DismissLink(post.id, url))
        assertNull(dismissed.activePost.linkUrl)
        assertEquals(url, dismissed.activePost.text)
    }
}
