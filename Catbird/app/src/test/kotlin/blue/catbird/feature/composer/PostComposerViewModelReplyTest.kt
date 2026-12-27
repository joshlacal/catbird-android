package blue.catbird.feature.composer

import androidx.lifecycle.SavedStateHandle
import blue.catbird.domain.model.*
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedGetPostsOutput
import blue.catbird.petrel.generated.getPosts
import blue.catbird.petrel.network.ATProtoResponse
import blue.catbird.services.posting.PostingService
import blue.catbird.services.posting.ThreadPublishRequest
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
    private val postingService = mockk<PostingService>()
    private val draftRepository = mockk<blue.catbird.data.repository.DraftRepository>(relaxed = true)
    private val atProtoClient = mockk<ATProtoClient>(relaxed = true)

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        mockkStatic("blue.catbird.petrel.generated.AppBskyFeedGetPostsKt")
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(savedStateHandle: SavedStateHandle): PostComposerViewModel {
        return PostComposerViewModel(
            savedStateHandle = savedStateHandle,
            postingService = postingService,
            searchRepository = mockk(relaxed = true),
            linkResolver = mockk(relaxed = true),
            gifRepository = mockk(relaxed = true),
            draftRepository = draftRepository,
            settingsRepository = mockk(relaxed = true),
            preferencesRepository = mockk(relaxed = true),
            languageSuggester = mockk(relaxed = true),
            atProtoClient = atProtoClient,
            sessionManager = mockk(relaxed = true),
            context = mockk(relaxed = true),
            ioDispatcher = testDispatcher,
            videoUploadManager = mockk(relaxed = true),
        )
    }

    @Test
    fun `SavedStateHandle with replyToUri when target is loaded`() =
        runTest {
            val targetUri = "at://did:plc:123/app.bsky.feed.post/parent"
            val targetCid = "bafyreParent"
            val authorHandle = "parentAuthor.bsky.social"
            val authorDisplayName = "Parent Author"
            val postText = "Original parent post"

            val targetPost =
                AppBskyFeedDefsPostView(
                    uri = ATProtocolURI(targetUri),
                    cid = CID(targetCid),
                    author =
                        AppBskyActorDefsProfileViewBasic(
                            did = DID.parse("did:plc:123"),
                            handle = Handle(authorHandle),
                            displayName = authorDisplayName,
                        ),
                    record =
                        buildJsonObject {
                            put("text", postText)
                        },
                    indexedAt =
                        blue.catbird.petrel.core.types
                            .ATProtocolDate("2026-08-24T12:00:00Z"),
                )

            coEvery {
                atProtoClient.app.bsky.feed
                    .getPosts(any())
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data = AppBskyFeedGetPostsOutput(posts = listOf(targetPost)),
                )

            val savedStateHandle = SavedStateHandle(mapOf("replyToUri" to targetUri))
            val viewModel = createViewModel(savedStateHandle)

            // loading starts
            assertTrue(viewModel.uiState.value.isLoadingTarget)

            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertFalse(state.isLoadingTarget)
            assertEquals(authorHandle, state.targetAuthorHandle)
            assertEquals(postText, state.targetText)
            assertTrue(state.isReplying)
            assertFalse(state.isQuoting)

            // Now post a reply and verify ThreadPublishRequest is built
            val activeId = viewModel.uiState.value.activePost.id
            viewModel.onTextChanged(activeId, "Reply text", 10)

            val requestSlot = slot<ThreadPublishRequest>()
            coEvery { postingService.publishThread(capture(requestSlot)) } returns
                Result.success(listOf("at://did:plc:123/app.bsky.feed.post/new"))

            viewModel.publish()
            advanceUntilIdle()

            val request = requestSlot.captured
            assertEquals(1, request.posts.size)
            assertEquals("Reply text", request.posts[0].text)
            assertNotNull(request.replyTo)
            val replyTo = request.replyTo!!
            assertEquals(targetUri, replyTo.parentUri)
            assertEquals(targetCid, replyTo.parentCid)
            assertEquals(targetUri, replyTo.rootUri)
            assertEquals(targetCid, replyTo.rootCid)
            assertEquals(authorHandle, replyTo.parentAuthorHandle)
            assertEquals(authorDisplayName, replyTo.parentAuthorDisplayName)
            assertEquals(postText, replyTo.parentText)
        }

    @Test
    fun `reply to nested reply uses target reply root not target`() =
        runTest {
            val targetUri = "at://did:plc:carol/app.bsky.feed.post/nested"
            val targetCid = "bafyreNested"
            val rootUri = "at://did:plc:bob/app.bsky.feed.post/root"
            val rootCid = "bafyreRoot"

            val targetPost =
                AppBskyFeedDefsPostView(
                    uri = ATProtocolURI(targetUri),
                    cid = CID(targetCid),
                    author =
                        AppBskyActorDefsProfileViewBasic(
                            did = DID.parse("did:plc:carol"),
                            handle = Handle("carol.bsky.social"),
                        ),
                    record =
                        buildJsonObject {
                            put("text", "nested reply")
                            putJsonObject("reply") {
                                putJsonObject("root") {
                                    put("uri", rootUri)
                                    put("cid", rootCid)
                                }
                                putJsonObject("parent") {
                                    put("uri", rootUri)
                                    put("cid", rootCid)
                                }
                            }
                        },
                    indexedAt =
                        blue.catbird.petrel.core.types
                            .ATProtocolDate("2026-12-10T12:00:00Z"),
                )
            coEvery {
                atProtoClient.app.bsky.feed
                    .getPosts(any())
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data = AppBskyFeedGetPostsOutput(posts = listOf(targetPost)),
                )

            val viewModel = createViewModel(SavedStateHandle(mapOf("replyToUri" to targetUri)))
            advanceUntilIdle()
            viewModel.onTextChanged(viewModel.uiState.value.activePost.id, "Nested reply", 12)

            val requestSlot = slot<ThreadPublishRequest>()
            coEvery { postingService.publishThread(capture(requestSlot)) } returns
                Result.success(listOf("at://did:plc:me/app.bsky.feed.post/new"))
            viewModel.publish()
            advanceUntilIdle()

            val replyTo = requestSlot.captured.replyTo!!
            assertEquals(targetUri, replyTo.parentUri)
            assertEquals(targetCid, replyTo.parentCid)
            assertEquals(rootUri, replyTo.rootUri)
            assertEquals(rootCid, replyTo.rootCid)
        }

    /**
     * Drafts never persist a ReplyRef: composerState (process death) and saved drafts hold only
     * post content, and the composer re-fetches the target on restore. A composer restored from
     * pre-fix state must therefore still publish the resolved conversation root.
     */
    @Test
    fun `restored composer state re-resolves nested reply root`() =
        runTest {
            val targetUri = "at://did:plc:carol/app.bsky.feed.post/nested"
            val rootUri = "at://did:plc:bob/app.bsky.feed.post/root"
            val rootCid = "bafyreRoot"
            coEvery {
                atProtoClient.app.bsky.feed
                    .getPosts(any())
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data =
                        AppBskyFeedGetPostsOutput(
                            posts =
                                listOf(
                                    AppBskyFeedDefsPostView(
                                        uri = ATProtocolURI(targetUri),
                                        cid = CID("bafyreNested"),
                                        author =
                                            AppBskyActorDefsProfileViewBasic(
                                                did = DID.parse("did:plc:carol"),
                                                handle = Handle("carol.bsky.social"),
                                            ),
                                        record =
                                            buildJsonObject {
                                                put("text", "nested reply")
                                                putJsonObject("reply") {
                                                    putJsonObject("root") {
                                                        put("uri", rootUri)
                                                        put("cid", rootCid)
                                                    }
                                                    putJsonObject("parent") {
                                                        put("uri", rootUri)
                                                        put("cid", rootCid)
                                                    }
                                                }
                                            },
                                        indexedAt =
                                            blue.catbird.petrel.core.types
                                                .ATProtocolDate("2026-12-10T12:00:00Z"),
                                    ),
                                ),
                        ),
                )
            val savedState =
                blue.catbird.feature.composer.state.ComposerThreadState(
                    posts =
                        listOf(
                            blue.catbird.feature.composer.state
                                .ComposerPostDraft(id = "p1", text = "Restored reply"),
                        ),
                )
            val viewModel =
                createViewModel(
                    SavedStateHandle(
                        mapOf(
                            "replyToUri" to targetUri,
                            "composerState" to
                                kotlinx.serialization.json.Json.encodeToString(
                                    blue.catbird.feature.composer.state.ComposerThreadState
                                        .serializer(),
                                    savedState,
                                ),
                        ),
                    ),
                )
            advanceUntilIdle()
            assertEquals("Restored reply", viewModel.uiState.value.activePost.text)

            val requestSlot = slot<ThreadPublishRequest>()
            coEvery { postingService.publishThread(capture(requestSlot)) } returns
                Result.success(listOf("at://did:plc:me/app.bsky.feed.post/new"))
            viewModel.publish()
            advanceUntilIdle()

            val replyTo = requestSlot.captured.replyTo!!
            assertEquals(targetUri, replyTo.parentUri)
            assertEquals(rootUri, replyTo.rootUri)
            assertEquals(rootCid, replyTo.rootCid)
        }

    @Test
    fun `saveDraft in reply mode performs no draft repository save and does not close composer`() =
        runTest {
            val targetUri = "at://did:plc:123/app.bsky.feed.post/parent"
            val viewModel = createViewModel(SavedStateHandle(mapOf("replyToUri" to targetUri)))
            advanceUntilIdle()
            assertTrue(viewModel.uiState.value.isReplying)

            val activeId = viewModel.uiState.value.activePost.id
            viewModel.onTextChanged(activeId, "Unsaved reply text", 18)

            viewModel.saveDraft(closeOnSuccess = true)
            viewModel.saveDraft(closeOnSuccess = false)
            advanceUntilIdle()

            coVerify(exactly = 0) { draftRepository.save(any(), any()) }
            assertNull(viewModel.uiState.value.threadState.draftId)
            assertEquals(DraftSaveStatus.Idle, viewModel.uiState.value.draftSaveStatus)
            assertEquals("Unsaved reply text", viewModel.uiState.value.activePost.text)
        }
}
