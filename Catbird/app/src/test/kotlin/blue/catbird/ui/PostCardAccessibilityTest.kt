package blue.catbird.ui

import blue.catbird.domain.model.ExternalLink
import blue.catbird.domain.model.FacetFeature
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedImage
import blue.catbird.domain.model.ProfileView
import blue.catbird.domain.model.QuotePost
import blue.catbird.domain.model.RichTextFacet
import blue.catbird.services.moderation.ModerationUi
import blue.catbird.ui.components.PostCardData
import blue.catbird.ui.components.buildPostA11yDescription
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PostCardAccessibilityTest {

    @Test
    fun stickerSummaryIncludesOnlyTheAuthoredCaption() {
        val alias = ":bird:"
        val post = PostCardData(
            authorName = "River",
            authorHandle = "river.test",
            authorAvatarUrl = null,
            authorDid = "did:plc:river",
            text = alias,
            embed = FeedEmbed.Sticker(alias, null),
        )
        val blur = ModerationUi(false, true, false, false, false, null)
        val link = RichTextFacet(0, alias.length, FacetFeature.Link("https://example.org/bird"))
        fun summary(card: PostCardData) = buildPostA11yDescription(card, "now", false)
        for (decision in listOf(null, blur, blur.copy(noOverride = true), blur.copy(filter = true))) {
            val card = post.copy(moderationMediaUi = decision)
            assertEquals(summary(card.copy(text = "", embed = null)), summary(card))
            assertEquals(summary(card.copy(embed = null)), summary(card.copy(facets = listOf(link))))
            assertTrue(summary(card.copy(text = "Hello $alias")).contains("Hello $alias."))
            assertEquals(summary(card.copy(text = "Hello", embed = null)), summary(card.copy(text = "Hello")))
        }
    }

    @Test
    fun testBasicPostDescription() {
        val post = PostCardData(
            authorName = "Alice Wonderland",
            authorHandle = "alice.bsky.social",
            authorAvatarUrl = null,
            authorDid = "did:plc:alice",
            text = "Hello world! Testing accessibility.",
            likeCount = 5,
            repostCount = 2,
            replyCount = 1,
            timeAgo = "10m",
            postUri = "at://did:plc:alice/app.bsky.feed.post/1",
        )

        val desc = buildPostA11yDescription(post, timeAgo = "10m", isBookmarked = false)
        assertTrue(desc.contains("Post by Alice Wonderland, @alice.bsky.social, 10m."))
        assertTrue(desc.contains("Hello world! Testing accessibility."))
        assertTrue(desc.contains("1 reply, 2 reposts, 5 likes."))
    }

    @Test
    fun testPluralizationForSingleAndMultipleCounts() {
        val postSingle = PostCardData(
            authorName = "Bob",
            authorHandle = "bob.bsky.social",
            authorAvatarUrl = null,
            authorDid = "did:plc:bob",
            text = "Singular test",
            likeCount = 1,
            repostCount = 1,
            replyCount = 1,
            timeAgo = "1m",
        )

        val descSingle = buildPostA11yDescription(postSingle, timeAgo = "1m", isBookmarked = false)
        assertTrue(descSingle.contains("1 reply, 1 repost, 1 like."))

        val postMultiple = PostCardData(
            authorName = "Bob",
            authorHandle = "bob.bsky.social",
            authorAvatarUrl = null,
            authorDid = "did:plc:bob",
            text = "Plural test",
            likeCount = 10,
            repostCount = 4,
            replyCount = 0,
            timeAgo = "2h",
        )

        val descMultiple = buildPostA11yDescription(postMultiple, timeAgo = "2h", isBookmarked = false)
        assertTrue(descMultiple.contains("0 replies, 4 reposts, 10 likes."))
    }

    @Test
    fun testPostWithImageEmbedAndAltText() {
        val embed = FeedEmbed.Images(
            images = listOf(
                FeedImage(
                    thumb = "https://cdn.bsky.app/thumb1.jpg",
                    fullsize = "https://cdn.bsky.app/full1.jpg",
                    alt = "A golden retriever playing in autumn leaves",
                    aspectRatio = null,
                ),
                FeedImage(
                    thumb = "https://cdn.bsky.app/thumb2.jpg",
                    fullsize = "https://cdn.bsky.app/full2.jpg",
                    alt = "",
                    aspectRatio = null,
                ),
            )
        )

        val post = PostCardData(
            authorName = "Charlie",
            authorHandle = "charlie.bsky.social",
            authorAvatarUrl = null,
            authorDid = "did:plc:charlie",
            text = "Look at my dog!",
            likeCount = 12,
            repostCount = 3,
            replyCount = 2,
            embed = embed,
        )

        val desc = buildPostA11yDescription(post, timeAgo = "5m", isBookmarked = false)
        assertTrue(desc.contains("Contains 2 images: A golden retriever playing in autumn leaves."))
    }

    @Test
    fun testPostWithVideoEmbed() {
        val embed = FeedEmbed.Video(
            playlist = "https://video.bsky.app/hls/123/playlist.m3u8",
            thumbnail = "https://video.bsky.app/hls/123/thumb.jpg",
            alt = "Drone footage of the coastline",
            aspectRatio = null,
        )

        val post = PostCardData(
            authorName = "Dana",
            authorHandle = "dana.bsky.social",
            authorAvatarUrl = null,
            authorDid = "did:plc:dana",
            text = "Coast video",
            embed = embed,
        )

        val desc = buildPostA11yDescription(post, timeAgo = "1h", isBookmarked = false)
        assertTrue(desc.contains("Contains video: Drone footage of the coastline."))
    }

    @Test
    fun testPostWithQuoteEmbed() {
        val quotedAuthor = blue.catbird.domain.model.FeedAuthor(
            did = "did:plc:quoter",
            handle = "quoter.bsky.social",
            displayName = "Original Quoter",
            avatarUrl = null,
        )
        val quote = QuotePost(
            uri = "at://did:plc:quoter/app.bsky.feed.post/99",
            cid = "cid99",
            author = quotedAuthor,
            text = "This is the quoted wisdom.",
            indexedAt = "2026-08-26T12:00:00Z",
            embed = null,
        )
        val embed = FeedEmbed.Record(post = quote)

        val post = PostCardData(
            authorName = "Eve",
            authorHandle = "eve.bsky.social",
            authorAvatarUrl = null,
            authorDid = "did:plc:eve",
            text = "Agreeing with this:",
            embed = embed,
        )

        val desc = buildPostA11yDescription(post, timeAgo = "30m", isBookmarked = false)
        assertTrue(desc.contains("Quoting post by Original Quoter: This is the quoted wisdom."))
    }

    @Test
    fun testPostWithLikedRepostedAndBookmarkedStates() {
        val post = PostCardData(
            authorName = "Frank",
            authorHandle = "frank.bsky.social",
            authorAvatarUrl = null,
            authorDid = "did:plc:frank",
            text = "State test",
            likeUri = "at://did:plc:me/app.bsky.feed.like/1",
            repostUri = "at://did:plc:me/app.bsky.feed.repost/1",
            isBookmarked = true,
        )

        val desc = buildPostA11yDescription(post, timeAgo = "4m", isBookmarked = true)
        assertTrue(desc.contains("Liked."))
        assertTrue(desc.contains("Reposted."))
        assertTrue(desc.contains("Bookmarked."))
    }
}
