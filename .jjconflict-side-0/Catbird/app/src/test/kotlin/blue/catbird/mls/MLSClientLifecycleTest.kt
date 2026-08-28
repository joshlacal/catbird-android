package blue.catbird.mls

import android.app.Application
import blue.catbird.crypto.KeyStoreManager
import dagger.Lazy
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import io.mockk.verifyOrder
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MLSClientLifecycleTest {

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

    private fun setInternalBridges(
        clientBridge: CatbirdClientBridge? = mockClientBridge,
        orchestratorBridge: OrchestratorBridge? = mockOrchestratorBridge,
        mlsContext: MlsContext? = mockMlsContext,
        currentUserDid: String? = "did:plc:test-user",
    ) {
        val clientBridgeField = MLSClient::class.java.getDeclaredField("clientBridge")
        clientBridgeField.isAccessible = true
        clientBridgeField.set(mlsClient, clientBridge)

        val orchestratorBridgeField = MLSClient::class.java.getDeclaredField("orchestratorBridge")
        orchestratorBridgeField.isAccessible = true
        orchestratorBridgeField.set(mlsClient, orchestratorBridge)

        val mlsContextField = MLSClient::class.java.getDeclaredField("mlsContext")
        mlsContextField.isAccessible = true
        mlsContextField.set(mlsClient, mlsContext)

        val didField = MLSClient::class.java.getDeclaredField("currentUserDid")
        didField.isAccessible = true
        didField.set(mlsClient, currentUserDid)
    }

    private fun getField(name: String): Any? {
        val field = MLSClient::class.java.getDeclaredField(name)
        field.isAccessible = true
        return field.get(mlsClient)
    }

    @Test
    fun `shutdown cleanly cleans event callback, root key, bridge shutdown and close, and context close`() {
        setInternalBridges()
        assertTrue(mlsClient.isInitialized)

        mlsClient.shutdown()

        verifyOrder {
            mockOrchestratorBridge.setEventCallback(null)
            mockMlsContext.clearContentRootKey()
            mockClientBridge.shutdown()
            mockClientBridge.close()
            mockOrchestratorBridge.shutdown()
            mockOrchestratorBridge.close()
            mockMlsContext.close()
        }

        assertFalse(mlsClient.isInitialized)
        assertNull(getField("clientBridge"))
        assertNull(getField("orchestratorBridge"))
        assertNull(getField("mlsContext"))
        assertNull(getField("currentUserDid"))
    }

    @Test
    fun `shutdown is idempotent when bridges are null`() {
        assertFalse(mlsClient.isInitialized)
        // Should not throw or fail
        mlsClient.shutdown()
        assertFalse(mlsClient.isInitialized)
    }

    @Test
    fun `shutdown continues cleanup even if setEventCallback throws`() {
        setInternalBridges()
        every { mockOrchestratorBridge.setEventCallback(null) } throws RuntimeException("Callback error")

        mlsClient.shutdown()

        verify {
            mockMlsContext.clearContentRootKey()
            mockClientBridge.shutdown()
            mockClientBridge.close()
            mockOrchestratorBridge.shutdown()
            mockOrchestratorBridge.close()
            mockMlsContext.close()
        }
        assertFalse(mlsClient.isInitialized)
    }

    @Test
    fun `shutdown continues cleanup even if clearContentRootKey throws`() {
        setInternalBridges()
        every { mockMlsContext.clearContentRootKey() } throws RuntimeException("Crypto key error")

        mlsClient.shutdown()

        verify {
            mockClientBridge.shutdown()
            mockClientBridge.close()
            mockOrchestratorBridge.shutdown()
            mockOrchestratorBridge.close()
            mockMlsContext.close()
        }
        assertFalse(mlsClient.isInitialized)
    }

    @Test
    fun `shutdown continues cleanup even if clientBridge shutdown throws`() {
        setInternalBridges()
        every { mockClientBridge.shutdown() } throws RuntimeException("Rust client bridge shutdown error")

        mlsClient.shutdown()

        verify {
            mockClientBridge.close()
            mockOrchestratorBridge.shutdown()
            mockOrchestratorBridge.close()
            mockMlsContext.close()
        }
        assertFalse(mlsClient.isInitialized)
    }

    @Test
    fun `shutdown continues cleanup even if clientBridge close throws`() {
        setInternalBridges()
        every { mockClientBridge.close() } throws RuntimeException("Native handle close error")

        mlsClient.shutdown()

        verify {
            mockOrchestratorBridge.shutdown()
            mockOrchestratorBridge.close()
            mockMlsContext.close()
        }
        assertFalse(mlsClient.isInitialized)
    }

    @Test
    fun `shutdown continues cleanup even if orchestratorBridge shutdown throws`() {
        setInternalBridges()
        every { mockOrchestratorBridge.shutdown() } throws RuntimeException("Orchestrator shutdown error")

        mlsClient.shutdown()

        verify {
            mockOrchestratorBridge.close()
            mockMlsContext.close()
        }
        assertFalse(mlsClient.isInitialized)
    }

    @Test
    fun `shutdown continues cleanup even if orchestratorBridge close throws`() {
        setInternalBridges()
        every { mockOrchestratorBridge.close() } throws RuntimeException("Orchestrator close error")

        mlsClient.shutdown()

        verify {
            mockMlsContext.close()
        }
        assertFalse(mlsClient.isInitialized)
    }

    @Test
    fun `shutdown safely handles all cleanup methods throwing simultaneously`() {
        setInternalBridges()
        every { mockOrchestratorBridge.setEventCallback(null) } throws RuntimeException("Error 1")
        every { mockMlsContext.clearContentRootKey() } throws RuntimeException("Error 2")
        every { mockClientBridge.shutdown() } throws RuntimeException("Error 3")
        every { mockClientBridge.close() } throws RuntimeException("Error 4")
        every { mockOrchestratorBridge.shutdown() } throws RuntimeException("Error 5")
        every { mockOrchestratorBridge.close() } throws RuntimeException("Error 6")
        every { mockMlsContext.close() } throws RuntimeException("Error 7")

        mlsClient.shutdown()

        assertFalse(mlsClient.isInitialized)
        assertNull(getField("clientBridge"))
        assertNull(getField("orchestratorBridge"))
        assertNull(getField("mlsContext"))
        assertNull(getField("currentUserDid"))
    }

    @Test
    fun `shutdown unbinds active revisions and cancels background jobs for current user`() {
        val userDid = "did:plc:alice"
        setInternalBridges(currentUserDid = userDid)
        platformLayer.bindActiveRevision(userDid, 5L)

        mlsClient.shutdown()

        verify { platformLayer.unbindActiveRevision(userDid) }
        assertFalse(mlsClient.isInitialized)
    }
}
