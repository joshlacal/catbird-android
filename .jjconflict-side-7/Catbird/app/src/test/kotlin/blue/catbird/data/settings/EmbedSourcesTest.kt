package blue.catbird.data.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EmbedSourcesTest {

    @Test
    fun `maps youtube urls correctly`() {
        assertEquals(EmbedSource.YOUTUBE, embedSourceForUrl("https://youtube.com/watch?v=123"))
        assertEquals(EmbedSource.YOUTUBE, embedSourceForUrl("https://www.youtube.com/watch?v=123"))
        assertEquals(EmbedSource.YOUTUBE, embedSourceForUrl("https://youtu.be/123"))
    }

    @Test
    fun `maps spotify urls correctly`() {
        assertEquals(EmbedSource.SPOTIFY, embedSourceForUrl("https://open.spotify.com/track/123"))
    }

    @Test
    fun `maps giphy and tenor correctly`() {
        assertEquals(EmbedSource.GIPHY, embedSourceForUrl("https://giphy.com/gifs/123"))
        assertEquals(EmbedSource.TENOR, embedSourceForUrl("https://tenor.com/view/123"))
    }

    @Test
    fun `returns null for non-embed or unknown hosts`() {
        assertNull(embedSourceForUrl("https://example.com/video"))
        assertNull(embedSourceForUrl("https://notyoutube.com/watch"))
    }
}
