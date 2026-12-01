package blue.catbird.services.posting

import blue.catbird.util.recordFixtureCid
import android.content.Context
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.domain.model.DraftPost
import blue.catbird.domain.model.ReplyRef
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordOutput
import blue.catbird.petrel.generated.AppBskyFeedPost
import blue.catbird.petrel.generated.createRecord
import blue.catbird.petrel.network.ATProtoResponse
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PostingServiceRootCidTest {

    private val atProtoClient = mockk<ATProtoClient>(relaxed = true)
    private val facetDetector = mockk<FacetDetector>(relaxed = true)
    private val sessionManager = mockk<SessionManager>()
    private val context = mockk<Context>(relaxed = true)
    private val json = Json { ignoreUnknownKeys = true }

    private lateinit var postingService: PostingService

    @Before
    fun setUp() {
        mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordKt")

        every { sessionManager.getSession() } returns SessionData(
            did = "did:plc:alice",
            accessToken = "access",
            refreshToken = "refresh",
            email = "alice@example.com",
            handle = "alice.bsky.social"
        )

        postingService = PostingService(
            atProtoClient = atProtoClient,
            facetDetector = facetDetector,
            sessionManager = sessionManager,
            json = json,
            httpClient = mockk(relaxed = true),
            context = context
        )
    }

    @Test
    fun `createPost with reply carries real CIDs instead of rkeys`() = runTest {
        val capturedInputs = mutableListOf<ComAtprotoRepoCreateRecordInput>()
        coEvery {
            atProtoClient.com.atproto.repo.createRecord(capture(capturedInputs))
        } returns ATProtoResponse(
            responseCode = 200,
            data = ComAtprotoRepoCreateRecordOutput(
                uri = ATProtocolURI("at://did:plc:alice/app.bsky.feed.post/new-reply-rkey"),
                cid = CID(recordFixtureCid("new-reply"))
            )
        )

        val existingRootUri = "at://did:plc:bob/app.bsky.feed.post/root-rkey"
        val existingRootCid = recordFixtureCid("root")
        val existingParentUri = "at://did:plc:charlie/app.bsky.feed.post/parent-rkey"
        val existingParentCid = recordFixtureCid("parent")

        val draft = DraftPost(
            text = "This is a reply",
            replyTo = ReplyRef(
                parentUri = existingParentUri,
                parentCid = existingParentCid,
                rootUri = existingRootUri,
                rootCid = existingRootCid
            )
        )

        val result = postingService.createPost(draft)

        assertTrue(result.isSuccess)
        assertEquals("at://did:plc:alice/app.bsky.feed.post/new-reply-rkey", result.getOrNull())

        assertEquals(1, capturedInputs.size)
        val recordJson = capturedInputs[0].record
        val postRecord = json.decodeFromJsonElement<AppBskyFeedPost>(recordJson)

        val reply = postRecord.reply
        assertNotNull(reply)
        assertEquals(existingRootUri, reply!!.root.uri.toString())
        assertEquals(existingRootCid, reply.root.cid.toString())
        assertEquals(existingParentUri, reply.parent.uri.toString())
        assertEquals(existingParentCid, reply.parent.cid.toString())
    }

    @Test
    fun `createThread uses server returned real CID for root and parent refs`() = runTest {
        val capturedInputs = mutableListOf<ComAtprotoRepoCreateRecordInput>()
        var callCount = 0
        coEvery {
            atProtoClient.com.atproto.repo.createRecord(capture(capturedInputs))
        } answers {
            callCount++
            ATProtoResponse(
                responseCode = 200,
                data = ComAtprotoRepoCreateRecordOutput(
                    uri = ATProtocolURI("at://did:plc:alice/app.bsky.feed.post/post-$callCount"),
                    cid = CID(recordFixtureCid("post-$callCount"))
                )
            )
        }

        val posts = listOf(
            Pair(DraftPost(text = "First post in thread"), emptyList<blue.catbird.domain.model.RichTextFacet>()),
            Pair(DraftPost(text = "Second post in thread"), emptyList<blue.catbird.domain.model.RichTextFacet>()),
            Pair(DraftPost(text = "Third post in thread"), emptyList<blue.catbird.domain.model.RichTextFacet>())
        )

        val result = postingService.createThread(posts)

        assertTrue(result.isSuccess)
        assertEquals("at://did:plc:alice/app.bsky.feed.post/post-1", result.getOrNull())

        assertEquals(3, capturedInputs.size)

        // First post has no reply refs
        val post1 = json.decodeFromJsonElement<AppBskyFeedPost>(capturedInputs[0].record)
        assertNull(post1.reply)

        // Second post replies to post 1 as both root and parent
        val post2 = json.decodeFromJsonElement<AppBskyFeedPost>(capturedInputs[1].record)
        assertNotNull(post2.reply)
        assertEquals("at://did:plc:alice/app.bsky.feed.post/post-1", post2.reply!!.root.uri.toString())
        assertEquals(recordFixtureCid("post-1"), post2.reply!!.root.cid.toString())
        assertEquals("at://did:plc:alice/app.bsky.feed.post/post-1", post2.reply!!.parent.uri.toString())
        assertEquals(recordFixtureCid("post-1"), post2.reply!!.parent.cid.toString())

        // Third post replies to post 1 as root, and post 2 as parent
        val post3 = json.decodeFromJsonElement<AppBskyFeedPost>(capturedInputs[2].record)
        assertNotNull(post3.reply)
        assertEquals("at://did:plc:alice/app.bsky.feed.post/post-1", post3.reply!!.root.uri.toString())
        assertEquals(recordFixtureCid("post-1"), post3.reply!!.root.cid.toString())
        assertEquals("at://did:plc:alice/app.bsky.feed.post/post-2", post3.reply!!.parent.uri.toString())
        assertEquals(recordFixtureCid("post-2"), post3.reply!!.parent.cid.toString())
    }
}
