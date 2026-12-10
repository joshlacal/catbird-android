package blue.catbird.data.repository

import blue.catbird.data.feed.FeedFetchResult
import blue.catbird.data.feed.FeedSource
import blue.catbird.data.feed.FeedSourceFactory
import blue.catbird.data.local.dao.CachedPostDao
import blue.catbird.data.local.dao.FeedCursorDao
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.domain.feed.AuthorFilter
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.FeedState
import blue.catbird.petrel.client.ATProtoClient
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedRepositoryDelegationTest {
    private val client = mockk<ATProtoClient>(relaxed = true)
    private val cachedPostDao = mockk<CachedPostDao>(relaxed = true)
    private val feedCursorDao = mockk<FeedCursorDao>(relaxed = true)
    private val prefsRepo = mockk<PreferencesRepository>(relaxed = true)
    private val sourceFactory = mockk<FeedSourceFactory>()

    private fun post(uri: String) =
        FeedPost(
            uri = uri,
            cid = "cid",
            author = FeedAuthor("did:alice", "alice", "Alice", null),
            text = "text",
            indexedAt = "time",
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
        )

    @Test
    fun `getTimeline delegates to getFeed with Following descriptor`() =
        runTest {
            val descriptorSlot = slot<FeedDescriptor>()
            val mockSource = mockk<FeedSource>()
            coEvery { mockSource.fetch(any(), any()) } returns FeedFetchResult(listOf(post("at://p/1")), cursor = null)
            every { sourceFactory.create(capture(descriptorSlot), any()) } returns mockSource
            coEvery { cachedPostDao.getFeedPosts(any(), any(), any()) } returns emptyList()

            val repo =
                FeedRepositoryImpl(
                    atProtoClient = client,
                    cachedPostDao = cachedPostDao,
                    feedCursorDao = feedCursorDao,
                    preferencesRepository = prefsRepo,
                    feedSourceFactory = sourceFactory,
                )

            val flow = repo.getTimeline()
            // Drop initial Loading state
            val states = mutableListOf<FeedState>()
            flow.collect { states.add(it) }

            assertEquals(FeedDescriptor.Following, descriptorSlot.captured)
            assertTrue(states.any { it is FeedState.Success })
        }

    @Test
    fun `getCustomFeed delegates to ListFeed or Feedgen`() =
        runTest {
            val descriptorSlot = slot<FeedDescriptor>()
            val mockSource = mockk<FeedSource>()
            coEvery { mockSource.fetch(any(), any()) } returns FeedFetchResult(listOf(post("at://p/1")), cursor = null)
            every { sourceFactory.create(capture(descriptorSlot), any()) } returns mockSource
            coEvery { cachedPostDao.getFeedPosts(any(), any(), any()) } returns emptyList()

            val repo =
                FeedRepositoryImpl(
                    atProtoClient = client,
                    cachedPostDao = cachedPostDao,
                    feedCursorDao = feedCursorDao,
                    preferencesRepository = prefsRepo,
                    feedSourceFactory = sourceFactory,
                )

            val listUri = "at://did:plc:1/app.bsky.graph.list/3l4"
            val states1 = mutableListOf<FeedState>()
            repo.getCustomFeed(listUri).collect { states1.add(it) }
            assertTrue(descriptorSlot.captured is FeedDescriptor.ListFeed)
            assertEquals(listUri, (descriptorSlot.captured as FeedDescriptor.ListFeed).uri)

            val genUri = "at://did:plc:1/app.bsky.feed.generator/whats-hot"
            val states2 = mutableListOf<FeedState>()
            repo.getCustomFeed(genUri).collect { states2.add(it) }
            assertTrue(descriptorSlot.captured is FeedDescriptor.Feedgen)
            assertEquals(genUri, (descriptorSlot.captured as FeedDescriptor.Feedgen).uri)
        }

    @Test
    fun `getAuthorFeed delegates to Author descriptor with POSTS_AND_AUTHOR_THREADS`() =
        runTest {
            val descriptorSlot = slot<FeedDescriptor>()
            val mockSource = mockk<FeedSource>()
            coEvery { mockSource.fetch(any(), any()) } returns FeedFetchResult(listOf(post("at://p/1")), cursor = null)
            every { sourceFactory.create(capture(descriptorSlot), any()) } returns mockSource
            coEvery { cachedPostDao.getFeedPosts(any(), any(), any()) } returns emptyList()

            val repo =
                FeedRepositoryImpl(
                    atProtoClient = client,
                    cachedPostDao = cachedPostDao,
                    feedCursorDao = feedCursorDao,
                    preferencesRepository = prefsRepo,
                    feedSourceFactory = sourceFactory,
                )

            val states = mutableListOf<FeedState>()
            repo.getAuthorFeed("did:plc:alice").collect { states.add(it) }
            assertTrue(descriptorSlot.captured is FeedDescriptor.Author)
            val authorDesc = descriptorSlot.captured as FeedDescriptor.Author
            assertEquals("did:plc:alice", authorDesc.did)
            assertEquals(AuthorFilter.POSTS_AND_AUTHOR_THREADS, authorDesc.filter)
        }
}
