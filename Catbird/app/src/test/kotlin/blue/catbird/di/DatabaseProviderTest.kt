package blue.catbird.di

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DatabaseProviderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun provider(): DatabaseProvider {
        val context = mockk<Context>(relaxed = true)
        every { context.filesDir } returns tempFolder.root
        return DatabaseProvider(context)
    }

    @Test
    fun `a DID with a fragment maps to the same database file`() {
        val provider = provider()

        assertEquals(provider.accountDbFile("did:plc:abc"), provider.accountDbFile("did:plc:abc#atproto"))
    }

    @Test
    fun `existing file name for a plain DID is unchanged`() {
        // SHA-256 of "did:plc:abc". A change here orphans every existing encrypted chat database.
        assertEquals(
            "b0b204c271d7714364fa3d9da802b08106ee8a318eeb4567a21e95602ddefa39.db",
            provider().accountDbFile("did:plc:abc").name,
        )
    }

    @Test
    fun `padded and upper-case spellings keep mapping to the plain DID's file`() {
        val provider = provider()

        assertEquals(provider.accountDbFile("did:plc:abc"), provider.accountDbFile("  DID:PLC:ABC  "))
    }

    @Test
    fun `deleting by a fragment spelling removes the account's database`() {
        val provider = provider()
        val dbFile = provider.accountDbFile("did:plc:abc")
        dbFile.writeText("ciphertext")
        assertTrue(dbFile.exists())

        provider.deleteDatabase("did:plc:abc#atproto")

        assertFalse("A wipe named with another spelling of the account must not leave its database behind", dbFile.exists())
    }
}
