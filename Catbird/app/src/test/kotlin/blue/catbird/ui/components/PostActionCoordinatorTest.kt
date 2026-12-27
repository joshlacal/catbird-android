package blue.catbird.ui.components

import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.data.repository.PostgateRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.ThreadMuteRepository
import blue.catbird.data.repository.ThreadgateRepository
import blue.catbird.mls.MLSMessageProcessor
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.feed.ProfileShadowManager
import blue.catbird.services.feed.ShadowUri
import blue.catbird.services.interactions.PostInteractionService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PostActionCoordinatorTest {
    private lateinit var sessionManager: SessionManager
    private lateinit var profileRepository: ProfileRepository
    private lateinit var postInteractionService: PostInteractionService
    private lateinit var threadMuteRepository: ThreadMuteRepository
    private lateinit var preferencesRepository: PreferencesRepository
    private lateinit var threadgateRepository: ThreadgateRepository
    private lateinit var postgateRepository: PostgateRepository
    private lateinit var mlsMessageProcessor: MLSMessageProcessor
    private lateinit var postShadowManager: PostShadowManager
    private lateinit var profileShadowManager: ProfileShadowManager
    private lateinit var coordinator: PostActionCoordinator

    @Before
    fun setUp() {
        sessionManager =
            mockk(relaxed = true) {
                every { getSession() } returns
                    SessionData(
                        did = "did:plc:me",
                        handle = "me.bsky.social",
                        email = null,
                    )
            }
        profileRepository = mockk(relaxed = true)
        postInteractionService = mockk(relaxed = true)
        threadMuteRepository = mockk(relaxed = true)
        preferencesRepository =
            mockk(relaxed = true) {
                every { preferences } returns MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS)
            }
        threadgateRepository =
            mockk(relaxed = true) {
                every { locallyHiddenReplies } returns MutableStateFlow(emptyMap())
            }
        postgateRepository = mockk(relaxed = true)
        mlsMessageProcessor = mockk(relaxed = true)
        postShadowManager = PostShadowManager()
        profileShadowManager = ProfileShadowManager()

        coordinator =
            PostActionCoordinator(
                sessionManager = sessionManager,
                profileRepository = profileRepository,
                postInteractionService = postInteractionService,
                threadMuteRepository = threadMuteRepository,
                preferencesRepository = preferencesRepository,
                threadgateRepository = threadgateRepository,
                postgateRepository = postgateRepository,
                mlsMessageProcessor = mlsMessageProcessor,
                postShadowManager = postShadowManager,
                profileShadowManager = profileShadowManager,
            )
    }

    @Test
    fun `visibilityFor uses live viewerDid, threadgate hidden replies, and shadow overrides`() {
        val ownTarget =
            PostMenuTarget(
                uri = "at://did:plc:me/app.bsky.feed.post/1",
                cid = "cid1",
                authorDid = "did:plc:me",
                authorHandle = "me.bsky.social",
                text = "Own post",
            )
        postShadowManager.update(ownTarget.uri) { it.copy(pinned = true) }

        val ownVis = coordinator.visibilityFor(ownTarget)
        assertTrue(ownVis.isAuthor)
        assertTrue(ownVis.canPin)
        assertTrue(ownVis.isPinned)
        assertTrue(ownVis.canDelete)
        assertTrue(ownVis.canEditInteractionSettings)
        assertFalse(ownVis.canHideForMe)

        val rootUri = "at://did:plc:me/app.bsky.feed.post/root"
        val replyTarget =
            PostMenuTarget(
                uri = "at://did:plc:other/app.bsky.feed.post/reply",
                cid = "cid2",
                authorDid = "did:plc:other",
                authorHandle = "other.bsky.social",
                text = "Reply",
                isReply = true,
                rootUri = rootUri,
                rootAuthorDid = "did:plc:me",
            )
        every { threadgateRepository.locallyHiddenReplies } returns
            MutableStateFlow(
                mapOf(rootUri to setOf(replyTarget.uri)),
            )
        profileShadowManager.update("did:plc:other") { it.copy(muted = true) }

        val replyVis = coordinator.visibilityFor(replyTarget, threadRootUri = rootUri)
        assertFalse(replyVis.isAuthor)
        assertTrue(replyVis.canHideReplyForEveryone)
        assertTrue(replyVis.isReplyHiddenByThreadgate)
        assertTrue(replyVis.isAuthorMuted)
    }

    @Test
    fun `mute and block propagate to ProfileShadowManager on success and report Error on failure`() =
        runTest {
            coEvery { profileRepository.muteUser("did:plc:alice") } returns Result.success(Unit)
            val muteOk = coordinator.toggleMuteAuthor("did:plc:alice", currentlyMuted = false)
            assertTrue(muteOk is PostActionFeedback.Success)
            assertEquals(true, profileShadowManager.shadow("did:plc:alice")?.muted)

            coEvery { profileRepository.blockUser("did:plc:bob") } returns Result.success("at://did:plc:me/app.bsky.graph.block/1")
            val blockOk = coordinator.blockAuthor("did:plc:bob")
            assertTrue(blockOk is PostActionFeedback.Success)
            assertEquals(
                ShadowUri.Set("at://did:plc:me/app.bsky.graph.block/1"),
                profileShadowManager.shadow("did:plc:bob")?.blockingUri,
            )

            coEvery { profileRepository.muteUser("did:plc:fail") } returns Result.failure(RuntimeException("Network down"))
            val muteErr = coordinator.toggleMuteAuthor("did:plc:fail", currentlyMuted = false)
            assertTrue(muteErr is PostActionFeedback.Error)
            assertEquals("Network down", (muteErr as PostActionFeedback.Error).message)
            assertEquals(null, profileShadowManager.shadow("did:plc:fail"))
        }

    @Test
    fun `deletePost invokes callback only after repository confirms success`() =
        runTest {
            var deletedCallbackFired = false
            coEvery { postInteractionService.deletePost("at://did:plc:me/app.bsky.feed.post/1") } returns
                Result.failure(
                    RuntimeException("Server 500"),
                )
            val err =
                coordinator.deletePost("at://did:plc:me/app.bsky.feed.post/1") {
                    deletedCallbackFired = true
                }
            assertTrue(err is PostActionFeedback.Error)
            assertFalse("Callback must not fire when delete fails", deletedCallbackFired)

            coEvery { postInteractionService.deletePost("at://did:plc:me/app.bsky.feed.post/1") } returns Result.success(Unit)
            val ok =
                coordinator.deletePost("at://did:plc:me/app.bsky.feed.post/1") {
                    deletedCallbackFired = true
                }
            assertTrue(ok is PostActionFeedback.Success)
            assertTrue(deletedCallbackFired)
        }

    @Test
    fun `sendPostToMlsChat delegates to MLSMessageProcessor and surfaces errors`() =
        runTest {
            coEvery { mlsMessageProcessor.sendMessage("convo-1", "https://bsky.app/profile/a/post/1") } returns mockk()
            val ok = coordinator.sendPostToMlsChat("convo-1", "https://bsky.app/profile/a/post/1")
            assertTrue(ok is PostActionFeedback.Success)
            coVerify(exactly = 1) { mlsMessageProcessor.sendMessage("convo-1", "https://bsky.app/profile/a/post/1") }

            coEvery { mlsMessageProcessor.sendMessage("convo-2", any()) } throws IllegalStateException("MLS not ready")
            val err = coordinator.sendPostToMlsChat("convo-2", "https://bsky.app/profile/a/post/1")
            assertTrue(err is PostActionFeedback.Error)
            assertEquals("MLS not ready", (err as PostActionFeedback.Error).message)
        }

    @Test
    fun `blockAuthor routes through MLSBlockCoordinator and surfaces last-admin warning`() =
        runTest {
            val blockCoordinator = mockk<blue.catbird.mls.MLSBlockCoordinator>()
            coordinator.blockCoordinator = blockCoordinator
            coEvery { blockCoordinator.block("did:plc:bob") } returns
                blue.catbird.mls.BlockOutcome(
                    blockedDid = "did:plc:bob",
                    left = listOf("dm-1"),
                    blockedByLastAdmin = listOf("group-1"),
                )
            coEvery { profileRepository.getProfile("did:plc:bob") } returns Result.failure(RuntimeException("offline"))

            val feedback = coordinator.blockAuthor("did:plc:bob")

            coVerify(exactly = 1) { blockCoordinator.block("did:plc:bob") }
            assertTrue(feedback is PostActionFeedback.Error)
            assertTrue((feedback as PostActionFeedback.Error).message.contains("last admin"))
        }
}
