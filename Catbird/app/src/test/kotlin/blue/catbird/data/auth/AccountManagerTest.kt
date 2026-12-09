package blue.catbird.data.auth

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AccountManagerTest {

    private val gatewayStore = mockk<AndroidGatewaySessionStore>(relaxed = true)
    private val sessionManager = mockk<SessionManager>(relaxed = true)

    private fun manager(): AccountManager = AccountManager(gatewayStore, sessionManager)

    @Test
    fun `accounts reflect gateway dids`() = runTest {
        coEvery { gatewayStore.getAllDids() } returns listOf("did:plc:a", "did:plc:b")
        coEvery { gatewayStore.getCurrentDid() } returns "did:plc:a"
        every { sessionManager.getAccountsMetadata() } returns mapOf(
            "did:plc:a" to ("alice.bsky.social" to null)
        )

        val manager = AccountManager(gatewayStore, sessionManager)
        assertEquals(2, manager.accounts.value.size)
        assertEquals("alice.bsky.social", manager.accounts.value[0].handle)
        assertEquals("did:plc:a", manager.currentDid.value)
    }

    @Test
    fun `upsertAccount adds and updates metadata`() = runTest {
        coEvery { gatewayStore.getAllDids() } returns emptyList()
        val manager = AccountManager(gatewayStore, sessionManager)

        manager.upsertAccount("did:plc:a", handle = "alice.bsky.social")

        assertEquals(1, manager.accounts.value.size)
        assertEquals("alice.bsky.social", manager.accounts.value[0].handle)
    }

    @Test
    fun `removeAccount removes only target`() = runTest {
        coEvery { gatewayStore.getAllDids() } returns listOf("did:plc:a", "did:plc:b")
        coEvery { gatewayStore.getCurrentDid() } returns "did:plc:a"
        val manager = AccountManager(gatewayStore, sessionManager)

        manager.removeAccount("did:plc:a")

        assertEquals(1, manager.accounts.value.size)
        assertEquals("did:plc:b", manager.accounts.value[0].did)
        // Current pointer advanced to the remaining account
        coVerify { gatewayStore.setCurrentDid("did:plc:b") }
    }

    @Test
    fun `setCurrent updates the pointer`() = runTest {
        coEvery { gatewayStore.getAllDids() } returns listOf("did:plc:a", "did:plc:b")
        val manager = AccountManager(gatewayStore, sessionManager)

        manager.setCurrent("did:plc:b")

        assertEquals("did:plc:b", manager.currentDid.value)
    }

    @Test
    fun `degrades cleanly to empty state when encrypted store fails closed on init`() = runTest {
        coEvery { gatewayStore.getAllDids() } throws EncryptedStoreException("AndroidKeyStore unavailable")

        val manager = AccountManager(gatewayStore, sessionManager)

        assertEquals(emptyList<Account>(), manager.accounts.value)
        assertNull(manager.currentDid.value)
    }

    @Test
    fun `degrades cleanly to empty state when SessionManager fails closed on init`() = runTest {
        coEvery { gatewayStore.getAllDids() } returns listOf("did:plc:a")
        coEvery { gatewayStore.getCurrentDid() } returns "did:plc:a"
        every { sessionManager.getAccountsMetadata() } throws EncryptedStoreException("AndroidKeyStore unavailable")

        val manager = AccountManager(gatewayStore, sessionManager)

        assertEquals(emptyList<Account>(), manager.accounts.value)
        assertNull(manager.currentDid.value)
    }
}
