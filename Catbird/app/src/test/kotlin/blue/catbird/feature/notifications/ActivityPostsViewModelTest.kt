package blue.catbird.feature.notifications

import blue.catbird.util.recordFixtureCid
import androidx.lifecycle.SavedStateHandle
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.network.ATProtoResponse
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedGetPostsOutput
import blue.catbird.petrel.generated.AppBskyFeedGetPostsParameters
import blue.catbird.petrel.generated.getPosts
import blue.catbird.services.interactions.PostInteractionService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import java.net.URLEncoder

import io.mockk.mockkStatic
import io.mockk.unmockkAll

@OptIn(ExperimentalCoroutinesApi::class)
class ActivityPostsViewModelTest {

    private val client = mockk<ATProtoClient>(relaxed = true)
    private val postInteractionService = mockk<PostInteractionService>(relaxed = true)
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        mockkStatic("blue.catbird.petrel.generated.AppBskyFeedGetPostsKt")
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        unmockkAll()
    }

    private fun samplePost(uri: String): AppBskyFeedDefsPostView =
        AppBskyFeedDefsPostView(
            uri = ATProtocolURI(uri),
            cid = CID(recordFixtureCid("post")),
            author = AppBskyActorDefsProfileViewBasic(
                did = DID.parse("did:plc:author"),
                handle = Handle("author.bsky.social"),
                displayName = "Author",
                avatar = null,
                viewer = null,
                labels = null,
                createdAt = null,
            ),
            record = JsonObject(mapOf("text" to JsonPrimitive("Hello from $uri"))),
            embed = null,
            replyCount = 0,
            repostCount = 0,
            likeCount = 0,
            quoteCount = 0,
            indexedAt = ATProtocolDate("2026-08-24T12:00:00Z"),
            viewer = null,
            labels = null,
            threadgate = null,
        )

    @Test
    fun `loads posts in order preserving input`() = runTest {
        val uris = listOf("at://did:plc:a/app.bsky.feed.post/1", "at://did:plc:b/app.bsky.feed.post/2")
        val encoded = URLEncoder.encode(uris.joinToString(","), "UTF-8")
        val handle = SavedStateHandle(mapOf("posts" to encoded))

        coEvery {
            client.app.bsky.feed.getPosts(any())
        } returns ATProtoResponse(
            responseCode = 200,
            data = AppBskyFeedGetPostsOutput(
                posts = listOf(samplePost(uris[1]), samplePost(uris[0]))
            )
        )

        val vm = ActivityPostsViewModel(handle, client, postInteractionService)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertFalse(state.isLoading)
        assertEquals(2, state.posts.size)
        assertEquals(uris[0], state.posts[0].uri)
        assertEquals(uris[1], state.posts[1].uri)
    }

    @Test
    fun `chunks by 25 when more than 25 uris`() = runTest {
        val uris = (1..30).map { "at://did:plc:a/app.bsky.feed.post/$it" }
        val encoded = URLEncoder.encode(uris.joinToString(","), "UTF-8")
        val handle = SavedStateHandle(mapOf("posts" to encoded))

        val capturedParams = mutableListOf<AppBskyFeedGetPostsParameters>()
        coEvery {
            client.app.bsky.feed.getPosts(capture(capturedParams))
        } answers {
            val params = capturedParams.last()
            ATProtoResponse(
                responseCode = 200,
                data = AppBskyFeedGetPostsOutput(
                    posts = params.uris.map { samplePost(it.value) }
                )
            )
        }

        val vm = ActivityPostsViewModel(handle, client, postInteractionService)
        advanceUntilIdle()

        assertEquals(2, capturedParams.size)
        assertEquals(25, capturedParams[0].uris.size)
        assertEquals(5, capturedParams[1].uris.size)
        assertEquals(30, vm.uiState.value.posts.size)
    }
}
