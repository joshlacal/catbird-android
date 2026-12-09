package blue.catbird.navigation

import android.net.Uri
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test

class DeepLinkHandlerTest {

    @Before
    fun setup() {
        mockkStatic(Uri::class)
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    private fun mockUri(
        scheme: String = "https",
        host: String = "bsky.app",
        pathSegments: List<String>,
        queryParams: Map<String, String?> = emptyMap(),
    ): Uri {
        val uri = mockk<Uri>(relaxed = true)
        every { uri.scheme } returns scheme
        every { uri.host } returns host
        every { uri.pathSegments } returns pathSegments
        every { uri.getQueryParameter(any()) } answers {
            val key = firstArg<String>()
            queryParams[key]
        }
        return uri
    }

    @Test
    fun `hashtag deep link preserves tag and author`() {
        val uri = mockUri(
            pathSegments = listOf("hashtag", "kotlin"),
            queryParams = mapOf("author" to "alice.test"),
        )
        val result = DeepLinkHandler.parseUri(uri)
        assertEquals("hashtag/kotlin?author=alice.test", result.route)
    }

    @Test
    fun `topic deep link preserves topic`() {
        val uri = mockUri(
            pathSegments = listOf("topic", "art"),
        )
        val result = DeepLinkHandler.parseUri(uri)
        assertEquals("topic/art", result.route)
    }

    @Test
    fun `search deep link preserves query and tab`() {
        val uri = mockUri(
            pathSegments = listOf("search"),
            queryParams = mapOf("q" to "cats", "tab" to "latest"),
        )
        val result = DeepLinkHandler.parseUri(uri)
        assertEquals("search?q=cats&tab=latest", result.route)
    }

    @Test
    fun `starter pack deep link builds at protocol uri`() {
        val uri = mockUri(
            pathSegments = listOf("starter-pack", "alice.bsky.social", "3l123"),
        )
        val result = DeepLinkHandler.parseUri(uri)
        assertNotNull(result.route)
        assertEquals(Routes.starterPack("at://alice.bsky.social/app.bsky.graph.starterpack/3l123"), result.route)
    }

    @Test
    fun `starter pack two-segment short link parses to starterPackShort route`() {
        val uri = mockUri(
            pathSegments = listOf("starter-pack-short", "AbCdEf123"),
        )
        val result = DeepLinkHandler.parseUri(uri)
        assertEquals(Routes.starterPackShort("AbCdEf123"), result.route)
    }

    @Test
    fun `start short alias starter pack link builds at protocol uri`() {
        val uri = mockUri(
            pathSegments = listOf("start", "alice.bsky.social", "3l456"),
        )
        val result = DeepLinkHandler.parseUri(uri)
        assertEquals(Routes.starterPack("at://alice.bsky.social/app.bsky.graph.starterpack/3l456"), result.route)
    }
}
