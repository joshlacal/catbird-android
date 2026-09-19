package blue.catbird.ui

import blue.catbird.domain.model.ExternalLink
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedImage
import blue.catbird.domain.model.QuotePost
import blue.catbird.ui.components.PostCardData
import blue.catbird.ui.components.buildPostA11yDescription
import blue.catbird.ui.components.formatRelativeTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PostCardAccessibilityStressTest {

    @Test
    fun testEmptyAndWhitespaceOnlyPostText() {
        val postEmpty = PostCardData(
            authorName = "Alice",
            authorHandle = "alice.bsky.social",
            authorAvatarUrl = null,
            authorDid = "did:plc:alice",
            text = "   \n\t  ",
            likeCount = 0,
            repostCount = 0,
            replyCount = 0,
            timeAgo = "now",
        )

        val desc = buildPostA11yDescription(postEmpty, timeAgo = "now", isBookmarked = false)
        assertEquals("Post by Alice, @alice.bsky.social, now. 0 replies, 0 reposts, 0 likes.", desc)
    }

    @Test
    fun testImagesEmbedEdgeCases_ZeroImages_BlankAlts_SpecialChars() {
        // Zero images
        val embedZero = FeedEmbed.Images(images = emptyList())
        val postZero = PostCardData(
            authorName = "Bob",
            authorHandle = "bob.bsky.social",
            authorAvatarUrl = null,
            authorDid = "did:plc:bob",
            text = "Zero image test",
            embed = embedZero,
        )
        val descZero = buildPostA11yDescription(postZero, timeAgo = "1m", isBookmarked = false)
        assertTrue(descZero.contains("Contains 0 images."))

        // Images with only whitespace alt text
        val embedBlankAlt = FeedEmbed.Images(
            images = listOf(
                FeedImage("thumb1", "full1", "   ", null),
                FeedImage("thumb2", "full2", "", null),
            )
        )
        val postBlankAlt = postZero.copy(embed = embedBlankAlt)
        val descBlankAlt = buildPostA11yDescription(postBlankAlt, timeAgo = "1m", isBookmarked = false)
        assertTrue(descBlankAlt.contains("Contains 2 images."))
        assertFalse(descBlankAlt.contains("Contains 2 images: ."))

        // Special characters and multiline alt text
        val embedSpecial = FeedEmbed.Images(
            images = listOf(
                FeedImage("thumb1", "full1", "Line 1\nLine 2 & <tags> \"quotes\"", null),
            )
        )
        val postSpecial = postZero.copy(embed = embedSpecial)
        val descSpecial = buildPostA11yDescription(postSpecial, timeAgo = "1m", isBookmarked = false)
        assertTrue(descSpecial.contains("Contains 1 image: Line 1\nLine 2 & <tags> \"quotes\"."))
    }

    @Test
    fun testQuotedPostEdgeCases_BlankAuthor_BlankText_RecordWithMedia() {
        val quotedAuthor = FeedAuthor(
            did = "did:plc:ghost",
            handle = "ghost.bsky.social",
            displayName = null, // Fallback to handle
            avatarUrl = null,
        )
        val quote = QuotePost(
            uri = "at://did:plc:ghost/app.bsky.feed.post/123",
            cid = "cid123",
            author = quotedAuthor,
            text = "",
            indexedAt = "2026-08-26T12:00:00Z",
            embed = null,
        )
        val embedRecord = FeedEmbed.Record(post = quote)
        val postRecord = PostCardData(
            authorName = "Charlie",
            authorHandle = "charlie.bsky.social",
            authorAvatarUrl = null,
            authorDid = "did:plc:charlie",
            text = "Check this",
            embed = embedRecord,
        )

        val desc = buildPostA11yDescription(postRecord, timeAgo = "5m", isBookmarked = false)
        assertTrue(desc.contains("Quoting post by ghost.bsky.social: ."))

        val embedRecordWithMedia = FeedEmbed.RecordWithMedia(
            media = FeedEmbed.Images(emptyList()),
            post = quote,
        )
        val postRecordWithMedia = postRecord.copy(embed = embedRecordWithMedia)
        val descMedia = buildPostA11yDescription(postRecordWithMedia, timeAgo = "5m", isBookmarked = false)
        assertTrue(descMedia.contains("Quoting post with media."))
    }

    @Test
    fun testExternalEmbed_BlankTitle() {
        val link = ExternalLink(
            uri = "https://example.com/article",
            title = "",
            description = "Some description without title",
            thumb = null,
        )
        val embedExternal = FeedEmbed.External(link = link)
        val post = PostCardData(
            authorName = "Dave",
            authorHandle = "dave.bsky.social",
            authorAvatarUrl = null,
            authorDid = "did:plc:dave",
            text = "Link test",
            embed = embedExternal,
        )

        val desc = buildPostA11yDescription(post, timeAgo = "2h", isBookmarked = false)
        assertTrue(desc.contains("Link: ."))
    }

    @Test
    fun testFormatRelativeTime_MalformedTimestamp_FutureTimestamp() {
        assertEquals("", formatRelativeTime(""))
        assertEquals("", formatRelativeTime("   "))
        assertEquals("not-a-timestamp", formatRelativeTime("not-a-timestamp"))
        
        // Future timestamp due to clock skew is safely coerced to 0s instead of negative duration
        val future = "2099-01-01T00:00:00Z"
        val formattedFuture = formatRelativeTime(future)
        assertEquals("0s", formattedFuture)
    }
}
