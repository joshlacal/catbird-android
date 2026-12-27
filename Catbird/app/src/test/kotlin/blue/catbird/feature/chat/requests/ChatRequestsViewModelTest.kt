package blue.catbird.feature.chat.requests

import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.chat.ChatEventBus
import blue.catbird.data.chat.UnreadCountsHolder
import blue.catbird.data.repository.FakeBlueskyConversationRepository
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.domain.model.ReportSubject
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatRequestsViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private val testScope = TestScope(testDispatcher)

    private lateinit var fakeRepo: FakeBlueskyConversationRepository
    private lateinit var profileRepo: ProfileRepository
    private lateinit var moderationRepo: ModerationRepository
    private lateinit var unreadCountsHolder: UnreadCountsHolder
    private lateinit var sessionManager: SessionManager
    private lateinit var bus: ChatEventBus
    private lateinit var vm: ChatRequestsViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fakeRepo = FakeBlueskyConversationRepository()
        profileRepo = mockk(relaxed = true)
        moderationRepo = mockk(relaxed = true)
        sessionManager = mockk(relaxed = true)
        every { sessionManager.getSession() } returns
            SessionData(did = "did:plc:me", email = null, handle = "me.bsky.social")
        bus =
            ChatEventBus(
                repo = fakeRepo,
                sessionManager = sessionManager,
                scope = testScope,
                dispatcher = testDispatcher,
            )
        unreadCountsHolder =
            UnreadCountsHolder(
                repo = fakeRepo,
                bus = bus,
                scope = testScope,
            )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(): ChatRequestsViewModel =
        ChatRequestsViewModel(
            repository = fakeRepo,
            profileRepository = profileRepo,
            moderationRepository = moderationRepo,
            unreadCountsHolder = unreadCountsHolder,
            chatEventBus = bus,
            sessionManager = sessionManager,
        )

    @Test
    fun `refresh loads requests into state`() =
        runTest {
            fakeRepo.requests =
                listOf(
                    BlueskyConvo(
                        id = "r1",
                        rev = "1",
                        members = emptyList(),
                        lastMessage = null,
                        unreadCount = 1,
                        muted = false,
                        status = "request",
                    ),
                )

            vm = createViewModel()
            advanceUntilIdle()

            val requests = vm.uiState.value.requests
            assertEquals(1, requests.size)
            assertEquals("r1", requests[0].id)
            assertTrue(vm.uiState.value.hasUnread)
        }

    @Test
    fun `accept optimistically removes request and sets snackbar`() =
        runTest {
            fakeRepo.requests =
                listOf(
                    BlueskyConvo(
                        id = "r1",
                        rev = "1",
                        members = emptyList(),
                        lastMessage = null,
                        unreadCount = 1,
                        muted = false,
                        status = "request",
                    ),
                )

            vm = createViewModel()
            advanceUntilIdle()

            vm.accept("r1")
            assertTrue(
                vm.uiState.value.requests
                    .isEmpty(),
            )

            advanceUntilIdle()
            assertNotNull(vm.uiState.value.snackbarMessage)
        }

    @Test
    fun `reject optimistically removes request`() =
        runTest {
            fakeRepo.requests =
                listOf(
                    BlueskyConvo(
                        id = "r1",
                        rev = "1",
                        members = emptyList(),
                        lastMessage = null,
                        unreadCount = 1,
                        muted = false,
                        status = "request",
                    ),
                )

            vm = createViewModel()
            advanceUntilIdle()

            vm.reject("r1")
            assertTrue(
                vm.uiState.value.requests
                    .isEmpty(),
            )

            advanceUntilIdle()
            assertNotNull(vm.uiState.value.snackbarMessage)
        }

    @Test
    fun `uiState exposes currentUserDid from SessionManager`() =
        runTest {
            vm = createViewModel()
            advanceUntilIdle()

            assertEquals("did:plc:me", vm.uiState.value.currentUserDid)
        }

    @Test
    fun `rejectAndBlock aborts without calling blockUser when target DID equals currentUserDid`() =
        runTest {
            fakeRepo.requests =
                listOf(
                    BlueskyConvo(
                        id = "r1",
                        rev = "1",
                        members =
                            listOf(
                                BlueskyProfile("did:plc:me", "me.bsky.social", "Me", null),
                                BlueskyProfile("did:plc:requester", "req.bsky.social", "Requester", null),
                            ),
                        lastMessage = null,
                        unreadCount = 1,
                        muted = false,
                        status = "request",
                    ),
                )

            vm = createViewModel()
            advanceUntilIdle()

            vm.rejectAndBlock("r1", "did:plc:me")
            advanceUntilIdle()

            coVerify(exactly = 0) { profileRepo.blockUser(any()) }
            assertEquals(1, vm.uiState.value.requests.size)
            assertNotNull(vm.uiState.value.error)
        }

    @Test
    fun `report aborts without calling createReport when target DID equals currentUserDid`() =
        runTest {
            vm = createViewModel()
            advanceUntilIdle()

            vm.report("r1", "did:plc:me", "com.atproto.moderation.defs#reasonSpam", "details")
            advanceUntilIdle()

            assertNotNull(vm.uiState.value.error)
            coVerify(exactly = 0) {
                moderationRepo.createReport(
                    reasonType = any<String>(),
                    subject = any<ReportSubject>(),
                    reason = any<String>(),
                    labelerDid = any(),
                )
            }
        }

    @Test
    fun `rejectAndBlock blocks partner DID and removes request`() =
        runTest {
            coEvery {
                profileRepo.blockUser("did:plc:requester")
            } returns Result.success("at://did:plc:me/app.bsky.graph.block/1")
            fakeRepo.requests =
                listOf(
                    BlueskyConvo(
                        id = "r1",
                        rev = "1",
                        members =
                            listOf(
                                BlueskyProfile("did:plc:me", "me.bsky.social", "Me", null),
                                BlueskyProfile("did:plc:requester", "req.bsky.social", "Requester", null),
                            ),
                        lastMessage = null,
                        unreadCount = 1,
                        muted = false,
                        status = "request",
                    ),
                )

            vm = createViewModel()
            advanceUntilIdle()

            vm.rejectAndBlock("r1", "did:plc:requester")
            advanceUntilIdle()

            coVerify(exactly = 1) { profileRepo.blockUser("did:plc:requester") }
            assertTrue(
                vm.uiState.value.requests
                    .isEmpty(),
            )
            assertEquals("Account blocked and request removed", vm.uiState.value.snackbarMessage)
        }

    @Test
    fun `report submits Account report for partner DID`() =
        runTest {
            coEvery {
                moderationRepo.createReport(
                    reasonType = "com.atproto.moderation.defs#reasonSpam",
                    subject = ReportSubject.Account(did = "did:plc:requester"),
                    reason = "spam",
                )
            } returns Result.success(Unit)

            vm = createViewModel()
            advanceUntilIdle()

            vm.report("r1", "did:plc:requester", "com.atproto.moderation.defs#reasonSpam", "spam")
            advanceUntilIdle()

            coVerify(exactly = 1) {
                moderationRepo.createReport(
                    reasonType = "com.atproto.moderation.defs#reasonSpam",
                    subject = ReportSubject.Account(did = "did:plc:requester"),
                    reason = "spam",
                )
            }
            assertEquals("Report submitted", vm.uiState.value.snackbarMessage)
        }
}
