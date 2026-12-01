package blue.catbird.mls

import android.content.Context
import blue.catbird.di.DatabaseProvider
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.KeyGenerator
import kotlin.concurrent.thread

/**
 * Account-lifecycle protections on the Rust SDK line: the per-account wipe fence in
 * [MlsSdkManager] and the truthful result of a local wipe.
 */
class MlsSdkManagerAccountLifecycleTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val alice = "did:plc:alice123"

    private fun newKeyStore(): AndroidKeyStoreBridge = AndroidKeyStoreBridge.inMemoryForTesting(
        KeyGenerator.getInstance("AES").apply { init(256) }.generateKey(),
    )

    private fun newManager(
        filesDir: File,
        keyStore: AndroidKeyStoreBridge = newKeyStore(),
        mlsEnabled: Boolean = true,
        markers: IncompleteWipeMarkers = InMemoryIncompleteWipeMarkers(),
    ): MlsSdkManager = MlsSdkManager.forTesting(
        filesDir = filesDir,
        databasesDir = tempFolder.newFolder(),
        keyStore = keyStore,
        transport = AndroidPlatformTransport(
            okHttpClient = OkHttpClient(),
            authHeaderProvider = { null },
        ),
        mlsOptInProvider = { mlsEnabled },
        incompleteWipeMarkers = markers,
    )

    /** A non-empty directory in the database's place: `File.delete()` returns false for it. */
    private fun plantUndeletableDatabase(storageDir: File, did: String): File {
        storageDir.mkdirs()
        val stuck = File(storageDir, "${MlsSdkManager.accountDidHashHex(did)}.db")
        check(stuck.mkdir())
        File(stuck, "pinned").writeText("x")
        return stuck
    }

    private val unknownEvidence = MlsSessionEvidence(
        accountPdsEndpoint = null,
        authenticatedApiEndpoint = "",
        pdsSupportsSpaces = null,
        grantedOauthScopes = null,
    )

    // ── Gap 1: per-account wipe fence ──

    @Test
    fun `hand-off bound to the account before a purge is refused after it`() {
        val manager = newManager(tempFolder.newFolder())
        val boundBeforePurge = manager.accountRevision(alice)

        manager.purgeAccountState(alice)

        assertFalse(
            "A caller that bound itself to the account before the wipe must be refused",
            manager.onAccountSessionAvailable(alice, unknownEvidence, expectedRevision = boundBeforePurge),
        )
        assertNull("A refused hand-off must not make the wiped account active", manager.currentDidOrNull())
        assertTrue(manager.isAccountTombstoned(alice))
    }

    @Test
    fun `hand-off without a revision is refused for a wiped account and accepted otherwise`() {
        val manager = newManager(tempFolder.newFolder())
        assertTrue(
            "Positive control: an account that was never wiped needs no revision",
            manager.onAccountSessionAvailable("did:plc:bob456", unknownEvidence),
        )

        manager.purgeAccountState(alice)

        assertFalse(manager.onAccountSessionAvailable(alice, unknownEvidence))
        assertEquals("did:plc:bob456", manager.currentDidOrNull())
    }

    @Test
    fun `sign-in after a purge presents the new revision and lifts the tombstone`() {
        val manager = newManager(tempFolder.newFolder())
        manager.purgeAccountState(alice)

        assertTrue(
            manager.onAccountSessionAvailable(
                alice,
                unknownEvidence,
                expectedRevision = manager.accountRevision(alice),
            ),
        )
        assertEquals(alice, manager.currentDidOrNull())
        assertFalse(manager.isAccountTombstoned(alice))
    }

    @Test
    fun `the fence follows the account across DID spellings`() {
        val manager = newManager(tempFolder.newFolder())
        val bound = manager.accountRevision("did:web:Alice.Example")

        manager.invalidateAccount("  DID:WEB:alice.example#device-1 ")

        assertFalse(manager.onAccountSessionAvailable("did:web:alice.example", unknownEvidence, expectedRevision = bound))
        assertTrue(manager.isAccountTombstoned("did:web:ALICE.example"))
    }

    @Test
    fun `fencing keeps the open client for device retirement but never opens a new one`() {
        val filesDir = tempFolder.newFolder()
        val opened = AtomicInteger()
        val client = mockk<CatbirdMlsClient>(relaxed = true)

        // Positive control: an eligible, signed-in account without a client is opened on resume.
        val control = newManager(filesDir)
        control.openClientOverride = { _, _, _, _ -> opened.incrementAndGet(); client }
        control.setActiveClientForTesting(null, alice)
        control.resumeFromBackground()
        assertEquals("Positive control: resume opens a client for an eligible account", 1, opened.get())
        assertSame(client, control.clientOrNull())

        // The already open client survives the fence, so sign-out can still retire the device.
        control.invalidateAccount(alice)
        assertSame(client, control.clientOrNull())

        // The same resume on a fenced account must not hand it to Rust.
        val fenced = newManager(tempFolder.newFolder())
        fenced.openClientOverride = { _, _, _, _ -> opened.incrementAndGet(); client }
        fenced.setActiveClientForTesting(null, alice)
        fenced.invalidateAccount(alice)
        fenced.resumeFromBackground()
        fenced.setMlsChatEnabled(true)
        assertEquals("A fenced account must never be opened", 1, opened.get())
        assertNull(fenced.clientOrNull())
        assertNull("No device identity may be minted for a fenced account", fenced.peekCurrentDeviceId(alice))
    }

    @Test
    fun `account deletion cannot recreate storage for a wiped account`() {
        val client = mockk<CatbirdMlsClient>(relaxed = true)

        // Positive control: with chat on, deleting account data opens a client to erase server state.
        val control = newManager(tempFolder.newFolder())
        val controlOpens = AtomicInteger()
        control.openClientForDeleteOverride = { _, _, _, _ -> controlOpens.incrementAndGet(); client }
        control.deleteAccountDataHook = { _, _ -> }
        control.deleteAccountDataForAccount(alice)
        assertEquals(1, controlOpens.get())

        val manager = newManager(tempFolder.newFolder())
        val opens = AtomicInteger()
        manager.openClientForDeleteOverride = { _, _, _, _ -> opens.incrementAndGet(); client }
        manager.deleteAccountDataHook = { _, _ -> }
        manager.purgeAccountState(alice)

        val refused = runCatching { manager.deleteAccountDataForAccount(alice) }.exceptionOrNull()

        assertTrue("Expected a refusal, got $refused", refused is IllegalStateException)
        assertEquals("No client may be opened for a wiped account", 0, opens.get())
        assertNull(manager.peekCurrentDeviceId(alice))
    }

    @Test
    fun `hand-off racing a purge on another thread never leaves the wiped account active`() {
        val manager = newManager(tempFolder.newFolder())
        repeat(500) { round ->
            val bound = manager.accountRevision(alice)
            val barrier = CyclicBarrier(2)
            val handOff = thread {
                barrier.await()
                manager.onAccountSessionAvailable(alice, unknownEvidence, expectedRevision = bound)
            }
            val purge = thread {
                barrier.await()
                manager.purgeAccountState(alice)
            }
            handOff.join()
            purge.join()
            assertNull(
                "Round $round: whichever ran first, the wiped account must not stay active",
                manager.currentDidOrNull(),
            )
            // Next round starts from a signed-in account again.
            assertTrue(manager.onAccountSessionAvailable(alice, unknownEvidence, manager.accountRevision(alice)))
        }
    }

    // ── Gap 3: a wipe that leaves files behind must say so ──

    @Test
    fun `purgeAccountState reports database files it could not delete`() {
        val filesDir = tempFolder.newFolder()
        val keyStore = newKeyStore()
        val manager = newManager(filesDir, keyStore)
        val hash = MlsSdkManager.accountDidHashHex(alice)
        keyStore.loadOrCreateDbKey(hash)
        val stuck = plantUndeletableDatabase(File(filesDir, "catbird-mls"), alice)

        try {
            manager.purgeAccountState(alice)
            fail("purgeAccountState returned normally although ${stuck.name} is still on disk")
        } catch (e: Exception) {
            assertTrue(
                "The failure must name the file that is still on disk, got: ${e.message}",
                e.message.orEmpty().contains(stuck.name),
            )
        }
        assertTrue("The test fixture must still be on disk", stuck.exists())
        assertTrue(
            "The wrapped database key must be destroyed even when a file cannot be deleted",
            runCatching { keyStore.loadDbKey(hash) }.isFailure,
        )
    }

    @Test
    fun `purgeAccountState still deletes the files it can when another one is stuck`() {
        val filesDir = tempFolder.newFolder()
        val manager = newManager(filesDir)
        val storageDir = File(filesDir, "catbird-mls")
        val stuck = plantUndeletableDatabase(storageDir, alice)
        val wal = File(storageDir, "${stuck.name}-wal").apply { writeText("wal") }
        val shm = File(storageDir, "${stuck.name}-shm").apply { writeText("shm") }

        runCatching { manager.purgeAccountState(alice) }

        assertFalse("The WAL sidecar must be deleted even though the database is stuck", wal.exists())
        assertFalse("The SHM sidecar must be deleted even though the database is stuck", shm.exists())
    }

    @Test
    fun `purgeAccountState failure is the typed exception and lists every leftover`() {
        val filesDir = tempFolder.newFolder()
        val manager = newManager(filesDir)
        val stuck = plantUndeletableDatabase(File(filesDir, "catbird-mls"), alice)

        val failure = runCatching { manager.purgeAccountState(alice) }.exceptionOrNull()

        assertTrue("Expected AccountPurgeIncompleteException, got $failure", failure is AccountPurgeIncompleteException)
        assertEquals(listOf(stuck.absolutePath), (failure as AccountPurgeIncompleteException).leftovers)
    }

    @Test
    fun `sign-in after an incomplete wipe finishes the wipe first and is refused until it can`() {
        val filesDir = tempFolder.newFolder()
        val manager = newManager(filesDir)
        val stuck = plantUndeletableDatabase(File(filesDir, "catbird-mls"), alice)
        runCatching { manager.purgeAccountState(alice) }

        assertFalse(
            "Rust must not be handed an account whose old ciphertext is still on disk under a destroyed key",
            manager.onAccountSessionAvailable(alice, unknownEvidence, manager.accountRevision(alice)),
        )
        assertNull(manager.currentDidOrNull())
        assertFalse(manager.spacesStatusFlow.value.eligible)
        assertTrue(manager.spacesStatusFlow.value.userMessage.contains("could not be cleared"))

        // The obstacle goes away; the next sign-in completes the wipe and proceeds.
        File(stuck, "pinned").delete()
        assertTrue(manager.onAccountSessionAvailable(alice, unknownEvidence, manager.accountRevision(alice)))
        assertFalse("The leftover must be deleted before the account is opened again", stuck.exists())
        assertNotNull(manager.currentDidOrNull())
    }

    // ── An incomplete wipe is remembered across a restart ──

    @Test
    fun `incomplete wipe is still fenced by a manager created after a restart`() {
        val filesDir = tempFolder.newFolder()
        val keyStore = newKeyStore()
        val markers = InMemoryIncompleteWipeMarkers()
        val stuck = plantUndeletableDatabase(File(filesDir, "catbird-mls"), alice)
        val first = newManager(filesDir, keyStore, markers = markers)
        assertTrue(runCatching { first.purgeAccountState(alice) }.exceptionOrNull() is AccountPurgeIncompleteException)

        // The process restarts: a new manager over the same files and the same durable markers.
        val second = newManager(filesDir, keyStore, markers = markers)
        val opened = AtomicInteger()
        second.openClientOverride = { _, _, _, _ -> opened.incrementAndGet(); mockk(relaxed = true) }

        assertFalse(
            "Encrypted chat must stay off while files from the earlier wipe are still on disk",
            second.onAccountSessionAvailable(alice, unknownEvidence, expectedRevision = second.accountRevision(alice)),
        )
        // A resume names the account from the stored session, without any hand-off.
        second.setActiveClientForTesting(null, alice)
        second.resumeFromBackground()
        assertEquals("The leftover files must never be opened with a new key", 0, opened.get())
        assertNull(second.clientOrNull())
        assertTrue(stuck.exists())
    }

    @Test
    fun `a later successful deletion clears the remembered marker`() {
        val filesDir = tempFolder.newFolder()
        val keyStore = newKeyStore()
        val markers = InMemoryIncompleteWipeMarkers()
        val stuck = plantUndeletableDatabase(File(filesDir, "catbird-mls"), alice)
        val first = newManager(filesDir, keyStore, markers = markers)
        runCatching { first.purgeAccountState(alice) }
        assertEquals(1, markers.all().size)

        // Whatever pinned the file is gone by the next launch.
        File(stuck, "pinned").delete()
        val second = newManager(filesDir, keyStore, markers = markers)

        assertTrue(second.onAccountSessionAvailable(alice, unknownEvidence, expectedRevision = second.accountRevision(alice)))
        assertFalse(stuck.exists())
        assertTrue(markers.all().isEmpty())
    }

    @Test
    fun `a complete wipe leaves no marker and the marker never names the account`() {
        val markers = InMemoryIncompleteWipeMarkers()
        newManager(tempFolder.newFolder(), markers = markers).purgeAccountState(alice)
        assertTrue(markers.all().isEmpty())

        val filesDir = tempFolder.newFolder()
        plantUndeletableDatabase(File(filesDir, "catbird-mls"), alice)
        runCatching { newManager(filesDir, markers = markers).purgeAccountState(alice) }

        assertEquals(
            "The marker is the account's storage hash, the same value its leftover file is named with, not its DID",
            setOf(MlsSdkManager.accountDidHashHex(alice)),
            markers.all(),
        )
    }

    // ── Teardown hold and client ownership ──

    private val bob = "did:plc:bob456"

    @Test
    fun `close requested during a teardown waits until the teardown ends`() {
        val manager = newManager(tempFolder.newFolder())
        val client = mockk<CatbirdMlsClient>(relaxed = true)
        manager.setActiveClientForTesting(client, alice)
        var hookClient: CatbirdMlsClient? = null
        manager.retireDeviceHook = { c, _ -> hookClient = c }

        manager.beginAccountTeardown(alice)
        // What MLSInitializer does the moment the app publishes "signed out".
        manager.closeActiveClient()

        verify(exactly = 0) { client.close() }
        assertTrue(manager.retireCurrentDeviceBounded(alice))
        assertSame("The device must be retired through its own, still open client", client, hookClient)

        manager.endAccountTeardown(alice)

        verify(exactly = 1) { client.close() }
        assertNull(manager.clientOrNull())
    }

    @Test
    fun `the hold follows the account across DID spellings`() {
        val manager = newManager(tempFolder.newFolder())
        val client = mockk<CatbirdMlsClient>(relaxed = true)
        manager.setActiveClientForTesting(client, alice)

        manager.beginAccountTeardown("  $alice#device-1 ")
        manager.closeActiveClient()
        verify(exactly = 0) { client.close() }

        manager.endAccountTeardown(alice)
        verify(exactly = 1) { client.close() }
    }

    @Test
    fun `teardown of another account does not hold this account's client open`() {
        val manager = newManager(tempFolder.newFolder())
        val client = mockk<CatbirdMlsClient>(relaxed = true)
        manager.setActiveClientForTesting(client, alice)

        manager.beginAccountTeardown(bob)
        manager.closeActiveClient()

        verify(exactly = 1) { client.close() }
        assertNull(manager.clientOrNull())
        manager.endAccountTeardown(bob)
        verify(exactly = 1) { client.close() }
    }

    @Test
    fun `ending a teardown nobody asked to close during leaves the client open`() {
        val manager = newManager(tempFolder.newFolder())
        val client = mockk<CatbirdMlsClient>(relaxed = true)
        manager.setActiveClientForTesting(client, alice)

        manager.beginAccountTeardown(alice)
        manager.endAccountTeardown(alice)

        verify(exactly = 0) { client.close() }
        assertSame(client, manager.clientOrNull())
    }

    @Test
    fun `purge during a teardown closes the client once and leaves nothing pending`() {
        val manager = newManager(tempFolder.newFolder())
        val client = mockk<CatbirdMlsClient>(relaxed = true)
        manager.setActiveClientForTesting(client, alice)
        manager.beginAccountTeardown(alice)
        manager.closeActiveClient()

        manager.purgeAccountState(alice)
        verify(exactly = 1) { client.close() }

        // A client opened after the purge is not this teardown's to close.
        val next = mockk<CatbirdMlsClient>(relaxed = true)
        manager.setActiveClientForTesting(next, bob)
        manager.endAccountTeardown(alice)
        verify(exactly = 0) { next.close() }
        assertSame(next, manager.clientOrNull())
    }

    @Test
    fun `retirement does not use a client opened for another account`() {
        val manager = newManager(tempFolder.newFolder())
        val client = mockk<CatbirdMlsClient>(relaxed = true)
        // A client resumed for the stored session's account before any hand-off named one.
        manager.setActiveClientForTesting(client, did = null, owner = bob)
        var hookCalls = 0
        manager.retireDeviceHook = { _, _ -> hookCalls++ }

        assertFalse(manager.retireCurrentDeviceBounded(alice))

        assertEquals("Another account's device must not be retired in this account's name", 0, hookCalls)
        verify(exactly = 0) { client.retireCurrentDevice() }
    }

    @Test
    fun `retirement uses the client opened for the account`() {
        val manager = newManager(tempFolder.newFolder())
        val client = mockk<CatbirdMlsClient>(relaxed = true)
        manager.setActiveClientForTesting(client, alice)

        assertTrue(manager.retireCurrentDeviceBounded(alice))

        verify(exactly = 1) { client.retireCurrentDevice() }
    }

    @Test
    fun `a session hand-off for one account does not adopt a client opened for another`() {
        val manager = newManager(tempFolder.newFolder())
        val bobClient = mockk<CatbirdMlsClient>(relaxed = true)
        manager.setActiveClientForTesting(bobClient, did = null, owner = bob)

        assertTrue(manager.onAccountSessionAvailable(alice, unknownEvidence))

        verify(exactly = 1) { bobClient.close() }
        assertNull(manager.clientOrNull())
    }

    @Test
    fun `account data deletion does not go through a client opened for another account`() {
        val manager = newManager(tempFolder.newFolder())
        val bobClient = mockk<CatbirdMlsClient>(relaxed = true)
        val aliceClient = mockk<CatbirdMlsClient>(relaxed = true)
        manager.setActiveClientForTesting(bobClient, did = null, owner = bob)
        manager.openClientForDeleteOverride = { _, _, _, _ -> aliceClient }
        var deletedThrough: CatbirdMlsClient? = null
        manager.deleteAccountDataHook = { c, _ -> deletedThrough = c }

        manager.deleteAccountDataForAccount(alice)

        assertSame("Alice's chat data must be erased through Alice's client", aliceClient, deletedThrough)
        verify(exactly = 1) { bobClient.close() }
    }

    @Test
    fun `purgeAccountState closes an active client owned by the account even when activeDid is null`() {
        val manager = newManager(tempFolder.newFolder())
        val aliceClient = mockk<CatbirdMlsClient>(relaxed = true)
        manager.setActiveClientForTesting(aliceClient, did = null, owner = alice)

        manager.purgeAccountState(alice)

        verify(exactly = 1) { aliceClient.close() }
        assertNull(manager.clientOrNull())
    }

    @Test
    fun `purgeAccountState leaves a client owned by another account open when activeDid is null`() {
        val manager = newManager(tempFolder.newFolder())
        val bobClient = mockk<CatbirdMlsClient>(relaxed = true)
        manager.setActiveClientForTesting(bobClient, did = null, owner = bob)

        manager.purgeAccountState(alice)

        verify(exactly = 0) { bobClient.close() }
        assertSame(bobClient, manager.clientOrNull())
    }

    @Test
    fun `DatabaseProvider deleteDatabase reports database files it could not delete`() {
        val filesDir = tempFolder.newFolder()
        val context = mockk<Context>(relaxed = true)
        every { context.filesDir } returns filesDir
        val provider = DatabaseProvider(context)
        val dbFile = provider.accountDbFile(alice)
        check(dbFile.mkdir())
        File(dbFile, "pinned").writeText("x")

        try {
            provider.deleteDatabase(alice)
            fail("deleteDatabase returned normally although ${dbFile.name} is still on disk")
        } catch (e: Exception) {
            assertTrue(
                "The failure must name the file that is still on disk, got: ${e.message}",
                e.message.orEmpty().contains(dbFile.name),
            )
        }
    }
}
