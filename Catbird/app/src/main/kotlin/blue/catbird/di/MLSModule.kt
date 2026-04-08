package blue.catbird.di

import android.content.Context
import blue.catbird.data.auth.SessionManager
import com.atproto.client.ATProtoClient
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import blue.catbird.services.mls.MLSClient
import blue.catbird.services.mls.MLSMessageValidator
import blue.catbird.services.mls.MLSRecoveryManager
import blue.catbird.services.mls.MLSSyncValidator
import blue.catbird.services.mls.OwnCommitCache
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import javax.inject.Singleton

/**
 * Hilt module providing MLS (Message Layer Security) dependencies
 *
 * This module is installed in the SingletonComponent, meaning all provided
 * dependencies will be singletons scoped to the application lifecycle.
 *
 * Provides:
 * - MLSClient: Core MLS encryption client (wraps UniFFI Rust bindings)
 * - MLSAPIClient: API client for MLS server operations
 * - MLSConversationManager: Manages MLS conversations and groups
 * - MLSEventStreamManager: Handles real-time MLS events via WebSocket
 * - MLSDeviceManager: Manages device registration and key packages
 *
 * Architecture:
 * The MLS services follow a layered architecture:
 * 1. MLSClient (lowest level) - Direct Rust FFI calls
 * 2. MLSAPIClient - Server API interactions
 * 3. Managers (ConversationManager, DeviceManager) - Business logic
 * 4. Repositories - Data layer with caching
 * 5. ViewModels - UI state management
 *
 * Note: Some MLS services (MLSAPIClient, MLSConversationManager, etc.) are
 * referenced but may not yet be implemented. This module provides the dependency
 * graph structure; implementations can be added incrementally.
 */
@Module
@InstallIn(SingletonComponent::class)
object MLSModule {

    /**
     * Provides MLSClient singleton
     *
     * The MLSClient is the core encryption engine that wraps the Rust MLSFFI
     * library via UniFFI bindings. It:
     * - Manages per-user MLS contexts with isolation
     * - Handles group creation, joining, and member management
     * - Encrypts and decrypts messages
     * - Creates and manages key packages
     * - Stores MLS state in SQLite
     *
     * The singleton pattern ensures consistent state across the app and
     * efficient resource usage (Rust contexts are expensive to create).
     *
     * @param context Application context for file storage
     * @return Singleton MLSClient instance
     */
    @Provides
    @Singleton
    fun provideMLSClient(
        @ApplicationContext context: Context
    ): MLSClient {
        return MLSClient.getInstance(context)
    }

    /**
     * Provides MLSAPIClient singleton
     *
     * The MLSAPIClient handles all server-side MLS operations:
     * - Uploading/downloading key packages
     * - Exchanging welcome messages
     * - Syncing group state
     * - Fetching member key packages for adding to groups
     *
     * This client communicates with the Bluesky MLS service endpoints through
     * the shared Petrel ATProto client.
     *
     * @param atProtoClient AT Protocol client for authenticated requests
     * @param applicationScope Application-scoped coroutine scope
     * @return Singleton MLSAPIClient instance
     */
    @Provides
    @Singleton
    fun provideMLSAPIClient(
        atProtoClient: ATProtoClient
    ): blue.catbird.services.mls.MLSAPIClient {
        return blue.catbird.services.mls.MLSAPIClient(client = atProtoClient)
    }

    /**
     * Provides MLSConversationManager singleton
     *
     * The MLSConversationManager handles high-level conversation operations:
     * - Creating new encrypted conversations
     * - Joining existing conversations via welcome messages
     * - Adding/removing members
     * - Sending and receiving encrypted messages
     * - Syncing conversation state with the server
     * - Handling epoch changes and key rotation
     *
     * This is the primary interface for UI layers to interact with MLS.
     *
     * Note: Requires authenticated user context (userDID)
     * This provider assumes userDID is available. Consider using lazy initialization
     * or user-scoped component for production.
     *
     * @param context Application context
     * @param mlsClient Core MLS client
     * @param apiClient MLS API client for server operations
     * @param databaseProvider Database provider for lazy initialization
     * @param applicationScope Application-scoped coroutine scope
     * @return Singleton MLSConversationManager instance
     */
    @Provides
    @Singleton
    fun provideOwnCommitCache(): OwnCommitCache {
        return OwnCommitCache()
    }

    @Provides
    @Singleton
    fun provideMLSRecoveryManager(): MLSRecoveryManager {
        return MLSRecoveryManager()
    }

    @Provides
    @Singleton
    fun provideMLSMessageValidator(
        recoveryManager: MLSRecoveryManager
    ): MLSMessageValidator {
        return MLSMessageValidator(recoveryManager)
    }

    @Provides
    @Singleton
    fun provideMLSSyncValidator(
        apiClient: blue.catbird.services.mls.MLSAPIClient,
        recoveryManager: MLSRecoveryManager
    ): MLSSyncValidator {
        return MLSSyncValidator(apiClient, recoveryManager)
    }

    @Provides
    @Singleton
    fun provideMLSConversationManager(
        @ApplicationContext context: Context,
        mlsClient: MLSClient,
        apiClient: blue.catbird.services.mls.MLSAPIClient,
        databaseProvider: DatabaseProvider,
        sessionManager: SessionManager,
        recoveryManager: MLSRecoveryManager,
        ownCommitCache: OwnCommitCache,
        @ApplicationScope applicationScope: CoroutineScope
    ): blue.catbird.services.mls.MLSConversationManager {
        val userDID = sessionManager.getSession()?.did ?: "anonymous"

        val roomDb = databaseProvider.getDatabase(userDID)

        return blue.catbird.services.mls.MLSConversationManager(
            applicationContext = context,
            mlsClient = mlsClient,
            mlsAPIClient = apiClient,
            mlsDatabase = roomDb,
            userDID = userDID,
            recoveryManager = recoveryManager,
            ownCommitCache = ownCommitCache
        )
    }

    /**
     * Provides MLSEventStreamManager singleton
     *
     * The MLSEventStreamManager handles real-time event streaming:
     * - WebSocket connection to MLS event stream
     * - Processing incoming messages, commits, and welcome messages
     * - Notifying the app of new events
     * - Automatic reconnection on connection loss
     * - Event deduplication and ordering
     *
     * This enables real-time message delivery and group state synchronization.
     *
     * @param apiClient MLS API client for SSE connections
     * @param httpClient HTTP client for network operations
     * @return Singleton MLSEventStreamManager instance
     */
    @Provides
    @Singleton
    fun provideMLSEventStreamManager(
        apiClient: blue.catbird.services.mls.MLSAPIClient,
        httpClient: HttpClient,
        ownCommitCache: blue.catbird.services.mls.OwnCommitCache
    ): blue.catbird.services.mls.MLSEventStreamManager {
        return blue.catbird.services.mls.MLSEventStreamManager(
            apiClient = apiClient,
            httpClient = httpClient
        ).also {
            it.ownCommitCache = ownCommitCache
        }
    }

    /**
     * Provides MLSDeviceManager singleton
     *
     * The MLSDeviceManager handles device-level operations:
     * - Device registration with the MLS service
     * - Key package generation and upload
     * - Device rotation and revocation
     * - Managing multiple devices for a single user
     *
     * Each device has its own identity and generates its own key packages.
     *
     * @param atProtoClient AT Protocol client for device registration
     * @param apiClient MLS API client for server operations
     * @param mlsClient Core MLS client
     * @param context Application context for storage
     * @return Singleton MLSDeviceManager instance
     */
    @Provides
    @Singleton
    fun provideMLSDeviceManager(
        atProtoClient: ATProtoClient,
        apiClient: blue.catbird.services.mls.MLSAPIClient,
        mlsClient: MLSClient,
        @ApplicationContext context: Context
    ): blue.catbird.services.mls.MLSDeviceManager {
        return blue.catbird.services.mls.MLSDeviceManager(
            apiClient = atProtoClient,
            mlsAPIClient = apiClient,
            mlsClient = mlsClient,
            context = context
        )
    }

    /**
     * Configure MLSClient with API dependencies
     *
     * This method is called by Hilt after all dependencies are created to
     * establish bidirectional relationships that can't be handled purely
     * through constructor injection.
     *
     * In this case, MLSClient needs a reference to MLSAPIClient, but we
     * can't pass it in the constructor because MLSClient uses getInstance().
     *
     * TODO: Call this configuration method at app startup
     * (Perhaps in Application.onCreate or via @Initializer)
     */
    @Provides
    @Singleton
    fun configureMLSClientWithAPI(
        mlsClient: MLSClient,
        apiClient: blue.catbird.services.mls.MLSAPIClient,
        atProtoClient: ATProtoClient
    ): MLSClientConfiguration {
        // Configure the MLSClient with API client
        // This is based on the iOS pattern where MLSClient.configure() is called
        // mlsClient.configure(apiClient, atProtoClient)

        // Return a marker object to ensure this runs as part of the dependency graph
        return MLSClientConfiguration
    }
}

/**
 * Marker object to ensure MLSClient configuration runs
 *
 * By injecting this in the Application class or a startup initializer,
 * we ensure that MLSClient.configure() is called at app startup.
 */
object MLSClientConfiguration
