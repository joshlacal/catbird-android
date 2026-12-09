package blue.catbird.data.repository

import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedDefsPostViewEmbedUnion
import blue.catbird.petrel.generated.AppBskyFeedDefsViewerState
import blue.catbird.petrel.generated.AppBskyFeedGetPostsOutput
import blue.catbird.petrel.generated.AppBskyFeedGetPostsParameters
import blue.catbird.petrel.generated.ComAtprotoIdentityResolveHandleOutput
import blue.catbird.petrel.generated.ComAtprotoIdentityResolveHandleParameters
import blue.catbird.petrel.generated.getPosts
import blue.catbird.petrel.generated.resolveHandle
import blue.catbird.petrel.network.ATProtoResponse
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.mockkStatic
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LinkResolverTest {

    private val atProtoClient = mockk<ATProtoClient>(relaxed = true)
    private val httpClient = mockk<OkHttpClient>(relaxed = true)
    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var resolver: LinkResolver

    @Before
    fun setup() {
        mockkStatic("blue.catbird.petrel.generated.ComAtprotoIdentityResolveHandleKt")
        mockkStatic("blue.catbird.petrel.generated.AppBskyFeedGetPostsKt")
        resolver = LinkResolver(atProtoClient, httpClient, json)
    }

    @Test
    fun `resolves bsky post url to Record POST`() = runTest {
        coEvery {
            atProtoClient.com.atproto.identity.resolveHandle(any())
        } returns ATProtoResponse(
            responseCode = 200,
            data = ComAtprotoIdentityResolveHandleOutput(did = DID.parse("did:plc:alice123")),
        )

        val postView = AppBskyFeedDefsPostView(
            uri = ATProtocolURI("at://did:plc:alice123/app.bsky.feed.post/3abc123"),
            cid = CID("bafyreicid123"),
            author = AppBskyActorDefsProfileViewBasic(
                did = DID.parse("did:plc:alice123"),
                handle = Handle("alice.bsky.social"),
            ),
            record = kotlinx.serialization.json.buildJsonObject {},
            indexedAt = ATProtocolDate("2026-08-24T12:00:00Z"),
        )

        coEvery {
            atProtoClient.app.bsky.feed.getPosts(any())
        } returns ATProtoResponse(
            responseCode = 200,
            data = AppBskyFeedGetPostsOutput(posts = listOf(postView)),
        )

        val result = resolver.resolve("https://bsky.app/profile/alice.bsky.social/post/3abc123")
        assertTrue(result.isSuccess)
        val link = result.getOrThrow() as ResolvedLink.Record
        assertEquals("at://did:plc:alice123/app.bsky.feed.post/3abc123", link.uri)
        assertEquals("bafyreicid123", link.cid)
        assertEquals(ResolvedLink.Record.Kind.POST, link.kind)
    }

    @Test
    fun `embedding disabled throws EmbeddingDisabledException`() = runTest {
        coEvery {
            atProtoClient.com.atproto.identity.resolveHandle(any())
        } returns ATProtoResponse(
            responseCode = 200,
            data = ComAtprotoIdentityResolveHandleOutput(did = DID.parse("did:plc:bob123")),
        )

        val postView = AppBskyFeedDefsPostView(
            uri = ATProtocolURI("at://did:plc:bob123/app.bsky.feed.post/3def456"),
            cid = CID("bafyreicid456"),
            author = AppBskyActorDefsProfileViewBasic(
                did = DID.parse("did:plc:bob123"),
                handle = Handle("bob.bsky.social"),
            ),
            record = kotlinx.serialization.json.buildJsonObject {},
            indexedAt = ATProtocolDate("2026-08-24T12:00:00Z"),
            viewer = AppBskyFeedDefsViewerState(embeddingDisabled = true),
        )

        coEvery {
            atProtoClient.app.bsky.feed.getPosts(any())
        } returns ATProtoResponse(
            responseCode = 200,
            data = AppBskyFeedGetPostsOutput(posts = listOf(postView)),
        )

        val result = resolver.resolve("https://bsky.app/profile/bob.bsky.social/post/3def456")
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is LinkResolver.EmbeddingDisabledException)
    }

    @Test
    fun `resolves external url via cardyb`() = runTest {
        val cardybJson = """
            {
                "url": "https://example.com/article",
                "title": "Example Title",
                "description": "Example Description",
                "image": "https://example.com/thumb.jpg"
            }
        """.trimIndent()

        val mockCall = mockk<Call>()
        val response = Response.Builder()
            .request(Request.Builder().url("https://cardyb.bsky.app/v1/extract?url=https%3A%2F%2Fexample.com").build())
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(cardybJson.toResponseBody("application/json".toMediaType()))
            .build()

        coEvery { httpClient.newCall(any()) } returns mockCall
        coEvery { mockCall.execute() } returns response

        val result = resolver.resolve("https://example.com/article")
        assertTrue(result.isSuccess)
        val link = result.getOrThrow() as ResolvedLink.External
        assertEquals("https://example.com/article", link.uri)
        assertEquals("Example Title", link.title)
        assertEquals("Example Description", link.description)
        assertEquals("https://example.com/thumb.jpg", link.thumbUrl)
    }

    @Test
    fun `resolves at protocol post uri with author and text metadata`() = runTest {
        val atUri = "at://did:plc:alice123/app.bsky.feed.post/3atpost1"
        val postView = AppBskyFeedDefsPostView(
            uri = ATProtocolURI(atUri),
            cid = CID("bafyreiatcid1"),
            author = AppBskyActorDefsProfileViewBasic(
                did = DID.parse("did:plc:alice123"),
                handle = Handle("alice.bsky.social"),
                displayName = "Alice",
            ),
            record = kotlinx.serialization.json.buildJsonObject {
                put("text", kotlinx.serialization.json.JsonPrimitive("Hello from AT URI"))
            },
            indexedAt = ATProtocolDate("2026-12-09T00:00:00Z"),
        )

        coEvery {
            atProtoClient.app.bsky.feed.getPosts(any())
        } returns ATProtoResponse(
            responseCode = 200,
            data = AppBskyFeedGetPostsOutput(posts = listOf(postView)),
        )

        val result = resolver.resolve(atUri)
        assertTrue(result.isSuccess)
        val link = result.getOrThrow() as ResolvedLink.Record
        assertEquals(atUri, link.uri)
        assertEquals("bafyreiatcid1", link.cid)
        assertEquals(ResolvedLink.Record.Kind.POST, link.kind)
        assertEquals("alice.bsky.social", link.authorHandle)
        assertEquals("Alice", link.authorDisplayName)
        assertEquals("Hello from AT URI", link.text)
    }
}
