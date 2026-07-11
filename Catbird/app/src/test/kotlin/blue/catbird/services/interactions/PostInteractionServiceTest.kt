package blue.catbird.services.interactions

import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.generated.AppBskyFeedLike
import blue.catbird.petrel.generated.AppBskyFeedRepost
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordOutput
import blue.catbird.petrel.generated.ComAtprotoRepoDeleteRecordOutput
import blue.catbird.petrel.network.ATProtoResponse
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PostInteractionServiceTest {

    private val recordClient = mockk<AtprotoRecordClient>()
    private val sessionManager = mockk<SessionManager>()

    // Mirror the production Json config (di/NetworkModule.provideJson):
    // encodeDefaults=true makes optional-null fields (e.g. like.via) show up
    // as literal nulls unless the service strips them.
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private lateinit var postInteractionService: PostInteractionService

    @Before
    fun setUp() {
        every { sessionManager.getSession() } returns SessionData(
            did = "did:plc:alice",
            accessToken = "access",
            refreshToken = "refresh",
            email = "alice@example.com",
            handle = "alice.bsky.social"
        )

        postInteractionService = PostInteractionService(
            recordClient = recordClient,
            sessionManager = sessionManager,
            json = json
        )
    }

    @Test
    fun `like creates a record with plain-string repo and returns record uri`() = runTest {
        val capturedRepos = mutableListOf<String>()
        val capturedCollections = mutableListOf<String>()
        val capturedRecords = mutableListOf<JsonElement>()
        coEvery {
            recordClient.createRecord(
                repo = capture(capturedRepos),
                collection = capture(capturedCollections),
                record = capture(capturedRecords)
            )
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

        assertEquals(1, capturedRepos.size)
        // Regression guard: `repo` must be the bare DID string. Routing it
        // through ATIdentifier previously serialized as
        // "DIDIdentifier(did=did:plc:...)" → HTTP 400 InvalidRequest at $.repo.
        assertEquals("did:plc:alice", capturedRepos[0])
        assertEquals("app.bsky.feed.like", capturedCollections[0])

        val record = capturedRecords[0].jsonObject
        assertEquals("app.bsky.feed.like", record["\$type"]?.jsonPrimitive?.content)
        // Regression guard: explicit nulls (e.g. "via": null) are rejected by
        // the PDS lexicon validator at $.record.via — they must be stripped.
        assertTrue(record.values.none { it is JsonNull })
        val likeRecord = json.decodeFromJsonElement<AppBskyFeedLike>(capturedRecords[0])
        assertEquals(postUri, likeRecord.subject.uri.toString())
        assertEquals(postCid, likeRecord.subject.cid.toString())
    }

    @Test
    fun `unlike calls deleteRecord with rkey parsed from like uri`() = runTest {
        val capturedRepos = mutableListOf<String>()
        val capturedCollections = mutableListOf<String>()
        val capturedRkeys = mutableListOf<String>()
        coEvery {
            recordClient.deleteRecord(
                repo = capture(capturedRepos),
                collection = capture(capturedCollections),
                rkey = capture(capturedRkeys)
            )
        } returns ATProtoResponse(
            responseCode = 200,
            data = ComAtprotoRepoDeleteRecordOutput()
        )

        val likeUri = "at://did:plc:alice/app.bsky.feed.like/like-rkey"

        val result = postInteractionService.unlike(likeUri)

        assertTrue(result.isSuccess)

        assertEquals(1, capturedRepos.size)
        assertEquals("did:plc:alice", capturedRepos[0])
        assertEquals("app.bsky.feed.like", capturedCollections[0])
        assertEquals("like-rkey", capturedRkeys[0])
    }

    @Test
    fun `repost creates a record with plain-string repo and returns record uri`() = runTest {
        val capturedRepos = mutableListOf<String>()
        val capturedCollections = mutableListOf<String>()
        val capturedRecords = mutableListOf<JsonElement>()
        coEvery {
            recordClient.createRecord(
                repo = capture(capturedRepos),
                collection = capture(capturedCollections),
                record = capture(capturedRecords)
            )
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

        assertEquals(1, capturedRepos.size)
        assertEquals("did:plc:alice", capturedRepos[0])
        assertEquals("app.bsky.feed.repost", capturedCollections[0])

        val record = capturedRecords[0].jsonObject
        assertEquals("app.bsky.feed.repost", record["\$type"]?.jsonPrimitive?.content)
        assertTrue(record.values.none { it is JsonNull })
        val repostRecord = json.decodeFromJsonElement<AppBskyFeedRepost>(capturedRecords[0])
        assertEquals(postUri, repostRecord.subject.uri.toString())
        assertEquals(postCid, repostRecord.subject.cid.toString())
    }

    @Test
    fun `unrepost calls deleteRecord with rkey parsed from repost uri`() = runTest {
        val capturedRepos = mutableListOf<String>()
        val capturedCollections = mutableListOf<String>()
        val capturedRkeys = mutableListOf<String>()
        coEvery {
            recordClient.deleteRecord(
                repo = capture(capturedRepos),
                collection = capture(capturedCollections),
                rkey = capture(capturedRkeys)
            )
        } returns ATProtoResponse(
            responseCode = 200,
            data = ComAtprotoRepoDeleteRecordOutput()
        )

        val repostUri = "at://did:plc:alice/app.bsky.feed.repost/repost-rkey"

        val result = postInteractionService.unrepost(repostUri)

        assertTrue(result.isSuccess)

        assertEquals(1, capturedRepos.size)
        assertEquals("did:plc:alice", capturedRepos[0])
        assertEquals("app.bsky.feed.repost", capturedCollections[0])
        assertEquals("repost-rkey", capturedRkeys[0])
    }

    @Test
    fun `like surfaces http error body when server rejects`() = runTest {
        coEvery {
            recordClient.createRecord(any(), any(), any())
        } returns ATProtoResponse(
            responseCode = 400,
            data = null,
            errorBody = "{\"error\":\"InvalidRequest\"}"
        )

        val result = postInteractionService.like("at://did:plc:bob/app.bsky.feed.post/x", "bafyreih-cid")

        assertTrue(result.isFailure)
        val message = result.exceptionOrNull()?.message ?: ""
        assertTrue(message.contains("HTTP 400"))
        assertTrue(message.contains("InvalidRequest"))
    }
}
