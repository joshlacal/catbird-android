package blue.catbird.data.local.dao

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.local.db.AppDatabase
import blue.catbird.data.local.entities.CachedPostEntity
import blue.catbird.data.local.entities.toEntity
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.LabelValue
import blue.catbird.domain.model.ThreadSliceKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class CachedPostDaoTest {

    private lateinit var db: AppDatabase
    private lateinit var dao: CachedPostDao

    @Before
    fun createDb() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = AppDatabase.buildInMemoryDatabase(context)
        dao = db.cachedPostDao()
    }

    @After
    @Throws(IOException::class)
    fun closeDb() {
        db.close()
    }

    private fun createDummyPost(
        uri: String,
        cid: String = "cid_$uri",
        text: String = "Hello $uri",
        likeCount: Int = 0,
        isLiked: Boolean = false,
        repostCount: Int = 0,
        isReposted: Boolean = false,
    ): FeedPost {
        return FeedPost(
            uri = uri,
            cid = cid,
            author = FeedAuthor("did:plc:alice", "alice.bsky.social", "Alice", null),
            text = text,
            indexedAt = "2026-08-24T00:00:00Z",
            replyCount = 0,
            repostCount = repostCount,
            likeCount = likeCount,
            quoteCount = 0,
            isLiked = isLiked,
            isReposted = isReposted,
            isBookmarked = false,
            likeUri = if (isLiked) "at://did:plc:alice/like/1" else null,
            repostUri = if (isReposted) "at://did:plc:alice/repost/1" else null,
            embed = null,
            labels = listOf(LabelValue("tech", src = "did:plc:alice", uri = uri, cts = "2026-08-24T00:00:00Z")),
            reason = null,
            reply = null,
            parentPost = null,
            rootPost = null,
            sliceKind = ThreadSliceKind.SINGLE
        )
    }

    @Test
    fun testInsertAndGetFeedPosts() = runBlocking {
        val posts = (0 until 10).map { i ->
            createDummyPost("at://post/$i").toEntity("timeline", "did:plc:alice", position = i)
        }
        dao.insertPosts(posts)

        val retrieved = dao.getFeedPosts("timeline", "did:plc:alice", limit = 10)
        assertEquals(10, retrieved.size)
        assertEquals("at://post/0", retrieved[0].uri)
        assertEquals(0, retrieved[0].position)
        assertEquals("at://post/9", retrieved[9].uri)
        assertEquals(9, retrieved[9].position)

        val domain = retrieved[0].toDomainModel()
        assertEquals("at://post/0", domain.uri)
        assertEquals("Alice", domain.author.displayName)
        assertEquals(listOf("tech"), domain.labels.map { it.value })
    }

    @Test
    fun testReplaceFeedTransaction() = runBlocking {
        val page1 = (0 until 5).map { i ->
            createDummyPost("at://old/$i").toEntity("timeline", "did:plc:alice", position = i)
        }
        dao.insertPosts(page1)
        assertEquals(5, dao.getFeedPosts("timeline", "did:plc:alice").size)

        val page2 = (0 until 3).map { i ->
            createDummyPost("at://new/$i").toEntity("timeline", "did:plc:alice", position = i)
        }
        dao.replaceFeed("timeline", "did:plc:alice", page2)

        val afterReplace = dao.getFeedPosts("timeline", "did:plc:alice")
        assertEquals(3, afterReplace.size)
        assertEquals("at://new/0", afterReplace[0].uri)
        assertEquals("at://new/2", afterReplace[2].uri)
    }

    @Test
    fun testFeedAndUserIsolation() = runBlocking {
        val aliceTimeline = listOf(createDummyPost("at://alice/t1").toEntity("timeline", "did:plc:alice", 0))
        val aliceCustom = listOf(createDummyPost("at://alice/c1").toEntity("custom_feed_1", "did:plc:alice", 0))
        val bobTimeline = listOf(createDummyPost("at://bob/t1").toEntity("timeline", "did:plc:bob", 0))

        dao.insertPosts(aliceTimeline)
        dao.insertPosts(aliceCustom)
        dao.insertPosts(bobTimeline)

        val aliceTimelinePosts = dao.getFeedPosts("timeline", "did:plc:alice")
        assertEquals(1, aliceTimelinePosts.size)
        assertEquals("at://alice/t1", aliceTimelinePosts[0].uri)

        val aliceCustomPosts = dao.getFeedPosts("custom_feed_1", "did:plc:alice")
        assertEquals(1, aliceCustomPosts.size)
        assertEquals("at://alice/c1", aliceCustomPosts[0].uri)

        val bobTimelinePosts = dao.getFeedPosts("timeline", "did:plc:bob")
        assertEquals(1, bobTimelinePosts.size)
        assertEquals("at://bob/t1", bobTimelinePosts[0].uri)
    }

    @Test
    fun testObserveFeedPostsFlow() = runBlocking {
        val initial = listOf(createDummyPost("at://flow/1").toEntity("timeline", "did:plc:alice", 0))
        dao.insertPosts(initial)

        val flowEmission = dao.observeFeedPosts("timeline", "did:plc:alice").first()
        assertEquals(1, flowEmission.size)
        assertEquals("at://flow/1", flowEmission[0].uri)
    }

    @Test
    fun testOptimisticStatusUpdates() = runBlocking {
        val post = createDummyPost("at://opt/1", likeCount = 5, isLiked = false).toEntity("timeline", "did:plc:alice", 0)
        dao.insertPosts(listOf(post))

        dao.updateLikeStatus(
            postUri = "at://opt/1",
            ownerDid = "did:plc:alice",
            isLiked = true,
            likeCount = 6,
            likeUri = "at://like/new"
        )

        val updated = dao.getPostByUri("at://opt/1", "did:plc:alice")
        assertNotNull(updated)
        assertTrue(updated!!.isLiked)
        assertEquals(6, updated.likeCount)
        assertEquals("at://like/new", updated.likeUri)

        dao.updateRepostStatus(
            postUri = "at://opt/1",
            ownerDid = "did:plc:alice",
            isReposted = true,
            repostCount = 10,
            repostUri = "at://repost/new"
        )
        val afterRepost = dao.getPostByUri("at://opt/1", "did:plc:alice")
        assertTrue(afterRepost!!.isReposted)
        assertEquals(10, afterRepost.repostCount)

        dao.updateBookmarkStatus(
            postUri = "at://opt/1",
            ownerDid = "did:plc:alice",
            isBookmarked = true
        )
        val afterBookmark = dao.getPostByUri("at://opt/1", "did:plc:alice")
        assertTrue(afterBookmark!!.isBookmarked)
    }

    @Test
    fun testDeleteFeedFromPosition() = runBlocking {
        val posts = (0 until 10).map { i ->
            createDummyPost("at://pos/$i").toEntity("timeline", "did:plc:alice", position = i)
        }
        dao.insertPosts(posts)

        dao.deleteFeedFromPosition("timeline", "did:plc:alice", fromPosition = 5)
        val remaining = dao.getFeedPosts("timeline", "did:plc:alice")
        assertEquals(5, remaining.size)
        assertEquals("at://pos/4", remaining.last().uri)
    }

    @Test
    fun testDeleteAllForOwner() = runBlocking {
        dao.insertPosts(listOf(
            createDummyPost("at://a1").toEntity("timeline", "did:plc:alice", 0),
            createDummyPost("at://b1").toEntity("timeline", "did:plc:bob", 0)
        ))

        dao.deleteAllForOwner("did:plc:alice")
        assertEquals(0, dao.getFeedPosts("timeline", "did:plc:alice").size)
        assertEquals(1, dao.getFeedPosts("timeline", "did:plc:bob").size)
    }
}
