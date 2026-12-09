package blue.catbird.ui.outbox

import blue.catbird.data.auth.AccountManager
import blue.catbird.data.local.entities.OutboxActionType
import blue.catbird.data.local.entities.OutboxEntity
import blue.catbird.data.local.entities.OutboxStatus
import blue.catbird.data.outbox.OutboxManager
import blue.catbird.network.NetworkMonitor
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OutboxStatusViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val outboxManager = mockk<OutboxManager>(relaxed = true)
    private val networkMonitor = mockk<NetworkMonitor>(relaxed = true)
    private val accountManager = mockk<AccountManager>(relaxed = true)
    private val json = Json { ignoreUnknownKeys = true }

    private val isOnlineFlow = MutableStateFlow(true)
    private val currentDidFlow = MutableStateFlow<String?>(null)

    private val alicePending = MutableStateFlow(2)
    private val aliceEntities = MutableStateFlow(
        listOf(
            OutboxEntity(
                id = "alice-1",
                ownerDid = "did:plc:alice",
                actionType = OutboxActionType.CREATE_POST,
                payloadJson = """{"text":"Alice queued post"}""",
                createdAt = 1L,
                scheduledAt = 1L,
                status = OutboxStatus.PENDING,
                retryCount = 0,
                idempotencyKey = "k-alice-1",
            )
        )
    )

    private val bobPending = MutableStateFlow(0)
    private val bobEntities = MutableStateFlow(
        listOf(
            OutboxEntity(
                id = "bob-1",
                ownerDid = "did:plc:bob",
                actionType = OutboxActionType.LIKE_POST,
                payloadJson = """{"postUri":"at://did:plc:x/app.bsky.feed.post/1"}""",
                createdAt = 2L,
                scheduledAt = 2L,
                status = OutboxStatus.FAILED_TERMINAL,
                retryCount = 5,
                errorMessage = "Bad request",
                idempotencyKey = "k-bob-1",
            )
        )
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { networkMonitor.isOnline } returns isOnlineFlow
        every { networkMonitor.isCurrentlyOnline() } answers { isOnlineFlow.value }
        every { accountManager.currentDid } returns currentDidFlow
        every { outboxManager.observePendingCount("did:plc:alice") } returns alicePending
        every { outboxManager.observeOutbox("did:plc:alice") } returns aliceEntities
        every { outboxManager.observePendingCount("did:plc:bob") } returns bobPending
        every { outboxManager.observeOutbox("did:plc:bob") } returns bobEntities
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `cold start signed out rebinds on sign-in, switches cleanly between accounts, and clears on sign-out`() = runTest {
        val vm = OutboxStatusViewModel(
            outboxManager = outboxManager,
            networkMonitor = networkMonitor,
            accountManager = accountManager,
            json = json,
        )
        val collectJob = launch { vm.uiState.collect {} }
        advanceUntilIdle()

        // Signed-out cold start: empty, never queries anonymous/null
        assertEquals(0, vm.uiState.value.pendingCount)
        assertEquals(0, vm.uiState.value.failedCount)
        assertTrue(vm.uiState.value.items.isEmpty())
        assertFalse(vm.uiState.value.shouldShowBar)
        verify(exactly = 0) { outboxManager.observeOutbox(null) }
        verify(exactly = 0) { outboxManager.observePendingCount(null) }

        // Sign in as Alice -> immediately observes Alice's outbox
        currentDidFlow.value = "did:plc:alice"
        advanceUntilIdle()

        assertEquals(2, vm.uiState.value.pendingCount)
        assertEquals(0, vm.uiState.value.failedCount)
        assertEquals(listOf("alice-1"), vm.uiState.value.items.map { it.id })
        assertEquals("Alice queued post", vm.uiState.value.items.first().preview)
        assertTrue(vm.uiState.value.shouldShowBar)

        // Switch account to Bob -> switches to Bob's failed item, zero Alice leakage
        currentDidFlow.value = "did:plc:bob"
        advanceUntilIdle()

        assertEquals(0, vm.uiState.value.pendingCount)
        assertEquals(1, vm.uiState.value.failedCount)
        assertEquals(listOf("bob-1"), vm.uiState.value.items.map { it.id })
        assertTrue(vm.uiState.value.shouldShowBar)

        // Sign out -> clears queue cleanly
        currentDidFlow.value = null
        advanceUntilIdle()

        assertEquals(0, vm.uiState.value.pendingCount)
        assertEquals(0, vm.uiState.value.failedCount)
        assertTrue(vm.uiState.value.items.isEmpty())
        assertFalse(vm.uiState.value.shouldShowBar)

        collectJob.cancel()
    }
}
