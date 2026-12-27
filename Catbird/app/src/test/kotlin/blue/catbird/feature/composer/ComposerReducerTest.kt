package blue.catbird.feature.composer

import blue.catbird.feature.composer.state.ComposerAction
import blue.catbird.feature.composer.state.ComposerGif
import blue.catbird.feature.composer.state.ComposerImageRef
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerQuotePreview
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.feature.composer.state.ComposerVideoState
import blue.catbird.feature.composer.state.VideoCaption
import blue.catbird.feature.composer.state.composerReduce
import blue.catbird.feature.composer.state.isBskyPostUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposerReducerTest {
    private fun initialState(): ComposerThreadState =
        ComposerThreadState(
            posts = listOf(ComposerPostDraft(id = "post-1")),
            activePostIndex = 0,
        )

    private fun imageRef(id: String) =
        ComposerImageRef(
            id = id,
            uri = "file://cache/$id.jpg",
            width = 100,
            height = 100,
        )

    @Test
    fun `add post inserts after active post and focuses it`() {
        val s0 = initialState()
        val s1 = composerReduce(s0, ComposerAction.AddPost)
        assertEquals(2, s1.posts.size)
        assertEquals(1, s1.activePostIndex)
        assertEquals("post-1", s1.posts[0].id)
        assertTrue(s1.isDirty)
    }

    @Test
    fun `remove post guards against empty and adjusts active index`() {
        var s = initialState()
        s = composerReduce(s, ComposerAction.AddPost) // size = 2, active = 1
        val secondPostId = s.posts[1].id

        // Cannot remove only post
        val single = composerReduce(initialState(), ComposerAction.RemovePost("post-1"))
        assertEquals(1, single.posts.size)

        // Remove second post
        val removed = composerReduce(s, ComposerAction.RemovePost(secondPostId))
        assertEquals(1, removed.posts.size)
        assertEquals(0, removed.activePostIndex)
        assertEquals("post-1", removed.posts[0].id)
    }

    @Test
    fun `removing last image and link clears labels`() {
        var s = initialState()
        s = composerReduce(s, ComposerAction.SetLabels("post-1", listOf("sexual")))
        s = composerReduce(s, ComposerAction.AddImages("post-1", listOf(imageRef("a"))))
        assertEquals(listOf("sexual"), s.posts[0].labels)

        s = composerReduce(s, ComposerAction.RemoveImage("post-1", "a"))
        assertEquals(emptyList<String>(), s.posts[0].labels)
    }

    @Test
    fun `media mutual exclusion - video clears images and gif`() {
        var s = initialState()
        s = composerReduce(s, ComposerAction.AddImages("post-1", listOf(imageRef("a"))))
        assertEquals(1, s.posts[0].images.size)

        val video = ComposerVideoState.Idle(uri = "file://video.mp4")
        s = composerReduce(s, ComposerAction.SetVideo("post-1", video))
        assertEquals(0, s.posts[0].images.size)
        assertEquals(video, s.posts[0].video)

        val gif = ComposerGif(url = "https://media.tenor.com/x.gif", width = 100, height = 100, title = "cat", previewUrl = "p")
        s = composerReduce(s, ComposerAction.SetGif("post-1", gif))
        assertNull(s.posts[0].video)
        assertEquals(gif, s.posts[0].gif)
    }

    @Test
    fun `attach link routes bsky post url to quote uri if empty`() {
        var s = initialState()
        s = composerReduce(s, ComposerAction.AttachLink("post-1", "https://bsky.app/profile/alice.bsky.social/post/3abc123"))
        assertEquals("https://bsky.app/profile/alice.bsky.social/post/3abc123", s.posts[0].quoteUri)
        assertNull(s.posts[0].linkUrl)

        // If quote is filled, second bsky post url goes to linkUrl
        s = composerReduce(s, ComposerAction.AttachLink("post-1", "https://bsky.app/profile/bob.bsky.social/post/3def456"))
        assertEquals("https://bsky.app/profile/alice.bsky.social/post/3abc123", s.posts[0].quoteUri)
        assertEquals("https://bsky.app/profile/bob.bsky.social/post/3def456", s.posts[0].linkUrl)
    }

    @Test
    fun `attach regular url goes to linkUrl`() {
        var s = initialState()
        s = composerReduce(s, ComposerAction.AttachLink("post-1", "https://example.com/page"))
        assertNull(s.posts[0].quoteUri)
        assertEquals("https://example.com/page", s.posts[0].linkUrl)
    }

    @Test
    fun `dismiss link adds to dismissed set and clears linkUrl`() {
        var s = initialState()
        s = composerReduce(s, ComposerAction.AttachLink("post-1", "https://example.com/page"))
        s = composerReduce(s, ComposerAction.DismissLink("post-1", "https://example.com/page"))
        assertNull(s.posts[0].linkUrl)
        assertTrue(s.posts[0].dismissedLinkUrls.contains("https://example.com/page"))
    }

    @Test
    fun `restore from draft marks isDirty false`() {
        val s =
            ComposerThreadState(
                posts = listOf(ComposerPostDraft(id = "p1", text = "hello")),
                isDirty = true,
            )
        val restored = composerReduce(initialState(), ComposerAction.RestoreFromDraft(s))
        assertEquals("hello", restored.posts[0].text)
        assertFalse(restored.isDirty)
    }

    @Test
    fun `languages capped at 3`() {
        var s = initialState()
        s = composerReduce(s, ComposerAction.SetLanguages(listOf("en", "ja", "de", "fr")))
        assertEquals(listOf("en", "ja", "de"), s.languages)
    }

    @Test
    fun `attach link routes at protocol post uri to quoteUri`() {
        val atUri = "at://did:plc:alice123/app.bsky.feed.post/3abc123"
        assertTrue(isBskyPostUrl(atUri))
        val s = composerReduce(initialState(), ComposerAction.AttachLink("post-1", atUri))
        assertEquals(atUri, s.posts[0].quoteUri)
        assertNull(s.posts[0].linkUrl)
    }

    @Test
    fun `setQuote and updateQuotePreview manage preview and dirty state`() {
        val preview =
            ComposerQuotePreview(
                uri = "at://did:plc:alice/app.bsky.feed.post/3q1",
                cid = "bafyQ1",
                authorHandle = "alice.bsky.social",
                text = "Quoted body",
            )
        var s = composerReduce(initialState(), ComposerAction.SetQuote("post-1", preview.uri, null))
        assertEquals(preview.uri, s.posts[0].quoteUri)
        assertNull(s.posts[0].quotePreview)
        assertTrue(s.isDirty)

        s = composerReduce(s, ComposerAction.MarkSaved("draft-1"))
        assertFalse(s.isDirty)

        s = composerReduce(s, ComposerAction.UpdateQuotePreview("post-1", preview))
        assertEquals(preview, s.posts[0].quotePreview)
        assertFalse(s.isDirty)

        s = composerReduce(s, ComposerAction.RemoveQuote("post-1"))
        assertNull(s.posts[0].quoteUri)
        assertNull(s.posts[0].quotePreview)
        assertTrue(s.isDirty)
    }

    @Test
    fun `setVideoState preserves existing altText and captions across progress transitions`() {
        var s = initialState()
        s = composerReduce(s, ComposerAction.SetVideo("post-1", ComposerVideoState.Idle("file://v.mp4")))
        s = composerReduce(s, ComposerAction.SetVideoAlt("post-1", "Sunset waves"))
        val captions = listOf(VideoCaption(lang = "en", vttUri = "file://en.vtt"))
        s = composerReduce(s, ComposerAction.SetVideoCaptions("post-1", captions))

        // Upload progress update arrives with default blank altText and empty captions
        s =
            composerReduce(
                s,
                ComposerAction.SetVideoState(
                    "post-1",
                    ComposerVideoState.Done(
                        uri = "file://v.mp4",
                        jobId = "j1",
                        blobJson = "{}",
                        width = 1280,
                        height = 720,
                    ),
                ),
            )

        val video = s.posts[0].video as ComposerVideoState.Done
        assertEquals("Sunset waves", video.altText)
        assertEquals(captions, video.captions)
    }

    @Test
    fun `setImageCrop on inactive post updates target post and marks thread dirty`() {
        val post1 =
            ComposerPostDraft(
                id = "post-1",
                images =
                    listOf(
                        ComposerImageRef(
                            id = "img-1",
                            uri = "file:///cache/original.jpg",
                            width = 800,
                            height = 600,
                            localRefPath = "drafts/original.jpg",
                        ),
                    ),
            )
        val post2 =
            ComposerPostDraft(
                id = "post-2",
                text = "Second post",
                images =
                    listOf(
                        ComposerImageRef(
                            id = "img-2",
                            uri = "file:///cache/second.jpg",
                            width = 400,
                            height = 400,
                        ),
                    ),
            )
        val initial =
            ComposerThreadState(
                posts = listOf(post1, post2),
                activePostIndex = 1,
                isDirty = false,
            )

        val updated =
            composerReduce(
                initial,
                ComposerAction.SetImageCrop(
                    postId = "post-1",
                    imageId = "img-1",
                    newUri = "file:///cache/cropped.jpg",
                    width = 500,
                    height = 500,
                ),
            )

        assertTrue(updated.isDirty)
        assertEquals(1, updated.activePostIndex)
        val croppedImage = updated.posts[0].images.single()
        assertEquals("file:///cache/cropped.jpg", croppedImage.uri)
        assertEquals(500, croppedImage.width)
        assertEquals(500, croppedImage.height)
        assertNull(croppedImage.localRefPath)
        assertEquals(post2, updated.posts[1])
    }

    @Test
    fun `setVideoState preserves thumbnailUri, durationMs, width, and height across all transitions`() {
        var s = initialState()
        val initialVideo =
            ComposerVideoState.Idle(
                uri = "file://clip.mp4",
                altText = "Harbor sunset",
                captions = listOf(VideoCaption(lang = "en", vttUri = "file://en.vtt")),
                thumbnailUri = "file://cache/thumb_1.jpg",
                durationMs = 24_000L,
                width = 1920,
                height = 1080,
            )
        s = composerReduce(s, ComposerAction.SetVideo("post-1", initialVideo))

        val transitions =
            listOf(
                ComposerVideoState.Idle(uri = "file://clip.mp4"),
                ComposerVideoState.Transcoding(uri = "file://clip.mp4", progress = 0.25f),
                ComposerVideoState.Uploading(uri = "file://clip.mp4", progress = 0.65f),
                ComposerVideoState.Processing(uri = "file://clip.mp4", jobId = "job-1", progress = 0.9f),
                ComposerVideoState.Done(uri = "file://clip.mp4", jobId = "job-1", blobJson = "{}"),
                ComposerVideoState.Error(uri = "file://clip.mp4", message = "Network error", jobId = "job-1"),
            )

        for (next in transitions) {
            s = composerReduce(s, ComposerAction.SetVideoState("post-1", next))
            val current = s.posts[0].video!!
            assertEquals("thumbnailUri for ${next::class.simpleName}", "file://cache/thumb_1.jpg", current.thumbnailUri)
            assertEquals("durationMs for ${next::class.simpleName}", 24_000L, current.durationMs)
            assertEquals("width for ${next::class.simpleName}", 1920, current.width)
            assertEquals("height for ${next::class.simpleName}", 1080, current.height)
            assertEquals("altText for ${next::class.simpleName}", "Harbor sunset", current.altText)
            assertEquals("captions for ${next::class.simpleName}", 1, current.captions.size)
        }
    }

    @Test
    fun `updateVideoMetadata backfills missing preview fields without marking clean draft dirty`() {
        val restored =
            ComposerThreadState(
                posts = listOf(ComposerPostDraft(id = "post-1", video = ComposerVideoState.Idle("file://clip.mp4"))),
                isDirty = false,
            )
        val updated =
            composerReduce(
                restored,
                ComposerAction.UpdateVideoMetadata(
                    postId = "post-1",
                    uri = "file://clip.mp4",
                    thumbnailUri = "file://cache/thumb_backfill.jpg",
                    durationMs = 15_000L,
                    width = 1280,
                    height = 720,
                ),
            )
        val video = updated.posts[0].video!!
        assertEquals("file://cache/thumb_backfill.jpg", video.thumbnailUri)
        assertEquals(15_000L, video.durationMs)
        assertEquals(1280, video.width)
        assertEquals(720, video.height)
        assertFalse(updated.isDirty)
    }
}
