package blue.catbird.feature.chat

import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.chat.ChatEventBus
import blue.catbird.data.chat.UnreadCountsHolder
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.UnifiedChatRepository
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.domain.model.ProfileViewerState
import blue.catbird.domain.model.UnifiedConversation
import blue.catbird.domain.model.UnreadCounts
import blue.catbird.mls.EncryptedChatCopy
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.SpacesEligibilityStatus
import blue.catbird.mls.SpacesUnavailableReason
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationListViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    private val unifiedChatRepository = mockk<UnifiedChatRepository>(relaxed = true)
    private val blueskyConversationRepository = mockk<BlueskyConversationRepository>(relaxed = true)
    private val mlsSdkManager = mockk<MlsSdkManager>(relaxed = true)
    private val sessionManager = mockk<SessionManager>(relaxed = true)
    private val unreadCountsHolder = mockk<UnreadCountsHolder>(relaxed = true)
    private val chatEventBus = mockk<ChatEventBus>(relaxed = true)
    private val mlsClient = mockk<MLSClient>(relaxed = true)
    private val settingsRepository = mockk<SettingsRepository>(relaxed = true)
    private val profileRepository = mockk<ProfileRepository>(relaxed = true)
    private val dismissedKeyFlow = MutableStateFlow<String?>(null)
    private val spacesStatusFlow = MutableStateFlow(
        SpacesEligibilityStatus(
            eligible = false,
            blueskyDmsAvailable = true,
            reason = SpacesUnavailableReason.PdsDoesNotSupportSpaces,
            userMessage = "Encrypted chat is not yet available on your account server. Standard Bluesky DMs remain active.",
        )
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        dismissedKeyFlow.value = null
        spacesStatusFlow.value = SpacesEligibilityStatus(
            eligible = false,
            blueskyDmsAvailable = true,
            reason = SpacesUnavailableReason.PdsDoesNotSupportSpaces,
            userMessage = "Encrypted chat is not yet available on your account server. Standard Bluesky DMs remain active.",
        )
        every { sessionManager.getSession() } returns SessionData(did = "did:plc:user", email = null, handle = null)
        every { unreadCountsHolder.counts } returns MutableStateFlow(UnreadCounts(accepted = 0, requests = 0))
        every { mlsSdkManager.mlsEnabledFlow } returns MutableStateFlow(false)
        every { mlsSdkManager.spacesStatusFlow } returns spacesStatusFlow
        every { settingsRepository.observeEncryptedChatBannerDismissedKey() } returns dismissedKeyFlow
        every { settingsRepository.encryptedChatBannerDismissedKey = any() } answers {
            dismissedKeyFlow.value = firstArg()
        }
        every { settingsRepository.encryptedChatBannerDismissedKey } answers { dismissedKeyFlow.value }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(): ConversationListViewModel =
        ConversationListViewModel(
            unifiedChatRepository = unifiedChatRepository,
            blueskyConversationRepository = blueskyConversationRepository,
            mlsSdkManager = mlsSdkManager,
            sessionManager = sessionManager,
            unreadCountsHolder = unreadCountsHolder,
            chatEventBus = chatEventBus,
            mlsClient = mlsClient,
            settingsRepository = settingsRepository,
            ioDispatcher = Dispatchers.Unconfined,
            applicationScope = CoroutineScope(Dispatchers.Unconfined),
            profileRepository = profileRepository,
        )
    private fun createSampleConversation(id: String, title: String): UnifiedConversation =
        UnifiedConversation.Bluesky(
            id = id,
            title = title,
            lastMessagePreview = "hi",
            lastActivityAt = 1000L,
            unreadCount = 0,
            avatarUrl = null,
            isMuted = false,
            convo = mockk(relaxed = true),
        )


    @Test
    fun `isLoading clears from cache without waiting on FFI sync`() = runTest {
        val cached: List<UnifiedConversation> = listOf(
            UnifiedConversation.Bluesky(
                id = "bsky1",
                title = "Cached Chat",
                lastMessagePreview = "hi",
                lastActivityAt = 1000L,
                unreadCount = 0,
                avatarUrl = null,
                isMuted = false,
                convo = mockk(relaxed = true),
            )
        )
        every { unifiedChatRepository.conversations(any()) } returns flowOf(cached)
        coEvery { unifiedChatRepository.refreshBluesky(any()) } returns Result.success(Unit)

        // Simulate a slow FFI sync that never completes. isLoading must NOT
        // wait on it.
        every { mlsClient.isInitialized } returns true
        coEvery { mlsClient.syncNow() } coAnswers { awaitCancellation() }

        val viewModel = createViewModel()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse("isLoading should clear once cache emits, before sync finishes", state.isLoading)
        assertEquals(1, state.conversations.size)
        assertEquals("bsky1", state.conversations.first().id)
        coVerify { mlsClient.syncNow() }
    }

    @Test
    fun `refresh uses MLSClient syncNow when initialized`() = runTest {
        every { unifiedChatRepository.conversations(any()) } returns flowOf(emptyList())
        coEvery { unifiedChatRepository.refreshBluesky(any()) } returns Result.success(Unit)
        every { mlsClient.isInitialized } returns true
        coEvery { mlsClient.syncNow() } returns Unit

        val viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.refresh()
        advanceUntilIdle()

        coVerify(atLeast = 1) { mlsClient.syncNow() }
        assertFalse(viewModel.uiState.value.isRefreshing)
    }

    @Test
    fun `synchronous repository flow creation failure publishes error, clears loading, retains conversations without crashing`() = runTest {
        every { unifiedChatRepository.conversations(any()) } throws IllegalStateException("Database failed to open")
        coEvery { unifiedChatRepository.refreshBluesky(any()) } returns Result.success(Unit)

        val viewModel = createViewModel()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse("isLoading should be false after flow creation failure", state.isLoading)
        assertNotNull("error should be published when repository flow creation fails synchronously", state.error)
        assertTrue("error should be generic and actionable without leaking raw internals", state.error?.contains("Unable to load conversations") == true)
        assertFalse("error should not leak raw database details", state.error?.contains("Database") == true)
        assertTrue("conversations should remain empty", state.conversations.isEmpty())
    }

    @Test
    fun `asynchronous flow failure publishes error, clears loading, and retains existing conversations`() = runTest {
        val initialConvo = createSampleConversation(id = "chat-1", title = "Chat 1")
        val failingFlow = flow {
            emit(listOf(initialConvo))
            throw IllegalStateException("Database read error during collection")
        }
        every { unifiedChatRepository.conversations(any()) } returns failingFlow
        coEvery { unifiedChatRepository.refreshBluesky(any()) } returns Result.success(Unit)

        val viewModel = createViewModel()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse("isLoading should be false after flow failure", state.isLoading)
        assertNotNull("error should be published when repository flow fails asynchronously", state.error)
        assertTrue("error should be generic and actionable without leaking raw internals", state.error?.contains("Unable to load conversations") == true)
        assertFalse("error should not leak raw database details", state.error?.contains("Database") == true)
        assertEquals("Previously loaded conversations must be retained on error", 1, state.conversations.size)
        assertEquals("chat-1", state.conversations.first().id)
    }

    @Test
    fun `refresh retry re-establishes failed observer and clears error on success`() = runTest {
        every { unifiedChatRepository.conversations(any()) } throws IllegalStateException("Temporary lock failure")
        coEvery { unifiedChatRepository.refreshBluesky(any()) } returns Result.success(Unit)

        val viewModel = createViewModel()
        advanceUntilIdle()

        assertNotNull("Error should be published on initial failure", viewModel.uiState.value.error)

        // Storage recovers: repository now produces a valid flow with conversations
        val recoveredConvo = createSampleConversation(id = "recovered-chat", title = "Recovered Chat")
        every { unifiedChatRepository.conversations(any()) } returns flowOf(listOf(recoveredConvo))

        viewModel.refresh()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertNull("Error should be cleared after successful refresh", state.error)
        assertEquals("Conversations should be updated after observer is re-established", 1, state.conversations.size)
        assertEquals("recovered-chat", state.conversations.first().id)
    }

    @Test
    fun `refresh does not create duplicate observers when observation is already active`() = runTest {
        val convoFlow = MutableStateFlow<List<UnifiedConversation>>(emptyList())
        every { unifiedChatRepository.conversations(any()) } returns convoFlow
        coEvery { unifiedChatRepository.refreshBluesky(any()) } returns Result.success(Unit)

        val viewModel = createViewModel()
        advanceUntilIdle()

        assertEquals("Should have exactly one active collector initially", 1, convoFlow.subscriptionCount.value)

        viewModel.refresh()
        advanceUntilIdle()

        assertEquals("Should not spawn duplicate collectors on refresh", 1, convoFlow.subscriptionCount.value)
    }

    @Test
    fun `cancellation remains cancellation and does not publish user-facing error`() = runTest {
        val cancellingFlow = flow<List<UnifiedConversation>> {
            throw CancellationException("Observer cancelled")
        }
        every { unifiedChatRepository.conversations(any()) } returns cancellingFlow
        coEvery { unifiedChatRepository.refreshBluesky(any()) } returns Result.success(Unit)

        val viewModel = createViewModel()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertNull("CancellationException must not be published as a user-facing error", state.error)
    }

    @Test
    fun `retry observer waiting before first emission preserves storage error and retained cache until emit`() = runTest {
        val initialConvo = createSampleConversation(id = "chat-1", title = "Chat 1")
        val failingFlow = flow {
            emit(listOf(initialConvo))
            throw IllegalStateException("Database read error during collection")
        }
        every { unifiedChatRepository.conversations(any()) } returns failingFlow
        coEvery { unifiedChatRepository.refreshBluesky(any()) } returns Result.success(Unit)

        val viewModel = createViewModel()
        advanceUntilIdle()

        val stateAfterFailure = viewModel.uiState.value
        assertNotNull("Consumer-visible error must be present after observer failure", stateAfterFailure.error)
        assertTrue("Consumer-visible error must not be blank", stateAfterFailure.error?.isNotBlank() == true)
        assertFalse("Error must not leak raw private storage diagnostic", stateAfterFailure.error?.contains("Database") == true)
        assertEquals("Initial cached conversations should be retained", 1, stateAfterFailure.conversations.size)
        assertEquals("chat-1", stateAfterFailure.conversations.first().id)

        val gate = CompletableDeferred<Unit>()
        val updatedConvo = createSampleConversation(id = "updated-chat", title = "Updated Chat")
        val gatedFlow = flow {
            gate.await()
            emit(listOf(updatedConvo))
        }
        every { unifiedChatRepository.conversations(any()) } returns gatedFlow
        coEvery { unifiedChatRepository.refreshBluesky(any()) } returns Result.success(Unit)

        viewModel.refresh()
        advanceUntilIdle()

        val stateWhileGated = viewModel.uiState.value
        assertNotNull("Error must persist while retry observer is waiting before first emission", stateWhileGated.error)
        assertTrue("Consumer-visible error must not be blank while waiting", stateWhileGated.error?.isNotBlank() == true)
        assertFalse("Error must not leak raw private storage diagnostic", stateWhileGated.error?.contains("Database") == true)
        assertEquals("Cached conversations must be retained while waiting for first emission", 1, stateWhileGated.conversations.size)
        assertEquals("chat-1", stateWhileGated.conversations.first().id)
        assertFalse("Network refresh should be completed", stateWhileGated.isRefreshing)

        gate.complete(Unit)
        advanceUntilIdle()

        val stateAfterEmit = viewModel.uiState.value
        assertNull("Error should clear once observer emits successfully", stateAfterEmit.error)
        assertEquals("Conversations should update to new emission", 1, stateAfterEmit.conversations.size)
        assertEquals("updated-chat", stateAfterEmit.conversations.first().id)
    }

    @Test
    fun `dismissSpacesBanner persists dismissal and resets when eligibility status changes`() = runTest {
        every { unifiedChatRepository.conversations(any()) } returns flowOf(emptyList())
        coEvery { unifiedChatRepository.refreshBluesky(any()) } returns Result.success(Unit)

        val viewModel = createViewModel()
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isSpacesBannerDismissed)

        viewModel.dismissSpacesBanner()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.isSpacesBannerDismissed)
        assertEquals(
            EncryptedChatCopy.eligibilityFingerprint(spacesStatusFlow.value),
            dismissedKeyFlow.value,
        )

        // Eligibility reason changes -> banner automatically re-shows
        spacesStatusFlow.value = SpacesEligibilityStatus(
            eligible = false,
            blueskyDmsAvailable = true,
            reason = SpacesUnavailableReason.MissingOAuthScopes(listOf("atproto")),
            userMessage = "Approve encrypted chat permissions to finish setup.",
        )
        advanceUntilIdle()

        assertFalse(
            "Banner dismissal must reset when eligibility reason changes",
            viewModel.uiState.value.isSpacesBannerDismissed,
        )

        // Becoming eligible clears persisted dismissal
        spacesStatusFlow.value = SpacesEligibilityStatus(
            eligible = true,
            blueskyDmsAvailable = true,
            reason = SpacesUnavailableReason.Available,
            userMessage = "Encrypted chat is available.",
        )
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isSpacesBannerDismissed)
        assertNull(dismissedKeyFlow.value)
    }

    @Test
    fun `resolveOtherMemberDid excludes signed-in user and rejects group chats`() =
        runTest {
            every { unifiedChatRepository.conversations(any()) } returns flowOf(emptyList())
            coEvery { unifiedChatRepository.refreshBluesky(any()) } returns Result.success(Unit)
            val viewModel = createViewModel()
            advanceUntilIdle()

            val directConvo =
                UnifiedConversation.Bluesky(
                    id = "c1",
                    title = "Alice",
                    lastMessagePreview = "hi",
                    lastActivityAt = 1000L,
                    unreadCount = 0,
                    avatarUrl = null,
                    isMuted = false,
                    convo =
                        BlueskyConvo(
                            id = "c1",
                            rev = "1",
                            members =
                                listOf(
                                    BlueskyProfile("did:plc:user", "me.bsky.social", "Me", null),
                                    BlueskyProfile("did:plc:alice", "alice.bsky.social", "Alice", null),
                                ),
                            lastMessage = null,
                            unreadCount = 0,
                            muted = false,
                            status = null,
                        ),
                )
            val groupConvo =
                directConvo.copy(
                    id = "c2",
                    convo =
                        directConvo.convo.copy(
                            id = "c2",
                            members =
                                directConvo.convo.members +
                                    BlueskyProfile("did:plc:bob", "bob.bsky.social", "Bob", null),
                        ),
                )

            assertEquals("did:plc:alice", viewModel.resolveOtherMemberDid(directConvo))
            assertNull(viewModel.resolveOtherMemberDid(groupConvo))
        }

    @Test
    fun `loadBlockStateForDid, blockUser, and unblockUser update state and guard self`() =
        runTest {
            every { unifiedChatRepository.conversations(any()) } returns flowOf(emptyList())
            coEvery { unifiedChatRepository.refreshBluesky(any()) } returns Result.success(Unit)

            val blockUri = "at://did:plc:user/app.bsky.graph.block/123"
            val profile =
                ProfileDetailed(
                    did = "did:plc:alice",
                    handle = "alice.bsky.social",
                    displayName = "Alice",
                    description = null,
                    avatarUrl = null,
                    bannerUrl = null,
                    followersCount = 0,
                    followsCount = 0,
                    postsCount = 0,
                    viewer = ProfileViewerState(blocking = null),
                )
            coEvery { profileRepository.getProfile("did:plc:alice") } returns Result.success(profile)
            coEvery { profileRepository.blockUser("did:plc:alice") } returns Result.success(blockUri)
            coEvery { profileRepository.unblockUser(blockUri) } returns Result.success(Unit)

            val viewModel = createViewModel()
            advanceUntilIdle()

            // Guardrail: blocking signed-in user is ignored
            viewModel.blockUser("did:plc:user")
            advanceUntilIdle()
            coVerify(exactly = 0) { profileRepository.blockUser("did:plc:user") }

            viewModel.loadBlockStateForDid("did:plc:alice")
            advanceUntilIdle()
            val initialBlocked = viewModel.uiState.value.blockedByMeUris
            assertFalse(initialBlocked.containsKey("did:plc:alice"))

            viewModel.blockUser("did:plc:alice")
            advanceUntilIdle()
            assertEquals(blockUri, viewModel.uiState.value.blockedByMeUris["did:plc:alice"])
            assertEquals("Account blocked", viewModel.uiState.value.snackbarMessage)

            viewModel.unblockUser("did:plc:alice")
            advanceUntilIdle()
            val afterUnblock = viewModel.uiState.value.blockedByMeUris
            assertFalse(afterUnblock.containsKey("did:plc:alice"))
            assertEquals("Account unblocked", viewModel.uiState.value.snackbarMessage)
        }

    @Test
    fun `exposes currentUserDid from sessionManager`() =
        runTest {
            every { unifiedChatRepository.conversations(any()) } returns flowOf(emptyList())
            coEvery { unifiedChatRepository.refreshBluesky(any()) } returns Result.success(Unit)

            val viewModel = createViewModel()
            advanceUntilIdle()

            assertEquals("did:plc:user", viewModel.uiState.value.currentUserDid)
        }
}
