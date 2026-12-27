package blue.catbird.ui.post

import blue.catbird.feature.composer.ComposerUiState
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.services.posting.FacetDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test

class PostComposerViewModelTest {

  private fun uiStateWithText(text: String, isPosting: Boolean = false): ComposerUiState {
    return ComposerUiState(
      threadState = ComposerThreadState(
        posts = listOf(ComposerPostDraft(text = text))
      ),
      isPosting = isPosting,
    )
  }

  // ── charCount / grapheme counting ───────────────────────────────────

  @Test
  fun `empty string has zero count`() {
    assertEquals(0, FacetDetector.shortenedGraphemeLength(""))
  }

  @Test
  fun `ASCII text count equals char count`() {
    assertEquals(5, FacetDetector.shortenedGraphemeLength("Hello"))
  }

  @Test
  fun `emoji counts as one`() {
    assertEquals(1, FacetDetector.shortenedGraphemeLength("👋"))
    assertEquals(3, FacetDetector.shortenedGraphemeLength("Hi👋"))
  }

  @Test
  fun `mixed text and emoji`() {
    // "Hello 🌍" = 7 (5 letters + space + globe)
    assertEquals(7, FacetDetector.shortenedGraphemeLength("Hello 🌍"))
  }

  @Test
  fun `at limit returns 300`() {
    assertEquals(300, FacetDetector.shortenedGraphemeLength("a".repeat(300)))
  }

  @Test
  fun `over limit returns count above 300`() {
    assertEquals(301, FacetDetector.shortenedGraphemeLength("a".repeat(301)))
  }

  // ── ComposerUiState computed properties ───────────────────────────────

  @Test
  fun `canPost is false when text is blank`() {
    assertFalse(uiStateWithText("").canPost)
    assertFalse(uiStateWithText("   ").canPost)
  }

  @Test
  fun `canPost is true when text is not blank`() {
    assertTrue(uiStateWithText("Hello world").canPost)
  }

  @Test
  fun `canPost is false when posting`() {
    assertFalse(uiStateWithText("Hello", isPosting = true).canPost)
  }

  @Test
  fun `canPost is true at exactly the 300-character limit`() {
    assertTrue(uiStateWithText("a".repeat(300)).canPost)
  }

  @Test
  fun `canPost is false when text exceeds the character limit`() {
    assertFalse(uiStateWithText("a".repeat(301)).canPost)
  }

    @Test
    fun `post button label ignores stale publishStage when not posting`() {
        val base =
            ComposerUiState(
                threadState = ComposerThreadState(posts = listOf(ComposerPostDraft(text = "Hello"))),
                isPosting = false,
                publishStage = blue.catbird.services.posting.PublishStage.UPLOADING_IMAGES,
            )
        val singleLabel =
            blue.catbird.feature.composer
                .composerPostButtonLabel(base)
        assertEquals("Post", singleLabel)

        val thread =
            base.copy(
                threadState =
                    ComposerThreadState(
                        posts = listOf(ComposerPostDraft(id = "p1", text = "One"), ComposerPostDraft(id = "p2", text = "Two")),
                    ),
                publishStage = blue.catbird.services.posting.PublishStage.POSTING,
            )
        val threadLabel =
            blue.catbird.feature.composer
                .composerPostButtonLabel(thread)
        assertEquals("Post All", threadLabel)

        val reply = base.copy(isReplying = true)
        val replyLabel =
            blue.catbird.feature.composer
                .composerPostButtonLabel(reply)
        assertEquals("Reply", replyLabel)
    }

    @Test
    fun `post button label shows publishStage while posting`() {
        val uploading =
            ComposerUiState(
                threadState = ComposerThreadState(posts = listOf(ComposerPostDraft(text = "Hello"))),
                isPosting = true,
                publishStage = blue.catbird.services.posting.PublishStage.UPLOADING_IMAGES,
            )
        val uploadingLabel =
            blue.catbird.feature.composer
                .composerPostButtonLabel(uploading)
        assertEquals("Uploading...", uploadingLabel)

        val posting = uploading.copy(publishStage = blue.catbird.services.posting.PublishStage.POSTING)
        val postingLabel =
            blue.catbird.feature.composer
                .composerPostButtonLabel(posting)
        assertEquals("Posting...", postingLabel)
    }
}
