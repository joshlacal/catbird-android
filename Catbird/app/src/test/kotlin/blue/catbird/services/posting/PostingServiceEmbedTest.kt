package blue.catbird.services.posting

import android.content.Context
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ResolvedLink
import blue.catbird.domain.model.AspectRatio
import blue.catbird.domain.model.DraftPost
import blue.catbird.domain.model.PostImage
import blue.catbird.domain.model.PostVideo
import blue.catbird.domain.model.QuoteRef
import blue.catbird.feature.composer.state.ComposerGif
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.Blob
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.generated.AppBskyEmbedDefsAspectRatio
import blue.catbird.petrel.generated.AppBskyFeedPostEmbedUnion
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PostingServiceEmbedTest {

    private val atProtoClient = mockk<ATProtoClient>(relaxed = true)
    private val facetDetector = mockk<FacetDetector>(relaxed = true)
    private val sessionManager = mockk<SessionManager>(relaxed = true)
    private val json = Json { ignoreUnknownKeys = true }
    private val httpClient = mockk<OkHttpClient>(relaxed = true)
    private val context = mockk<Context>(relaxed = true)

    private lateinit var service: PostingService

    @Before
    fun setup() {
        service = PostingService(
            atProtoClient = atProtoClient,
            facetDetector = facetDetector,
            sessionManager = sessionManager,
            json = json,
            httpClient = httpClient,
            context = context,
        )
    }

    private fun fakeBlob(cid: String) = Blob(
        cid = cid,
        mimeType = "image/jpeg",
        size = 1024,
    )

    @Test
    fun `gif embed carries dims and alt convention`() = runTest {
        val gif = ComposerGif(
            url = "https://media.tenor.com/x/y.gif",
            width = 498,
            height = 280,
            title = "dancing cat",
            previewUrl = "https://media.tenor.com/x/p.png",
            alt = "a cat dancing"
        )
        val embed = service.buildGifEmbed(gif)
        assertTrue(embed.external.uri.toString().contains("hh=280") && embed.external.uri.toString().contains("ww=498"))
        assertEquals("ALT: a cat dancing", embed.external.description)
        assertEquals("dancing cat", embed.external.title)
    }

    @Test
    fun `gif without alt uses title for description`() = runTest {
        val gif = ComposerGif(
            url = "https://media.tenor.com/x/y.gif",
            width = 300,
            height = 200,
            title = "celebration",
            previewUrl = "https://media.tenor.com/x/p.png",
            alt = ""
        )
        val embed = service.buildGifEmbed(gif)
        assertEquals("celebration", embed.external.description)
    }

    @Test
    fun `external link embed produces external with title description and thumb`() = runTest {
        val link = ResolvedLink.External(
            uri = "https://example.com/post",
            title = "Test Title",
            description = "Test Desc",
            thumbUrl = "https://example.com/thumb.jpg",
        )
        val thumbBlob = fakeBlob("bafythumb")
        val embed = service.buildExternalEmbed(link, thumbBlob)
        assertEquals("https://example.com/post", embed.external.uri.toString())
        assertEquals("Test Title", embed.external.title)
        assertEquals("Test Desc", embed.external.description)
        assertEquals("bafythumb", embed.external.thumb?.cid?.toString())
    }

    @Test
    fun `under 5 images produces Images embed`() = runTest {
        val images = listOf(
            PostImage(uri = android.net.Uri.parse("file://1.jpg"), altText = "one", aspectRatio = AspectRatio(100, 100)),
            PostImage(uri = android.net.Uri.parse("file://2.jpg"), altText = "two", aspectRatio = AspectRatio(200, 200)),
        )
        val draft = DraftPost(images = images)
        val blobs = listOf(fakeBlob("b1"), fakeBlob("b2"))

        val embed = service.buildEmbed(draft, imageBlobs = blobs)
        assertTrue(embed is AppBskyFeedPostEmbedUnion.Images)
        val imagesEmbed = (embed as AppBskyFeedPostEmbedUnion.Images).value
        assertEquals(2, imagesEmbed.images.size)
        assertEquals("one", imagesEmbed.images[0].alt)
    }

    @Test
    fun `5 to 10 images produces Gallery embed`() = runTest {
        val images = (1..6).map {
            PostImage(uri = android.net.Uri.parse("file://$it.jpg"), altText = "img $it", aspectRatio = AspectRatio(100, 100))
        }
        val draft = DraftPost(images = images)
        val blobs = (1..6).map { fakeBlob("b$it") }

        val embed = service.buildEmbed(draft, imageBlobs = blobs)
        assertTrue(embed is AppBskyFeedPostEmbedUnion.Gallery)
        val galleryEmbed = (embed as AppBskyFeedPostEmbedUnion.Gallery).value
        assertEquals(6, galleryEmbed.items.size)
    }

    @Test
    fun `quote plus images produces RecordWithMedia`() = runTest {
        val images = listOf(PostImage(uri = android.net.Uri.parse("file://1.jpg"), altText = "one"))
        val draft = DraftPost(
            images = images,
            quoteTo = QuoteRef(uri = "at://did:plc:x/app.bsky.feed.post/123", cid = "bafyquote123"),
        )
        val blobs = listOf(fakeBlob("b1"))

        val embed = service.buildEmbed(draft, imageBlobs = blobs)
        assertTrue(embed is AppBskyFeedPostEmbedUnion.RecordWithMedia)
        val rwm = (embed as AppBskyFeedPostEmbedUnion.RecordWithMedia).value
        assertEquals("at://did:plc:x/app.bsky.feed.post/123", rwm.record.record.uri.toString())
    }

    @Test
    fun `video with isGif produces presentation gif`() = runTest {
        val video = PostVideo(
            uri = android.net.Uri.parse("file://anim.gif"),
            durationMs = 2000L,
            width = 400,
            height = 300,
            mimeType = "image/gif",
        )
        val blob = fakeBlob("bafyvid")
        val videoEmbed = service.buildVideoEmbed(video, blob)
        assertEquals("gif", videoEmbed.presentation)
        assertEquals(400L, videoEmbed.aspectRatio?.width)
        assertEquals(300L, videoEmbed.aspectRatio?.height)
    }
}
