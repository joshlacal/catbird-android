package blue.catbird.data.repository

import blue.catbird.data.local.db.toDomain
import blue.catbird.data.local.db.toDto
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.petrel.generated.AppBskyFeedDefsPostViewEmbedUnion
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedEmbedMappingTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun decodeView(wire: String): FeedEmbed? = json.decodeFromString<AppBskyFeedDefsPostViewEmbedUnion>(wire).toDomainModel()

    private fun gallery(vararg items: String): String =
        """{"${'$'}type":"app.bsky.embed.gallery#view","items":[${items.joinToString(",")}]}"""

    private fun image(index: Int): String =
        """
        {
          "${'$'}type": "app.bsky.embed.gallery#viewImage",
          "thumbnail": "https://example.com/thumb/$index",
          "fullsize": "https://example.com/full/$index",
          "alt": "Bird $index",
          "aspectRatio": {"width": 640, "height": 480}
        }
        """.trimIndent()

    private fun quote(embeds: String): String =
        """
        {
          "${'$'}type": "app.bsky.embed.record#view",
          "record": {
            "${'$'}type": "app.bsky.embed.record#viewRecord",
            "uri": "at://did:plc:ewvi7nxzyoun6zhxrhs64oiz/app.bsky.feed.post/3ju",
            "cid": "bafyreig6tezt4cjl2od6b7l3bntyydf3amyjvkqkgzjv5bgwpj7i5uy7mi",
            "author": {"did": "did:plc:ewvi7nxzyoun6zhxrhs64oiz", "handle": "alice.test"},
            "value": {"text": "Quoted post"},
            "indexedAt": "2026-01-01T00:00:00Z",
            "embeds": [$embeds]
          }
        }
        """.trimIndent()

    private fun quoteWithMedia(media: String): String =
        """{"${'$'}type":"app.bsky.embed.recordWithMedia#view","record":${quote("")},"media":$media}"""

    @Test
    fun galleryPreservesEveryKnownImageInOrderThroughCache() {
        val futureItem = """{"${'$'}type":"example.gallery#future"}"""
        val wire = gallery(image(1), image(2), futureItem, image(3), image(4), image(5))
        val images = decodeView(wire) as FeedEmbed.Images
        assertEquals((1..5).map { "Bird $it" }, images.images.map { it.alt })
        assertEquals("https://example.com/thumb/5", images.images.last().thumb)
        assertEquals("https://example.com/full/5", images.images.last().fullsize)
        assertEquals(640 to 480, images.images.last().aspectRatio)
        assertEquals(images, images.toDto().toDomain())
        assertNull(decodeView(gallery(futureItem)))
    }

    @Test
    fun gallerySurvivesQuoteAndRecordWithMediaWrappers() {
        val gallery = gallery(image(1))
        val images = decodeView(gallery) as FeedEmbed.Images
        val quoted = decodeView(quote(gallery)) as FeedEmbed.Record
        assertEquals(images, quoted.post.embed)

        val withMedia = decodeView(quoteWithMedia(gallery)) as FeedEmbed.RecordWithMedia
        assertEquals("Quoted post", withMedia.post.text)
        assertEquals(images, withMedia.media)

        val nested = decodeView(quote(quoteWithMedia(gallery))) as FeedEmbed.Record
        assertEquals(images, nested.post.embed)
    }

    @Test
    fun videoEmbed_preservesAspectRatioAndGifPresentation() {
        val video =
            FeedEmbed.Video(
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
