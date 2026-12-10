package blue.catbird.data.repository

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.local.db.AppDatabase
import blue.catbird.data.local.entities.toEntity
import blue.catbird.domain.model.*
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.*
import blue.catbird.petrel.generated.getTimeline
import io.mockk.mockk
import io.mockk.mockkStatic
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Tests for domain-model construction helpers and utility functions
 * used by the Feed system, as well as Room local caching and SWR cold-start flow.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class FeedRepositoryTest {
    @Before
    fun setUp() {
        mockkStatic("blue.catbird.petrel.generated.AppBskyFeedGetTimelineKt")
    }

    // ── Domain model construction ──────────────────────────────────────

    @Test
    fun `FeedPost domain model holds all fields`() {
        val author =
            FeedAuthor(
                did = "did:plc:abc123",
                handle = "alice.bsky.social",
                displayName = "Alice",
                avatarUrl = "https://cdn.example.com/avatar.jpg",
            )
        val post =
            FeedPost(
                uri = "at://did:plc:abc123/app.bsky.feed.post/tid1",
                cid = "bafyreig...",
                author = author,
                text = "Hello world!",
                indexedAt = "2024-06-15T12:00:00.000Z",
                replyCount = 3,
                repostCount = 5,
                likeCount = 10,
                quoteCount = 1,
                isLiked = true,
                isReposted = false,
                isBookmarked = false,
                likeUri = "at://did:plc:abc123/app.bsky.feed.like/tid2",
                repostUri = null,
                embed = null,
                labels =
                    listOf(
                        LabelValue(
                            "nudity",
                            src = "did:plc:author",
                            uri = "at://did:plc:abc123/app.bsky.feed.post/tid1",
                            cts = "2024-06-15T12:00:00.000Z",
                        ),
                    ),
                reason = null,
                reply = null,
            )

        assertEquals("Hello world!", post.text)
        assertEquals(10, post.likeCount)
        assertTrue(post.isLiked)
        assertEquals(listOf("nudity"), post.labels.map { it.value })
    }

    @Test
    fun `FeedEmbed Images holds image list`() {
        val images =
            listOf(
                FeedImage("thumb1", "full1", "alt1", 16 to 9),
                FeedImage("thumb2", "full2", "alt2", null),
            )
        val embed = FeedEmbed.Images(images)
        assertEquals(2, embed.images.size)
        assertEquals(16 to 9, embed.images[0].aspectRatio)
        assertNull(embed.images[1].aspectRatio)
    }

    @Test
    fun `FeedEmbed External holds link fields`() {
        val link =
            ExternalLink(
                uri = "https://example.com/article",
                title = "Article",
                description = "A great article",
                thumb = "https://example.com/thumb.jpg",
            )
        val embed = FeedEmbed.External(link)
        assertEquals("https://example.com/article", embed.link.uri)
        assertEquals("Article", embed.link.title)
    }

    @Test
    fun `FeedEmbed Video holds playlist thumbnail and alt`() {
        val embed =
            FeedEmbed.Video(
                thumbnail = "https://cdn.example.com/thumb.jpg",
                playlist = "https://cdn.example.com/playlist.m3u8",
                alt = "A short clip",
            )
        assertEquals("https://cdn.example.com/playlist.m3u8", embed.playlist)
        assertEquals("https://cdn.example.com/thumb.jpg", embed.thumbnail)
        assertEquals("A short clip", embed.alt)
    }

    @Test
    fun `FeedEmbed RecordWithMedia carries quote post and media`() {
        val quote =
            QuotePost(
                uri = "at://did:plc:abc/app.bsky.feed.post/tid",
                cid = "bafy...",
                author = FeedAuthor("did:plc:abc", "quoted.bsky.social", "Quoted", null),
                text = "Quoted body",
                indexedAt = "2024-06-15T12:00:00.000Z",
                embed = null,
            )
        val media: FeedEmbed = FeedEmbed.Images(listOf(FeedImage("t", "f", "alt", 1 to 1)))
        val embed = FeedEmbed.RecordWithMedia(post = quote, media = media)
        assertEquals("Quoted body", embed.post.text)
        val embedMedia = embed.media
        assertTrue(embedMedia is FeedEmbed.Images)
        assertEquals(1, (embedMedia as FeedEmbed.Images).images.size)
    }

    @Test
    fun `FeedEmbed Record carries quoted post`() {
        val quote =
            QuotePost(
                uri = "at://did:plc:abc/app.bsky.feed.post/tid",
                cid = "bafyquote",
                author = FeedAuthor("did:plc:abc", "quoted.bsky.social", "Quoted", "https://cdn/av.jpg"),
                text = "Quoted body",
                indexedAt = "2024-06-15T12:00:00.000Z",
                embed = FeedEmbed.Images(listOf(FeedImage("t", "f", "alt", 1 to 1))),
            )
        val embed = FeedEmbed.Record(post = quote)
        assertEquals("Quoted body", embed.post.text)
        assertEquals("quoted.bsky.social", embed.post.author.handle)
        assertEquals(1, (embed.post.embed as FeedEmbed.Images).images.size)
        assertTrue(!embed.post.isNotFound && !embed.post.isBlocked && !embed.post.isDetached)
    }

    @Test
    fun `QuotePost can be marked as not found`() {
        val post =
            QuotePost(
                uri = "at://x",
                cid = "",
                author = FeedAuthor("", "", null, null),
                text = "",
                indexedAt = "",
                embed = null,
                isNotFound = true,
            )
        assertTrue(post.isNotFound)
    }

    @Test
    fun `QuotePost can be marked as blocked`() {
        val post =
            QuotePost(
                uri = "at://blocked",
                cid = "",
                author = FeedAuthor("", "", null, null),
                text = "",
                indexedAt = "",
                embed = null,
                isBlocked = true,
            )
        assertTrue(post.isBlocked)
        assertTrue(!post.isNotFound && !post.isDetached)
    }

    @Test
    fun `QuotePost can be marked as detached`() {
        val post =
            QuotePost(
                uri = "at://detached",
                cid = "",
                author = FeedAuthor("", "", null, null),
                text = "",
                indexedAt = "",
                embed = null,
                isDetached = true,
            )
        assertTrue(post.isDetached)
        assertTrue(!post.isNotFound && !post.isBlocked)
    }

    @Test
    fun `FeedReason Repost carries author`() {
        val by = FeedAuthor("did:plc:bob", "bob.bsky.social", "Bob", null)
        val reason = FeedReason.Repost(by = by, indexedAt = "2024-06-15T12:00:00Z")
        assertTrue(reason is FeedReason.Repost)
        assertEquals("Bob", (reason as FeedReason.Repost).by.displayName)
    }

    @Test
    fun `FeedReplyRef holds parent and root`() {
        val parent = FeedAuthor("did:plc:p", "parent.bsky.social", "Parent", null)
        val root = FeedAuthor("did:plc:r", "root.bsky.social", "Root", null)
        val ref = FeedReplyRef(parentAuthor = parent, rootAuthor = root)
        assertEquals("Parent", ref.parentAuthor?.displayName)
        assertEquals("Root", ref.rootAuthor?.displayName)
    }

    // ── Relative time formatting ────────────────────────────────────────
    // The public helper blue.catbird.ui.feed.components.formatRelativeTime was
    // moved to _trash/ui_old in the Apr 2026 M3 Expressive rebuild. The rebuilt
    // equivalent is a private fun in ui/components/PostCard.kt (same semantics:
    // blank -> "", unparseable -> input) and is not reachable from unit tests.

    @Ignore("formatRelativeTime is no longer a public API; rebuilt equivalent is private in PostCard.kt — 2026-06-09, N12")
    @Test
    fun `formatRelativeTime handles invalid input gracefully`() {
        // Original assertion (pre-rebuild public helper):
        // assertEquals("garbage", formatRelativeTime("garbage"))
    }

    @Ignore("formatRelativeTime is no longer a public API; rebuilt equivalent is private in PostCard.kt — 2026-06-09, N12")
    @Test
    fun `formatRelativeTime handles empty string`() {
        // Original assertion (pre-rebuild public helper):
        // assertEquals("", formatRelativeTime(""))
    }

    // ── FeedState sealed class ──────────────────────────────────────────

    @Test
    fun `FeedState Success provides cursor and hasMore`() {
        val state = FeedState.Success(posts = emptyList(), cursor = "abc", hasMore = true)
        assertEquals("abc", state.cursor)
        assertTrue(state.hasMore)
    }

    @Test
    fun `FeedState Error provides message`() {
        val state = FeedState.Error("timeout")
        assertEquals("timeout", state.message)
    }

    // ── Thread slice kind detection (QA-3) ──────────────────────────────

    @Test
    fun `determineSliceKind returns SINGLE with no parent`() {
        assertEquals(
            ThreadSliceKind.SINGLE,
            determineSliceKind(
                isRepostOrPin = false,
                parentUri = null,
                rootUri = null,
                parentReplyParentUri = null,
            ),
        )
    }

    @Test
    fun `determineSliceKind returns SINGLE for reposts even with reply context`() {
        // Reposts keep their reason header instead of stacking a thread slice.
        assertEquals(
            ThreadSliceKind.SINGLE,
            determineSliceKind(
                isRepostOrPin = true,
                parentUri = "at://did/app.bsky.feed.post/parent",
                rootUri = "at://did/app.bsky.feed.post/root",
                parentReplyParentUri = "at://did/app.bsky.feed.post/root",
            ),
        )
    }

    @Test
    fun `determineSliceKind returns PARENT_REPLY when root equals parent`() {
        val uri = "at://did/app.bsky.feed.post/parent"
        assertEquals(
            ThreadSliceKind.PARENT_REPLY,
            determineSliceKind(
                isRepostOrPin = false,
                parentUri = uri,
                rootUri = uri,
                parentReplyParentUri = null,
            ),
        )
    }

    @Test
    fun `determineSliceKind returns PARENT_REPLY when root missing`() {
        assertEquals(
            ThreadSliceKind.PARENT_REPLY,
            determineSliceKind(
                isRepostOrPin = false,
                parentUri = "at://did/app.bsky.feed.post/parent",
                rootUri = null,
                parentReplyParentUri = null,
            ),
        )
    }

    @Test
    fun `determineSliceKind returns ROOT_PARENT_REPLY when parent replies directly to root`() {
        val root = "at://did/app.bsky.feed.post/root"
        assertEquals(
            ThreadSliceKind.ROOT_PARENT_REPLY,
            determineSliceKind(
                isRepostOrPin = false,
                parentUri = "at://did/app.bsky.feed.post/parent",
                rootUri = root,
                parentReplyParentUri = root, // parent's parent IS the root → contiguous
            ),
        )
    }

    @Test
    fun `determineSliceKind treats unknown parent-parent as contiguous`() {
        assertEquals(
            ThreadSliceKind.ROOT_PARENT_REPLY,
            determineSliceKind(
                isRepostOrPin = false,
                parentUri = "at://did/app.bsky.feed.post/parent",
                rootUri = "at://did/app.bsky.feed.post/root",
                parentReplyParentUri = null, // unknown → assume no gap (matches iOS)
            ),
        )
    }

    @Test
    fun `determineSliceKind returns TRUNCATED when parent-parent is not the root`() {
        assertEquals(
            ThreadSliceKind.ROOT_TRUNCATED_PARENT_REPLY,
            determineSliceKind(
                isRepostOrPin = false,
                parentUri = "at://did/app.bsky.feed.post/parent",
                rootUri = "at://did/app.bsky.feed.post/root",
                parentReplyParentUri = "at://did/app.bsky.feed.post/middle", // gap → truncated
            ),
        )
    }

    // ── Page-level thread-slice dedupe (QA-3) ──────────────────────────

    private fun feedPost(
        uri: String,
        sliceKind: ThreadSliceKind = ThreadSliceKind.SINGLE,
        parentUri: String? = null,
        rootUri: String? = null,
    ): FeedPost {
        val author = FeedAuthor("did:plc:a", "a.bsky.social", "A", null)

        fun ctx(u: String) = ThreadContextPost(u, "cid", author, "text", "2024-01-01T00:00:00Z")
        return FeedPost(
            uri = uri,
            cid = "cid",
            author = author,
            text = "leaf",
            indexedAt = "2024-01-01T00:00:00Z",
            replyCount = 0,
            repostCount = 0,
            likeCount = 0,
            quoteCount = 0,
            isLiked = false,
            isReposted = false,
            isBookmarked = false,
            likeUri = null,
            repostUri = null,
            embed = null,
            labels = emptyList(),
            reason = null,
            reply = null,
            parentPost = parentUri?.let { ctx(it) },
            rootPost = rootUri?.let { ctx(it) },
            sliceKind = sliceKind,
        )
    }

    @Test
    fun `dedupeThreadSlices drops standalone row shown as parent context elsewhere`() {
        val parentUri = "at://did/app.bsky.feed.post/parent"
        val leafUri = "at://did/app.bsky.feed.post/leaf"
        val posts =
            listOf(
                feedPost(parentUri), // standalone parent row
                feedPost(leafUri, ThreadSliceKind.PARENT_REPLY, parentUri = parentUri),
            )
        val result = dedupeThreadSlices(posts)
        assertEquals(1, result.size)
        assertEquals(leafUri, result[0].uri)
    }

    @Test
    fun `dedupeThreadSlices drops standalone root and parent rows for a truncated slice`() {
        val rootUri = "at://did/app.bsky.feed.post/root"
        val parentUri = "at://did/app.bsky.feed.post/parent"
        val leafUri = "at://did/app.bsky.feed.post/leaf"
        val posts =
            listOf(
                feedPost(rootUri),
                feedPost(parentUri),
                feedPost(leafUri, ThreadSliceKind.ROOT_TRUNCATED_PARENT_REPLY, parentUri = parentUri, rootUri = rootUri),
            )
        val result = dedupeThreadSlices(posts)
        assertEquals(listOf(leafUri), result.map { it.uri })
    }

    @Test
    fun `dedupeThreadSlices keeps unrelated posts and preserves order`() {
        val posts =
            listOf(
                feedPost("at://a"),
                feedPost("at://b"),
                feedPost("at://c"),
            )
        val result = dedupeThreadSlices(posts)
        assertEquals(listOf("at://a", "at://b", "at://c"), result.map { it.uri })
    }

    // ── SWR Caching & Cold-Start Tests ─────────────────────────────────

    @Test
    fun `getTimeline emits cached posts immediately on cold start`() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val db = AppDatabase.buildInMemoryDatabase(context)
            val cachedPostDao = db.cachedPostDao()
            val feedCursorDao = db.feedCursorDao()

            val dummyPosts =
                (0 until 5).map { i ->
                    feedPost("at://cached/$i").toEntity(feedKey = "timeline", ownerDid = "anonymous", position = i)
                }
            cachedPostDao.insertPosts(dummyPosts)

            val client = mockk<ATProtoClient>(relaxed = true)
            io.mockk.every { client.getDid() } returns null
            val feedSourceFactory = mockk<blue.catbird.data.feed.FeedSourceFactory>()
            val mockSource = mockk<blue.catbird.data.feed.FeedSource>()
            io.mockk.every { feedSourceFactory.create(any(), any()) } returns mockSource
            io.mockk.coEvery { mockSource.fetch(any(), any()) } returns
                blue.catbird.data.feed
                    .FeedFetchResult(emptyList(), cursor = null)

            val repo =
                FeedRepositoryImpl(
                    atProtoClient = client,
                    cachedPostDao = cachedPostDao,
                    feedCursorDao = feedCursorDao,
                    preferencesRepository = io.mockk.mockk(relaxed = true),
                    feedSourceFactory = feedSourceFactory,
                )

            val emissions = repo.getTimeline().toList()
            // First emission from cache, second emission from network
            assertTrue("Expected FeedState.Success from cache", emissions.first() is FeedState.Success)
            val success = emissions.first() as FeedState.Success
            assertEquals(5, success.posts.size)
            assertEquals("at://cached/0", success.posts[0].uri)

            db.close()
        }

    @Test
    fun `getTimeline emits FeedState Loading when cache is empty on cold start`() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val db = AppDatabase.buildInMemoryDatabase(context)
            val cachedPostDao = db.cachedPostDao()
            val feedCursorDao = db.feedCursorDao()

            val client = mockk<ATProtoClient>(relaxed = true)
            io.mockk.every { client.getDid() } returns null
            val feedSourceFactory = mockk<blue.catbird.data.feed.FeedSourceFactory>()
            val mockSource = mockk<blue.catbird.data.feed.FeedSource>()
            io.mockk.every { feedSourceFactory.create(any(), any()) } returns mockSource
            io.mockk.coEvery { mockSource.fetch(any(), any()) } returns
                blue.catbird.data.feed
                    .FeedFetchResult(emptyList(), cursor = null)

            val repo =
                FeedRepositoryImpl(
                    atProtoClient = client,
                    cachedPostDao = cachedPostDao,
                    feedCursorDao = feedCursorDao,
                    preferencesRepository = io.mockk.mockk(relaxed = true),
                    feedSourceFactory = feedSourceFactory,
                )

            val emissions = repo.getTimeline().toList()
            assertEquals(2, emissions.size)
            assertTrue("Expected FeedState.Loading on empty cache", emissions[0] is FeedState.Loading)
            assertTrue("Expected FeedState.Success after network", emissions[1] is FeedState.Success)

            db.close()
        }

    @Test
    fun `getTimeline falls back to cached posts when network fails without blowing away UI`() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val db = AppDatabase.buildInMemoryDatabase(context)
            val cachedPostDao = db.cachedPostDao()
            val feedCursorDao = db.feedCursorDao()

            val dummyPosts =
                (0 until 3).map { i ->
                    feedPost("at://offline/$i").toEntity(feedKey = "timeline", ownerDid = "anonymous", position = i)
                }
            cachedPostDao.insertPosts(dummyPosts)

            val client = mockk<ATProtoClient>(relaxed = true)
            io.mockk.every { client.getDid() } returns null
            val feedSourceFactory = mockk<blue.catbird.data.feed.FeedSourceFactory>()
            val mockSource = mockk<blue.catbird.data.feed.FeedSource>()
            io.mockk.every { feedSourceFactory.create(any(), any()) } returns mockSource
            io.mockk.coEvery { mockSource.fetch(any(), any()) } throws RuntimeException("Network offline")

            val repo =
                FeedRepositoryImpl(
                    atProtoClient = client,
                    cachedPostDao = cachedPostDao,
                    feedCursorDao = feedCursorDao,
                    preferencesRepository = io.mockk.mockk(relaxed = true),
                    feedSourceFactory = feedSourceFactory,
                )

            val emissions = repo.getTimeline().toList()
            assertEquals(1, emissions.size)
            assertTrue("Expected cached FeedState.Success", emissions[0] is FeedState.Success)
            val success = emissions[0] as FeedState.Success
            assertEquals(3, success.posts.size)
            assertEquals("at://offline/0", success.posts[0].uri)

            db.close()
        }

    @Test
    fun `getTimeline emits FeedState Error when network fails and cache is empty`() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val db = AppDatabase.buildInMemoryDatabase(context)
            val cachedPostDao = db.cachedPostDao()
            val feedCursorDao = db.feedCursorDao()

            val client = mockk<ATProtoClient>(relaxed = true)
            io.mockk.every { client.getDid() } returns null
            val feedSourceFactory = mockk<blue.catbird.data.feed.FeedSourceFactory>()
            val mockSource = mockk<blue.catbird.data.feed.FeedSource>()
            io.mockk.every { feedSourceFactory.create(any(), any()) } returns mockSource
            io.mockk.coEvery { mockSource.fetch(any(), any()) } throws RuntimeException("Network offline")

            val repo =
                FeedRepositoryImpl(
                    atProtoClient = client,
                    cachedPostDao = cachedPostDao,
                    feedCursorDao = feedCursorDao,
                    preferencesRepository = io.mockk.mockk(relaxed = true),
                    feedSourceFactory = feedSourceFactory,
                )

            val emissions = repo.getTimeline().toList()
            assertEquals(2, emissions.size)
            assertTrue("First emission should be Loading", emissions[0] is FeedState.Loading)
            assertTrue("Second emission should be Error", emissions[1] is FeedState.Error)
            assertEquals("Network offline", (emissions[1] as FeedState.Error).message)

            db.close()
        }
}
