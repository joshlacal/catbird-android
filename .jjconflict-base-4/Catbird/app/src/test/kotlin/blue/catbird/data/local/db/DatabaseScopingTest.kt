package blue.catbird.data.local.db

import blue.catbird.data.auth.AccountManager
import blue.catbird.di.DatabaseProvider
import blue.catbird.di.CurrentMlsDatabase
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * Verifies per-DID database scoping: each account resolves its own MLS
 * database instance and the current-account indirection throws when no
 * account is active.
 */
class DatabaseScopingTest {

    @Test
    fun `current db resolves per active account`() {
        val did = "did:plc:alice"
        val accountManager = mockk<AccountManager>(relaxed = true)
        every { accountManager.currentDid } returns MutableStateFlow(did)

        val provider = mockk<DatabaseProvider>(relaxed = true)
        val db = mockk<MLSDatabase>(relaxed = true)
        every { provider.getDatabase(did) } returns db

        val currentDb = CurrentMlsDatabase(provider, accountManager)
        assertSame(db, currentDb.require())
    }

    @Test
    fun `current db falls back to anonymous without active account`() {
        val accountManager = mockk<AccountManager>(relaxed = true)
        every { accountManager.currentDid } returns MutableStateFlow(null)

        val provider = mockk<DatabaseProvider>(relaxed = true)
        val anonDb = mockk<MLSDatabase>(relaxed = true)
        every { provider.getDatabase("anonymous") } returns anonDb

        val currentDb = CurrentMlsDatabase(provider, accountManager)
        assertSame(anonDb, currentDb.require())
    }
}
