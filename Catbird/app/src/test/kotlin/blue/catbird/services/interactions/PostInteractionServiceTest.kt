package blue.catbird.services.interactions

import blue.catbird.util.recordFixtureCid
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
import blue.catbird.services.posting.PostingService
import blue.catbird.data.outbox.OutboxManager
import blue.catbird.domain.model.DraftPost
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ReplyRef
import blue.catbird.network.NetworkMonitor
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.feed.ShadowUri
import io.mockk.coVerify
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import java.io.IOException
import javax.inject.Provider

@OptIn(ExperimentalCoroutinesApi::class)
class PostInteractionServiceTest {

    private val recordClient = mockk<AtprotoRecordClient>()
    private val sessionManager = mockk<SessionManager>()
    private val postingService = mockk<PostingService>()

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
            handle = "albsky.social"
        )

        postInteractionService = PostInteractionService(
            recordClient = recordClient,
            sessionManager = sessionManager,
            json = json,
            postingService = postingService,
            postShadowManager = io.mockk.mockk(relaxed = true),
            bookmarkRepository = io.mockk.mockk(relaxed = true)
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
                cid = CID(recordFixtureCid("like"))
            )
        )

        val postUri = "at://did:plc:bob/app.bsky.feed.post/post-rkey"
        val postCid = recordFixtureCid("post")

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
                cid = CID(recordFixtureCid("repost"))
            )
        )

        val postUri = "at://did:plc:bob/app.bsky.feed.post/post-rkey"
        val postCid = recordFixtureCid("post")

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

        val result = postInteractionService.like("at://did:plc:bob/app.bsky.feed.post/x", recordFixtureCid("post"))

        assertTrue(result.isFailure)
        val message = result.exceptionOrNull()?.message ?: ""
        assertTrue(message.contains("HTTP 400"))
        assertTrue(message.contains("InvalidRequest"))
    }

    @Test
    fun `like when unauthenticated returns failure with IllegalStateException`() = runTest {
        every { sessionManager.getSession() } returns null

        val result = postInteractionService.like("at://some-post", "cid-123")

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is IllegalStateException)
        assertEquals("Not authenticated", result.exceptionOrNull()?.message)
    }

    @Test
    fun `unlike when unauthenticated returns failure with IllegalStateException`() = runTest {
        every { sessionManager.getSession() } returns null

        val result = postInteractionService.unlike("at://some-like")

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is IllegalStateException)
        assertEquals("Not authenticated", result.exceptionOrNull()?.message)
    }

    @Test
    fun `unlike propagates deleteRecord error response`() = runTest {
        coEvery {
            recordClient.deleteRecord(any(), any(), any())
        } returns ATProtoResponse(
            responseCode = 500,
            data = null,
            errorBody = "PDS Database Error"
        )

        val result = postInteractionService.unlike("at://did:plc:alice/app.bsky.feed.like/like-rkey")

        assertTrue(result.isFailure)
        val message = result.exceptionOrNull()?.message ?: ""
        assertTrue(message.contains("HTTP 500"))
        assertTrue(message.contains("PDS Database Error"))
    }

    @Test
    fun `like generates valid ISO-8601 UTC timestamp`() = runTest {
        val capturedRecords = mutableListOf<JsonElement>()
        coEvery {
            recordClient.createRecord(any(), any(), capture(capturedRecords))
        } returns ATProtoResponse(
            responseCode = 200,
            data = ComAtprotoRepoCreateRecordOutput(
                uri = ATProtocolURI("at://did:plc:alice/app.bsky.feed.like/like-rkey"),
                cid = CID(recordFixtureCid("like"))
            )
        )

        val result = postInteractionService.like("at://did:plc:bob/app.bsky.feed.post/post-rkey", recordFixtureCid("post"))

        assertTrue(result.isSuccess)
        val record = capturedRecords[0].jsonObject
        val createdAt = record["createdAt"]?.jsonPrimitive?.content
        assertTrue(createdAt != null)
        val parsed = java.time.Instant.parse(createdAt)
        assertTrue(parsed != null)
    }

    @Test
    fun `like serialization strips all null fields`() = runTest {
        val capturedRecords = mutableListOf<JsonElement>()
        coEvery {
            recordClient.createRecord(any(), any(), capture(capturedRecords))
        } returns ATProtoResponse(
            responseCode = 200,
            data = ComAtprotoRepoCreateRecordOutput(
                uri = ATProtocolURI("at://did:plc:alice/app.bsky.feed.like/like-rkey"),
                cid = CID(recordFixtureCid("like"))
            )
        )

        postInteractionService.like("at://did:plc:bob/app.bsky.feed.post/post-rkey", recordFixtureCid("post"))

        val record = capturedRecords[0].jsonObject
        assertTrue("Record contains explicit null values: $record", record.values.none { it is JsonNull })
    }

    @Test
    fun `reply delegates creation to postingService`() = runTest {
        val draftSlot = io.mockk.slot<DraftPost>()
        coEvery {
            postingService.createPost(capture(draftSlot))
        } returns Result.success("at://did:plc:alice/app.bsky.feed.post/reply-rkey")

        val parentUri = "at://did:plc:bob/app.bsky.feed.post/parent-rkey"
        val parentCid = "parent-cid"
        val rootUri = "at://did:plc:bob/app.bsky.feed.post/root-rkey"
        val rootCid = "root-cid"
        val text = "Hello standard reply"

        val result = postInteractionService.reply(
            parentUri = parentUri,
            parentCid = parentCid,
            rootUri = rootUri,
            rootCid = rootCid,
            text = text
        )

        assertTrue(result.isSuccess)
        assertEquals("at://did:plc:alice/app.bsky.feed.post/reply-rkey", result.getOrNull())

        val draft = draftSlot.captured
        assertEquals(text, draft.text)
        val replyTo = draft.replyTo
        assertTrue(replyTo != null)
        assertEquals(parentUri, replyTo?.parentUri)
        assertEquals(parentCid, replyTo?.parentCid)
        assertEquals(rootUri, replyTo?.rootUri)
        assertEquals(rootCid, replyTo?.rootCid)
    }

    @Test
    fun `toggleLike offline keeps optimistic shadow and enqueues into OutboxManager`() = runTest {
        val shadowManager = PostShadowManager()
        val outbox = mockk<OutboxManager>(relaxed = true)
        val offlineMonitor = object : NetworkMonitor {
            override val isOnline: Flow<Boolean> = flowOf(false)
            override fun isCurrentlyOnline(): Boolean = false
        }
        val svc = PostInteractionService(
            recordClient = recordClient,
            sessionManager = sessionManager,
            json = json,
            postingService = postingService,
            postShadowManager = shadowManager,
            bookmarkRepository = mockk(relaxed = true),
            outboxManager = Provider { outbox },
            networkMonitor = offlineMonitor,
        )
        val postUri = "at://did:plc:bob/app.bsky.feed.post/offline1"
        val postCid = "cidOffline1"
        val post = mockk<FeedPost>(relaxed = true) {
            every { uri } returns postUri
            every { cid } returns postCid
            every { likeUri } returns null
        }

        val result = svc.toggleLike(post)

        assertTrue(result.isSuccess)
        assertEquals(ShadowUri.Pending, shadowManager.shadow(postUri)?.likeUri)
        coVerify(exactly = 1) { outbox.enqueueLike(postUri, postCid, any()) }
    }

    @Test
    fun `toggleLike transient network error keeps shadow and enqueues into OutboxManager`() = runTest {
        val shadowManager = PostShadowManager()
        val outbox = mockk<OutboxManager>(relaxed = true)
        val onlineMonitor = object : NetworkMonitor {
            override val isOnline: Flow<Boolean> = flowOf(true)
            override fun isCurrentlyOnline(): Boolean = true
        }
        coEvery { recordClient.createRecord(any(), any(), any()) } throws IOException("Network timeout")

        val svc = PostInteractionService(
            recordClient = recordClient,
            sessionManager = sessionManager,
            json = json,
            postingService = postingService,
            postShadowManager = shadowManager,
            bookmarkRepository = mockk(relaxed = true),
            outboxManager = Provider { outbox },
            networkMonitor = onlineMonitor,
        )
        val postUri = "at://did:plc:bob/app.bsky.feed.post/transient1"
        val postCid = "cidTransient1"
        val post = mockk<FeedPost>(relaxed = true) {
            every { uri } returns postUri
            every { cid } returns postCid
            every { likeUri } returns null
        }

        val result = svc.toggleLike(post)

        assertTrue(result.isSuccess)
        assertEquals(ShadowUri.Pending, shadowManager.shadow(postUri)?.likeUri)
        coVerify(exactly = 1) { outbox.enqueueLike(postUri, postCid, any()) }
    }
}
