package blue.catbird.ui.video

import blue.catbird.navigation.Routes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.URLDecoder

class VideoFeedEntryTest {
    private val postUri = "at://did:plc:abc123/app.bsky.feed.post/3kxyz"

    @Test
    fun inlineEntry_opensAuthorVideoFeedAtTappedPost() {
        val route = VideoFeedEntry.routeFor(postUri)
        assertEquals(
            Routes.videoFeed(authorDid = "did:plc:abc123", filter = "posts_with_video", startPostUri = postUri),
            route,
        )
        val query =
            route!!.substringAfter('?').split('&').associate {
                it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8")
            }
        assertEquals("did:plc:abc123", query["authorDid"])
        assertEquals("posts_with_video", query["filter"])
        assertEquals(postUri, query["startPostUri"])
        assertNull(query["feedUri"])
    }

    @Test
    fun inlineEntry_didWebAuthor() {
        val uri = "at://did:web:example.com/app.bsky.feed.post/1"
        assertEquals("did:web:example.com", VideoFeedEntry.authorDidOf(uri))
    }

    @Test
    fun inlineEntry_rejectsNonPostUris() {
        assertNull(VideoFeedEntry.routeFor(""))
        assertNull(VideoFeedEntry.routeFor("https://bsky.app/profile/x/post/1"))
        assertNull(VideoFeedEntry.routeFor("at://alice.bsky.social/app.bsky.feed.post/1"))
    }
}
