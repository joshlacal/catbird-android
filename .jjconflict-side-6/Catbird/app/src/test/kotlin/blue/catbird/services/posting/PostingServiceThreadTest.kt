package blue.catbird.services.posting

import android.content.Context
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.domain.model.DraftPost
import blue.catbird.feature.composer.state.ThreadgateSetting
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyFeedPostgate
import blue.catbird.petrel.generated.AppBskyFeedThreadgate
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesCreate
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesInput
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesInputWritesUnion
import blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesOutput
import blue.catbird.petrel.generated.applyWrites
import blue.catbird.petrel.network.ATProtoResponse
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PostingServiceThreadTest {

    private val atProtoClient = mockk<ATProtoClient>(relaxed = true)
    private val facetDetector = mockk<FacetDetector>(relaxed = true)
    private val sessionManager = mockk<SessionManager>(relaxed = true)
    private val json = Json { ignoreUnknownKeys = true }
    private val httpClient = mockk<OkHttpClient>(relaxed = true)
    private val context = mockk<Context>(relaxed = true)

    private lateinit var service: PostingService

    @Before
    fun setup() {
        mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoApplyWritesKt")
        every { sessionManager.getSession() } returns SessionData(
            did = "did:plc:alice123",
            handle = "alice.bsky.social",
            accessToken = "jwt",
            refreshToken = "rjwt",
            email = "alice@example.com",
        )
        coEvery { facetDetector.detectFacets(any()) } returns emptyList()
        service = PostingService(
            atProtoClient = atProtoClient,
            facetDetector = facetDetector,
            sessionManager = sessionManager,
            json = json,
            httpClient = httpClient,
            context = context,
        )
    }

    @Test
    fun `nobody threadgate writes empty allow array on root rkey`() = runTest {
        val writesSlot = slot<ComAtprotoRepoApplyWritesInput>()
        coEvery {
            atProtoClient.com.atproto.repo.applyWrites(capture(writesSlot))
        } returns ATProtoResponse(
            responseCode = 200,
            data = ComAtprotoRepoApplyWritesOutput(),
        )

        val request = ThreadPublishRequest(
            posts = listOf(
                DraftPost(text = "Root post"),
                DraftPost(text = "Second post"),
            ),
            threadgate = listOf(ThreadgateSetting.Nobody),
            quotesDisabled = false,
        )

        val result = service.publishThread(request)
        assertTrue(result.isSuccess)

        val writes = writesSlot.captured.writes
        val threadgateWrite = writes.filterIsInstance<ComAtprotoRepoApplyWritesInputWritesUnion.Create>()
            .find { it.value.collection.toString() == "app.bsky.feed.threadgate" }

        assertNotNull(threadgateWrite)
        val postWrites = writes.filterIsInstance<ComAtprotoRepoApplyWritesInputWritesUnion.Create>()
            .filter { it.value.collection.toString() == "app.bsky.feed.post" }
        assertEquals(2, postWrites.size)
        assertEquals(postWrites[0].value.rkey, threadgateWrite!!.value.rkey)
    }

    @Test
    fun `quotes disabled writes postgate for each post in thread`() = runTest {
        val writesSlot = slot<ComAtprotoRepoApplyWritesInput>()
        coEvery {
            atProtoClient.com.atproto.repo.applyWrites(capture(writesSlot))
        } returns ATProtoResponse(
            responseCode = 200,
            data = ComAtprotoRepoApplyWritesOutput(),
        )

        val request = ThreadPublishRequest(
            posts = listOf(
                DraftPost(text = "Post 1"),
                DraftPost(text = "Post 2"),
                DraftPost(text = "Post 3"),
            ),
            threadgate = listOf(ThreadgateSetting.Everybody),
            quotesDisabled = true,
        )

        val result = service.publishThread(request)
        assertTrue(result.isSuccess)

        val writes = writesSlot.captured.writes
        val postgateWrites = writes.filterIsInstance<ComAtprotoRepoApplyWritesInputWritesUnion.Create>()
            .filter { it.value.collection.toString() == "app.bsky.feed.postgate" }

        assertEquals(3, postgateWrites.size)
    }
}
