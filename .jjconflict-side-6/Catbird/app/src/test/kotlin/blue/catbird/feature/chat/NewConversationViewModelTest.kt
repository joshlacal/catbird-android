package blue.catbird.feature.chat

import blue.catbird.data.repository.FakeBlueskyConversationRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.ConvoAvailability
import blue.catbird.domain.model.TypeaheadProfile
import blue.catbird.mls.MLSClient
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.coVerify
import io.mockk.verify
import blue.catbird.mls.DirectRequestRepository
import blue.catbird.mls.DirectRequestOutcome
import blue.catbird.data.local.db.entity.DirectRequestDraftEntity
import androidx.lifecycle.SavedStateHandle
import org.junit.Assert.assertFalse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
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
class NewConversationViewModelTest {

  private val testDispatcher = StandardTestDispatcher()
  private lateinit var searchRepo: SearchRepository
  private lateinit var bskyRepo: FakeBlueskyConversationRepository
  private lateinit var mlsClient: MLSClient
  private lateinit var vm: NewConversationViewModel
  private lateinit var requests: DirectRequestRepository

  @Before
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
    searchRepo = mockk(relaxed = true)
    bskyRepo = FakeBlueskyConversationRepository()
    mlsClient = mockk(relaxed = true)
    requests = ordinaryConversationRequests()
    coEvery { requests.createDraft(any(), any(), any()) } answers {
      DirectRequestDraftEntity("did:plc:me", secondArg(), firstArg(), "", updatedAtMs = 1)
    }
    coEvery { requests.editDraft(any(), any(), any()) } returns Unit
    vm = NewConversationViewModel(
      searchRepository = searchRepo,
      blueskyRepository = bskyRepo,
      mlsClient = mlsClient,
      ioDispatcher = testDispatcher,
      directRequests = requests,
      savedStateHandle = androidx.lifecycle.SavedStateHandle(),
    )
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun `setKind switches between MLS and Bluesky mode`() {
    assertEquals(ChatKind.MLS, vm.uiState.value.kind)

    vm.setKind(ChatKind.BLUESKY)
    assertEquals(ChatKind.BLUESKY, vm.uiState.value.kind)
    assertTrue(vm.uiState.value.selectedParticipants.isEmpty())
  }

  @Test
  fun `startBlueskyDm reuses existing convo from availability`() = runTest {
    bskyRepo.availability = ConvoAvailability(
      canChat = true,
      existingConvo = BlueskyConvo(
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
  fun `startBlueskyDm creates new convo when none exists`() = runTest {
    bskyRepo.availability = ConvoAvailability(
      canChat = true,
      existingConvo = null,
    )

    vm.startBlueskyDm("did:plc:charlie")
    advanceUntilIdle()

    assertEquals("new-convo", vm.uiState.value.createdBlueskyConvoId)
  }

  @Test
  fun `startBlueskyDm sets error when cannot chat`() = runTest {
    bskyRepo.availability = ConvoAvailability(
      canChat = false,
      existingConvo = null,
    )

    vm.startBlueskyDm("did:plc:blocked")
    advanceUntilIdle()

    assertNotNull(vm.uiState.value.error)
  }
  @Test
  fun `selecting a recipient and writing a draft never creates remotely`() = runTest {
    vm.selectParticipant(TypeaheadProfile("did:plc:bob", "bob.test", "Bob", null))
    vm.updateFirstMessage("Encrypted introduction")
    advanceUntilIdle()
    coVerify(exactly = 0) { requests.send(any(), any()) }
    verify(exactly = 0) { mlsClient.getClientBridge() }
    assertFalse(vm.uiState.value.requestInputFrozen)
  }

  @Test
  fun `duplicate Send taps coalesce and unknown outcome keeps immutable draft`() = runTest {
    coEvery { requests.send(any(), any()) } returns DirectRequestOutcome.OutcomeUnknown("request-one")
    vm.selectParticipant(TypeaheadProfile("did:plc:bob", "bob.test", "Bob", null))
    vm.updateFirstMessage("Exact original bytes")
    advanceUntilIdle()
    val draftId = vm.uiState.value.requestDraftId!!
    vm.createConversation()
    vm.createConversation()
    advanceUntilIdle()
    coVerify(exactly = 1) { requests.send(draftId, "did:plc:test") }
    assertTrue(vm.uiState.value.requestOutcomeUnknown)
    vm.updateFirstMessage("Must not replace original")
    vm.selectParticipant(TypeaheadProfile("did:plc:eve", "eve.test", "Eve", null))
    assertEquals("Exact original bytes", vm.uiState.value.firstMessage)
    assertEquals(1, vm.uiState.value.selectedParticipants.size)
    vm.createConversation()
    advanceUntilIdle()
    coVerify(exactly = 2) { requests.send(draftId, "did:plc:test") }
    verify(exactly = 0) { mlsClient.getClientBridge() }
  }

  @Test
  fun `recreated composer restores frozen text and resumes the same operation`() = runTest {
    val id = "durable-draft"
    coEvery { requests.draft(id, "did:plc:test") } returns DirectRequestDraftEntity("did:plc:me", id,
      "did:plc:bob", "Kept after restart", phase = "unknown", requestID = "request-one", updatedAtMs = 1)
    coEvery { requests.createDraft("did:plc:bob", id, "did:plc:test") } returns DirectRequestDraftEntity("did:plc:me", id,
      "did:plc:bob", "Kept after restart", phase = "unknown", requestID = "request-one", updatedAtMs = 1)
    coEvery { requests.send(id, "did:plc:test") } returns DirectRequestOutcome.RequestSent("conversation-one", "message-one", "request-one")
    val restored = NewConversationViewModel(searchRepo, bskyRepo, mlsClient, testDispatcher,
      requests, SavedStateHandle(mapOf("directRequestDraftId" to id)))
    advanceUntilIdle()
    assertEquals("Kept after restart", restored.uiState.value.firstMessage)
    assertTrue(restored.uiState.value.requestInputFrozen)
    restored.createConversation()
    advanceUntilIdle()
    coVerify(exactly = 1) { requests.send(id, "did:plc:test") }
    coVerify(exactly = 0) { requests.editDraft(id, any(), any()) }
    assertEquals("conversation-one", restored.uiState.value.createdConversationId)
  }

  @Test fun `invitation note keeps its recipient and existing direct requires separate send`() = runTest {
    val id = "note-draft"
    val draft = DirectRequestDraftEntity("did:plc:test", id, "did:plc:bob", "Join our group",
      updatedAtMs = 1, invitationJSON = "{}")
    coEvery { requests.draft(id, "did:plc:test") } returns draft
    coEvery { requests.createDraft("did:plc:bob", id, "did:plc:test") } returns draft
    coEvery { requests.send(id, "did:plc:test") } returns DirectRequestOutcome.ExistingDirect("existing-direct", false)
    val restored = NewConversationViewModel(searchRepo, bskyRepo, mlsClient, testDispatcher,
      requests, SavedStateHandle(mapOf("directRequestDraftId" to id)))
    advanceUntilIdle()
    restored.setKind(ChatKind.BLUESKY)
    restored.selectParticipant(TypeaheadProfile("did:plc:eve", "eve.test", "Eve", null))
    restored.removeParticipant("did:plc:bob")
    assertEquals(ChatKind.MLS, restored.uiState.value.kind)
    assertEquals("did:plc:bob", restored.uiState.value.requestRecipientDid)
    restored.createConversation()
    advanceUntilIdle()
    assertEquals(null, restored.uiState.value.createdConversationId)
    assertEquals("existing-direct", restored.uiState.value.existingDirectId)
    coVerify(exactly = 0) { requests.sendInvitationNote(any(), any()) }
    coEvery { requests.sendInvitationNote(id, "did:plc:test") } throws IllegalStateException("Unknown outcome")
    coEvery { requests.draft(id, "did:plc:test") } returns draft.copy(phase = "noteUnknown", conversationID = "existing-direct")
    restored.sendInvitationNote()
    advanceUntilIdle()
    restored.sendInvitationNote()
    advanceUntilIdle()
    coVerify(exactly = 1) { requests.sendInvitationNote(id, "did:plc:test") }
    assertTrue(restored.uiState.value.noteOutcomeUnknown)
    restored.openExistingDirect()
    assertEquals("existing-direct", restored.uiState.value.createdConversationId)
  }

}
