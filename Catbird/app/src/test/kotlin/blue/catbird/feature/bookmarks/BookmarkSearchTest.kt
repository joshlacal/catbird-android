package blue.catbird.feature.bookmarks

import blue.catbird.domain.model.ExternalLink
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedImage
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.QuotePost
import blue.catbird.services.moderation.ModerationUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class BookmarkSearchTest {
    private val author = FeedAuthor("did:example:local", "local.example", "River", null)
    private val quote = QuotePost("quote", "cid", author, "A dune in the mist", "", null)
    private val image = FeedEmbed.Images(listOf(FeedImage("thumb", "fullsize", "Heron on the shore", null)))
    private val video = FeedEmbed.Video(null, "playlist", "A heron taking flight")
    private val link = FeedEmbed.External(ExternalLink("https://birds.example", "Shorebirds", "Field guide", null))
    private val hidden = ModerationUi(filter = false, blur = true, alert = false, inform = false, noOverride = false, primaryCause = null)

    private var nextId = 1

    private fun saved(embed: FeedEmbed): FeedPost =
        FeedPost(
            uri = "saved-${nextId++}",
            cid = "cid",
            author = author,
            text = "Morning",
            indexedAt = "",
            replyCount = 0,
            repostCount = 0,
            likeCount = 0,
            quoteCount = 0,
            isLiked = false,
            isReposted = false,
            isBookmarked = true,
            likeUri = null,
            repostUri = null,
            embed = embed,
            reason = null,
            reply = null,
        )

    @Test
    fun findsMediaDescriptionsAndLinkPreviewFieldsInSavedOrder() {
        val rows = listOf(saved(video), saved(link), saved(image))
        assertEquals(listOf(rows[0], rows[2]), rows.matchingBookmarks(" HerON "))
        for (term in listOf("birds.example", "shorebirds", "guide")) {
            assertEquals(listOf(rows[1]), rows.matchingBookmarks(term))
        }
        assertTrue(rows.matchingBookmarks("playlist").isEmpty())
        assertTrue(rows.matchingBookmarks("fullsize").isEmpty())
    }

    @Test
    fun matchesReadableQuotesAndTheOuterPostsOwnMediaOnce() {
        val rows = listOf(saved(FeedEmbed.Record(quote)), saved(FeedEmbed.RecordWithMedia(quote, image)))
        assertEquals(rows, rows.matchingBookmarks("dune"))
        assertEquals(listOf(rows[1]), rows.matchingBookmarks("heron"))
        assertEquals(rows, rows.matchingBookmarks("in"))
    }

    @Test
    fun inaccessibleQuotesAndNestedEmbedsNeverSupplyMatches() {
        val quotes = listOf(quote.copy(isBlocked = true), quote.copy(isDetached = true), quote.copy(isNotFound = true))
        val rows = quotes.map { saved(FeedEmbed.RecordWithMedia(it, image)) }
        assertTrue(rows.matchingBookmarks("dune").isEmpty())
        assertEquals(rows, rows.matchingBookmarks("heron"))
        assertTrue(listOf(saved(FeedEmbed.Record(quote.copy(embed = video)))).matchingBookmarks("heron").isEmpty())
    }

    @Test
    fun concealedFieldsDoNotMatchOrChangeTheUnfilteredList() {
        val mediaHidden = saved(image).copy(moderationMediaUi = hidden)
        val rows = listOf(mediaHidden, saved(image).copy(moderationListUi = hidden), saved(image).copy(authorBlockedForViewer = true))
        assertEquals(rows, rows.matchingBookmarks(" "))
        assertTrue(rows.matchingBookmarks("heron").isEmpty())
        assertEquals(listOf(mediaHidden), rows.matchingBookmarks("morning"))
    }

    @Test
    fun unknownEmbedsPlayerDetailsAndMissingIndexEntriesDoNotMatch() {
        val unknown = saved(FeedEmbed.Unknown("private"))
        val short = saved(FeedEmbed.External(ExternalLink("https://www.youtube.com/shorts/k2tgNZjoE-o", "private", "private", null)))
        val gif =
            saved(
                FeedEmbed.External(
                    ExternalLink("https://media.tenor.com/testAAAAC/private.gif?hh=42&ww=42", "private", "Alt: Waves", null),
                ),
            )
        val rows = listOf(unknown, short, gif)
        assertTrue(rows.matchingBookmarks("private").isEmpty())
        assertEquals(listOf(gif), rows.matchingBookmarks("waves"))
        assertTrue(rows.matchingBookmarks("morning", emptyMap()).isEmpty())
    }
}

// Fully visible fixtures. Production gets these fields only from the moderation-aware index.
internal fun List<FeedPost>.matchingBookmarks(query: String): List<FeedPost> =
    matchingBookmarks(query, associate { it.uri to it.bookmarkFields(readableQuote = true) })
