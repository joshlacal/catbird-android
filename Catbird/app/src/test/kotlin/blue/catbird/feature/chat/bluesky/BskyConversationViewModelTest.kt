package blue.catbird.feature.chat.bluesky

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.chat.ChatEventBus
import blue.catbird.data.chat.CurrentConvoTracker
import blue.catbird.data.chat.MessageDraftStore
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.data.repository.FakeBlueskyConversationRepository
import blue.catbird.data.repository.PostLookupRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.domain.model.ProfileViewerState
import blue.catbird.domain.model.ReportSubject
import blue.catbird.petrel.client.ATProtoClient
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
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
import java.util.Date

@OptIn(ExperimentalCoroutinesApi::class)
class BskyConversationViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private val testScope = TestScope(testDispatcher)

    private lateinit var fakeRepository: FakeBlueskyConversationRepository
    private lateinit var profileRepository: ProfileRepository
    private lateinit var postLookupRepository: PostLookupRepository
    private lateinit var sessionManager: SessionManager
    private lateinit var chatEventBus: ChatEventBus
    private lateinit var draftStore: MessageDraftStore
    private lateinit var currentConvoTracker: CurrentConvoTracker
    private lateinit var atProtoClient: ATProtoClient

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        fakeRepository = FakeBlueskyConversationRepository()
        profileRepository = mockk(relaxed = true)
        postLookupRepository = mockk(relaxed = true)
        sessionManager = mockk(relaxed = true)
        chatEventBus =
            ChatEventBus(
                repo = fakeRepository,
                sessionManager = sessionManager,
                scope = testScope,
                dispatcher = testDispatcher,
            )
        draftStore = MessageDraftStore()
        currentConvoTracker = CurrentConvoTracker()
        atProtoClient = mockk(relaxed = true)
        every { atProtoClient.getDid() } returns "did:plc:me"
        io.mockk.coEvery { profileRepository.getProfile(any()) } returns Result.failure(RuntimeException("Not found"))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(convoId: String = "convo-1"): BskyConversationViewModel {
        val savedState = SavedStateHandle(mapOf("convoId" to convoId))
        return BskyConversationViewModel(
            repository = fakeRepository,
            profileRepository = profileRepository,
            postLookupRepository = postLookupRepository,
            chatEventBus = chatEventBus,
            draftStore = draftStore,
            currentConvoTracker = currentConvoTracker,
            atProtoClient = atProtoClient,
            savedStateHandle = savedState,
        )
    }

    @Test
    fun `init loads messages`() =
        runTest {
            val convo = makeConvo("convo-1")
            val messages =
                listOf(
                    makeMessage("m2", "Hi there", isFromMe = true),
                    makeMessage("m1", "Hello", isFromMe = false),
                )
            fakeRepository.conversations = listOf(convo)
            fakeRepository.messages = messages

            val vm = createViewModel()
            advanceUntilIdle()

            val state = vm.uiState.value
            assertEquals("convo-1", state.conversationId)
            assertEquals(2, state.messages.size)
            assertEquals("m1", state.messages[0].id)
            assertEquals("m2", state.messages[1].id)
        }

    @Test
    fun `sendMessage appends pending message and resolves to confirmed message`() =
        runTest {
            val convo = makeConvo("convo-1")
            fakeRepository.conversations = listOf(convo)
            fakeRepository.messages = emptyList()

            val vm = createViewModel()
            advanceUntilIdle()

            vm.sendMessage("Test message")
            advanceUntilIdle()

            // Confirmed message should replace pending
            val stateAfterConfirm = vm.uiState.value
            assertEquals(1, stateAfterConfirm.messages.size)
            val confirmedMsg = stateAfterConfirm.messages.first()
            assertTrue(!confirmedMsg.isPending)
            assertEquals("Test message", confirmedMsg.text)
        }

    @Test
    fun `sendMessage with reply target passes replyTo and clears target`() =
        runTest {
            val parent = makeMessage("m1", "Original", isFromMe = false)
            val convo = makeConvo("convo-1")
            fakeRepository.conversations = listOf(convo)
            fakeRepository.messages = listOf(parent)

            val vm = createViewModel()
            advanceUntilIdle()

            val loadedParent =
                vm.uiState.value.messages
                    .first { it.id == "m1" }
            vm.setReplyTarget(loadedParent)
            assertEquals(
                "m1",
                vm.uiState.value.replyTarget
                    ?.id,
            )

            vm.sendMessage("My reply")

            val stateAfterSend = vm.uiState.value
            assertEquals(null, stateAfterSend.replyTarget)

            advanceUntilIdle()
            assertEquals("m1", fakeRepository.lastSendReplyToMessageId)
        }

    @Test
    fun `clearReplyTarget removes active reply target`() =
        runTest {
            val parent = makeMessage("m1", "Original", isFromMe = false)
            val convo = makeConvo("convo-1")
            fakeRepository.conversations = listOf(convo)
            fakeRepository.messages = listOf(parent)

            val vm = createViewModel()
            advanceUntilIdle()

            vm.setReplyTarget(
                vm.uiState.value.messages
                    .first { it.id == "m1" },
            )
            assertNotNull(vm.uiState.value.replyTarget)

            vm.clearReplyTarget()
            assertEquals(null, vm.uiState.value.replyTarget)
        }

    @Test
    fun `sendMessage sends embed-only message when text is blank and staged embed is present`() =
        runTest {
            val postUri = "at://did:plc:author/app.bsky.feed.post/xyz123"
            val preview =
                EmbeddedPostPreview(
                    uri = postUri,
                    cid = "bafyembed1",
                    authorDid = "did:plc:author",
                    authorHandle = "author.bsky.social",
                    authorDisplayName = "Author",
                    authorAvatarUrl = null,
                    text = "Check this out",
                    mediaCount = 1,
                    indexedAt = Date(),
                    labels = emptyList(),
                )
            io.mockk.coEvery { postLookupRepository.getPost(postUri) } returns Result.success(preview)
            fakeRepository.conversations = listOf(makeConvo("convo-1"))
            fakeRepository.messages = emptyList()

            val savedState = SavedStateHandle(mapOf("convoId" to "convo-1", "pendingEmbedUri" to postUri))
            val vm =
                BskyConversationViewModel(
                    repository = fakeRepository,
                    profileRepository = profileRepository,
                    postLookupRepository = postLookupRepository,
                    chatEventBus = chatEventBus,
                    draftStore = draftStore,
                    currentConvoTracker = currentConvoTracker,
                    atProtoClient = atProtoClient,
                    savedStateHandle = savedState,
                )
            advanceUntilIdle()

            assertEquals(
                postUri,
                vm.uiState.value.stagedEmbed
                    ?.uri,
            )

            vm.sendMessage("")
            advanceUntilIdle()

            assertEquals(postUri, fakeRepository.lastSendEmbed?.postUri)
            assertEquals("bafyembed1", fakeRepository.lastSendEmbed?.postCid)
            assertEquals(null, vm.uiState.value.stagedEmbed)
            assertEquals(1, vm.uiState.value.messages.size)
        }

    private fun makeConvo(id: String) =
        BlueskyConvo(
            id = id,
            rev = "1",
            members =
                listOf(
                    BlueskyProfile("did:plc:me", "me.bsky.social", "Me", null),
                    BlueskyProfile("did:plc:other", "other.bsky.social", "Other", null),
                ),
            lastMessage = null,
            unreadCount = 0,
            muted = false,
            status = null,
        )

    private fun makeMessage(
        id: String,
        text: String = "",
        isFromMe: Boolean = false,
    ) = BlueskyMessage(
        id = id,
        rev = "1",
        senderDid = if (isFromMe) "did:plc:me" else "did:plc:other",
        text = text,
        sentAt = Date(),
        isFromMe = isFromMe,
    )

    @Test
    fun `send trims surrounding whitespace before enforcing the grapheme budget`() =
        runTest {
            fakeRepository.conversations = listOf(makeConvo("convo-1"))
            val vm = createViewModel()
            advanceUntilIdle()
            val text = "x".repeat(1000)

            vm.sendMessage("  $text\n")
            advanceUntilIdle()

            assertEquals(
                text,
                vm.uiState.value.messages
                    .single()
                    .text,
            )
        }

    @Test
    fun `overlong combining sequence cannot be sent even with an embed`() {
        val message = BlueskyMessageText("a" + "\u0301".repeat(5000))
        assertEquals(1, message.graphemes)
        assertTrue(message.exceedsByteLimit)
        assertTrue(!message.canSend(hasEmbed = true))
    }

    @Test
    fun `blockAndReject awaits blockUser completion before calling leaveConversation`() =
        runTest {
            val blockDeferred = CompletableDeferred<Result<String>>()
            val events = mutableListOf<String>()
            val trackingRepo =
                object : BlueskyConversationRepository by fakeRepository {
                    override suspend fun leaveConversation(convoId: String): Result<Unit> {
                        events.add("leave:$convoId")
                        return fakeRepository.leaveConversation(convoId)
                    }
                }
            coEvery { profileRepository.blockUser("did:plc:other") } coAnswers {
                events.add("block:start")
                val result = blockDeferred.await()
                events.add("block:end")
                result
            }
            fakeRepository.conversations = listOf(makeConvo("convo-1"))

            val vm =
                BskyConversationViewModel(
                    repository = trackingRepo,
                    profileRepository = profileRepository,
                    postLookupRepository = postLookupRepository,
                    chatEventBus = chatEventBus,
                    draftStore = draftStore,
                    currentConvoTracker = currentConvoTracker,
                    atProtoClient = atProtoClient,
                    savedStateHandle = SavedStateHandle(mapOf("convoId" to "convo-1")),
                )
            advanceUntilIdle()

            vm.blockAndReject()
            runCurrent()

            // Block is in-flight; leaveConversation must NOT have run yet
            assertEquals(listOf("block:start"), events)
            assertFalse(vm.uiState.value.didLeave)

            blockDeferred.complete(Result.success("at://did:plc:me/app.bsky.graph.block/1"))
            advanceUntilIdle()

            assertEquals(listOf("block:start", "block:end", "leave:convo-1"), events)
            assertTrue(vm.uiState.value.blockedByMe)
            assertEquals("at://did:plc:me/app.bsky.graph.block/1", vm.uiState.value.blockUri)
            assertTrue(vm.uiState.value.didLeave)
        }

    @Test
    fun `blockAndReject does not leave conversation when blockUser fails`() =
        runTest {
            var leaveCalled = false
            val trackingRepo =
                object : BlueskyConversationRepository by fakeRepository {
                    override suspend fun leaveConversation(convoId: String): Result<Unit> {
                        leaveCalled = true
                        return fakeRepository.leaveConversation(convoId)
                    }
                }
            coEvery { profileRepository.blockUser("did:plc:other") } returns
                Result.failure(RuntimeException("Block failed"))
            fakeRepository.conversations = listOf(makeConvo("convo-1"))

            val vm =
                BskyConversationViewModel(
                    repository = trackingRepo,
                    profileRepository = profileRepository,
                    postLookupRepository = postLookupRepository,
                    chatEventBus = chatEventBus,
                    draftStore = draftStore,
                    currentConvoTracker = currentConvoTracker,
                    atProtoClient = atProtoClient,
                    savedStateHandle = SavedStateHandle(mapOf("convoId" to "convo-1")),
                )
            advanceUntilIdle()

            vm.blockAndReject()
            advanceUntilIdle()

            assertFalse(leaveCalled)
            assertFalse(vm.uiState.value.blockedByMe)
            assertFalse(vm.uiState.value.didLeave)
            assertEquals("Failed to block user", vm.uiState.value.error)
        }

    @Test
    fun `blockAndReject preserves blocked state and surfaces error if leaveConversation fails`() =
        runTest {
            val trackingRepo =
                object : BlueskyConversationRepository by fakeRepository {
                    override suspend fun leaveConversation(convoId: String): Result<Unit> = Result.failure(RuntimeException("Leave failed"))
                }
            coEvery { profileRepository.blockUser("did:plc:other") } returns
                Result.success("at://did:plc:me/app.bsky.graph.block/1")
            fakeRepository.conversations = listOf(makeConvo("convo-1"))

            val vm =
                BskyConversationViewModel(
                    repository = trackingRepo,
                    profileRepository = profileRepository,
                    postLookupRepository = postLookupRepository,
                    chatEventBus = chatEventBus,
                    draftStore = draftStore,
                    currentConvoTracker = currentConvoTracker,
                    atProtoClient = atProtoClient,
                    savedStateHandle = SavedStateHandle(mapOf("convoId" to "convo-1")),
                )
            advanceUntilIdle()

            vm.blockAndReject()
            advanceUntilIdle()

            assertTrue(vm.uiState.value.blockedByMe)
            assertEquals("at://did:plc:me/app.bsky.graph.block/1", vm.uiState.value.blockUri)
            assertFalse(vm.uiState.value.didLeave)
            assertEquals("Failed to reject conversation", vm.uiState.value.error)
            coVerify(exactly = 1) { profileRepository.blockUser("did:plc:other") }
        }

    @Test
    fun `loadViewerRelationship sets blockedMe from profile viewer blockedBy`() =
        runTest {
            val blockedByOtherProfile =
                ProfileDetailed(
                    did = "did:plc:other",
                    handle = "other.bsky.social",
                    displayName = "Other",
                    description = null,
                    avatarUrl = null,
                    bannerUrl = null,
                    followersCount = 0,
                    followsCount = 0,
                    postsCount = 0,
                    viewer = ProfileViewerState(blockedBy = true, blocking = null),
                )
            coEvery { profileRepository.getProfile("did:plc:other") } returns Result.success(blockedByOtherProfile)
            fakeRepository.conversations = listOf(makeConvo("convo-1"))

            val vm = createViewModel()
            advanceUntilIdle()

            assertTrue(vm.uiState.value.blockedMe)
            assertFalse(vm.uiState.value.blockedByMe)
            assertNull(vm.uiState.value.blockUri)
        }

    @Test
    fun `toggleBlockOtherMember blocks then unblocks and emits snackbar feedback`() =
        runTest {
            val blockUri = "at://did:plc:me/app.bsky.graph.block/blk1"
            val otherProfile =
                ProfileDetailed(
                    did = "did:plc:other",
                    handle = "other.bsky.social",
                    displayName = "Other",
                    description = null,
                    avatarUrl = null,
                    bannerUrl = null,
                    followersCount = 0,
                    followsCount = 0,
                    postsCount = 0,
                    viewer = ProfileViewerState(blockedBy = false, blocking = null),
                )
            coEvery { profileRepository.getProfile("did:plc:other") } returns Result.success(otherProfile)
            coEvery { profileRepository.blockUser("did:plc:other") } returns Result.success(blockUri)
            coEvery { profileRepository.unblockUser(blockUri) } returns Result.success(Unit)
            fakeRepository.conversations = listOf(makeConvo("convo-1"))

            val vm = createViewModel()
            advanceUntilIdle()

            vm.toggleBlockOtherMember()
            advanceUntilIdle()

            assertTrue(vm.uiState.value.blockedByMe)
            assertEquals(blockUri, vm.uiState.value.blockUri)
            assertEquals("Account blocked", vm.uiState.value.snackbarMessage)
            coVerify(exactly = 1) { profileRepository.blockUser("did:plc:other") }

            vm.toggleBlockOtherMember()
            advanceUntilIdle()

            assertFalse(vm.uiState.value.blockedByMe)
            assertNull(vm.uiState.value.blockUri)
            assertEquals("Account unblocked", vm.uiState.value.snackbarMessage)
            coVerify(exactly = 1) { profileRepository.unblockUser(blockUri) }
        }

    @Test
    fun `viewer-first members resolves partner DID and sets blockedMe when profile viewer has blockedBy true`() =
        runTest {
            val otherProfile =
                ProfileDetailed(
                    did = "did:plc:other",
                    handle = "other.bsky.social",
                    displayName = "Other",
                    description = null,
                    avatarUrl = null,
                    bannerUrl = null,
                    followersCount = 0,
                    followsCount = 0,
                    postsCount = 0,
                    viewer = ProfileViewerState(blockedBy = true),
                )
            coEvery { profileRepository.getProfile("did:plc:other") } returns Result.success(otherProfile)
            fakeRepository.conversations = listOf(makeConvo("convo-1"))
            fakeRepository.messages = emptyList()

            val vm = createViewModel()
            advanceUntilIdle()

            val state = vm.uiState.value
            assertEquals("did:plc:other", state.otherMemberDid)
            assertTrue(state.blockedMe)
            assertFalse(state.blockedByMe)
            coVerify { profileRepository.getProfile("did:plc:other") }
        }

    @Test
    fun `loadViewerRelationship sets blockedByMe and keeps blockedMe false when viewer blocks partner`() =
        runTest {
            val blockUri = "at://did:plc:me/app.bsky.graph.block/abc"
            val otherProfile =
                ProfileDetailed(
                    did = "did:plc:other",
                    handle = "other.bsky.social",
                    displayName = "Other",
                    description = null,
                    avatarUrl = null,
                    bannerUrl = null,
                    followersCount = 0,
                    followsCount = 0,
                    postsCount = 0,
                    viewer = ProfileViewerState(blocking = blockUri, blockedBy = false),
                )
            coEvery { profileRepository.getProfile("did:plc:other") } returns Result.success(otherProfile)
            fakeRepository.conversations = listOf(makeConvo("convo-1"))
            fakeRepository.messages = emptyList()

            val vm = createViewModel()
            advanceUntilIdle()

            val state = vm.uiState.value
            assertTrue(state.blockedByMe)
            assertEquals(blockUri, state.blockUri)
            assertFalse(state.blockedMe)
        }

    @Test
    fun `resolveConversationReportSubject prefers latest non-deleted message from another member in 1-to-1 chat`() =
        runTest {
            fakeRepository.conversations = listOf(makeConvo("convo-1"))
            fakeRepository.messages =
                listOf(
                    BlueskyMessage(
                        id = "m4",
                        rev = "4",
                        senderDid = "did:plc:other",
                        text = "",
                        sentAt = Date(),
                        isFromMe = false,
                        isDeleted = true,
                    ),
                    makeMessage("m3", "From me", isFromMe = true),
                    makeMessage("m2", "Latest valid from other", isFromMe = false),
                    makeMessage("m1", "Older from other", isFromMe = false),
                )

            val vm = createViewModel()
            advanceUntilIdle()

            assertEquals(
                ReportSubject.ConvoMessage(
                    convoId = "convo-1",
                    messageId = "m2",
                    senderDid = "did:plc:other",
                ),
                vm.resolveConversationReportSubject(),
            )
        }

    @Test
    fun `resolveConversationReportSubject falls back to convoRef in 1-to-1 chat with only own and deleted messages`() =
        runTest {
            fakeRepository.conversations = listOf(makeConvo("convo-1"))
            fakeRepository.messages =
                listOf(
                    BlueskyMessage(
                        id = "m2",
                        rev = "2",
                        senderDid = "did:plc:other",
                        text = "",
                        sentAt = Date(),
                        isFromMe = false,
                        isDeleted = true,
                    ),
                    makeMessage("m1", "Only my message", isFromMe = true),
                )

            val vm = createViewModel()
            advanceUntilIdle()

            assertEquals(
                ReportSubject.ConvoMessage(
                    convoId = "convo-1",
                    messageId = "",
                    senderDid = "did:plc:other",
                ),
                vm.resolveConversationReportSubject(),
            )
        }

    @Test
    fun `clearError clears active uiState error`() =
        runTest {
            coEvery { profileRepository.blockUser("did:plc:other") } returns
                Result.failure(RuntimeException("Block failed"))
            fakeRepository.conversations = listOf(makeConvo("convo-1"))

            val vm = createViewModel()
            advanceUntilIdle()

            vm.blockAndReject()
            advanceUntilIdle()
            assertEquals("Failed to block user", vm.uiState.value.error)

            vm.clearError()
            assertNull(vm.uiState.value.error)
        }

    @Test
    fun `pendingText seeds empty draft and persists to draftStore`() =
        runTest {
            val sharedUrl = "https://bsky.app/profile/alice.bsky.social"
            val savedState =
                SavedStateHandle(
                    mapOf(
                        "convoId" to "convo-1",
                        "pendingText" to sharedUrl,
                    ),
                )
            val vm =
                BskyConversationViewModel(
                    repository = fakeRepository,
                    profileRepository = profileRepository,
                    postLookupRepository = postLookupRepository,
                    chatEventBus = chatEventBus,
                    draftStore = draftStore,
                    currentConvoTracker = currentConvoTracker,
                    atProtoClient = atProtoClient,
                    savedStateHandle = savedState,
                )

            assertEquals(sharedUrl, vm.getDraft())
            assertEquals(sharedUrl, draftStore.get("convo-1"))
        }

    @Test
    fun `pendingText appends on new line without clobbering existing draft`() =
        runTest {
            draftStore.set("convo-1", "Check out this feed:")
            val sharedUrl = "https://bsky.app/profile/alice.bsky.social/feed/whats-hot"
            val savedState =
                SavedStateHandle(
                    mapOf(
                        "convoId" to "convo-1",
                        "pendingText" to sharedUrl,
                    ),
                )
            val vm =
                BskyConversationViewModel(
                    repository = fakeRepository,
                    profileRepository = profileRepository,
                    postLookupRepository = postLookupRepository,
                    chatEventBus = chatEventBus,
                    draftStore = draftStore,
                    currentConvoTracker = currentConvoTracker,
                    atProtoClient = atProtoClient,
                    savedStateHandle = savedState,
                )

            val expected = "Check out this feed:\n$sharedUrl"
            assertEquals(expected, vm.getDraft())
            assertEquals(expected, draftStore.get("convo-1"))
        }

    @Test
    fun `pendingText is consumed once and does not duplicate on recreation`() =
        runTest {
            val sharedUrl = "https://bsky.app/profile/did:plc:bob/lists/3klist"
            val savedState =
                SavedStateHandle(
                    mapOf(
                        "convoId" to "convo-1",
                        "pendingText" to sharedUrl,
                    ),
                )
            val firstVm =
                BskyConversationViewModel(
                    repository = fakeRepository,
                    profileRepository = profileRepository,
                    postLookupRepository = postLookupRepository,
                    chatEventBus = chatEventBus,
                    draftStore = draftStore,
                    currentConvoTracker = currentConvoTracker,
                    atProtoClient = atProtoClient,
                    savedStateHandle = savedState,
                )
            assertEquals(sharedUrl, firstVm.getDraft())

            val recreatedVm =
                BskyConversationViewModel(
                    repository = fakeRepository,
                    profileRepository = profileRepository,
                    postLookupRepository = postLookupRepository,
                    chatEventBus = chatEventBus,
                    draftStore = draftStore,
                    currentConvoTracker = currentConvoTracker,
                    atProtoClient = atProtoClient,
                    savedStateHandle = savedState,
                )
            assertEquals(sharedUrl, recreatedVm.getDraft())
            assertEquals(sharedUrl, draftStore.get("convo-1"))
        }
}
