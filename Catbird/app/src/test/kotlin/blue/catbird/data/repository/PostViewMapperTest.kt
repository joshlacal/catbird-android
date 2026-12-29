package blue.catbird.data.repository

import blue.catbird.domain.model.AuthorModerationState
import blue.catbird.domain.model.FeedReplyRef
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
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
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
    private val recordingTree =
        object : Timber.Tree() {
            override fun log(
                priority: Int,
                tag: String?,
                message: String,
                t: Throwable?,
            ) {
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
        threadMuted: Boolean? = null,
        pinned: Boolean? = null,
    ): AppBskyFeedDefsPostView =
        AppBskyFeedDefsPostView(
            uri = ATProtocolURI("at://did:plc:alice/app.bsky.feed.post/1"),
            cid = CID(recordFixtureCid("post-1")),
            author =
                AppBskyActorDefsProfileViewBasic(
                    did = DID.parse("did:plc:alice"),
                    handle = Handle("alice.bsky.social"),
                    displayName = "Alice",
                    avatar = null,
                    viewer =
                        AppBskyActorDefsViewerState(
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
            viewer =
                AppBskyFeedDefsViewerState(
                    like = ATProtocolURI("at://did:plc:me/app.bsky.feed.like/1"),
                    repost = ATProtocolURI("at://did:plc:me/app.bsky.feed.repost/1"),
                    bookmarked = true,
                    threadMuted = threadMuted,
                    pinned = pinned,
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
        val mapped =
            makePostView(authorMuted = true, authorBlockedBy = true)
                .toFeedPost(includeAuthorModeration = true)
        assertNotNull(mapped)
        assertTrue(mapped!!.authorModeration.muted)
        assertTrue(mapped.authorModeration.blockedBy)
    }

    @Test
    fun `malformed record returns null and logs when logErrors is true`() {
        val malformed = makePostView(record = JsonPrimitive("not-an-object"))
        val mapped =
            malformed.toFeedPost(
                logErrors = true,
                errorMessage = "Failed to map PostView in SearchRepository",
            )
        assertNull(mapped)
        assertEquals(1, loggedErrors.size)
        assertTrue(
            loggedErrors
                .single()
                .first
                .orEmpty()
                .contains("Failed to map PostView in SearchRepository"),
        )
        assertNotNull(loggedErrors.single().second)
    }

    @Test
    fun `malformed record returns null silently when logErrors is false`() {
        val malformed = makePostView(record = JsonPrimitive("not-an-object"))
        val mapped = malformed.toFeedPost(logErrors = false)
        assertNull(mapped)
        assertTrue(loggedErrors.isEmpty())
    }

    @Test
    fun `maps reply ref, viewer threadMuted and pinned, and record langs`() {
        val rootUri = "at://did:plc:me/app.bsky.feed.post/root"
        val parentUri = "at://did:plc:bob/app.bsky.feed.post/parent"
        val record =
            buildJsonObject {
                put("text", "Replying here")
                putJsonObject("reply") {
                    putJsonObject("root") {
                        put("uri", rootUri)
                        put("cid", "cid-root")
                    }
                    putJsonObject("parent") {
                        put("uri", parentUri)
                        put("cid", "cid-parent")
                    }
                }
                putJsonArray("langs") {
                    add("en")
                    add("ja")
                }
            }

        val post = makePostView(record = record, threadMuted = true, pinned = true).toFeedPost()
        assertNotNull(post)
        assertEquals(
            FeedReplyRef(
                parentAuthor = null,
                rootAuthor = null,
                parentUri = parentUri,
                rootUri = rootUri,
            ),
            post!!.reply,
        )
        assertTrue(post.threadMuted)
        assertTrue(post.isPinned)
        assertEquals(listOf("en", "ja"), post.langs)
    }

    @Test
    fun `absent or malformed reply and langs degrade safely`() {
        val noReply = makePostView().toFeedPost()
        assertNotNull(noReply)
        assertNull(noReply!!.reply)
        assertFalse(noReply.threadMuted)
        assertFalse(noReply.isPinned)
        assertEquals(emptyList<String>(), noReply.langs)

        val nonObjectReply =
            makePostView(
                record =
                    buildJsonObject {
                        put("text", "Malformed")
                        put("reply", "not-an-object")
                        put("langs", "not-an-array")
                    },
            ).toFeedPost()
        assertNotNull(nonObjectReply)
        assertNull(nonObjectReply!!.reply)
        assertEquals(emptyList<String>(), nonObjectReply.langs)

        val blankAndNonStringReply =
            makePostView(
                record =
                    buildJsonObject {
                        put("text", "Blank reply URIs")
                        putJsonObject("reply") {
                            putJsonObject("root") { put("uri", "   ") }
                            putJsonObject("parent") { put("uri", 123) }
                        }
                        put(
                            "langs",
                            buildJsonArray {
                                add(123)
                                add("  ")
                                add("es")
                            },
                        )
                    },
            ).toFeedPost()
        assertNotNull(blankAndNonStringReply)
        assertNull(blankAndNonStringReply!!.reply)
        assertEquals(listOf("es"), blankAndNonStringReply.langs)
    }

    @Test
    fun `partial reply ref with only rootUri is preserved`() {
        val rootUri = "at://did:plc:me/app.bsky.feed.post/root"
        val record =
            buildJsonObject {
                put("text", "Partial reply")
                putJsonObject("reply") {
                    putJsonObject("root") { put("uri", rootUri) }
                    put("parent", "malformed")
                }
            }

        val post = makePostView(record = record).toFeedPost()
        assertNotNull(post)
        assertEquals(
            FeedReplyRef(
                parentAuthor = null,
                rootAuthor = null,
                parentUri = null,
                rootUri = rootUri,
            ),
            post!!.reply,
        )
    }
}
