package blue.catbird.ui.components

import blue.catbird.util.recordFixtureCid
import blue.catbird.data.repository.QuoteEmbedInfo
import blue.catbird.domain.model.AuthorModerationState
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.FeedReplyRef
import blue.catbird.domain.model.QuotePost
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import kotlinx.serialization.json.buildJsonObject
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedDefsViewerState
import blue.catbird.petrel.generated.AppBskyFeedPost
import blue.catbird.petrel.generated.AppBskyFeedPostReplyRef
import blue.catbird.petrel.generated.ComAtprotoRepoStrongRef
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PostMenuStateTest {

    private fun makePost(
        authorDid: String = "did:plc:other",
        postUri: String = "at://$authorDid/app.bsky.feed.post/1",
        threadMuted: Boolean = false,
        pinned: Boolean = false,
    ) = AppBskyFeedDefsPostView(
        uri = ATProtocolURI(postUri),
        cid = CID("bafytest"),
        author = AppBskyActorDefsProfileViewBasic(
            did = DID.parse(authorDid),
            handle = Handle("test.bsky.social"),
        ),
        record = buildJsonObject {},
        indexedAt = ATProtocolDate("2026-01-01T00:00:00Z"),
        viewer = AppBskyFeedDefsViewerState(
            threadMuted = threadMuted,
            pinned = pinned
        )
    )

    private fun makeReplyRecord(
        rootUri: String = "at://did:plc:me/app.bsky.feed.post/root",
        parentUri: String = "at://did:plc:me/app.bsky.feed.post/root",
    ) = AppBskyFeedPost(
        text = "reply text",
        createdAt = ATProtocolDate("2026-01-01T00:00:00Z"),
        reply = AppBskyFeedPostReplyRef(
            root = ComAtprotoRepoStrongRef(uri = ATProtocolURI(rootUri), cid = CID(recordFixtureCid(rootUri))),
            parent = ComAtprotoRepoStrongRef(uri = ATProtocolURI(parentUri), cid = CID(recordFixtureCid(parentUri)))
        )
    )

    @Test
    fun author_canPinDeleteAndEditInteractionSettings() {
        val post = makePost(authorDid = "did:plc:me")
        val visibility = computePostMenuVisibility(
            post = post,
            record = null,
            viewerDid = "did:plc:me"
        )

        assertTrue(visibility.isAuthor)
        assertTrue(visibility.canPin)
        assertTrue(visibility.canDelete)
        assertTrue(visibility.canEditInteractionSettings)
        assertFalse(visibility.canHideForMe)
        assertFalse(visibility.canHideReplyForEveryone)
    }

    @Test
    fun nonAuthor_cannotPinDeleteOrEditInteractionSettings_canHide() {
        val post = makePost(authorDid = "did:plc:other")
        val visibility = computePostMenuVisibility(
            post = post,
            record = null,
            viewerDid = "did:plc:me"
        )

        assertFalse(visibility.isAuthor)
        assertFalse(visibility.canPin)
        assertFalse(visibility.canDelete)
        assertFalse(visibility.canEditInteractionSettings)
        assertTrue(visibility.canHideForMe)
    }

    @Test
    fun hideReplyForEveryone_onlyOfferedToRootAuthorOnOthersReplies() {
        val post = makePost(authorDid = "did:plc:other", postUri = "at://did:plc:other/app.bsky.feed.post/reply1")
        val replyRecord = makeReplyRecord(rootUri = "at://did:plc:me/app.bsky.feed.post/root1")

        val rootAuthorVisibility = computePostMenuVisibility(
            post = post,
            record = replyRecord,
            viewerDid = "did:plc:me"
        )
        assertTrue(rootAuthorVisibility.canHideReplyForEveryone)

        val nonRootVisibility = computePostMenuVisibility(
            post = post,
            record = replyRecord,
            viewerDid = "did:plc:thirdparty"
        )
        assertFalse(nonRootVisibility.canHideReplyForEveryone)
    }

    @Test
    fun detachQuote_onlyOfferedWhenQuotedPostOwnedByViewer() {
        val post = makePost(authorDid = "did:plc:other")
        val quoteEmbed = QuoteEmbedInfo(
            quotedUri = "at://did:plc:me/app.bsky.feed.post/myquote",
            isOwnedByViewer = true,
            isDetached = false
        )

        val visibility = computePostMenuVisibility(
            post = post,
            record = null,
            viewerDid = "did:plc:me",
            quoteEmbed = quoteEmbed
        )
        assertTrue(visibility.canDetachQuote)
        assertFalse(visibility.quoteDetached)
    }

    @Test
    fun feedPost_overload_computes_author_nonAuthor_rootReply_and_quoteDetach() {
        val ownFeedPost = FeedPost(
            uri = "at://did:plc:me/app.bsky.feed.post/1",
            cid = "bafy1",
            author = FeedAuthor("did:plc:me", "me.bsky.social", "Me", null),
            text = "My own post",
            indexedAt = "2026-08-24T12:00:00Z",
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
            isPinned = true,
        )
        val ownVis = computePostMenuVisibility(post = ownFeedPost, viewerDid = "did:plc:me")
        assertTrue(ownVis.isAuthor)
        assertTrue(ownVis.canPin)
        assertTrue(ownVis.isPinned)
        assertTrue(ownVis.canDelete)
        assertTrue(ownVis.canEditInteractionSettings)
        assertFalse(ownVis.canHideForMe)

        val otherReplyWithQuote = ownFeedPost.copy(
            uri = "at://did:plc:other/app.bsky.feed.post/2",
            author = FeedAuthor("did:plc:other", "other.bsky.social", "Other", null),
            authorModeration = AuthorModerationState(muted = true),
            reply = FeedReplyRef(
                parentAuthor = FeedAuthor("did:plc:me", "me.bsky.social", "Me", null),
                rootAuthor = FeedAuthor("did:plc:me", "me.bsky.social", "Me", null),
                rootUri = "at://did:plc:me/app.bsky.feed.post/root",
            ),
            embed = FeedEmbed.Record(
                QuotePost(
                    uri = "at://did:plc:me/app.bsky.feed.post/quoted",
                    cid = "bafyquote",
                    author = FeedAuthor("did:plc:me", "me.bsky.social", "Me", null),
                    text = "Quoted",
                    indexedAt = "2026-08-24T11:00:00Z",
                    embed = null,
                    isDetached = false,
                )
            ),
        )
        val otherVis = computePostMenuVisibility(
            post = otherReplyWithQuote,
            viewerDid = "did:plc:me",
            threadgateHiddenReplies = setOf(otherReplyWithQuote.uri),
        )
        assertFalse(otherVis.isAuthor)
        assertTrue(otherVis.canHideForMe)
        assertTrue(otherVis.canHideReplyForEveryone)
        assertTrue(otherVis.isReplyHiddenByThreadgate)
        assertTrue(otherVis.isAuthorMuted)
        assertTrue(otherVis.canDetachQuote)
        assertFalse(otherVis.quoteDetached)
    }
}
