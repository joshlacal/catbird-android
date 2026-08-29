package blue.catbird.services.moderation

import blue.catbird.domain.model.AuthorModerationState
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.LabelValue
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PostModerationMapperTest {

    private val engine = mockk<ModerationEngine>()
    private lateinit var mapper: PostModerationMapper

    @Before
    fun setUp() {
        mapper = PostModerationMapper(engine)
    }

    private fun samplePost(
        uri: String = "at://did:plc:author/app.bsky.feed.post/1",
        authorDid: String = "did:plc:author",
        labels: List<LabelValue> = emptyList(),
        authorModeration: AuthorModerationState = AuthorModerationState()
    ) = FeedPost(
        uri = uri,
        cid = "bafy123",
        author = FeedAuthor(authorDid, "author", "Author", null),
        text = "Post text",
        indexedAt = "2026-01-01T00:00:00Z",
        replyCount = 0,
        repostCount = 0,
        likeCount = 0,
        quoteCount = 0,
        isLiked = false,
        isReposted = false,
        isBookmarked = false,
        likeUri = null,
        repostUri = null,
        embed = null,
        labels = labels,
        reason = null,
        reply = null,
        authorModeration = authorModeration
    )

    @Test
    fun `forPost precomputes list, view, and media contexts`() {
        val post = samplePost()
        val decision = mockk<ModerationDecision>()
        val listUi = ModerationUi(filter = true, blur = false, alert = false, inform = false, noOverride = false, primaryCause = null)
        val viewUi = ModerationUi(filter = false, blur = true, alert = false, inform = false, noOverride = false, primaryCause = null)
        val mediaUi = ModerationUi(filter = false, blur = true, alert = false, inform = false, noOverride = false, primaryCause = null)

        every { engine.moderatePost(any()) } returns decision
        every { decision.ui(ModerationContext.CONTENT_LIST) } returns listUi
        every { decision.ui(ModerationContext.CONTENT_VIEW) } returns viewUi
        every { decision.ui(ModerationContext.CONTENT_MEDIA) } returns mediaUi

        val mod = mapper.forPost(post)
        assertTrue(mod.list.filter)
        assertTrue(mod.view.blur)
        assertTrue(mod.media.blur)
    }

    @Test
    fun `extraOwnLabels filters out system and bot labels`() {
        val post = samplePost(
            labels = listOf(
                LabelValue("!hide", src = BSKY_MODERATION_DID, uri = "at://p/1", cts = "2026"),
                LabelValue("bot", src = "did:plc:author", uri = "at://p/1", cts = "2026"),
                LabelValue("custom-label", src = "did:plc:labeler", uri = "at://p/1", cts = "2026"),
            )
        )
        val decision = mockk<ModerationDecision>()
        every { decision.ui(ModerationContext.CONTENT_VIEW) } returns ModerationUi(
            filter = false, blur = false, alert = false, inform = false, noOverride = false, primaryCause = null
        )

        val extra = mapper.extraOwnLabels(post, decision)
        assertEquals(1, extra.size)
        assertEquals("custom-label", extra[0].value)
    }
}
