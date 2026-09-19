package blue.catbird.mls

import android.app.Application
import blue.catbird.crypto.KeyStoreManager
import dagger.Lazy
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Adversarial Stress & Empirical Challenge Test Suite for MLS Lifecycle,
 * Cryptographic Memory, Concurrency, and Dispatcher Guards.
 */
class Challenger2AdversarialMlsTest {

    private lateinit var appContext: Application
    private lateinit var keyStoreManager: KeyStoreManager
    private lateinit var platformLayer: MLSPlatformLayer
    private lateinit var blockCoordinator: Lazy<MLSBlockCoordinator>
    private lateinit var quarantineObserver: MLSQuarantineObserver
    private lateinit var mlsClient: MLSClient

    private lateinit var mockClientBridge: CatbirdClientBridge
    private lateinit var mockOrchestratorBridge: OrchestratorBridge
    private lateinit var mockMlsContext: MlsContext

    @Before
    fun setUp() {
        appContext = mockk(relaxed = true)
        keyStoreManager = mockk(relaxed = true)
        platformLayer = mockk(relaxed = true)
        blockCoordinator = mockk(relaxed = true)
        quarantineObserver = mockk(relaxed = true)

        mockClientBridge = mockk(relaxed = true)
        mockOrchestratorBridge = mockk(relaxed = true)
        mockMlsContext = mockk(relaxed = true)

        mlsClient = MLSClient(
            appContext = appContext,
            keyStoreManager = keyStoreManager,
            platformLayer = platformLayer,
            blockCoordinator = blockCoordinator,
            quarantineObserver = quarantineObserver,
        )
    }

    private fun injectInternalBridges(
        clientBridge: CatbirdClientBridge? = mockClientBridge,
        orchestratorBridge: OrchestratorBridge? = mockOrchestratorBridge,
        mlsContext: MlsContext? = mockMlsContext,
        currentUserDid: String? = "did:plc:adversarial-user",
    ) {
        val clientField = MLSClient::class.java.getDeclaredField("clientBridge")
        clientField.isAccessible = true
        clientField.set(mlsClient, clientBridge)

        val orchField = MLSClient::class.java.getDeclaredField("orchestratorBridge")
        orchField.isAccessible = true
        orchField.set(mlsClient, orchestratorBridge)

        val contextField = MLSClient::class.java.getDeclaredField("mlsContext")
        contextField.isAccessible = true
        contextField.set(mlsClient, mlsContext)

        val didField = MLSClient::class.java.getDeclaredField("currentUserDid")
        didField.isAccessible = true
        didField.set(mlsClient, currentUserDid)
    }

    private fun getInternalField(fieldName: String): Any? {
        val field = MLSClient::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        return field.get(mlsClient)
    }

    // =========================================================================
    // 1. MLS Handle Lifecycle Stress Tests (Exceptions in intermediate bridges)
    // =========================================================================

    @Test
    fun `stress shutdown handles cascading exceptions from all bridges in sequence`() {
        injectInternalBridges()

        every { mockOrchestratorBridge.setEventCallback(null) } throws IllegalStateException("Failed callback reset")
        every { mockMlsContext.clearContentRootKey() } throws SecurityException("Failed key zeroing")
        every { mockClientBridge.shutdown() } throws RuntimeException("Native Rust panic during client bridge shutdown")
        every { mockClientBridge.close() } throws RuntimeException("Native handle already invalidated")
        every { mockOrchestratorBridge.shutdown() } throws RuntimeException("Orchestrator worker thread dead")
        every { mockOrchestratorBridge.close() } throws RuntimeException("Orchestrator double close error")
        every { mockMlsContext.close() } throws RuntimeException("SQLite database locked during context close")

        // Must not propagate exceptions
        mlsClient.shutdown()

        // Verify that despite intermediate exceptions, EVERY single cleanup method was invoked
        verify(exactly = 1) { mockOrchestratorBridge.setEventCallback(null) }
        verify(exactly = 1) { mockMlsContext.clearContentRootKey() }
        verify(exactly = 1) { mockClientBridge.shutdown() }
        verify(exactly = 1) { mockClientBridge.close() }
        verify(exactly = 1) { mockOrchestratorBridge.shutdown() }
        verify(exactly = 1) { mockOrchestratorBridge.close() }
        verify(exactly = 1) { mockMlsContext.close() }

        // Verify all references are completely nulled out
        assertNull(getInternalField("clientBridge"))
        assertNull(getInternalField("orchestratorBridge"))
        assertNull(getInternalField("mlsContext"))
        assertNull(getInternalField("currentUserDid"))
        assertNull(getInternalField("reconciledForDid"))
        assertFalse(mlsClient.isInitialized)
    }

    @Test
    fun `stress shutdown when clientBridge close fails verify orchestrator and context still close`() {
        injectInternalBridges()

        every { mockClientBridge.close() } throws RuntimeException("clientBridge close hard crash")

        mlsClient.shutdown()

        verify(exactly = 1) { mockOrchestratorBridge.shutdown() }
        verify(exactly = 1) { mockOrchestratorBridge.close() }
        verify(exactly = 1) { mockMlsContext.close() }

        assertNull(getInternalField("clientBridge"))
        assertNull(getInternalField("orchestratorBridge"))
        assertNull(getInternalField("mlsContext"))
    }

    // =========================================================================
    // 2. MLSBlobCrypto Concurrency & Memory Stress Tests (500 Coroutines)
    // =========================================================================

    @Test
    fun `stress MLSBlobCrypto across 500 concurrent coroutines with mixed payload sizes`() = runBlocking(Dispatchers.Default) {
        val concurrency = 500
        val generatedKeys = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
        val generatedIvs = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
        val successCount = AtomicInteger(0)

        val deferreds = (0 until concurrency).map { index ->
            async {
                // Vary payload size: 0 B to 64 KB
                val size = when (index % 5) {
                    0 -> 0
                    1 -> 16
                    2 -> 256
                    3 -> 4096
                    else -> 65536
                }
                val payload = ByteArray(size) { ((it + index) % 256).toByte() }

                val (ciphertext, key, iv) = MLSBlobCrypto.encrypt(payload)

                val keyHex = MLSBlobCrypto.bytesToHex(key)
                val ivHex = MLSBlobCrypto.bytesToHex(iv)

                assertEquals(32, key.size)
                assertEquals(12, iv.size)
                assertEquals(64, keyHex.length)
                assertEquals(24, ivHex.length)

                generatedKeys.add(keyHex)
                generatedIvs.add(ivHex)

                val sha256Digest = MessageDigest.getInstance("SHA-256").digest(ciphertext)
                val sha256Hex = MLSBlobCrypto.bytesToHex(sha256Digest)

                val decrypted = MLSBlobCrypto.decrypt(ciphertext, key, iv, sha256Hex)
                assertArrayEquals(payload, decrypted)

                successCount.incrementAndGet()
            }
        }

        deferreds.awaitAll()

        assertEquals("All 500 concurrent encrypt/decrypt operations must succeed", concurrency, successCount.get())
        assertEquals("All 500 AES-256 keys must be globally unique with zero collisions", concurrency, generatedKeys.size)
        assertEquals("All 500 GCM IVs must be globally unique with zero collisions", concurrency, generatedIvs.size)
    }

    @Test
    fun `stress MLSBlobCrypto zero-allocation hex and base64 parsing boundary conditions`() {
        // Hex roundtrip with boundary values
        val all256Bytes = ByteArray(256) { it.toByte() }
        val hexString = MLSBlobCrypto.bytesToHex(all256Bytes)
        assertEquals(512, hexString.length)
        val recovered = MLSBlobCrypto.hexToBytes(hexString)
        assertArrayEquals(all256Bytes, recovered)

        // Case insensitivity and whitespace tolerance
        val upperHex = hexString.uppercase()
        val recoveredUpper = MLSBlobCrypto.hexToBytes("  $upperHex  \n")
        assertArrayEquals(all256Bytes, recoveredUpper)

        // Error conditions
        assertThrows(IllegalArgumentException::class.java) {
            MLSBlobCrypto.hexToBytes("123") // Odd length
        }
        assertThrows(IllegalArgumentException::class.java) {
            MLSBlobCrypto.hexToBytes("123g") // Non-hex char 'g'
        }
        assertThrows(IllegalArgumentException::class.java) {
            MLSBlobCrypto.hexToBytes("123-") // Non-hex char '-'
        }
    }

    // =========================================================================
    // 3. Coroutine Dispatcher Guard Verification
    // =========================================================================

    @Test
    fun `dispatcher guard strictly forbids MLS callbacks on Main thread in debug mode`() {
        val ex = assertThrows(IllegalStateException::class.java) {
            assertMlsCallbackNotMainThread(isDebugBuild = true, isMainThread = true)
        }
        assertTrue(ex.message!!.contains("main thread"))
    }

    @Test
    fun `dispatcher guard passes cleanly on background worker threads in debug mode`() {
        assertMlsCallbackNotMainThread(isDebugBuild = true, isMainThread = false)
    }

    @Test
    fun `dispatcher guard fails open safely in release mode without crashing users`() {
        assertMlsCallbackNotMainThread(isDebugBuild = false, isMainThread = true)
    }
}
