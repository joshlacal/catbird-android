package blue.catbird.feature.composer

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.repository.SearchRepository
import blue.catbird.data.repository.ThreadRepository
import blue.catbird.domain.model.*
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.services.posting.PostingService
import io.mockk.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PostComposerViewModelReplyTest {

    private val testDispatcher = StandardTestDispatcher()
    private val threadRepository = mockk<ThreadRepository>()
    private val postingService = mockk<PostingService>()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `SavedStateHandle with replyToUri when target is not a reply`() = runTest {
        val targetUri = "at://did:plc:123/app.bsky.feed.post/parent"
        val targetCid = "bafyreParent"
        val authorHandle = "parent.author"
        val authorDisplayName = "Parent Author"
        val postText = "This is parent post text"

        val targetPost = mockk<AppBskyFeedDefsPostView> {
            every { uri } returns ATProtocolURI(targetUri)
            every { cid } returns CID(targetCid)
            every { author } returns mockk {
                every { handle } returns Handle(authorHandle)
                every { displayName } returns authorDisplayName
            }
            every { record } returns buildJsonObject {
                put("text", postText)
            }
        }

        val threadTree = ThreadTree(
            ancestors = emptyList(),
            main = ThreadPost(post = targetPost, depth = 0, isHighlighted = true),
            replies = emptyList()
        )

        coEvery { threadRepository.getThread(targetUri) } returns Result.success(threadTree)

        val savedStateHandle = SavedStateHandle(mapOf("replyToUri" to targetUri))
        val viewModel = PostComposerViewModel(
            savedStateHandle = savedStateHandle,
            threadRepository = threadRepository,
            postingService = postingService,
            searchRepository = mockk(relaxed = true),
            context = mockk(relaxed = true)
        )

        // loading starts
        assertTrue(viewModel.uiState.value.isLoadingTarget)

        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isLoadingTarget)
        assertNull(state.targetError)
        assertEquals(authorHandle, state.targetAuthorHandle)
        assertEquals(postText, state.targetText)
        assertTrue(state.isReplying)
        assertFalse(state.isQuoting)

        // Now post a reply and verify DraftPost is built with parent as root
        viewModel.updateText("Reply text")
        
        val draftSlot = slot<DraftPost>()
        coEvery { postingService.createPost(capture(draftSlot)) } returns Result.success("at://did:plc:123/app.bsky.feed.post/new")

        viewModel.post()
        advanceUntilIdle()

        val draft = draftSlot.captured
        assertEquals("Reply text", draft.text)
        assertNotNull(draft.replyTo)
        val replyTo = draft.replyTo!!
        assertEquals(targetUri, replyTo.parentUri)
        assertEquals(targetCid, replyTo.parentCid)
        // Root should be parent because target was not a reply
        assertEquals(targetUri, replyTo.rootUri)
        assertEquals(targetCid, replyTo.rootCid)
        assertEquals(authorHandle, replyTo.parentAuthorHandle)
        assertEquals(authorDisplayName, replyTo.parentAuthorDisplayName)
        assertEquals(postText, replyTo.parentText)
    }

    @Test
    fun `SavedStateHandle with replyToUri when target is itself a reply`() = runTest {
        val targetUri = "at://did:plc:123/app.bsky.feed.post/parent"
        val targetCid = "bafyreParent"
        val rootUri = "at://did:plc:123/app.bsky.feed.post/root"
        val rootCid = "bafyreRoot"
        val authorHandle = "parent.author"
        val authorDisplayName = "Parent Author"
        val postText = "This is target post text which is a reply"

        val targetPost = mockk<AppBskyFeedDefsPostView> {
            every { uri } returns ATProtocolURI(targetUri)
            every { cid } returns CID(targetCid)
            every { author } returns mockk {
                every { handle } returns Handle(authorHandle)
                every { displayName } returns authorDisplayName
            }
            every { record } returns buildJsonObject {
                put("text", postText)
                putJsonObject("reply") {
                    putJsonObject("root") {
                        put("uri", rootUri)
                        put("cid", rootCid)
                    }
                    putJsonObject("parent") {
                        put("uri", "at://did:plc:123/app.bsky.feed.post/someOtherParent")
                        put("cid", "bafyreOtherParent")
                    }
                }
            }
        }

        val threadTree = ThreadTree(
            ancestors = emptyList(),
            main = ThreadPost(post = targetPost, depth = 0, isHighlighted = true),
            replies = emptyList()
        )

        coEvery { threadRepository.getThread(targetUri) } returns Result.success(threadTree)

        val savedStateHandle = SavedStateHandle(mapOf("replyToUri" to targetUri))
        val viewModel = PostComposerViewModel(
            savedStateHandle = savedStateHandle,
            threadRepository = threadRepository,
            postingService = postingService,
            searchRepository = mockk(relaxed = true),
            context = mockk(relaxed = true)
        )

        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isLoadingTarget)
        assertNull(state.targetError)
        assertTrue(state.isReplying)

        viewModel.updateText("Reply text to sub-reply")

        val draftSlot = slot<DraftPost>()
        coEvery { postingService.createPost(capture(draftSlot)) } returns Result.success("at://did:plc:123/app.bsky.feed.post/new")

        viewModel.post()
        advanceUntilIdle()

        val draft = draftSlot.captured
        assertNotNull(draft.replyTo)
        val replyTo = draft.replyTo!!
        assertEquals(targetUri, replyTo.parentUri)
        assertEquals(targetCid, replyTo.parentCid)
        // Root should be the root ref from target's reply ref
        assertEquals(rootUri, replyTo.rootUri)
        assertEquals(rootCid, replyTo.rootCid)
    }
}
