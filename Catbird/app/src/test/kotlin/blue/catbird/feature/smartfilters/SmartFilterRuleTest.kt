package blue.catbird.feature.smartfilters

import blue.catbird.domain.feed.FeedRow
import blue.catbird.domain.feed.FeedSlice
import blue.catbird.domain.feed.SmartFilterAction
import blue.catbird.domain.feed.SmartFilterRule
import blue.catbird.domain.feed.SmartPostKind
import blue.catbird.domain.feed.projectSmartFilterRows
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.FeedReason
import blue.catbird.domain.model.FeedReplyRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class SmartFilterRuleTest {
    private val me = FeedAuthor("did:plc:viewer", "viewer.test", null, null)
    private val alice = FeedAuthor("did:plc:alice", "alice.test", null, null)
    private val bob = FeedAuthor("did:plc:bob", "bob.test", null, null)
    private val post =
        FeedPost(
            uri = "at://post",
            cid = "cid",
            author = bob,
            text = "post",
            indexedAt = "2026-12-10T00:00:00Z",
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
            reason = null,
            reply = null,
        )
    private val quote = FeedEmbed.LinkedRecord("Feed", "Birds", "https://example.test")
    private val replies = SmartFilterRule("reply", setOf(SmartPostKind.Reply), SmartFilterAction.Collapse)

    private fun row(
        key: String,
        leaf: FeedPost,
        reason: FeedReason? = null,
    ): FeedRow.Slice = FeedRow.Slice(FeedSlice(key, listOf(leaf), leaf.uri, false, reason = reason), 0, false, key)

    @Test
    fun wholeReplySliceCollapsesOnceAndRevealRestoresOnlyItsOriginalRows() {
        val slice = FeedSlice("thread", listOf(post, post.copy(reply = FeedReplyRef(me, me), embed = quote)), post.uri, true)
        val disclosure = FeedRow.CollapsedByFilter("thread", replies)
        val marker = FeedRow.FallbackMarker()
        val rows =
            listOf(
                FeedRow.Slice(slice, 0, false, "root"),
                FeedRow.ViewFullThread(post.uri, "link"),
                FeedRow.Slice(slice, 1, false, "leaf"),
                marker,
            )
        assertEquals(listOf(disclosure, marker), projectSmartFilterRows(rows, me.did, listOf(replies), emptySet()))
        assertEquals(rows, projectSmartFilterRows(rows, me.did, listOf(replies), setOf(disclosure)))
    }

    @Test
    fun matchingUsesReposterBeforeReplyOrQuoteAndSpecificRulesBeforeHome() {
        val home = replies.copy(id = "home", kinds = setOf(SmartPostKind.Repost), action = SmartFilterAction.Hide)
        val actor = home.copy(id = "actor", targetDid = alice.did, action = SmartFilterAction.Collapse)
        val reposted = post.copy(reply = FeedReplyRef(null, null), embed = quote)
        val aliceRepost = row("alice", reposted, FeedReason.Repost(alice, "now"))
        val ownRepost = row("self", reposted, FeedReason.Repost(me, "now"))
        val otherRepost = row("other", reposted, FeedReason.Repost(bob, "now"))
        val visible = projectSmartFilterRows(listOf(aliceRepost, ownRepost, otherRepost), me.did, listOf(home, actor, replies), emptySet())
        assertEquals(listOf(FeedRow.CollapsedByFilter("alice", actor), ownRepost), visible)
    }

    @Test
    fun allHiddenCanContinuePagingAndDisabledOrNonMatchingRulesPreserveTheInput() {
        val rows = listOf(row("quote", post.copy(embed = quote)))
        val hide = replies.copy(kinds = setOf(SmartPostKind.Quote), action = SmartFilterAction.Hide)
        assertEquals(listOf(FeedRow.AllFiltered), projectSmartFilterRows(rows, me.did, listOf(hide), emptySet()))
        assertSame(rows, projectSmartFilterRows(rows, me.did, listOf(hide.copy(enabled = false)), emptySet()))
        assertSame(rows, projectSmartFilterRows(rows, me.did, listOf(replies), emptySet()))
        val myPost = listOf(row("own", post.copy(author = me, embed = quote)))
        assertSame(myPost, projectSmartFilterRows(myPost, me.did, listOf(hide), emptySet()))
    }
}
