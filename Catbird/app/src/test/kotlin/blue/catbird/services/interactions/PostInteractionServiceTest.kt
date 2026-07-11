package blue.catbird.services.interactions

import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATIdentifier
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordOutput
import blue.catbird.petrel.generated.ComAtprotoRepoDeleteRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoDeleteRecordOutput
import blue.catbird.petrel.generated.createRecord
import blue.catbird.petrel.generated.deleteRecord
import blue.catbird.petrel.generated.AppBskyFeedLike
import blue.catbird.petrel.generated.AppBskyFeedRepost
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PostInteractionServiceTest {

    private val atProtoClient = mockk<ATProtoClient>(relaxed = true)
    private val sessionManager = mockk<SessionManager>()
    private val json = Json { ignoreUnknownKeys = true }

    private lateinit var postInteractionService: PostInteractionService

    @Before
    fun setUp() {
        mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordKt")
        mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoDeleteRecordKt")

        every { sessionManager.getSession() } returns SessionData(
            did = "did:plc:alice",
            accessToken = "access",
            refreshToken = "refresh",
            email = "alice@example.com",
            handle = "alice.bsky.social"
        )

        postInteractionService = PostInteractionService(
            atProtoClient = atProtoClient,
            sessionManager = sessionManager,
            json = json
        )
    }

    @Test
    fun `like creates a record with correct subject and returns record uri`() = runTest {
        val capturedInputs = mutableListOf<ComAtprotoRepoCreateRecordInput>()
        coEvery {
            atProtoClient.com.atproto.repo.createRecord(capture(capturedInputs))
        } returns ATProtoResponse(
            responseCode = 200,
            data = ComAtprotoRepoCreateRecordOutput(
                uri = ATProtocolURI("at://did:plc:alice/app.bsky.feed.like/like-rkey"),
                cid = CID("bafyreih-like-cid")
            )
        )

        val postUri = "at://did:plc:bob/app.bsky.feed.post/post-rkey"
        val postCid = "bafyreih-post-cid"

        val result = postInteractionService.like(postUri, postCid)

        assertTrue(result.isSuccess)
        assertEquals("at://did:plc:alice/app.bsky.feed.like/like-rkey", result.getOrNull())

        assertEquals(1, capturedInputs.size)
        val input = capturedInputs[0]
        assertEquals("did:plc:alice", (input.repo as ATIdentifier.DIDIdentifier).did.toString())
        assertEquals("app.bsky.feed.like", input.collection.toString())

        val likeRecord = json.decodeFromJsonElement<AppBskyFeedLike>(input.record)
        assertEquals(postUri, likeRecord.subject.uri.toString())
        assertEquals(postCid, likeRecord.subject.cid.toString())
    }

    @Test
    fun `unlike calls deleteRecord with rkey parsed from like uri`() = runTest {
        val capturedInputs = mutableListOf<ComAtprotoRepoDeleteRecordInput>()
        coEvery {
            atProtoClient.com.atproto.repo.deleteRecord(capture(capturedInputs))
        } returns ATProtoResponse(
            responseCode = 200,
            data = ComAtprotoRepoDeleteRecordOutput()
        )

        val likeUri = "at://did:plc:alice/app.bsky.feed.like/like-rkey"

        val result = postInteractionService.unlike(likeUri)

        assertTrue(result.isSuccess)

        assertEquals(1, capturedInputs.size)
        val input = capturedInputs[0]
        assertEquals("did:plc:alice", (input.repo as ATIdentifier.DIDIdentifier).did.toString())
        assertEquals("app.bsky.feed.like", input.collection.toString())
        assertEquals("like-rkey", input.rkey)
    }

    @Test
    fun `repost creates a record with correct subject and returns record uri`() = runTest {
        val capturedInputs = mutableListOf<ComAtprotoRepoCreateRecordInput>()
        coEvery {
            atProtoClient.com.atproto.repo.createRecord(capture(capturedInputs))
        } returns ATProtoResponse(
            responseCode = 200,
            data = ComAtprotoRepoCreateRecordOutput(
                uri = ATProtocolURI("at://did:plc:alice/app.bsky.feed.repost/repost-rkey"),
                cid = CID("bafyreih-repost-cid")
            )
        )

        val postUri = "at://did:plc:bob/app.bsky.feed.post/post-rkey"
        val postCid = "bafyreih-post-cid"

        val result = postInteractionService.repost(postUri, postCid)

        assertTrue(result.isSuccess)
        assertEquals("at://did:plc:alice/app.bsky.feed.repost/repost-rkey", result.getOrNull())

        assertEquals(1, capturedInputs.size)
        val input = capturedInputs[0]
        assertEquals("did:plc:alice", (input.repo as ATIdentifier.DIDIdentifier).did.toString())
        assertEquals("app.bsky.feed.repost", input.collection.toString())

        val repostRecord = json.decodeFromJsonElement<AppBskyFeedRepost>(input.record)
        assertEquals(postUri, repostRecord.subject.uri.toString())
        assertEquals(postCid, repostRecord.subject.cid.toString())
    }

    @Test
    fun `unrepost calls deleteRecord with rkey parsed from repost uri`() = runTest {
        val capturedInputs = mutableListOf<ComAtprotoRepoDeleteRecordInput>()
        coEvery {
            atProtoClient.com.atproto.repo.deleteRecord(capture(capturedInputs))
        } returns ATProtoResponse(
            responseCode = 200,
            data = ComAtprotoRepoDeleteRecordOutput()
        )

        val repostUri = "at://did:plc:alice/app.bsky.feed.repost/repost-rkey"

        val result = postInteractionService.unrepost(repostUri)

        assertTrue(result.isSuccess)

        assertEquals(1, capturedInputs.size)
        val input = capturedInputs[0]
        assertEquals("did:plc:alice", (input.repo as ATIdentifier.DIDIdentifier).did.toString())
        assertEquals("app.bsky.feed.repost", input.collection.toString())
        assertEquals("repost-rkey", input.rkey)
    }
}
