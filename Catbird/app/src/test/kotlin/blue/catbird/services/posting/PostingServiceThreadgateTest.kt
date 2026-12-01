package blue.catbird.services.posting

import blue.catbird.util.recordFixtureCid
import android.content.Context
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.domain.model.DraftPost
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordOutput
import blue.catbird.petrel.generated.AppBskyFeedThreadgate
import blue.catbird.petrel.generated.AppBskyFeedThreadgateAllowUnion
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PostingServiceThreadgateTest {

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
    fun `posting with threadgate = listOf(mention) issues a second createRecord with collection app bsky feed threadgate, same rkey as the post, one MentionRule`() = runTest {
        val capturedInputs = mutableListOf<ComAtprotoRepoCreateRecordInput>()
        coEvery {
            atProtoClient.com.atproto.repo.createRecord(capture(capturedInputs))
        } returns ATProtoResponse(
            responseCode = 200,
            data = ComAtprotoRepoCreateRecordOutput(
                uri = ATProtocolURI("at://did:plc:alice/app.bsky.feed.post/post-rkey"),
                cid = CID(recordFixtureCid("post"))
            )
        )

        val draft = DraftPost(
            text = "Hello with threadgate",
            threadgate = listOf("mention")
        )

        val result = postingService.createPost(draft)

        assertTrue(result.isSuccess)
        assertEquals("at://did:plc:alice/app.bsky.feed.post/post-rkey", result.getOrNull())

        assertEquals(2, capturedInputs.size)

        // Verify first call is for post creation
        assertEquals("app.bsky.feed.post", capturedInputs[0].collection.toString())

        // Verify second call is for threadgate creation
        assertEquals("app.bsky.feed.threadgate", capturedInputs[1].collection.toString())
        assertEquals("post-rkey", capturedInputs[1].rkey)

        val threadgateRecord = json.decodeFromJsonElement<AppBskyFeedThreadgate>(capturedInputs[1].record)
        assertEquals("at://did:plc:alice/app.bsky.feed.post/post-rkey", threadgateRecord.post.toString())
        
        val rules = threadgateRecord.allow
        assertNotNull(rules)
        assertEquals(1, rules!!.size)
        assertTrue(rules[0] is AppBskyFeedThreadgateAllowUnion.MentionRule)
    }

    @Test
    fun `threadgate = null issues no second call`() = runTest {
        val capturedInputs = mutableListOf<ComAtprotoRepoCreateRecordInput>()
        coEvery {
            atProtoClient.com.atproto.repo.createRecord(capture(capturedInputs))
        } returns ATProtoResponse(
            responseCode = 200,
            data = ComAtprotoRepoCreateRecordOutput(
                uri = ATProtocolURI("at://did:plc:alice/app.bsky.feed.post/post-rkey"),
                cid = CID(recordFixtureCid("post"))
            )
        )

        val draft = DraftPost(
            text = "Hello without threadgate",
            threadgate = null
        )

        val result = postingService.createPost(draft)

        assertTrue(result.isSuccess)
        assertEquals("at://did:plc:alice/app.bsky.feed.post/post-rkey", result.getOrNull())

        assertEquals(1, capturedInputs.size)
        assertEquals("app.bsky.feed.post", capturedInputs[0].collection.toString())
    }
}
