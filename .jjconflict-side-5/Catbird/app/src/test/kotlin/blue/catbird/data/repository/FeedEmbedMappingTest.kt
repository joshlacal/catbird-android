package blue.catbird.data.repository

import blue.catbird.data.local.db.toDomain
import blue.catbird.data.local.db.toDto
import blue.catbird.domain.model.FeedEmbed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedEmbedMappingTest {

    @Test
    fun videoEmbed_preservesAspectRatioAndGifPresentation() {
        val video = FeedEmbed.Video(
            thumbnail = "https://example.com/thumb.jpg",
            playlist = "https://example.com/playlist.m3u8",
            alt = "A funny cat video",
            aspectRatio = 640 to 360,
            isGifPresentation = true,
        )

        val dto = video.toDto()
        val restored = dto.toDomain()

        assertTrue(restored is FeedEmbed.Video)
        val restoredVideo = restored as FeedEmbed.Video

        assertEquals("https://example.com/thumb.jpg", restoredVideo.thumbnail)
        assertEquals("https://example.com/playlist.m3u8", restoredVideo.playlist)
        assertEquals("A funny cat video", restoredVideo.alt)
        assertEquals(640 to 360, restoredVideo.aspectRatio)
        assertTrue(restoredVideo.isGifPresentation)
    }
}
