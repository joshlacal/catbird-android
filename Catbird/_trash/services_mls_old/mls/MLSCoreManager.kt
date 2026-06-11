package blue.catbird.services.mls

import android.content.Context
import android.util.Log
import androidx.room.Room
import blue.catbird.data.local.db.MLSDatabase
import blue.catbird.services.mls.SecureStorage
import blue.catbird.petrel.client.ATProtoClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import blue.catbird.di.DatabaseProvider
import blue.catbird.data.auth.AuthRepository

/**
 * Singleton manager for the Catbird MLS Core stack.
 *
 * Responsibilities:
 * - Initializes the entire MLS stack in the correct dependency order.
 * - Holds references to singleton components (Database, Client, API).
 * - Manages lifecycle (initialization, shutdown).
 */
object MLSCoreManager {
    private const val TAG = "MLSCoreManager"

    // Core Components
    var database: MLSDatabase? = null
        private set
    
    var client: MLSClient? = null
        private set
        
    var apiClient: MLSAPIClient? = null
        private set
        
    var keyPackageManager: MLSKeyPackageManager? = null
        private set

    var syncEngine: MLSSyncEngine? = null
        private set

    // Scope for background operations (like smart key refresh on launch)
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private var isInitialized = false

    /**
     * Initialize the MLS Core stack.
     * Should be called from Application.onCreate().
     */
    suspend fun initialize(
        context: Context, 
        atProtoClient: ATProtoClient, 
        mlsApiClient: MLSAPIClient,
        userDID: String,
        databaseProvider: DatabaseProvider,
        authRepository: AuthRepository,
        recoveryManager: MLSRecoveryManager
    ) {
        if (isInitialized) {
            Log.w(TAG, "MLSCoreManager already initialized")
            return
        }

        Log.i(TAG, "🚀 Initializing MLS Core Manager for user: $userDID")

        try {
            // 1. Initialize Room Database
            database = databaseProvider.getDatabase(userDID)
            Log.i(TAG, "✅ Room Database initialized (Encrypted)")

            // 2. Initialize API Client
            apiClient = mlsApiClient
            Log.i(TAG, "✅ API Client initialized")

            // 4. Initialize Core Client (FFI Wrapper)
            client = MLSClient.getInstance(context).apply {
                // Configure with API client only (persistence moved to Repositories)
                configure(apiClient!!, atProtoClient)
            }
            Log.i(TAG, "✅ MLS Client (FFI) initialized and configured")

            // 5. Initialize Key Package Manager
            // 5. Initialize Key Package Manager
            keyPackageManager = MLSKeyPackageManager(client!!, apiClient!!)
            Log.i(TAG, "✅ Key Package Manager initialized")

            val deviceReady = try {
                client!!.ensureDeviceRegistered(userDID)
                Log.i(TAG, "✅ Device registration ensured before startup checks")
                true
            } catch (e: Exception) {
                Log.e(TAG, "❌ Failed to ensure device registration during startup", e)
                false
            }

            // 6. Initialize Sync Engine
            syncEngine = MLSSyncEngine(client!!, apiClient!!, databaseProvider, authRepository, recoveryManager, OwnCommitCache())
            syncEngine?.start(userDID)
            Log.i(TAG, "✅ Sync Engine initialized and started")

            // Wait for initial sync to complete (with timeout)
            withTimeoutOrNull(15_000) {
                syncEngine?.initialSyncComplete?.await()
            } ?: Log.w(TAG, "Initial sync timed out after 15s, proceeding anyway")

            // 7. Perform Initial Checks (Async)
            scope.launch {
                try {
                    if (!deviceReady) {
                        client?.ensureDeviceRegistered(userDID)
                    }

                    // Check local key package inventory
                    keyPackageManager?.checkAndRefillKeyPackages(userDID)
                    
                    // Sync key packages (prevent NoMatchingKeyPackage)
                    client?.syncKeyPackageHashes(userDID)
                } catch (e: Exception) {
                    Log.e(TAG, "❌ Initial async checks failed: ${e.message}")
                }
            }

            isInitialized = true
            Log.i(TAG, "✨ MLSCoreManager initialization complete")

        } catch (e: Exception) {
            Log.e(TAG, "❌ FATAL: Failed to initialize MLSCoreManager", e)
            throw RuntimeException("MLSCoreManager initialization failed", e)
        }
    }

    /**
     * Clear all data for a user (e.g. on logout)
     */
    suspend fun clearAllData(userDID: String) {
        Log.w(TAG, "🧹 Clearing all MLS data for $userDID")
        
        // Stop Sync Engine
        syncEngine?.stop()
        syncEngine = null
        
        // Clear FFI Storage
        client?.clearStorage(userDID)
        
        // Clear Room Database
        database?.clearAllTables()
        
        // Reset state
        isInitialized = false
        database = null
        client = null
        apiClient = null
    }
}
