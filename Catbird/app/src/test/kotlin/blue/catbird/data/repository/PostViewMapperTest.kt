package blue.catbird.data.repository

import blue.catbird.domain.model.AuthorModerationState
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyActorDefsViewerState
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedDefsViewerState
import blue.catbird.util.recordFixtureCid
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import timber.log.Timber

class PostViewMapperTest {

    private val loggedErrors = mutableListOf<Pair<String?, Throwable?>>()
    private val recordingTree = object : Timber.Tree() {
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
            loggedErrors.add(message to t)
        }
    }

    @Before
    fun setUp() {
        loggedErrors.clear()
        Timber.plant(recordingTree)
    }

    @After
    fun tearDown() {
        Timber.uproot(recordingTree)
    }

    private fun makePostView(
        record: JsonElement = buildJsonObject { put("text", "Hello world") },
        authorMuted: Boolean = true,
        authorBlockedBy: Boolean = true,
    ): AppBskyFeedDefsPostView = AppBskyFeedDefsPostView(
        uri = ATProtocolURI("at://did:plc:alice/app.bsky.feed.post/1"),
        cid = CID(recordFixtureCid("post-1")),
        author = AppBskyActorDefsProfileViewBasic(
            did = DID.parse("did:plc:alice"),
            handle = Handle("alice.bsky.social"),
            displayName = "Alice",
            avatar = null,
            viewer = AppBskyActorDefsViewerState(
                muted = authorMuted,
                blockedBy = authorBlockedBy,
            ),
        ),
        record = record,
        replyCount = 2L,
        repostCount = 3L,
        likeCount = 5L,
        quoteCount = 1L,
        indexedAt = ATProtocolDate("2026-08-24T12:00:00Z"),
        viewer = AppBskyFeedDefsViewerState(
            like = ATProtocolURI("at://did:plc:me/app.bsky.feed.like/1"),
            repost = ATProtocolURI("at://did:plc:me/app.bsky.feed.repost/1"),
            bookmarked = true,
        ),
    )

    @Test
    fun `default mapping populates core fields and leaves default author moderation`() {
        val mapped = makePostView().toFeedPost()
        assertNotNull(mapped)
        val post = mapped!!
        assertEquals("at://did:plc:alice/app.bsky.feed.post/1", post.uri)
        assertEquals("did:plc:alice", post.author.did)
        assertEquals("alice.bsky.social", post.author.handle)
        assertEquals("Alice", post.author.displayName)
        assertEquals("Hello world", post.text)
        assertEquals(2, post.replyCount)
        assertEquals(3, post.repostCount)
        assertEquals(5, post.likeCount)
        assertEquals(1, post.quoteCount)
        assertTrue(post.isLiked)
        assertTrue(post.isReposted)
        assertTrue(post.isBookmarked)
        assertEquals("at://did:plc:me/app.bsky.feed.like/1", post.likeUri)
        assertEquals("at://did:plc:me/app.bsky.feed.repost/1", post.repostUri)
        assertEquals(AuthorModerationState(), post.authorModeration)
        assertFalse(post.authorModeration.muted)
        assertFalse(post.authorModeration.blockedBy)
    }

    @Test
    fun `includeAuthorModeration maps author viewer moderation state`() {
        val mapped = makePostView(authorMuted = true, authorBlockedBy = true)
            .toFeedPost(includeAuthorModeration = true)
        assertNotNull(mapped)
        assertTrue(mapped!!.authorModeration.muted)
        assertTrue(mapped.authorModeration.blockedBy)
    }

    @Test
    fun `malformed record returns null and logs when logErrors is true`() {
        val malformed = makePostView(record = JsonPrimitive("not-an-object"))
        val mapped = malformed.toFeedPost(
            logErrors = true,
            errorMessage = "Failed to map PostView in SearchRepository",
        )
        assertNull(mapped)
        assertEquals(1, loggedErrors.size)
        assertTrue(loggedErrors.single().first.orEmpty().contains("Failed to map PostView in SearchRepository"))
        assertNotNull(loggedErrors.single().second)
    }

    @Test
    fun `malformed record returns null silently when logErrors is false`() {
        val malformed = makePostView(record = JsonPrimitive("not-an-object"))
        val mapped = malformed.toFeedPost(logErrors = false)
        assertNull(mapped)
        assertTrue(loggedErrors.isEmpty())
    }
}
