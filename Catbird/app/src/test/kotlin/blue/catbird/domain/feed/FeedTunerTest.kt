package blue.catbird.domain.feed

import blue.catbird.data.prefs.model.FeedViewPrefs
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.FeedReason
import blue.catbird.domain.model.FeedReplyRef
import blue.catbird.domain.model.QuotePost
import blue.catbird.domain.model.ThreadContextPost
import blue.catbird.domain.model.ThreadSliceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedTunerTest {
    private fun author(
        did: String,
        following: Boolean = false,
    ) = FeedAuthor(
        did = did,
        handle = "$did.bsky.social",
        displayName = did,
        avatarUrl = null,
        following = following,
    )

    private fun post(
        uri: String,
        authorDid: String = "did:alice",
        authorFollowing: Boolean = false,
        indexedAt: String = "2026-08-24T12:00:00Z",
        reply: FeedReplyRef? = null,
        parentPost: ThreadContextPost? = null,
        rootPost: ThreadContextPost? = null,
        sliceKind: ThreadSliceKind = ThreadSliceKind.SINGLE,
        reason: FeedReason? = null,
        threadMuted: Boolean = false,
        isOrphan: Boolean = false,
        langs: List<String> = emptyList(),
        embed: FeedEmbed? = null,
        likeCount: Int = 0,
    ) = FeedPost(
        uri = uri,
        cid = "cid-$uri",
        author = author(authorDid, authorFollowing),
        text = "text $uri",
        indexedAt = indexedAt,
        replyCount = 0,
        repostCount = 0,
        likeCount = likeCount,
        quoteCount = 0,
        isLiked = false,
        isReposted = false,
        isBookmarked = false,
        likeUri = null,
        repostUri = null,
        embed = embed,
        labels = emptyList(),
        reason = reason,
        reply = reply,
        parentPost = parentPost,
        rootPost = rootPost,
        sliceKind = sliceKind,
        threadMuted = threadMuted,
        isOrphan = isOrphan,
        langs = langs,
    )

    @Test
    fun `dedupThreads keeps only first slice per root`() {
        val tuner = FeedTuner(listOf(FeedTuner.dedupThreads))
        val p1 =
            post(
                uri = "at://p/1",
                reply = FeedReplyRef(parentAuthor = null, rootAuthor = null, rootUri = "at://r/1"),
            )
        val p2 =
            post(
                uri = "at://p/2",
                reply = FeedReplyRef(parentAuthor = null, rootAuthor = null, rootUri = "at://r/1"),
            )
        val out1 = tuner.tune(listOf(p1))
        val out2 = tuner.tune(listOf(p2))

        assertEquals(1, out1.size)
        assertTrue(out2.isEmpty())
    }

    @Test
    fun `dryRun does not record seen state`() {
        val tuner = FeedTuner(emptyList())
        val p = post("at://p/1")
        assertEquals(1, tuner.tune(listOf(p), dryRun = true).size)
        assertEquals(1, tuner.tune(listOf(p)).size)
    }

    @Test
    fun `last-seen post drops entire slice`() {
        val tuner = FeedTuner(emptyList())
        val p1 = post("at://p/1")
        tuner.tune(listOf(p1))

        // Second page has a slice ending in p1
        val p2 =
            post(
                uri = "at://p/1",
                parentPost = ThreadContextPost("at://parent/1", "cid", author("did:bob"), "parent", "2026-08-24T11:00:00Z"),
                sliceKind = ThreadSliceKind.PARENT_REPLY,
            )
        val out = tuner.tune(listOf(p2))
        assertTrue(out.isEmpty())
    }

    @Test
    fun `leading seen items are spliced off`() {
        val tuner = FeedTuner(emptyList())
        val root = post("at://root/1")
        tuner.tune(listOf(root))

        // New slice contains root, parent, and new reply
        val reply =
            post(
                uri = "at://reply/1",
                rootPost = ThreadContextPost("at://root/1", "cid", author("did:bob"), "root", "2026-08-24T10:00:00Z"),
                parentPost = ThreadContextPost("at://parent/1", "cid", author("did:charlie"), "parent", "2026-08-24T11:00:00Z"),
                sliceKind = ThreadSliceKind.ROOT_PARENT_REPLY,
            )
        val out = tuner.tune(listOf(reply))
        assertEquals(1, out.size)
        // Root was spliced off, parent and reply remain
        assertEquals(2, out[0].items.size)
        assertEquals("at://parent/1", out[0].items[0].uri)
        assertEquals("at://reply/1", out[0].items[1].uri)
        assertTrue(out[0].isIncompleteThread)
    }

    @Test
    fun `followedRepliesOnly filters strangers but keeps followed and self-threads`() {
        val myDid = "did:me"
        val tuner = FeedTuner(listOf(FeedTuner.followedRepliesOnly(myDid)))

        // 1. Reply by self -> kept
        val selfReply =
            post(
                uri = "at://reply/self",
                authorDid = myDid,
                parentPost = ThreadContextPost("at://parent/1", "cid", author("did:stranger"), "text", "time"),
                sliceKind = ThreadSliceKind.PARENT_REPLY,
            )

        // 2. Reply by followed user to another followed user -> kept
        val followedReply =
            post(
                uri = "at://reply/followed",
                authorDid = "did:followed1",
                authorFollowing = true,
                parentPost = ThreadContextPost("at://parent/2", "cid", author("did:followed2", following = true), "text", "time"),
                sliceKind = ThreadSliceKind.PARENT_REPLY,
            )

        // 3. Reply by followed user to a stranger -> filtered out
        val followedToStranger =
            post(
                uri = "at://reply/followed_to_stranger",
                authorDid = "did:followed1",
                authorFollowing = true,
                parentPost = ThreadContextPost("at://parent/3", "cid", author("did:stranger", following = false), "text", "time"),
                sliceKind = ThreadSliceKind.PARENT_REPLY,
            )

        // 4. Reply by stranger -> filtered out
        val strangerReply =
            post(
                uri = "at://reply/stranger",
                authorDid = "did:stranger",
                parentPost = ThreadContextPost("at://parent/4", "cid", author("did:stranger2"), "text", "time"),
                sliceKind = ThreadSliceKind.PARENT_REPLY,
            )

        val out = tuner.tune(listOf(selfReply, followedReply, followedToStranger, strangerReply))
        assertEquals(2, out.size)
        assertEquals("at://reply/self", out[0].post.uri)
        assertEquals("at://reply/followed", out[1].post.uri)
    }

    @Test
    fun `preferredLangOnly filters non-matching but preserves page if all would be dropped`() {
        val tuner = FeedTuner(listOf(FeedTuner.preferredLangOnly(listOf("ja", "en"))))

        val enPost = post("at://p/en", langs = listOf("en"))
        val frPost = post("at://p/fr", langs = listOf("fr"))

        val mixed = tuner.tune(listOf(enPost, frPost))
        assertEquals(1, mixed.size)
        assertEquals("at://p/en", mixed[0].post.uri)

        // If only French posts exist, filter preserves the page
        val frOnlyTuner = FeedTuner(listOf(FeedTuner.preferredLangOnly(listOf("ja", "en"))))
        val frOnly = frOnlyTuner.tune(listOf(frPost))
        assertEquals(1, frOnly.size)
        assertEquals("at://p/fr", frOnly[0].post.uri)
    }

    @Test
    fun `preferredLangOnly does not leak non-matching posts on subsequent pages once matched`() {
        val tuner = FeedTuner(listOf(FeedTuner.preferredLangOnly(listOf("en"))))
        val page1 = tuner.tune(listOf(post("at://p/en1", langs = listOf("en"))))
        assertEquals(1, page1.size)

        // Page 2 has only non-matching posts -> must be dropped instead of falling back
        val page2 = tuner.tune(listOf(post("at://p/fr1", langs = listOf("fr")), post("at://p/ja1", langs = listOf("ja"))))
        assertTrue("Non-matching page 2 must not leak once page 1 matched", page2.isEmpty())

        // Dry-run peek with non-matching post also returns empty
        val peek = tuner.tune(listOf(post("at://p/fr2", langs = listOf("fr"))), dryRun = true)
        assertTrue("Dry run must respect prior preferred-lang match", peek.isEmpty())
    }

    @Test
    fun `removeOrphans and removeMutedThreads drop matching slices`() {
        val tuner = FeedTuner(listOf(FeedTuner.removeOrphans, FeedTuner.removeMutedThreads))

        val normal = post("at://p/normal")
        val orphan = post("at://p/orphan", isOrphan = true)
        val muted = post("at://p/muted", threadMuted = true)

        val out = tuner.tune(listOf(normal, orphan, muted))
        assertEquals(1, out.size)
        assertEquals("at://p/normal", out[0].post.uri)
    }

    @Test
    fun `repliesByLikeCount drops non-repost replies below threshold while keeping self, reposts, and high-like replies`() {
        val myDid = "did:me"
        val tuner = FeedTuner(listOf(FeedTuner.repliesByLikeCount(minLikes = 5L, userDid = myDid)))

        fun replyPost(
            uri: String,
            authorDid: String = "did:alice",
            likes: Int = 0,
            reason: FeedReason? = null,
        ) = post(
            uri = uri,
            authorDid = authorDid,
            likeCount = likes,
            reason = reason,
            reply = FeedReplyRef(parentAuthor = null, rootAuthor = null, rootUri = "at://root/$uri"),
        )

        val repostReason = FeedReason.Repost(by = author("did:carol", following = true), indexedAt = "2026-08-24T12:00:00Z")
        val input =
            listOf(
                post(uri = "at://post/regular", likeCount = 0),
                replyPost(uri = "at://reply/low", likes = 4),
                replyPost(uri = "at://reply/exact", likes = 5),
                replyPost(uri = "at://reply/high", likes = 12),
                replyPost(uri = "at://reply/self", authorDid = myDid, likes = 0),
                replyPost(uri = "at://reply/reposted", authorDid = "did:bob", likes = 1, reason = repostReason),
            )

        val out = tuner.tune(input)
        assertEquals(
            listOf("at://post/regular", "at://reply/exact", "at://reply/high", "at://reply/self", "at://reply/reposted"),
            out.map { it.post.uri },
        )
    }

    @Test
    fun `ListFeed ignores home feedViewPrefs toggles and preserves unfollowed replies, reposts, and quote posts`() {
        val strictHomePrefs =
            FeedViewPrefs(
                hideReplies = true,
                hideRepliesByUnfollowed = true,
                hideRepliesByLikeCount = 25L,
                hideReposts = true,
                hideQuotePosts = true,
            )
        val pipeline =
            FeedTuners.forDescriptor(
                descriptor = FeedDescriptor.ListFeed("at://did:owner/app.bsky.graph.list/1"),
                feedViewPrefs = strictHomePrefs,
                userDid = "did:me",
                contentLanguages = emptySet(),
            )
        val tuner = FeedTuner(pipeline)

        val unfollowedReply =
            post(
                uri = "at://list/unfollowed-reply",
                authorDid = "did:stranger1",
                authorFollowing = false,
                likeCount = 0,
                parentPost = ThreadContextPost("at://parent/1", "cid", author("did:stranger2"), "parent", "time"),
                sliceKind = ThreadSliceKind.PARENT_REPLY,
            )
        val repost =
            post(
                uri = "at://list/repost",
                authorDid = "did:stranger3",
                reason = FeedReason.Repost(by = author("did:stranger4"), indexedAt = "2026-08-24T12:00:00Z"),
            )
        val quotePost =
            post(
                uri = "at://list/quote",
                authorDid = "did:stranger5",
                embed =
                    FeedEmbed.Record(
                        QuotePost(
                            uri = "at://quoted/1",
                            cid = "cid-q",
                            author = author("did:stranger6"),
                            text = "quoted",
                            indexedAt = "2026-08-24T11:00:00Z",
                            embed = null,
                        ),
                    ),
            )
        val orphan = post(uri = "at://list/orphan", isOrphan = true)
        val muted = post(uri = "at://list/muted", threadMuted = true)

        val out = tuner.tune(listOf(unfollowedReply, repost, quotePost, orphan, muted))
        assertEquals(
            listOf("at://list/unfollowed-reply", "at://list/repost", "at://list/quote"),
            out.map { it.post.uri },
        )
    }

    @Test
    fun `Following keeps unfollowed replies when hideRepliesByUnfollowed is false`() {
        val followedReply =
            post(
                uri = "at://following/followed",
                authorDid = "did:followed1",
                authorFollowing = true,
                parentPost = ThreadContextPost("at://parent/f1", "cid", author("did:followed2", following = true), "p", "t"),
                sliceKind = ThreadSliceKind.PARENT_REPLY,
            )
        val unfollowedReply =
            post(
                uri = "at://following/unfollowed",
                authorDid = "did:followed1",
                authorFollowing = true,
                parentPost = ThreadContextPost("at://parent/s1", "cid", author("did:stranger", following = false), "p", "t"),
                sliceKind = ThreadSliceKind.PARENT_REPLY,
            )
        val pipeline =
            FeedTuners.forDescriptor(
                descriptor = FeedDescriptor.Following,
                feedViewPrefs = FeedViewPrefs(hideReplies = false, hideRepliesByUnfollowed = false, hideRepliesByLikeCount = null),
                userDid = "did:me",
                contentLanguages = emptySet(),
            )
        val out = FeedTuner(pipeline).tune(listOf(followedReply, unfollowedReply))
        assertEquals(listOf("at://following/followed", "at://following/unfollowed"), out.map { it.post.uri })
    }

    @Test
    fun `Following filters unfollowed and low-like replies when enabled`() {
        val followedLow =
            post(
                uri = "at://following/followed-low",
                authorDid = "did:followed1",
                authorFollowing = true,
                likeCount = 2,
                parentPost = ThreadContextPost("at://parent/f1", "cid", author("did:followed2", following = true), "p", "t"),
                sliceKind = ThreadSliceKind.PARENT_REPLY,
            )
        val followedHigh =
            post(
                uri = "at://following/followed-high",
                authorDid = "did:followed1",
                authorFollowing = true,
                likeCount = 10,
                parentPost = ThreadContextPost("at://parent/f2", "cid", author("did:followed2", following = true), "p", "t"),
                sliceKind = ThreadSliceKind.PARENT_REPLY,
            )
        val unfollowedHigh =
            post(
                uri = "at://following/unfollowed-high",
                authorDid = "did:followed1",
                authorFollowing = true,
                likeCount = 10,
                parentPost = ThreadContextPost("at://parent/s1", "cid", author("did:stranger", following = false), "p", "t"),
                sliceKind = ThreadSliceKind.PARENT_REPLY,
            )
        val pipeline =
            FeedTuners.forDescriptor(
                descriptor = FeedDescriptor.Following,
                feedViewPrefs = FeedViewPrefs(hideReplies = false, hideRepliesByUnfollowed = true, hideRepliesByLikeCount = 5L),
                userDid = "did:me",
                contentLanguages = emptySet(),
            )
        val out = FeedTuner(pipeline).tune(listOf(followedLow, followedHigh, unfollowedHigh))
        assertEquals(listOf("at://following/followed-high"), out.map { it.post.uri })
    }
}
