package blue.catbird.di

import blue.catbird.data.local.db.dao.MemberDao
import blue.catbird.services.mls.MLSClient
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import javax.inject.Singleton

/**
 * Hilt module providing repository dependencies
 *
 * This module is installed in the SingletonComponent, meaning all provided
 * dependencies will be singletons scoped to the application lifecycle.
 *
 * Provides:
 * - ConversationRepository: Manages conversation data and MLS groups
 * - MessageRepository: Manages message encryption, decryption, and storage
 * - KeyPackageRepository: Manages key package generation and distribution
 *
 * Repository Pattern:
 * Repositories act as the single source of truth for data, abstracting away
 * the details of data sources (network, database, cache). They:
 * - Coordinate between local (Room) and remote (API) data sources
 * - Handle caching strategies
 * - Provide a clean API to the UI layer
 * - Manage data synchronization
 *
 * Note: Repository implementations are placeholders and need to be created.
 * See IMPLEMENTATION_PLAN.md for detailed architecture.
 */
@Module
@InstallIn(SingletonComponent::class)
object RepositoryModule {

    /**
     * Provides ConversationRepository singleton
     *
     * The ConversationRepository manages all conversation-related data:
     * - Creating and joining MLS groups
     * - Fetching conversation list and details
     * - Adding/removing members
     * - Syncing conversation state with server
     * - Caching conversation data locally
     * - Handling conversation-level notifications
     *
     * Data flow:
     * 1. UI requests conversations from ViewModel
     * 2. ViewModel calls ConversationRepository
     * 3. Repository checks local cache (Room)
     * 4. If stale/missing, fetches from network
     * 5. Updates local cache and emits to UI
     *
     * TODO: Implement ConversationRepository class
     * Location: blue.catbird.data.repository.ConversationRepository
     * Reference: iOS Catbird repository pattern
     *
     * @param conversationDao DAO for conversation database operations
     * @param memberDao DAO for member database operations
     * @param mlsClient MLS client for group operations
     * @param conversationManager Manager for high-level conversation logic
     * @param ioDispatcher Dispatcher for IO operations
     * @return Singleton ConversationRepository instance
     */
    @Provides
    @Singleton
    fun provideConversationRepository(
        databaseProvider: DatabaseProvider,
        mlsClient: MLSClient,
        conversationManager: blue.catbird.services.mls.MLSConversationManager,
        sessionManager: blue.catbird.data.auth.SessionManager,
        @IoDispatcher ioDispatcher: CoroutineDispatcher
    ): blue.catbird.data.repository.ConversationRepository {
        val did = sessionManager.getSession()?.did ?: "anonymous"
        return blue.catbird.data.repository.ConversationRepositoryImpl(
            database = databaseProvider.getDatabase(did)
        )
    }

    /**
     * Provides MessageRepository singleton
     *
     * The MessageRepository manages all message-related operations:
     * - Sending encrypted messages via MLS
     * - Receiving and decrypting messages
     * - Storing messages in local database
     * - Handling message delivery status
     * - Managing message attachments/media
     * - Implementing message pagination
     * - Handling message reactions and edits
     *
     * Encryption flow:
     * 1. User creates message in UI
     * 2. ViewModel calls MessageRepository.sendMessage()
     * 3. Repository encrypts with MLSClient
     * 4. Sends ciphertext to server via API
     * 5. Stores in local database
     * 6. Updates delivery status
     *
     * Decryption flow:
     * 1. EventStream receives encrypted message
     * 2. Repository decrypts with MLSClient
     * 3. Stores plaintext in database
     * 4. Emits to UI layer via Flow
     *
     * TODO: Implement MessageRepository class
     * Location: blue.catbird.data.repository.MessageRepository
     *
     * @param messageDao DAO for message database operations
     * @param mlsClient MLS client for encryption/decryption
     * @param conversationManager Manager for conversation context
     * @param ioDispatcher Dispatcher for IO operations
     * @return Singleton MessageRepository instance
     */
    @Provides
    @Singleton
    fun provideMessageRepository(
        databaseProvider: DatabaseProvider,
        mlsClient: MLSClient,
        conversationManager: blue.catbird.services.mls.MLSConversationManager,
        sessionManager: blue.catbird.data.auth.SessionManager,
        @IoDispatcher ioDispatcher: CoroutineDispatcher
    ): blue.catbird.data.repository.MessageRepository {
        val did = sessionManager.getSession()?.did ?: "anonymous"
        return blue.catbird.data.repository.MessageRepositoryImpl(
            database = databaseProvider.getDatabase(did)
        )
    }

    /**
     * Provides KeyPackageRepository singleton
     *
     * The KeyPackageRepository manages key package lifecycle:
     * - Generating key packages locally via MLSClient
     * - Uploading key packages to server
     * - Fetching key packages for other users
     * - Managing key package rotation
     * - Tracking key package usage
     * - Handling key package expiration
     *
     * Key package lifecycle:
     * 1. Device generates key packages on startup/login
     * 2. Uploads to server for other users to fetch
     * 3. Server stores key packages per device
     * 4. When user A adds user B to group:
     *    - Fetches B's key packages from server
     *    - Uses them to create welcome message
     * 5. Key packages are single-use; deleted after use
     * 6. Device regenerates and uploads new packages periodically
     *
     * TODO: Implement KeyPackageRepository class
     * Location: blue.catbird.data.repository.KeyPackageRepository
     *
     * @param epochKeyDao DAO for epoch key database operations
     * @param mlsClient MLS client for key package generation
     * @param apiClient API client for server operations
     * @param ioDispatcher Dispatcher for IO operations
     * @return Singleton KeyPackageRepository instance
     */
    @Provides
    @Singleton
    fun provideKeyPackageRepository(
        databaseProvider: DatabaseProvider,
        mlsClient: MLSClient,
        apiClient: blue.catbird.services.mls.MLSAPIClient,
        @IoDispatcher ioDispatcher: CoroutineDispatcher
    ): blue.catbird.data.repository.KeyPackageRepository {
        // TODO: Implement KeyPackageRepository fully
        // For now, return a basic instance
        return blue.catbird.data.repository.KeyPackageRepositoryImpl(mlsClient)
    }

    /**
     * Provides SearchRepository singleton
     */
    @Provides
    @Singleton
    fun provideSearchRepository(
        atProtoClient: com.atproto.client.ATProtoClient
    ): blue.catbird.data.repository.SearchRepository {
        return blue.catbird.data.repository.SearchRepositoryImpl(atProtoClient)
    }

    /**
     * Provides ProfileRepository singleton
     */
    @Provides
    @Singleton
    fun provideProfileRepository(
        atProtoClient: com.atproto.client.ATProtoClient,
        memberDao: MemberDao
    ): blue.catbird.data.repository.ProfileRepository {
        return blue.catbird.data.repository.ProfileRepositoryImpl(atProtoClient, memberDao)
    }

    /**
     * Provides ThreadRepository singleton for fetching post threads,
     * likes, reposts, and quotes.
     */
    @Provides
    @Singleton
    fun provideThreadRepository(
        atProtoClient: com.atproto.client.ATProtoClient
    ): blue.catbird.data.repository.ThreadRepository {
        return blue.catbird.data.repository.ThreadRepositoryImpl(atProtoClient)
    }

    @Provides
    @Singleton
    fun provideBlueskyConversationRepository(
        atProtoClient: com.atproto.client.ATProtoClient,
        @IoDispatcher ioDispatcher: CoroutineDispatcher
    ): blue.catbird.data.repository.BlueskyConversationRepository {
        return blue.catbird.data.repository.BlueskyConversationRepositoryImpl(
            atProtoClient = atProtoClient,
            ioDispatcher = ioDispatcher
        )
    }

    @Provides
    @Singleton
    fun provideNotificationRepository(
        atProtoClient: com.atproto.client.ATProtoClient
    ): blue.catbird.data.repository.NotificationRepository {
        return blue.catbird.data.repository.NotificationRepositoryImpl(atProtoClient)
    }

    @Provides
    @Singleton
    fun provideFeedRepository(
        atProtoClient: com.atproto.client.ATProtoClient
    ): blue.catbird.data.repository.FeedRepository {
        return blue.catbird.data.repository.FeedRepositoryImpl(atProtoClient)
    }

    @Provides
    @Singleton
    fun provideListRepository(
        atProtoClient: com.atproto.client.ATProtoClient,
        sessionManager: blue.catbird.data.auth.SessionManager
    ): blue.catbird.data.repository.ListRepository {
        return blue.catbird.data.repository.ListRepositoryImpl(atProtoClient, sessionManager)
    }

    @Provides
    @Singleton
    fun provideSessionManager(
        @dagger.hilt.android.qualifiers.ApplicationContext context: android.content.Context
    ): blue.catbird.data.auth.SessionManager {
        return blue.catbird.data.auth.SessionManager(context)
    }

    @Provides
    @Singleton
    fun provideAuthRepository(
        @dagger.hilt.android.qualifiers.ApplicationContext context: android.content.Context,
        atProtoClient: com.atproto.client.ATProtoClient,
        mlsApiClient: blue.catbird.services.mls.MLSAPIClient,
        mlsClient: blue.catbird.services.mls.MLSClient,
        recoveryManager: blue.catbird.services.mls.MLSRecoveryManager,
        sessionManager: blue.catbird.data.auth.SessionManager,
        databaseProvider: DatabaseProvider
    ): blue.catbird.data.auth.AuthRepository {
        return blue.catbird.data.auth.AuthRepository(
            context = context,
            atProtoClient = atProtoClient,
            mlsApiClient = mlsApiClient,
            mlsClient = mlsClient,
            recoveryManager = recoveryManager,
            sessionManager = sessionManager,
            databaseProvider = databaseProvider
        )
    }

    @Provides
    @Singleton
    fun provideSettingsRepository(
        @dagger.hilt.android.qualifiers.ApplicationContext context: android.content.Context,
    ): blue.catbird.data.settings.SettingsRepository {
        return blue.catbird.data.settings.SettingsRepository(context)
    }
}
