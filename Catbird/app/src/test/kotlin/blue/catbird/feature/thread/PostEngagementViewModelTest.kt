package blue.catbird.feature.thread

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.data.repository.PostInteractionRepository
import blue.catbird.data.repository.ThreadRepository
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.LikeUser
import blue.catbird.domain.model.LikesList
import blue.catbird.domain.model.RepostUser
import blue.catbird.domain.model.RepostsList
import blue.catbird.services.feed.PostShadowManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.net.URLEncoder

@OptIn(ExperimentalCoroutinesApi::class)
class PostEngagementViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private val threadRepo = mockk<ThreadRepository>()
    private val postInteractionRepo = mockk<PostInteractionRepository>(relaxed = true)

    private val postUri = "at://did:plc:author/app.bsky.feed.post/123"

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun makeViewModel(): PostEngagementViewModel {
        val handle = SavedStateHandle(mapOf("postUri" to URLEncoder.encode(postUri, "UTF-8")))
        val preferences =
            mockk<PreferencesRepository> {
                every { this@mockk.preferences } returns MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS)
            }
        return PostEngagementViewModel(handle, threadRepo, postInteractionRepo, PostShadowManager(), preferences, mockk(), testDispatcher)
    }

    @Test
    fun loadInitial_likes_fetchesFirstPage() =
        runTest {
            val page1 =
                listOf(
                    LikeUser(
                        did = "did:1",
                        handle = "u1.bsky.social",
                        displayName = "U1",
                        avatarUrl = null,
                        indexedAt = "2026-01-01T00:00:00Z",
                    ),
                    LikeUser(
                        did = "did:2",
                        handle = "u2.bsky.social",
                        displayName = "U2",
                        avatarUrl = null,
                        indexedAt = "2026-01-01T00:00:00Z",
                    ),
                )
            coEvery { threadRepo.getPostLikes(postUri, cursor = null, limit = 50) } returns
                Result.success(
                    LikesList(users = page1, cursor = "cursor1"),
                )

            val vm = makeViewModel()
            vm.loadInitial(EngagementKind.LIKES)
            advanceUntilIdle()

            assertEquals(2, vm.likedBy.value.items.size)
            assertEquals("cursor1", vm.likedBy.value.cursor)
        }

    @Test
    fun loadMore_likes_appendsNextPageAndPreservesCursor() =
        runTest {
            val page1 =
                listOf(
                    LikeUser(
                        did = "did:1",
                        handle = "u1.bsky.social",
                        displayName = "U1",
                        avatarUrl = null,
                        indexedAt = "2026-01-01T00:00:00Z",
                    ),
                )
            val page2 =
                listOf(
                    LikeUser(
                        did = "did:2",
                        handle = "u2.bsky.social",
                        displayName = "U2",
                        avatarUrl = null,
                        indexedAt = "2026-01-01T00:00:00Z",
                    ),
                )

            coEvery { threadRepo.getPostLikes(postUri, cursor = null, limit = 50) } returns
                Result.success(
                    LikesList(users = page1, cursor = "cursor1"),
                )
            coEvery { threadRepo.getPostLikes(postUri, cursor = "cursor1", limit = 50) } returns
                Result.success(
                    LikesList(users = page2, cursor = null),
                )

            val vm = makeViewModel()
            vm.loadInitial(EngagementKind.LIKES)
            advanceUntilIdle()

            vm.loadMore(EngagementKind.LIKES)
            advanceUntilIdle()

            assertEquals(2, vm.likedBy.value.items.size)
            assertNull(vm.likedBy.value.cursor)
        }

    @Test
    fun loadInitial_reposts_fetchesReposts() =
        runTest {
            val page1 =
                listOf(
                    RepostUser(did = "did:1", handle = "u1.bsky.social", displayName = "U1", avatarUrl = null),
                )
            coEvery { threadRepo.getPostReposts(postUri, cursor = null, limit = 50) } returns
                Result.success(
                    RepostsList(users = page1, cursor = null),
                )

            val vm = makeViewModel()
            vm.loadInitial(EngagementKind.REPOSTS)
            advanceUntilIdle()

            assertEquals(1, vm.repostedBy.value.items.size)
        }

    @Test
    fun quoteEngagementUsesTheSharedRepositoriesAndReportsFailedToggles() =
        runTest {
            val post = mockk<FeedPost>()
            coEvery { postInteractionRepo.toggleLike(post) } returns Result.success(Unit)
            coEvery { postInteractionRepo.toggleRepost(post) } returns Result.success(Unit)
            coEvery { postInteractionRepo.toggleBookmark(post) } returns Result.failure(IllegalStateException("offline"))
            val vm = makeViewModel()
            vm.toggleLike(post)
            vm.toggleRepost(post)
            vm.toggleBookmark(post)
            advanceUntilIdle()
            coVerify(exactly = 1) { postInteractionRepo.toggleLike(post) }
            coVerify(exactly = 1) { postInteractionRepo.toggleRepost(post) }
            coVerify(exactly = 1) { postInteractionRepo.toggleBookmark(post) }
            assertEquals("Couldn’t update bookmark", vm.quoteActionErrors.first())
        }

    @Test
    fun failedSparsePageKeepsItsCursorOnReturnAndStopsOnACycle() =
        runTest {
            val person = RepostUser("did:example:alice", "alice.test", "Alice", null)
            coEvery { threadRepo.getPostReposts(postUri, null, 50) } returns Result.success(RepostsList(emptyList(), "next"))
            coEvery { threadRepo.getPostReposts(postUri, "next", 50) } returnsMany
                listOf(
                    Result.failure(IllegalStateException("offline")),
                    Result.success(RepostsList(listOf(person), "last")),
                )
            coEvery { threadRepo.getPostReposts(postUri, "last", 50) } returns Result.success(RepostsList(listOf(person), "next"))
            val vm = makeViewModel()
            vm.loadInitial(EngagementKind.REPOSTS)
            advanceUntilIdle()
            vm.loadMore(EngagementKind.REPOSTS)
            advanceUntilIdle()
            vm.loadInitial(EngagementKind.REPOSTS)
            advanceUntilIdle()
            coVerify(exactly = 1) { threadRepo.getPostReposts(postUri, null, 50) }
            assertEquals("next", vm.repostedBy.value.cursor)
            assertEquals("We couldn't complete this request. Please try again.", vm.repostedBy.value.error)
            vm.loadMore(EngagementKind.REPOSTS)
            advanceUntilIdle()
            assertNull(vm.repostedBy.value.error)
            vm.loadMore(EngagementKind.REPOSTS)
            advanceUntilIdle()
            assertEquals(listOf(person), vm.repostedBy.value.items)
            assertNull(vm.repostedBy.value.cursor)
        }
}
