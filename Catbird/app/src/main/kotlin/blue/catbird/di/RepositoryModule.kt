package blue.catbird.di

import blue.catbird.data.local.db.dao.MemberDao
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
    // TODO: reconnect — provideConversationRepository (depends on MLSClient, MLSConversationManager)
    // TODO: reconnect — provideMessageRepository (depends on MLSClient, MLSConversationManager)
    // TODO: reconnect — provideKeyPackageRepository (depends on MLSClient, MLSAPIClient)

    /**
     * Provides SearchRepository singleton
     */
    @Provides
    @Singleton
    fun provideSearchRepository(
        atProtoClient: blue.catbird.petrel.client.ATProtoClient
    ): blue.catbird.data.repository.SearchRepository {
        return blue.catbird.data.repository.SearchRepositoryImpl(atProtoClient)
    }

    /**
     * Provides ProfileRepository singleton
     */
    @Provides
    @Singleton
    fun provideProfileRepository(
        atProtoClient: blue.catbird.petrel.client.ATProtoClient,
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
        atProtoClient: blue.catbird.petrel.client.ATProtoClient
    ): blue.catbird.data.repository.ThreadRepository {
        return blue.catbird.data.repository.ThreadRepositoryImpl(atProtoClient)
    }

    @Provides
    @Singleton
    fun provideBlueskyConversationRepository(
        atProtoClient: blue.catbird.petrel.client.ATProtoClient,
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
        atProtoClient: blue.catbird.petrel.client.ATProtoClient
    ): blue.catbird.data.repository.NotificationRepository {
        return blue.catbird.data.repository.NotificationRepositoryImpl(atProtoClient)
    }

    @Provides
    @Singleton
    fun provideFeedRepository(
        atProtoClient: blue.catbird.petrel.client.ATProtoClient
    ): blue.catbird.data.repository.FeedRepository {
        return blue.catbird.data.repository.FeedRepositoryImpl(atProtoClient)
    }

    @Provides
    @Singleton
    fun provideListRepository(
        atProtoClient: blue.catbird.petrel.client.ATProtoClient,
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

    // TODO: reconnect — provideAuthRepository (depends on MLSAPIClient, MLSClient, MLSRecoveryManager)
    @Provides
    @Singleton
    fun provideAuthRepository(
        @dagger.hilt.android.qualifiers.ApplicationContext context: android.content.Context,
        atProtoClient: blue.catbird.petrel.client.ATProtoClient,
        sessionManager: blue.catbird.data.auth.SessionManager,
        databaseProvider: DatabaseProvider,
        gatewaySessionStore: blue.catbird.data.auth.AndroidGatewaySessionStore,
    ): blue.catbird.data.auth.AuthRepository {
        return blue.catbird.data.auth.AuthRepository(
            context = context,
            atProtoClient = atProtoClient,
            sessionManager = sessionManager,
            databaseProvider = databaseProvider,
            gatewaySessionStore = gatewaySessionStore,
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
