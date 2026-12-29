package blue.catbird.data.auth

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AccountManagerTest {
    private val gatewayStore = mockk<AndroidGatewaySessionStore>(relaxed = true)
    private val sessionManager = mockk<SessionManager>(relaxed = true)

    @Test
    fun `constructing the account registry performs no credential IO`() {
        AccountManager(gatewayStore, sessionManager)
        coVerify(exactly = 0) { gatewayStore.getAllDids() }
        coVerify(exactly = 0) { gatewayStore.getCurrentDid() }
        io.mockk.verify(exactly = 0) { sessionManager.getAccountsMetadata() }
    }

    @Test
    fun `accounts reflect gateway dids`() =
        runTest {
            coEvery { gatewayStore.getAllDids() } returns listOf("did:plc:a", "did:plc:b")
            coEvery { gatewayStore.getCurrentDid() } returns "did:plc:a"
            every { sessionManager.getAccountsMetadata() } returns
                mapOf(
                    "did:plc:a" to ("alice.bsky.social" to null),
                )

            val manager = AccountManager(gatewayStore, sessionManager)
            manager.refresh()
            assertEquals(2, manager.accounts.value.size)
            assertEquals("alice.bsky.social", manager.accounts.value[0].handle)
            assertEquals("did:plc:a", manager.currentDid.value)
        }

    @Test
    fun `upsertAccount adds and updates metadata`() =
        runTest {
            coEvery { gatewayStore.getAllDids() } returns emptyList()
            val manager = AccountManager(gatewayStore, sessionManager)
            manager.refresh()

            manager.upsertAccount("did:plc:a", handle = "alice.bsky.social")

            assertEquals(1, manager.accounts.value.size)
            assertEquals("alice.bsky.social", manager.accounts.value[0].handle)
        }

    @Test
    fun `accounts load persisted displayName and fallback to null when absent`() =
        runTest {
            coEvery { gatewayStore.getAllDids() } returns listOf("did:plc:a", "did:plc:b")
            coEvery { gatewayStore.getCurrentDid() } returns "did:plc:a"
            every { sessionManager.getAccountsMetadata() } returns
                mapOf(
                    "did:plc:a" to ("alice.bsky.social" to "https://cdn/a.jpg"),
                    "did:plc:b" to ("bob.bsky.social" to null),
                )
            every { sessionManager.getAccountDisplayNames() } returns
                mapOf(
                    "did:plc:a" to "Alice Lin",
                )

            val manager = AccountManager(gatewayStore, sessionManager)
            manager.refresh()

            assertEquals("Alice Lin", manager.accounts.value[0].displayName)
            assertNull(manager.accounts.value[1].displayName)
        }

    @Test
    fun `upsertAccount persists and preserves displayName across partial updates`() =
        runTest {
            coEvery { gatewayStore.getAllDids() } returns emptyList()
            val manager = AccountManager(gatewayStore, sessionManager)
            manager.refresh()

            manager.upsertAccount(
                did = "did:plc:a",
                handle = "alice.bsky.social",
                displayName = "Alice Lin",
            )
            assertEquals("Alice Lin", manager.accounts.value[0].displayName)

            manager.upsertAccount(
                did = "did:plc:a",
                avatarUrl = "https://cdn/new.jpg",
            )
            assertEquals("Alice Lin", manager.accounts.value[0].displayName)
            assertEquals("alice.bsky.social", manager.accounts.value[0].handle)
            assertEquals("https://cdn/new.jpg", manager.accounts.value[0].avatarUrl)
        }

    @Test
    fun `removeAccount removes only target`() =
        runTest {
            coEvery { gatewayStore.getAllDids() } returns listOf("did:plc:a", "did:plc:b")
            coEvery { gatewayStore.getCurrentDid() } returns "did:plc:a"
            val manager = AccountManager(gatewayStore, sessionManager)
            manager.refresh()

            manager.removeAccount("did:plc:a")

            assertEquals(1, manager.accounts.value.size)
            assertEquals("did:plc:b", manager.accounts.value[0].did)
            // Current pointer advanced to the remaining account
            coVerify { gatewayStore.setCurrentDid("did:plc:b") }
        }

    @Test
    fun `setCurrent updates the pointer`() =
        runTest {
            coEvery { gatewayStore.getAllDids() } returns listOf("did:plc:a", "did:plc:b")
            val manager = AccountManager(gatewayStore, sessionManager)
            manager.refresh()

            manager.setCurrent("did:plc:b")

            assertEquals("did:plc:b", manager.currentDid.value)
        }

    @Test
    fun `degrades cleanly to empty state when encrypted store fails closed on refresh`() =
        runTest {
            coEvery { gatewayStore.getAllDids() } throws EncryptedStoreException("AndroidKeyStore unavailable")

            val manager = AccountManager(gatewayStore, sessionManager)
            manager.refresh()

            assertEquals(emptyList<Account>(), manager.accounts.value)
            assertNull(manager.currentDid.value)
        }

    @Test
    fun `degrades cleanly to empty state when SessionManager fails closed on refresh`() =
        runTest {
            coEvery { gatewayStore.getAllDids() } returns listOf("did:plc:a")
            coEvery { gatewayStore.getCurrentDid() } returns "did:plc:a"
            every { sessionManager.getAccountsMetadata() } throws EncryptedStoreException("AndroidKeyStore unavailable")

            val manager = AccountManager(gatewayStore, sessionManager)
            manager.refresh()

            assertEquals(emptyList<Account>(), manager.accounts.value)
            assertNull(manager.currentDid.value)
        }
}
