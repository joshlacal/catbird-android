package blue.catbird.data.local.db

import blue.catbird.domain.model.*
import org.junit.Assert.*
import org.junit.Test

class AppDatabaseConvertersTest {

    @Test
    fun testStringListConverters() {
        val list = listOf("tag1", "tag2", "tag3")
        val encoded = AppDatabaseConverters.fromStringList(list)
        val decoded = AppDatabaseConverters.toStringList(encoded)
        assertEquals(list, decoded)

        assertEquals("[]", AppDatabaseConverters.fromStringList(null))
        assertEquals(emptyList<String>(), AppDatabaseConverters.toStringList(""))
        assertEquals(emptyList<String>(), AppDatabaseConverters.toStringList("invalid json"))
    }

    @Test
    fun testTimestampConverters() {
        val now = java.util.Date()
        val timestamp = AppDatabaseConverters.dateToTimestamp(now)
        val date = AppDatabaseConverters.fromTimestamp(timestamp)
        assertEquals(now.time, date?.time)

        assertNull(AppDatabaseConverters.dateToTimestamp(null))
        assertNull(AppDatabaseConverters.fromTimestamp(null))
    }

    @Test
    fun testFeedEmbedImagesConversion() {
        val images = listOf(
            FeedImage("thumb1", "full1", "alt1", 16 to 9),
            FeedImage("thumb2", "full2", "alt2", null)
        )
        val embed = FeedEmbed.Images(images)
        val json = AppDatabaseConverters.encodeFeedEmbed(embed)
        assertNotNull(json)

        val decoded = AppDatabaseConverters.decodeFeedEmbed(json)
        assertTrue(decoded is FeedEmbed.Images)
        val decodedImages = (decoded as FeedEmbed.Images).images
        assertEquals(2, decodedImages.size)
        assertEquals("thumb1", decodedImages[0].thumb)
        assertEquals("full1", decodedImages[0].fullsize)
        assertEquals("alt1", decodedImages[0].alt)
        assertEquals(16 to 9, decodedImages[0].aspectRatio)
        assertNull(decodedImages[1].aspectRatio)
    }

    @Test
    fun testFeedEmbedExternalConversion() {
        val link = ExternalLink(
            uri = "https://catbird.blue/post",
            title = "Catbird Post",
            description = "A description",
            thumb = "https://catbird.blue/thumb.png"
        )
        val embed = FeedEmbed.External(link)
        val json = AppDatabaseConverters.encodeFeedEmbed(embed)
        assertNotNull(json)

        val decoded = AppDatabaseConverters.decodeFeedEmbed(json)
        assertTrue(decoded is FeedEmbed.External)
        val decodedLink = (decoded as FeedEmbed.External).link
        assertEquals("https://catbird.blue/post", decodedLink.uri)
        assertEquals("Catbird Post", decodedLink.title)
        assertEquals("A description", decodedLink.description)
        assertEquals("https://catbird.blue/thumb.png", decodedLink.thumb)
    }

    @Test
    fun testFeedEmbedRecordConversion() {
        val author = FeedAuthor("did:plc:author1", "author.bsky.social", "Author One", "https://avatar.png")
        val quote = QuotePost(
            uri = "at://did:plc:author1/app.bsky.feed.post/123",
            cid = "cid123",
            author = author,
            text = "Quoted text",
            indexedAt = "2026-08-24T00:00:00Z",
            embed = FeedEmbed.Images(listOf(FeedImage("t", "f", "alt", 1 to 1))),
            isNotFound = false,
            isBlocked = false,
            isDetached = false
        )
        val embed = FeedEmbed.Record(quote)
        val json = AppDatabaseConverters.encodeFeedEmbed(embed)
        assertNotNull(json)

        val decoded = AppDatabaseConverters.decodeFeedEmbed(json)
        assertTrue(decoded is FeedEmbed.Record)
        val decodedPost = (decoded as FeedEmbed.Record).post
        assertEquals("at://did:plc:author1/app.bsky.feed.post/123", decodedPost.uri)
        assertEquals("cid123", decodedPost.cid)
        assertEquals("Author One", decodedPost.author.displayName)
        assertEquals("Quoted text", decodedPost.text)
        assertTrue(decodedPost.embed is FeedEmbed.Images)
    }

    @Test
    fun testFeedEmbedRecordWithMediaConversion() {
        val author = FeedAuthor("did:plc:author2", "author2.bsky.social", "Author Two", null)
        val quote = QuotePost(
            uri = "at://did:plc:author2/app.bsky.feed.post/456",
            cid = "cid456",
            author = author,
            text = "Quote with media",
            indexedAt = "2026-08-24T00:00:00Z",
            embed = null
        )
        val media = FeedEmbed.Video("thumb.jpg", "playlist.m3u8", "alt video")
        val embed = FeedEmbed.RecordWithMedia(quote, media)
        val json = AppDatabaseConverters.encodeFeedEmbed(embed)
        assertNotNull(json)

        val decoded = AppDatabaseConverters.decodeFeedEmbed(json)
        assertTrue(decoded is FeedEmbed.RecordWithMedia)
        val rwm = decoded as FeedEmbed.RecordWithMedia
        assertEquals("Quote with media", rwm.post.text)
        assertTrue(rwm.media is FeedEmbed.Video)
        assertEquals("playlist.m3u8", (rwm.media as FeedEmbed.Video).playlist)
    }

    @Test
    fun testFeedEmbedUnknownConversion() {
        val embed = FeedEmbed.Unknown("custom_type")
        val json = AppDatabaseConverters.encodeFeedEmbed(embed)
        val decoded = AppDatabaseConverters.decodeFeedEmbed(json)
        assertTrue(decoded is FeedEmbed.Unknown)
        assertEquals("custom_type", (decoded as FeedEmbed.Unknown).type)
    }

    @Test
    fun testFeedReasonConversion() {
        val author = FeedAuthor("did:plc:reposter", "reposter.bsky.social", "Reposter", null)
        val repostReason = FeedReason.Repost(author, "2026-08-24T00:00:00Z")
        val repostJson = AppDatabaseConverters.encodeFeedReason(repostReason)
        val decodedRepost = AppDatabaseConverters.decodeFeedReason(repostJson)
        assertTrue(decodedRepost is FeedReason.Repost)
        assertEquals("Reposter", (decodedRepost as FeedReason.Repost).by.displayName)

        val pinReason = FeedReason.Pin
        val pinJson = AppDatabaseConverters.encodeFeedReason(pinReason)
        val decodedPin = AppDatabaseConverters.decodeFeedReason(pinJson)
        assertTrue(decodedPin is FeedReason.Pin)
    }

    @Test
    fun testFeedReplyRefConversion() {
        val parent = FeedAuthor("did:plc:parent", "parent.bsky.social", "Parent", null)
        val root = FeedAuthor("did:plc:root", "root.bsky.social", "Root", null)
        val reply = FeedReplyRef(parent, root, "at://parent/uri", "at://root/uri")
        val json = AppDatabaseConverters.encodeFeedReplyRef(reply)
        val decoded = AppDatabaseConverters.decodeFeedReplyRef(json)
        assertNotNull(decoded)
        assertEquals("Parent", decoded?.parentAuthor?.displayName)
        assertEquals("Root", decoded?.rootAuthor?.displayName)
        assertEquals("at://parent/uri", decoded?.parentUri)
        assertEquals("at://root/uri", decoded?.rootUri)
    }

    @Test
    fun testThreadContextPostConversion() {
        val author = FeedAuthor("did:plc:ctx", "ctx.bsky.social", "Ctx", null)
        val post = ThreadContextPost("at://ctx/uri", "cidctx", author, "Context text", "2026-08-24T00:00:00Z")
        val json = AppDatabaseConverters.encodeThreadContextPost(post)
        val decoded = AppDatabaseConverters.decodeThreadContextPost(json)
        assertNotNull(decoded)
        assertEquals("Context text", decoded?.text)
        assertEquals("Ctx", decoded?.author?.displayName)
    }

    @Test
    fun testNullAndCorruptedJsonHandling() {
        assertNull(AppDatabaseConverters.encodeFeedEmbed(null))
        assertNull(AppDatabaseConverters.decodeFeedEmbed(null))
        assertNull(AppDatabaseConverters.decodeFeedEmbed(""))
        assertNull(AppDatabaseConverters.decodeFeedEmbed("{ corrupt json }"))

        assertNull(AppDatabaseConverters.encodeFeedReason(null))
        assertNull(AppDatabaseConverters.decodeFeedReason(null))
        assertNull(AppDatabaseConverters.decodeFeedReason("bad json"))

        assertNull(AppDatabaseConverters.encodeFeedReplyRef(null))
        assertNull(AppDatabaseConverters.decodeFeedReplyRef(null))

        assertNull(AppDatabaseConverters.encodeThreadContextPost(null))
        assertNull(AppDatabaseConverters.decodeThreadContextPost(null))
    }
}
