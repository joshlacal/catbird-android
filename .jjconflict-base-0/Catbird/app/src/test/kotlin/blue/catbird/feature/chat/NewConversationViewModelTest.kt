package blue.catbird.feature.chat

import blue.catbird.data.repository.FakeBlueskyConversationRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.ConvoAvailability
import blue.catbird.domain.model.TypeaheadProfile
import blue.catbird.mls.MLSClient
import io.mockk.coEvery
import io.mockk.mockk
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

  @Before
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
    searchRepo = mockk(relaxed = true)
    bskyRepo = FakeBlueskyConversationRepository()
    mlsClient = mockk(relaxed = true)
    vm = NewConversationViewModel(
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
}
