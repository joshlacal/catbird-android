package blue.catbird.feature.chat

import blue.catbird.data.repository.FakeBlueskyConversationRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.ConvoAvailability
import blue.catbird.domain.model.ProfileView
import blue.catbird.domain.model.TypeaheadProfile
import blue.catbird.mls.EncryptedChatCopy
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.SpacesEligibilityStatus
import blue.catbird.mls.SpacesUnavailableReason
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NewConversationViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var searchRepo: SearchRepository
    private lateinit var bskyRepo: FakeBlueskyConversationRepository
    private lateinit var mlsClient: MLSClient
    private lateinit var vm: NewConversationViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        searchRepo = mockk(relaxed = true)
        bskyRepo = FakeBlueskyConversationRepository()
        mlsClient = mockk(relaxed = true)
        vm =
            NewConversationViewModel(
                searchRepository = searchRepo,
                blueskyRepository = bskyRepo,
                mlsClient = mlsClient,
                ioDispatcher = testDispatcher,
            )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `profile recipient follows available transport until removed and never starts automatically`() =
        runTest {
            val did = "did:plc:charlie"
            val profile = ProfileView(did, "charlie.test", "Charlie", null, null)
            coEvery { searchRepo.getProfiles(listOf(did)) } returns Result.success(listOf(profile))
            val vm = availabilityVm(MutableStateFlow(false), MutableStateFlow(eligible))

            vm.preselectRecipient(did)
            advanceUntilIdle()

            assertEquals(ChatKind.BLUESKY, vm.uiState.value.kind)
            assertEquals(
                profile.displayName,
                vm.uiState.value.selectedParticipants
                    .single()
                    .displayName,
            )
            assertEquals(null, vm.uiState.value.createdBlueskyConvoId)
            assertEquals(null, vm.uiState.value.createdConversationId)
            vm.setKind(ChatKind.MLS)
            assertEquals(
                did,
                vm.uiState.value.selectedParticipants
                    .single()
                    .did,
            )
            vm.removeParticipant(did)
            vm.preselectRecipient(did)
            assertTrue(
                vm.uiState.value.selectedParticipants
                    .isEmpty(),
            )
        }

    @Test
    fun `setKind switches between MLS and Bluesky mode`() {
        assertEquals(ChatKind.MLS, vm.uiState.value.kind)

        vm.setKind(ChatKind.BLUESKY)
        assertEquals(ChatKind.BLUESKY, vm.uiState.value.kind)
        assertTrue(
            vm.uiState.value.selectedParticipants
                .isEmpty(),
        )
    }

    @Test
    fun `startBlueskyDm reuses existing convo from availability`() =
        runTest {
            bskyRepo.availability =
                ConvoAvailability(
                    canChat = true,
                    existingConvo =
                        BlueskyConvo(
                            id = "c42",
                            rev = "1",
                            members = emptyList(),
                            lastMessage = null,
                            unreadCount = 0,
                            muted = false,
                            status = "accepted",
                        ),
                )

            vm.startBlueskyDm("did:plc:bob")
            advanceUntilIdle()

            assertEquals("c42", vm.uiState.value.createdBlueskyConvoId)
        }

    @Test
    fun `startBlueskyDm creates new convo when none exists`() =
        runTest {
            bskyRepo.availability =
                ConvoAvailability(
                    canChat = true,
                    existingConvo = null,
                )

            vm.startBlueskyDm("did:plc:charlie")
            advanceUntilIdle()

            assertEquals("new-convo", vm.uiState.value.createdBlueskyConvoId)
        }

    @Test
    fun `startBlueskyDm sets error when cannot chat`() =
        runTest {
            bskyRepo.availability =
                ConvoAvailability(
                    canChat = false,
                    existingConvo = null,
                )

            vm.startBlueskyDm("did:plc:blocked")
            advanceUntilIdle()

            assertNotNull(vm.uiState.value.error)
        }

    private val eligible =
        SpacesEligibilityStatus(
            eligible = true,
            reason = SpacesUnavailableReason.Available,
            blueskyDmsAvailable = true,
            userMessage = "",
        )
    private val unsupported =
        SpacesEligibilityStatus(
            eligible = false,
            reason = SpacesUnavailableReason.PdsDoesNotSupportSpaces,
            blueskyDmsAvailable = true,
            userMessage = "ATProto Spaces is required for encrypted MLS chat. Bluesky DMs remain active.",
        )

    private fun availabilityVm(
        enabled: MutableStateFlow<Boolean>,
        status: MutableStateFlow<SpacesEligibilityStatus>,
    ): NewConversationViewModel {
        val manager: MlsSdkManager = mockk(relaxed = true)
        every { manager.mlsEnabledFlow } returns enabled
        every { manager.spacesStatusFlow } returns status
        return NewConversationViewModel(
            searchRepository = searchRepo,
            blueskyRepository = bskyRepo,
            mlsClient = mlsClient,
            ioDispatcher = testDispatcher,
            mlsSdkManager = manager,
        )
    }

    @Test
    fun `new chat defaults to Bluesky DM with a visible reason when encrypted chat is off`() =
        runTest {
            val vm = availabilityVm(MutableStateFlow(false), MutableStateFlow(eligible))
            advanceUntilIdle()

            val state = vm.uiState.value
            assertEquals(ChatKind.BLUESKY, state.kind)
            assertFalse(state.encryptedAvailable)
            assertEquals(ENCRYPTED_CHAT_OFF_MESSAGE, state.encryptedUnavailableMessage)
        }

    @Test
    fun `new chat defaults to Bluesky DM when the account server lacks Spaces`() =
        runTest {
            val vm = availabilityVm(MutableStateFlow(true), MutableStateFlow(unsupported))
            advanceUntilIdle()

            assertEquals(ChatKind.BLUESKY, vm.uiState.value.kind)
            assertEquals(EncryptedChatCopy.eligibilityMessage(unsupported), vm.uiState.value.encryptedUnavailableMessage)
        }

    @Test
    fun `new chat defaults to Encrypted once eligibility resolves before the user commits`() =
        runTest {
            val status = MutableStateFlow(unsupported)
            val vm = availabilityVm(MutableStateFlow(true), status)
            advanceUntilIdle()
            assertEquals(ChatKind.BLUESKY, vm.uiState.value.kind)

            status.value = eligible
            advanceUntilIdle()

            assertEquals(ChatKind.MLS, vm.uiState.value.kind)
            assertTrue(vm.uiState.value.encryptedAvailable)
        }

    @Test
    fun `availability never switches the chat type after the user picked one`() =
        runTest {
            val status = MutableStateFlow(eligible)
            val vm = availabilityVm(MutableStateFlow(true), status)
            advanceUntilIdle()
            vm.setKind(ChatKind.MLS)

            status.value = unsupported
            advanceUntilIdle()

            assertEquals("no silent fallback from encrypted to unencrypted", ChatKind.MLS, vm.uiState.value.kind)
            assertFalse(vm.uiState.value.encryptedAvailable)
        }

    @Test
    fun `typing a search commits the current type`() =
        runTest {
            val status = MutableStateFlow(unsupported)
            val vm = availabilityVm(MutableStateFlow(true), status)
            advanceUntilIdle()
            vm.updateQuery("al")

            status.value = eligible
            advanceUntilIdle()

            assertEquals(ChatKind.BLUESKY, vm.uiState.value.kind)
        }

    @Test
    fun `creating an encrypted chat while unavailable shows the reason and never calls the engine`() =
        runTest {
            val status = MutableStateFlow(eligible)
            val vm = availabilityVm(MutableStateFlow(true), status)
            advanceUntilIdle()
            vm.setKind(ChatKind.MLS)
            vm.selectParticipant(TypeaheadProfile(did = "did:plc:bob", handle = "bob.test", displayName = null, avatarUrl = null))
            status.value = unsupported
            advanceUntilIdle()

            vm.createConversation()
            advanceUntilIdle()

            assertEquals(EncryptedChatCopy.eligibilityMessage(unsupported), vm.uiState.value.error)
            coVerify(exactly = 0) { mlsClient.createConversation(any(), any()) }
        }

    @Test
    fun `encrypted chat creation failure shows plain copy, not the exception text`() =
        runTest {
            coEvery { mlsClient.createConversation(any(), any()) } throws IllegalStateException("KeyPackageFetch: 404 for did:plc:bob")
            vm.selectParticipant(TypeaheadProfile(did = "did:plc:bob", handle = "bob.test", displayName = null, avatarUrl = null))

            vm.createConversation()
            advanceUntilIdle()

            assertEquals(CREATE_ENCRYPTED_FAILED_MESSAGE, vm.uiState.value.error)
        }
}
