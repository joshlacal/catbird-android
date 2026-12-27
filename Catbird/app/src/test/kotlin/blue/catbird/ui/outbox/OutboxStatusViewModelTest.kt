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
    private val aliceEntities =
        MutableStateFlow(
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
                ),
            ),
        )

    private val bobPending = MutableStateFlow(0)
    private val bobEntities =
        MutableStateFlow(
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
                ),
            ),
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
    fun `cold start signed out rebinds on sign-in, switches cleanly between accounts, and clears on sign-out`() =
        runTest {
            val vm =
                OutboxStatusViewModel(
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
            assertTrue(
                vm.uiState.value.items
                    .isEmpty(),
            )
            assertFalse(vm.uiState.value.shouldShowBar)
            verify(exactly = 0) { outboxManager.observeOutbox(null) }
            verify(exactly = 0) { outboxManager.observePendingCount(null) }

            // Sign in as Alice -> immediately observes Alice's outbox
            currentDidFlow.value = "did:plc:alice"
            advanceUntilIdle()

            assertEquals(2, vm.uiState.value.pendingCount)
            assertEquals(0, vm.uiState.value.failedCount)
            assertEquals(
                listOf("alice-1"),
                vm.uiState.value.items
                    .map { it.id },
            )
            assertEquals(
                "Alice queued post",
                vm.uiState.value.items
                    .first()
                    .preview,
            )
            assertTrue(vm.uiState.value.shouldShowBar)

            // Switch account to Bob -> switches to Bob's failed item, zero Alice leakage
            currentDidFlow.value = "did:plc:bob"
            advanceUntilIdle()

            assertEquals(0, vm.uiState.value.pendingCount)
            assertEquals(1, vm.uiState.value.failedCount)
            assertEquals(
                listOf("bob-1"),
                vm.uiState.value.items
                    .map { it.id },
            )
            assertTrue(vm.uiState.value.shouldShowBar)

            // Sign out -> clears queue cleanly
            currentDidFlow.value = null
            advanceUntilIdle()

            assertEquals(0, vm.uiState.value.pendingCount)
            assertEquals(0, vm.uiState.value.failedCount)
            assertTrue(
                vm.uiState.value.items
                    .isEmpty(),
            )
            assertFalse(vm.uiState.value.shouldShowBar)

            collectJob.cancel()
        }

    private fun outboxEntity(
        id: String,
        actionType: OutboxActionType,
        status: OutboxStatus,
        payloadJson: String = """{"text":"Post"}""",
    ): OutboxEntity =
        OutboxEntity(
            id = id,
            ownerDid = "did:plc:alice",
            actionType = actionType,
            payloadJson = payloadJson,
            createdAt = 1L,
            scheduledAt = 1L,
            status = status,
            retryCount = if (status == OutboxStatus.FAILED_TERMINAL) 5 else 1,
            errorMessage = if (status == OutboxStatus.FAILED_TERMINAL) "Post too long" else null,
            idempotencyKey = "k-$id",
        )

    @Test
    fun `canEdit is true only for failed CREATE_POST items and false for pending, in-flight, or non-post actions`() =
        runTest {
            val mixedEntities =
                MutableStateFlow(
                    listOf(
                        outboxEntity("post-terminal", OutboxActionType.CREATE_POST, OutboxStatus.FAILED_TERMINAL),
                        outboxEntity("post-retryable", OutboxActionType.CREATE_POST, OutboxStatus.FAILED_RETRYABLE),
                        outboxEntity("post-pending", OutboxActionType.CREATE_POST, OutboxStatus.PENDING),
                        outboxEntity("post-inflight", OutboxActionType.CREATE_POST, OutboxStatus.IN_FLIGHT),
                        outboxEntity(
                            "like-failed",
                            OutboxActionType.LIKE_POST,
                            OutboxStatus.FAILED_TERMINAL,
                            """{"postUri":"at://did:plc:x/app.bsky.feed.post/1"}""",
                        ),
                        outboxEntity(
                            "dm-failed",
                            OutboxActionType.SEND_BSKY_DM,
                            OutboxStatus.FAILED_TERMINAL,
                            """{"conversationId":"c1","text":"hi"}""",
                        ),
                    ),
                )
            every { outboxManager.observeOutbox("did:plc:alice") } returns mixedEntities

            val vm =
                OutboxStatusViewModel(
                    outboxManager = outboxManager,
                    networkMonitor = networkMonitor,
                    accountManager = accountManager,
                    json = json,
                )
            val collectJob = launch { vm.uiState.collect {} }
            currentDidFlow.value = "did:plc:alice"
            advanceUntilIdle()

            val byId =
                vm.uiState.value.items
                    .associateBy { it.id }
            assertTrue(byId.getValue("post-terminal").canEdit)
            assertTrue(byId.getValue("post-retryable").canEdit)
            assertFalse(byId.getValue("post-pending").canEdit)
            assertFalse(byId.getValue("post-inflight").canEdit)
            assertFalse(byId.getValue("like-failed").canEdit)
            assertFalse(byId.getValue("dm-failed").canEdit)

            collectJob.cancel()
        }

    @Test
    fun `auth failures are flagged, legacy raw messages are sanitized, and retryAllFailed skips auth items`() =
        runTest {
            val mixedEntities =
                MutableStateFlow(
                    listOf(
                        OutboxEntity(
                            id = "auth-1",
                            ownerDid = "did:plc:alice",
                            actionType = OutboxActionType.CREATE_POST,
                            payloadJson = """{"text":"Needs sign in"}""",
                            createdAt = 1L,
                            scheduledAt = 1L,
                            status = OutboxStatus.FAILED_TERMINAL,
                            retryCount = 1,
                            errorMessage = "Your session expired. Please sign in again to continue.",
                            idempotencyKey = "k-auth-1",
                        ),
                        OutboxEntity(
                            id = "net-1",
                            ownerDid = "did:plc:alice",
                            actionType = OutboxActionType.CREATE_POST,
                            payloadJson = """{"text":"Server hiccup"}""",
                            createdAt = 2L,
                            scheduledAt = 2L,
                            status = OutboxStatus.FAILED_TERMINAL,
                            retryCount = 2,
                            errorMessage = "java.io.IOException: HTTP 500 internal error",
                            idempotencyKey = "k-net-1",
                        ),
                    ),
                )
            every { outboxManager.observeOutbox("did:plc:alice") } returns mixedEntities
            every { outboxManager.observePendingCount("did:plc:alice") } returns MutableStateFlow(0)

            val vm =
                OutboxStatusViewModel(
                    outboxManager = outboxManager,
                    networkMonitor = networkMonitor,
                    accountManager = accountManager,
                    json = json,
                )
            val collectJob = launch { vm.uiState.collect {} }
            currentDidFlow.value = "did:plc:alice"
            advanceUntilIdle()

            val items = vm.uiState.value.items
            val authItem = items.first { it.id == "auth-1" }
            val netItem = items.first { it.id == "net-1" }

            assertTrue(authItem.isAuthError)
            assertFalse(netItem.isAuthError)
            assertFalse(netItem.errorMessage!!.contains("java.io.IOException"))
            assertFalse(netItem.errorMessage!!.contains("HTTP 500"))

            vm.retryAllFailed()
            advanceUntilIdle()

            io.mockk.coVerify(exactly = 0) { outboxManager.retryAction("auth-1") }
            io.mockk.coVerify(exactly = 1) { outboxManager.retryAction("net-1") }

            collectJob.cancel()
        }
}
