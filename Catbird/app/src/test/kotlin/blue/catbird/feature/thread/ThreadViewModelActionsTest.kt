package blue.catbird.feature.thread

import android.os.Build
import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.repository.BookmarkRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.ThreadRepository
import blue.catbird.domain.model.ThreadItemV2
import blue.catbird.domain.model.ThreadV2
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedDefsViewerState
import blue.catbird.services.interactions.PostInteractionService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.URLEncoder

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class ThreadViewModelActionsTest {

    private val testDispatcher = StandardTestDispatcher()
    private val rawUri = "at://did:plc:test/app.bsky.feed.post/123"
    private val encodedUri = URLEncoder.encode(rawUri, "UTF-8")

    private lateinit var threadRepository: ThreadRepository
    private lateinit var postInteractionService: PostInteractionService
    private lateinit var bookmarkRepository: BookmarkRepository
    private lateinit var profileRepository: ProfileRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)

        threadRepository = mockk(relaxed = true)
        postInteractionService = mockk(relaxed = true)
        bookmarkRepository = mockk(relaxed = true)
        profileRepository = mockk(relaxed = true)

        val defaultPost = createPostView(rawUri, "cid123", isBookmarked = false)
        val defaultThread = ThreadV2(
            items = listOf(ThreadItemV2(uri = rawUri, depth = 0, post = defaultPost)),
            hasOtherReplies = false
        )
        coEvery { threadRepository.getThreadV2(any(), any(), any()) } returns Result.success(defaultThread)
        coEvery { profileRepository.muteUser(any()) } returns Result.success(Unit)
        coEvery { profileRepository.blockUser(any()) } returns Result.success("at://did:plc:test/app.bsky.graph.block/block-rkey")
        every { bookmarkRepository.getBookmarks() } returns emptyList()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createPostView(uri: String, cid: String, isBookmarked: Boolean = false): AppBskyFeedDefsPostView {
        val recordJson = JsonObject(
            mapOf(
                "\$type" to JsonPrimitive("app.bsky.feed.post"),
                "text" to JsonPrimitive("Thread post content"),
                "createdAt" to JsonPrimitive("2026-08-23T12:00:00.000Z")
            )
        )
        return AppBskyFeedDefsPostView(
            uri = ATProtocolURI(uri),
            cid = CID(cid),
            author = AppBskyActorDefsProfileViewBasic(
                did = DID.parse("did:plc:author1"),
                handle = Handle("author.bsky.social"),
            ),
            record = recordJson,
            indexedAt = ATProtocolDate("2026-08-23T12:00:00.000Z"),
            viewer = AppBskyFeedDefsViewerState(
                bookmarked = isBookmarked
            )
        )
    }

    private fun createViewModel(): ThreadViewModel {
        val savedStateHandle = SavedStateHandle(mapOf("postUri" to encodedUri))
        return ThreadViewModel(
            savedStateHandle = savedStateHandle,
            threadRepository = threadRepository,
            postInteractionService = postInteractionService,
            bookmarkRepository = bookmarkRepository,
            profileRepository = profileRepository,
        )
    }

    @Test
    fun `toggleBookmark adds then removes bookmark in thread state`() = runTest {
        val post = createPostView(rawUri, "cid123", isBookmarked = false)
        val thread = ThreadV2(
            items = listOf(ThreadItemV2(uri = rawUri, depth = 0, post = post)),
            hasOtherReplies = false
        )
        coEvery { threadRepository.getThreadV2(rawUri, any(), any()) } returns Result.success(thread)

        val viewModel = createViewModel()
        advanceUntilIdle()

        // Verify loaded
        assertEquals(rawUri, viewModel.uiState.value.root?.uri)
        assertFalse(viewModel.uiState.value.root?.post?.viewer?.bookmarked == true)

        // Toggle 1: Add bookmark
        viewModel.toggleBookmark(post)
        advanceUntilIdle()
        verify(exactly = 1) { bookmarkRepository.add(rawUri, "cid123") }
        assertTrue(viewModel.uiState.value.root?.post?.viewer?.bookmarked == true)

        // Toggle 2: Remove bookmark
        val currentPost = viewModel.uiState.value.root!!.post!!
        viewModel.toggleBookmark(currentPost)
        advanceUntilIdle()
        verify(exactly = 1) { bookmarkRepository.remove(rawUri) }
        assertFalse(viewModel.uiState.value.root?.post?.viewer?.bookmarked == true)
    }

    @Test
    fun `muteAuthor calls profileRepository muteUser`() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.muteAuthor("did:plc:test")
        advanceUntilIdle()
        coVerify(exactly = 1) { profileRepository.muteUser("did:plc:test") }
    }

    @Test
    fun `blockAuthor calls profileRepository blockUser`() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.blockAuthor("did:plc:test")
        advanceUntilIdle()
        coVerify(exactly = 1) { profileRepository.blockUser("did:plc:test") }
    }
}
