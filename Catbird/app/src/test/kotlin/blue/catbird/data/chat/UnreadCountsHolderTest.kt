package blue.catbird.data.chat

import blue.catbird.data.auth.AccountManager
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.data.repository.FakeBlueskyConversationRepository
import blue.catbird.domain.model.UnreadCounts
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UnreadCountsHolderTest {
    private lateinit var fakeRepo: FakeBlueskyConversationRepository
    private lateinit var sessionManager: SessionManager

    @Before
    fun setUp() {
        fakeRepo = FakeBlueskyConversationRepository()
        sessionManager = mockk(relaxed = true)
    }

    private fun createHolder(
        scope: kotlinx.coroutines.CoroutineScope,
        scheduler: kotlinx.coroutines.test.TestCoroutineScheduler,
        repo: BlueskyConversationRepository = fakeRepo,
        accountManager: AccountManager? = null,
    ): UnreadCountsHolder {
        val bus =
            ChatEventBus(
                repo = repo,
                sessionManager = sessionManager,
                scope = scope,
                dispatcher = StandardTestDispatcher(scheduler),
            )
        return UnreadCountsHolder(
            repo = repo,
            bus = bus,
            scope = scope,
            accountManager = accountManager,
        )
    }

    @Test
    fun `signed out startup and refresh wait for account restoration`() =
        runTest {
            val did = MutableStateFlow<String?>(null)
            val manager = mockk<AccountManager>()
            every { manager.currentDid } returns did
            var reads = 0
            val repo =
                object : BlueskyConversationRepository by fakeRepo {
                    override suspend fun getUnreadCounts(): Result<UnreadCounts> {
                        reads++
                        return Result.success(UnreadCounts(3, 1))
                    }
                }
            val holder = createHolder(backgroundScope, testScheduler, repo, manager)
            holder.refresh()
            runCurrent()
            assertEquals(0, reads)
            assertEquals(UnreadCounts(0, 0), holder.counts.value)
            did.value = "did:plc:alice"
            runCurrent()
            assertEquals(1, reads)
            assertEquals(UnreadCounts(3, 1), holder.counts.value)
        }

    @Test
    fun `a late unread response cannot restore the badge after sign out`() =
        runTest {
            val did = MutableStateFlow<String?>("did:plc:alice")
            val manager = mockk<AccountManager>()
            every { manager.currentDid } returns did
            val pending = CompletableDeferred<Unit>()
            var reads = 0
            val repo =
                object : BlueskyConversationRepository by fakeRepo {
                    override suspend fun getUnreadCounts(): Result<UnreadCounts> {
                        reads++
                        pending.await()
                        return Result.success(UnreadCounts(3, 1))
                    }
                }
            val holder = createHolder(backgroundScope, testScheduler, repo, manager)
            runCurrent()
            assertEquals(1, reads)
            did.value = null
            runCurrent()
            pending.complete(Unit)
            runCurrent()
            assertEquals(1, reads)
            assertEquals(UnreadCounts(0, 0), holder.counts.value)
        }

    @Test
    fun `refresh updates unread counts from repo`() =
        runTest {
            val holder = createHolder(backgroundScope, testScheduler)
            fakeRepo.unreadCounts = UnreadCounts(accepted = 7, requests = 3)
            holder.refresh()
            runCurrent()

            assertEquals(7, holder.counts.value.accepted)
            assertEquals(3, holder.counts.value.requests)
        }

    @Test
    fun `optimistic decrement never touches capped counter`() =
        runTest {
            val holder = createHolder(backgroundScope, testScheduler)
            holder.setForTest(UnreadCounts(accepted = 100, requests = 2))

            holder.optimisticConvoRead(status = "accepted")
            assertEquals(100, holder.counts.value.accepted)

            holder.optimisticConvoRead(status = "request")
            assertEquals(1, holder.counts.value.requests)
        }

    @Test
    fun `optimistic decrement reduces count when below cap`() =
        runTest {
            val holder = createHolder(backgroundScope, testScheduler)
            holder.setForTest(UnreadCounts(accepted = 5, requests = 3))

            holder.optimisticConvoRead(status = "accepted")
            assertEquals(4, holder.counts.value.accepted)
            assertEquals(3, holder.counts.value.requests)
        }

    @Test
    fun `switching accounts zeroes the badge, drops the chat cursor and refreshes for the new account`() =
        runTest {
            val currentDid = MutableStateFlow<String?>("did:plc:alice")
            val accountManager = mockk<AccountManager>(relaxed = true)
            every { accountManager.currentDid } returns currentDid
            val bus =
                ChatEventBus(
                    repo = fakeRepo,
                    sessionManager = sessionManager,
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                )
            fakeRepo.unreadCounts = UnreadCounts(accepted = 9, requests = 4)
            val holder =
                UnreadCountsHolder(
                    repo = fakeRepo,
                    bus = bus,
                    scope = backgroundScope,
                    accountManager = accountManager,
                )
            runCurrent()
            assertEquals(9, holder.counts.value.accepted)
            bus.setLatestRevForTest("alice-rev-42")

            // Bob's counts are not fetched yet when the DID flips: the badge must read zero, not Alice's.
            fakeRepo.unreadCounts = UnreadCounts(accepted = 2, requests = 0)
            currentDid.value = "did:plc:bob"
            runCurrent()

            assertNull("Alice's log cursor must not be reused for Bob", bus.latestRev)
            assertEquals(UnreadCounts(accepted = 2, requests = 0), holder.counts.value)
        }

    @Test
    fun `account change zeroes counts before the refresh lands`() =
        runTest {
            val holder = createHolder(backgroundScope, testScheduler)
            holder.setForTest(UnreadCounts(accepted = 9, requests = 4))
            holder.onAccountChanged("did:plc:bob")
            assertEquals(UnreadCounts(accepted = 0, requests = 0), holder.counts.value)
        }

    @Test
    fun `sign-out clears counts and does not refresh`() =
        runTest {
            val holder = createHolder(backgroundScope, testScheduler)
            runCurrent()
            holder.setForTest(UnreadCounts(accepted = 9, requests = 4))
            fakeRepo.unreadCounts = UnreadCounts(accepted = 5, requests = 5)
            holder.onAccountChanged(null)
            runCurrent()
            assertEquals(UnreadCounts(accepted = 0, requests = 0), holder.counts.value)
        }
}
