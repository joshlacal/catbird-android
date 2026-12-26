package blue.catbird.feature.composer.drafts

import blue.catbird.feature.composer.state.ComposerGif
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerQuotePreview
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.feature.composer.state.ThreadgateSetting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class DraftMapperTest {

    @Test
    fun explicitlyUntaggedDraftSurvivesRoundTrip() {
        val state =
            ComposerThreadState(
                posts = listOf(ComposerPostDraft(text = "123")),
                languages = emptyList(),
                hasExplicitLanguages = true,
            )

        val (draft, _) = DraftMapper.toServerDraft(state, "dev-1", "Pixel 9")
        assertTrue(draft.langs?.isEmpty() == true)
        val restored = DraftMapper.fromServerDraft(draft, emptyMap())
        assertTrue(restored.languages.isEmpty())
        assertTrue(restored.hasExplicitLanguages)
    }

    @Test
    fun `gif survives draft round trip via external url params`() {
        val gif =
            ComposerGif(
                url = "https://media.tenor.com/a/b.gif",
                width = 100,
                height = 50,
                title = "",
                previewUrl = "p",
                alt = "waving",
            )
        val state =
            ComposerThreadState(
                posts = listOf(ComposerPostDraft(id = "p1", gif = gif)),
            )

        val (draft, _) = DraftMapper.toServerDraft(state, "dev-1", "Pixel 9")
        val restored = DraftMapper.fromServerDraft(draft, emptyMap())

        val restoredGif = restored.posts[0].gif
        assertNotNull(restoredGif)
        assertEquals(100, restoredGif!!.width)
        assertEquals(50, restoredGif.height)
        assertEquals("waving", restoredGif.alt)
        assertEquals("https://media.tenor.com/a/b.gif", restoredGif.url)
    }

    @Test
    fun `text labels and gates survive draft round trip`() {
        val state =
            ComposerThreadState(
                posts =
                    listOf(
                        ComposerPostDraft(id = "p1", text = "First post", labels = listOf("sexual")),
                        ComposerPostDraft(id = "p2", text = "Second post"),
                    ),
                threadgate = listOf(ThreadgateSetting.Nobody),
                quotesDisabled = true,
                languages = listOf("en", "ja"),
            )

        val (draft, _) = DraftMapper.toServerDraft(state, "dev-1", "Pixel 9")
        val restored = DraftMapper.fromServerDraft(draft, emptyMap())

        assertEquals(2, restored.posts.size)
        assertEquals("First post", restored.posts[0].text)
        assertEquals(listOf("sexual"), restored.posts[0].labels)
        assertEquals("Second post", restored.posts[1].text)
        assertTrue(restored.quotesDisabled)
        assertEquals(listOf(ThreadgateSetting.Nobody), restored.threadgate)
        assertEquals(listOf("en", "ja"), restored.languages)
        assertFalse(restored.isDirty)
    }

    @Test
    fun `quoted post survives draft round trip via embedRecords`() {
        val quoteUri = "at://did:plc:quoted123/app.bsky.feed.post/3qabc"
        val quoteCid = "bafyreiquotecid123"
        val state =
            ComposerThreadState(
                posts =
                    listOf(
                        ComposerPostDraft(
                            id = "p1",
                            text = "Commenting on this",
                            quoteUri = quoteUri,
                            quotePreview =
                                ComposerQuotePreview(
                                    uri = quoteUri,
                                    cid = quoteCid,
                                    authorHandle = "quoted.bsky.social",
                                    text = "Original text",
                                ),
                        ),
                    ),
            )

        val (draft, _) = DraftMapper.toServerDraft(state, "dev-1", "Pixel 9")
        assertEquals(1, draft.posts[0].embedRecords?.size)

        val restored = DraftMapper.fromServerDraft(draft, emptyMap())
        assertEquals(quoteUri, restored.posts[0].quoteUri)
        assertEquals(quoteUri, restored.posts[0].quotePreview?.uri)
        assertEquals(quoteCid, restored.posts[0].quotePreview?.cid)
    }
}
