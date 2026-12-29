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
        host: String? = "bsky.app",
        pathSegments: List<String> = emptyList(),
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

    @Test
    fun `compose and verify-email deep links parse across catbird, https, and custom schemes`() {
        val composeCases =
            listOf(
                mockUri(scheme = "blue.catbird", host = "composer") to Routes.composer(),
                mockUri(scheme = "blue.catbird", host = "composer", queryParams = mapOf("text" to "hello world")) to
                    Routes.composer(initialText = "hello world"),
                mockUri(scheme = "blue.catbird", host = "composer", queryParams = mapOf("initialText" to "draft")) to
                    Routes.composer(initialText = "draft"),
                mockUri(pathSegments = listOf("intent", "compose"), queryParams = mapOf("text" to "from web")) to
                    Routes.composer(initialText = "from web"),
                mockUri(
                    scheme = "bluesky",
                    host = "intent",
                    pathSegments = listOf("compose"),
                    queryParams = mapOf("text" to "from bluesky"),
                ) to Routes.composer(initialText = "from bluesky"),
                mockUri(
                    scheme = "bsky",
                    host = "intent",
                    pathSegments = listOf("compose"),
                    queryParams = mapOf("initialText" to "from bsky"),
                ) to Routes.composer(initialText = "from bsky"),
                mockUri(
                    scheme = "bluesky",
                    host = "Intent",
                    pathSegments = listOf("compose"),
                    queryParams = mapOf("text" to "mixed"),
                ) to Routes.composer(initialText = "mixed"),
                mockUri(
                    scheme = "bluesky",
                    host = "",
                    pathSegments = listOf("intent", "compose"),
                    queryParams = mapOf("text" to "triple"),
                ) to Routes.composer(initialText = "triple"),
                mockUri(
                    scheme = "bluesky",
                    host = null,
                    pathSegments = listOf("intent", "compose"),
                    queryParams = mapOf("text" to "triple-null"),
                ) to Routes.composer(initialText = "triple-null"),
                mockUri(scheme = "bluesky", host = "intent", pathSegments = listOf("verify-email")) to
                    Routes.SETTINGS_ACCOUNT,
            )
        for ((uri, expectedRoute) in composeCases) {
            assertEquals(expectedRoute, DeepLinkHandler.parseUri(uri).route)
        }
    }

    @Test
    fun `custom scheme multi-segment and catbird scheme deep links route consistently`() {
        val routeCases =
            listOf(
                mockUri(
                    scheme = "bluesky",
                    host = "profile",
                    pathSegments = listOf("Alice.Bsky.Social", "post", "3kAbC"),
                ) to Routes.thread("at://Alice.Bsky.Social/app.bsky.feed.post/3kAbC"),
                mockUri(scheme = "bsky", host = "messages", pathSegments = listOf("Convo123")) to
                    Routes.bskyConversation("Convo123"),
                mockUri(scheme = "bluesky", host = "notifications", pathSegments = listOf("activity")) to
                    Routes.NOTIFICATIONS_ACTIVITY,
                mockUri(scheme = "bluesky", host = "feeds") to Routes.FEED_DISCOVERY,
                mockUri(scheme = "blue.catbird", host = "conversation", pathSegments = listOf("mls-123")) to
                    Routes.conversationDetail("mls-123"),
                mockUri(scheme = "blue.catbird", host = "bsky_conversation", pathSegments = listOf("bsky-456")) to
                    Routes.bskyConversation("bsky-456"),
                mockUri(scheme = "blue.catbird", host = "profile", pathSegments = listOf("did:plc:alice123")) to
                    Routes.profile("did:plc:alice123"),
                mockUri(scheme = "blue.catbird", host = "unknown") to null,
                mockUri(scheme = "bluesky", host = "") to null,
            )
        for ((uri, expectedRoute) in routeCases) {
            assertEquals(expectedRoute, DeepLinkHandler.parseUri(uri).route)
        }
    }
}
